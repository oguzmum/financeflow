package financeflow.migration.mappingfile;

import financeflow.migration.domain.AccountDef;
import financeflow.migration.domain.AccountKind;
import financeflow.migration.domain.CategoryDef;
import financeflow.migration.domain.CategoryKind;
import financeflow.migration.domain.CategoryPath;
import financeflow.migration.domain.CostType;
import financeflow.migration.domain.FileProblem;
import financeflow.migration.domain.IgnoreRule;
import financeflow.migration.domain.MappingRule;
import financeflow.migration.domain.MigrationFile;
import financeflow.migration.domain.MigrationFileReader;
import financeflow.migration.domain.MigrationFileResult;
import financeflow.migration.domain.MigrationFileValidator;
import financeflow.migration.domain.Scope;
import financeflow.migration.domain.SourceKey;
import financeflow.migration.domain.SourceType;
import financeflow.migration.domain.SubcategoryDef;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Component;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.YAMLException;

/**
 * Reads the migration file (ADR-0008 §1) from YAML. Format, with invented names:
 *
 * <pre>
 * version: 1
 * accounts:
 *   - name: Girokonto
 *     kind: checking            # checking | savings | cash | brokerage
 *     scope: private            # private | business
 *     parent: Hauptkonto        # optional, a top-level account with the same scope
 *     closed_on: 2021-03-31     # optional
 *     source_names: [Girokonto] # Money Manager account names
 * categories:
 *   expense:
 *     - name: Wohnen
 *       cost_type: fixed        # fixed | variable, expense only
 *       archived: false         # optional
 *       subcategories: [Miete, { name: Strom, archived: true }]
 *   income:
 *     - name: Gehalt
 * mappings:                     # key = (type, category, subcategory)
 *   - source: { type: "Exp.", category: Miete, subcategory: "" }
 *     target: Ausgabe/Wohnen/Miete
 * ignore:
 *   - raw: "the exact CSV line"
 *     reason: Testeintrag
 * </pre>
 *
 * <p>Strict on purpose: unknown keys (typos like {@code cost-type}) and non-text names are problems. Every problem is
 * collected, then {@link MigrationFileValidator} checks the content. Text is trimmed and NFC-normalized like the CSV.
 * SnakeYAML's {@link SafeConstructor} creates plain maps and lists only, never arbitrary classes.
 */
@Component
class YamlMigrationFileReader implements MigrationFileReader {

    @Override
    public MigrationFileResult read(byte[] content) {
        Object root;
        try {
            root = new Yaml(new SafeConstructor(new LoaderOptions())).load(new String(content, StandardCharsets.UTF_8));
        } catch (YAMLException e) {
            return new MigrationFileResult(null, List.of(new FileProblem("file", "not valid YAML: " + e.getMessage())));
        }

        Parse parse = new Parse();
        MigrationFile file = parse.file(root);
        List<FileProblem> problems = new ArrayList<>(parse.problems);
        if (problems.isEmpty()) {
            problems.addAll(MigrationFileValidator.validate(file));
        }
        return problems.isEmpty() ? new MigrationFileResult(file, List.of()) : new MigrationFileResult(null, problems);
    }

    /** One parse run: walks the YAML tree and collects structural problems. */
    private static final class Parse {

        private final List<FileProblem> problems = new ArrayList<>();

        MigrationFile file(Object root) {
            Map<String, Object> top =
                    map(root, "file", Set.of("version", "accounts", "categories", "mappings", "ignore"));
            if (top == null) {
                return emptyFile();
            }
            Object version = top.get("version");
            if (!Integer.valueOf(MigrationFile.VERSION).equals(version)) {
                problem("version", "must be " + MigrationFile.VERSION);
            }
            List<AccountDef> accounts = list(top.get("accounts"), "accounts", this::account);
            List<CategoryDef> categories = categories(top.get("categories"));
            List<MappingRule> mappings = list(top.get("mappings"), "mappings", this::mapping);
            List<IgnoreRule> ignore = list(top.get("ignore"), "ignore", this::ignoreRule);
            return new MigrationFile(accounts, categories, mappings, ignore);
        }

        // --- sections ------------------------------------------------------------------------------------------------

        private AccountDef account(Object node, String at) {
            Map<String, Object> m =
                    map(node, at, Set.of("name", "kind", "scope", "parent", "closed_on", "source_names"));
            if (m == null) {
                return null;
            }
            String name = requiredText(m, "name", at);
            AccountKind kind = requiredEnum(m, "kind", at, AccountKind.class);
            Scope scope = requiredEnum(m, "scope", at, Scope.class);
            String parent = optionalText(m, "parent", at);
            LocalDate closedOn = optionalDate(m, "closed_on", at);
            List<String> sourceNames = list(m.get("source_names"), at + ".source_names", this::text);
            return new AccountDef(name, kind, scope, parent, closedOn, sourceNames);
        }

        private List<CategoryDef> categories(Object node) {
            if (node == null) {
                return List.of();
            }
            Map<String, Object> m = map(node, "categories", Set.of("expense", "income"));
            if (m == null) {
                return List.of();
            }
            List<CategoryDef> categories = new ArrayList<>();
            for (CategoryKind kind : CategoryKind.values()) {
                String key = kind.name().toLowerCase(Locale.ROOT);
                categories.addAll(list(m.get(key), "categories." + key, (item, at) -> category(item, at, kind)));
            }
            return categories;
        }

        private CategoryDef category(Object node, String at, CategoryKind kind) {
            Map<String, Object> m = map(node, at, Set.of("name", "cost_type", "archived", "subcategories"));
            if (m == null) {
                return null;
            }
            String name = requiredText(m, "name", at);
            CostType costType = optionalEnum(m, "cost_type", at, CostType.class);
            boolean archived = optionalBoolean(m, "archived", at);
            List<SubcategoryDef> subs = list(m.get("subcategories"), at + ".subcategories", this::subcategory);
            // Archiving a main category archives its subcategories (ADR-0004 rule 9)
            if (archived) {
                subs = subs.stream()
                        .map(s -> new SubcategoryDef(s.name(), true))
                        .toList();
            }
            return new CategoryDef(kind, name, costType, archived, subs);
        }

        /** {@code Miete} or {@code { name: Miete, archived: true }} */
        private SubcategoryDef subcategory(Object node, String at) {
            if (node instanceof String) {
                return new SubcategoryDef(text(node, at), false);
            }
            Map<String, Object> m = map(node, at, Set.of("name", "archived"));
            if (m == null) {
                return null;
            }
            return new SubcategoryDef(requiredText(m, "name", at), optionalBoolean(m, "archived", at));
        }

        private MappingRule mapping(Object node, String at) {
            Map<String, Object> m = map(node, at, Set.of("source", "target"));
            if (m == null) {
                return null;
            }
            Map<String, Object> source =
                    map(m.get("source"), at + ".source", Set.of("type", "category", "subcategory"));
            String targetText = requiredText(m, "target", at);
            if (source == null || targetText == null) {
                return null;
            }
            String typeLabel = requiredText(source, "type", at + ".source");
            Optional<SourceType> type = Optional.ofNullable(typeLabel).flatMap(SourceType::fromLabel);
            if (typeLabel != null && type.isEmpty()) {
                problem(at + ".source.type", "unknown Money Manager type '" + typeLabel + "'");
            }
            String category = requiredText(source, "category", at + ".source");
            String subcategory = optionalText(source, "subcategory", at + ".source");
            Optional<CategoryPath> target = CategoryPath.parse(targetText);
            if (target.isEmpty()) {
                problem(at + ".target", "'" + targetText + "' is not Ausgabe/<category>[/<sub>] or Einnahme/…");
            }
            if (type.isEmpty() || category == null || target.isEmpty()) {
                return null;
            }
            return new MappingRule(new SourceKey(type.get(), category, subcategory), target.get());
        }

        private IgnoreRule ignoreRule(Object node, String at) {
            Map<String, Object> m = map(node, at, Set.of("raw", "reason"));
            if (m == null) {
                return null;
            }
            // raw is compared with the exact CSV line: not trimmed, not normalized
            Object raw = m.get("raw");
            if (!(raw instanceof String rawText) || rawText.isEmpty()) {
                problem(at + ".raw", "required: the exact CSV line, in quotes");
                return null;
            }
            return new IgnoreRule(rawText, optionalText(m, "reason", at));
        }

        // --- building blocks -----------------------------------------------------------------------------------------

        /** A list whose items are converted one by one; failed items are left out (their problems are recorded). */
        private <T> List<T> list(Object node, String at, ItemParser<T> item) {
            if (node == null) {
                return List.of();
            }
            if (!(node instanceof List<?> items)) {
                problem(at, "must be a list");
                return List.of();
            }
            List<T> result = new ArrayList<>();
            for (int i = 0; i < items.size(); i++) {
                T value = item.parse(items.get(i), at + "[" + i + "]");
                if (value != null) {
                    result.add(value);
                }
            }
            return result;
        }

        @SuppressWarnings("unchecked")
        private Map<String, Object> map(Object node, String at, Set<String> allowedKeys) {
            if (!(node instanceof Map<?, ?> m)) {
                problem(at, node == null ? "is missing" : "must be a mapping (key: value)");
                return null;
            }
            for (Object key : m.keySet()) {
                if (!allowedKeys.contains(key)) {
                    problem(at, "unknown key '" + key + "' (allowed: " + String.join(", ", allowedKeys) + ")");
                }
            }
            return (Map<String, Object>) m;
        }

        private String text(Object node, String at) {
            if (!(node instanceof String s)) {
                problem(at, "must be text; put values like yes, 2024 or 1.5 in quotes");
                return null;
            }
            String normalized = Normalizer.normalize(s, Normalizer.Form.NFC).strip();
            return normalized.isEmpty() ? null : normalized;
        }

        private String requiredText(Map<String, Object> m, String key, String at) {
            if (m.get(key) == null) {
                problem(at + "." + key, "is required");
                return null;
            }
            String value = text(m.get(key), at + "." + key);
            if (value == null && m.get(key) instanceof String) {
                problem(at + "." + key, "must not be empty");
            }
            return value;
        }

        private String optionalText(Map<String, Object> m, String key, String at) {
            return m.get(key) == null ? null : text(m.get(key), at + "." + key);
        }

        private <E extends Enum<E>> E requiredEnum(Map<String, Object> m, String key, String at, Class<E> type) {
            if (m.get(key) == null) {
                problem(at + "." + key, "is required (" + allowed(type) + ")");
                return null;
            }
            return optionalEnum(m, key, at, type);
        }

        private <E extends Enum<E>> E optionalEnum(Map<String, Object> m, String key, String at, Class<E> type) {
            String value = optionalText(m, key, at);
            if (value == null) {
                return null;
            }
            try {
                return Enum.valueOf(type, value.toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                problem(at + "." + key, "'" + value + "' is not one of " + allowed(type));
                return null;
            }
        }

        private boolean optionalBoolean(Map<String, Object> m, String key, String at) {
            Object value = m.get(key);
            if (value == null) {
                return false;
            }
            if (!(value instanceof Boolean b)) {
                problem(at + "." + key, "must be true or false");
                return false;
            }
            return b;
        }

        /** SnakeYAML turns an unquoted {@code 2021-03-31} into a {@link Date} at UTC midnight; a quoted one stays text. */
        private LocalDate optionalDate(Map<String, Object> m, String key, String at) {
            Object value = m.get(key);
            if (value == null) {
                return null;
            }
            if (value instanceof Date date) {
                return date.toInstant().atZone(ZoneOffset.UTC).toLocalDate();
            }
            if (value instanceof String s) {
                try {
                    return LocalDate.parse(s.strip());
                } catch (DateTimeParseException e) {
                    // fall through
                }
            }
            problem(at + "." + key, "must be a date like 2021-03-31");
            return null;
        }

        private void problem(String at, String message) {
            problems.add(new FileProblem(at, message));
        }

        private static String allowed(Class<? extends Enum<?>> type) {
            return String.join(
                    " | ",
                    Arrays.stream(type.getEnumConstants())
                            .map(e -> e.name().toLowerCase(Locale.ROOT))
                            .toList());
        }

        private static MigrationFile emptyFile() {
            return new MigrationFile(List.of(), List.of(), List.of(), List.of());
        }

        @FunctionalInterface
        private interface ItemParser<T> {
            T parse(Object node, String at);
        }
    }
}
