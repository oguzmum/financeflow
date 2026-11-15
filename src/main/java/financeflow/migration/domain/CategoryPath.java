package financeflow.migration.domain;

import java.util.Arrays;
import java.util.Optional;

/**
 * Reference to a target category by name path, never by ID, so it survives a database reset (ADR-0004 rule 14):
 * {@code Ausgabe/Wohnen} (main category) or {@code Ausgabe/Wohnen/Miete} (subcategory). Category names therefore must not
 * contain {@code /}.
 *
 * @param subcategory {@code null} for a main category
 */
public record CategoryPath(CategoryKind kind, String main, String subcategory) {

    public static final String SEPARATOR = "/";

    /** @return empty if the text is not {@code <Ausgabe|Einnahme>/<main>[/<sub>]} with non-empty names */
    public static Optional<CategoryPath> parse(String text) {
        String[] parts = text.split(SEPARATOR, -1);
        if (parts.length < 2 || parts.length > 3 || Arrays.stream(parts).anyMatch(String::isBlank)) {
            return Optional.empty();
        }
        return Arrays.stream(CategoryKind.values())
                .filter(kind -> kind.pathPrefix().equals(parts[0]))
                .findFirst()
                .map(kind -> new CategoryPath(kind, parts[1], parts.length == 3 ? parts[2] : null));
    }

    @Override
    public String toString() {
        return kind.pathPrefix() + SEPARATOR + main + (subcategory == null ? "" : SEPARATOR + subcategory);
    }
}
