package financeflow.migration.domain;

import java.util.Map;
import java.util.SortedSet;

/**
 * Money Manager names the migration file doesn't map yet. Each one is an import problem (ADR-0008 §4), shown together
 * with {@link #toYaml()}: snippets to paste into the file and complete.
 */
public record Unmapped(SortedSet<String> accounts, SortedSet<SourceKey> categories) {

    public boolean isEmpty() {
        return accounts.isEmpty() && categories.isEmpty();
    }

    /**
     * Paste-ready YAML for the migration file. Values the file can't guess are {@code TODO}, so the file fails
     * validation until they are filled in.
     */
    public String toYaml() {
        return toYaml(Map.of(), Map.of());
    }

    /**
     * Like {@link #toYaml()}, with a comment line above each entry, e.g. how many rows use it and when.
     *
     * @param accountNotes comment per unmapped account name; names without one get no comment
     * @param categoryNotes comment per unmapped combination
     */
    public String toYaml(Map<String, String> accountNotes, Map<SourceKey, String> categoryNotes) {
        StringBuilder yaml = new StringBuilder();
        if (!accounts.isEmpty()) {
            yaml.append("accounts:\n");
            for (String name : accounts) {
                comment(yaml, accountNotes.get(name));
                yaml.append("  - name: ").append(quote(name)).append('\n');
                yaml.append("    kind: TODO # checking | savings | cash | brokerage\n");
                yaml.append("    scope: TODO # private | business\n");
                yaml.append("    source_names: [").append(quote(name)).append("]\n");
            }
        }
        if (!categories.isEmpty()) {
            yaml.append("mappings:\n");
            for (SourceKey key : categories) {
                comment(yaml, categoryNotes.get(key));
                String prefix =
                        (key.type() == SourceType.INCOME ? CategoryKind.INCOME : CategoryKind.EXPENSE).pathPrefix();
                yaml.append("  - source: { type: ")
                        .append(quote(key.type().label()))
                        .append(", category: ")
                        .append(quote(key.category()))
                        .append(", subcategory: ")
                        .append(quote(key.subcategory() == null ? "" : key.subcategory()))
                        .append(" }\n");
                yaml.append("    target: ").append(quote(prefix + "/TODO")).append('\n');
            }
        }
        return yaml.toString();
    }

    private static void comment(StringBuilder yaml, String note) {
        if (note != null) {
            note.lines().forEach(line -> yaml.append("  # ").append(line).append('\n'));
        }
    }

    /** YAML double-quoted scalar: safe for any name, including ':', '#', quotes and emoji. */
    static String quote(String text) {
        StringBuilder quoted = new StringBuilder("\"");
        text.codePoints().forEach(c -> {
            switch (c) {
                case '"' -> quoted.append("\\\"");
                case '\\' -> quoted.append("\\\\");
                default -> {
                    if (c < 0x20) {
                        quoted.append(String.format("\\x%02x", c));
                    } else {
                        quoted.appendCodePoint(c);
                    }
                }
            }
        });
        return quoted.append('"').toString();
    }
}
