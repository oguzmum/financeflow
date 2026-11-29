package financeflow.planning.domain;

import static financeflow.planning.domain.CarCostViolation.require;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * A user-defined field of the car list (WP-47, EAV light), e.g. "Anhängelast" in kg or "Farbe". Values are stored per
 * car, typed by the field's kind.
 *
 * @param id {@code null} for a new field
 * @param unit optional, shown after number values
 */
public record CarCustomField(Long id, String name, Kind kind, String unit) {

    public static final int MAX_FIELDS = 20;
    public static final int NAME_MAX = 30;
    public static final int UNIT_MAX = 10;

    public enum Kind {
        NUMBER,
        TEXT
    }

    /**
     * Checks a complete new field list (saved as a whole, like the savings plan) and returns it normalized.
     *
     * @param stored the fields stored now; an id must be one of them, and its kind can't change
     */
    public static List<CarCustomField> check(List<CarCustomField> fields, Map<Long, CarCustomField> stored) {
        require(fields.size() <= MAX_FIELDS, "fields", "Höchstens " + MAX_FIELDS + " eigene Felder sind möglich.");
        List<CarCustomField> result = new ArrayList<>(fields.size());
        Map<String, String> names = new HashMap<>();
        Set<Long> ids = new HashSet<>();
        for (int i = 0; i < fields.size(); i++) {
            CarCustomField f = fields.get(i);
            String path = "fields[" + i + "]";
            if (f.id() != null) {
                require(
                        stored.containsKey(f.id()) && ids.add(f.id()),
                        path + ".id",
                        "Dieses Feld gibt es nicht mehr. Bitte neu laden.");
            }
            String name = CarCandidate.strip(f.name());
            require(name != null, path + ".name", "Bitte einen Namen eingeben.");
            require(name.length() <= NAME_MAX, path + ".name", "Der Name ist länger als " + NAME_MAX + " Zeichen.");
            require(
                    names.putIfAbsent(name.toLowerCase(Locale.ROOT), name) == null,
                    path + ".name",
                    "Das Feld „" + name + "“ gibt es schon.");
            require(f.kind() != null, path + ".kind", "Bitte Zahl oder Text wählen.");
            if (f.id() != null) {
                require(
                        stored.get(f.id()).kind() == f.kind(),
                        path + ".kind",
                        "Der Typ eines gespeicherten Felds lässt sich nicht ändern.");
            }
            String unit = CarCandidate.strip(f.unit());
            require(
                    unit == null || unit.length() <= UNIT_MAX,
                    path + ".unit",
                    "Die Einheit ist länger als " + UNIT_MAX + " Zeichen.");
            result.add(new CarCustomField(f.id(), name, f.kind(), unit));
        }
        return result;
    }
}
