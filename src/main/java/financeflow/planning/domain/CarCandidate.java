package financeflow.planning.domain;

import static financeflow.planning.domain.CarCostViolation.require;

import financeflow.shared.Money;
import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * A candidate car of the car cost calculator (WP-47, FR-CAR-1): an offer with its vehicle and cost data, its own extra
 * cost lines and the values of the custom fields. No unique name: the same model from two dealers is two cars.
 *
 * @param id {@code null} before it is stored
 * @param firstRegistration used cars only
 * @param mileageKm used cars only
 * @param tankLiters combustion and plug-in only
 * @param batteryKwh net, electric and plug-in only, one decimal
 * @param fuelConsumption l/100 km, one decimal; combustion and plug-in (required there)
 * @param electricConsumption kWh/100 km, one decimal; electric and plug-in (required there)
 * @param electricSharePercent plug-in only (required there), 0–100
 * @param costItems up to {@value #MAX_COST_ITEMS} extra lines, in display order
 * @param customValues at most one per field
 */
public record CarCandidate(
        Long id,
        String make,
        String model,
        String variant,
        String dealer,
        String offerUrl,
        Condition condition,
        YearMonth firstRegistration,
        Integer mileageKm,
        boolean archived,
        String note,
        Integer powerHp,
        Transmission transmission,
        Body body,
        Integer tankLiters,
        BigDecimal batteryKwh,
        Integer bootLiters,
        Money price,
        Drive drive,
        BigDecimal fuelConsumption,
        BigDecimal electricConsumption,
        Integer electricSharePercent,
        Money insurancePerYear,
        Money taxPerYear,
        Money maintenancePerYear,
        CarAcquisition acquisition,
        List<CostItem> costItems,
        List<CustomValue> customValues) {

    public static final int MAX_COST_ITEMS = 10;
    public static final int MAKE_MAX = 40;
    public static final int MODEL_MAX = 60;
    public static final int NOTE_MAX = 2000;
    public static final int COST_ITEM_NAME_MAX = 40;
    public static final int TEXT_VALUE_MAX = 100;
    public static final String COPY_SUFFIX = " (Kopie)";

    private static final Pattern HTTP_URL = Pattern.compile("^https?://\\S+$");
    private static final BigDecimal MAX_CONSUMPTION = new BigDecimal("999.9");
    private static final BigDecimal MAX_NUMBER = new BigDecimal("999999999999.99");

    public enum Condition {
        NEW,
        USED
    }

    public enum Transmission {
        MANUAL,
        AUTOMATIC
    }

    public enum Body {
        SMALL,
        COMPACT,
        SEDAN,
        ESTATE,
        SUV,
        VAN,
        COUPE,
        CONVERTIBLE,
        OTHER
    }

    public enum Drive {
        COMBUSTION,
        ELECTRIC,
        PLUGIN_HYBRID;

        public boolean burnsFuel() {
            return this != ELECTRIC;
        }

        public boolean charges() {
            return this != COMBUSTION;
        }
    }

    /** A free extra cost line (parking, ADAC, wallbox …). */
    public record CostItem(String name, Money amountPerYear) {}

    /** The value of one custom field: a number for a number field, a text (1–100) for a text field. */
    public record CustomValue(long fieldId, BigDecimal numberValue, String textValue) {}

    public CarCandidate {
        costItems = costItems == null ? List.of() : List.copyOf(costItems);
        customValues = customValues == null ? List.of() : List.copyOf(customValues);
    }

    /** "make model variant". */
    public String displayName() {
        return Stream.of(make, model, variant)
                .filter(s -> s != null && !s.isEmpty())
                .collect(Collectors.joining(" "));
    }

    /** Range in km per energy (shown, not a cost); {@code null} parts when the data is missing. */
    public record Range(Integer electricKm, Integer fuelKm) {}

    public Range range() {
        Integer fuel = drive.burnsFuel()
                ? rangeKm(tankLiters == null ? null : BigDecimal.valueOf(tankLiters), fuelConsumption)
                : null;
        Integer electric = drive.charges() ? rangeKm(batteryKwh, electricConsumption) : null;
        return new Range(electric, fuel);
    }

    private static Integer rangeKm(BigDecimal capacity, BigDecimal consumption) {
        if (capacity == null || consumption == null || consumption.signum() <= 0) {
            return null;
        }
        return capacity.multiply(BigDecimal.valueOf(100))
                .divide(consumption, 0, java.math.RoundingMode.HALF_UP)
                .intValueExact();
    }

    /** The same car as a new one: variant + " (Kopie)", not archived, no id. */
    public CarCandidate duplicate() {
        String base = variant == null ? "" : variant;
        int max = MODEL_MAX - COPY_SUFFIX.length();
        String copy = (base.length() > max ? base.substring(0, max).strip() : base) + COPY_SUFFIX;
        return new CarCandidate(
                null,
                make,
                model,
                copy.strip(),
                dealer,
                offerUrl,
                condition,
                firstRegistration,
                mileageKm,
                false,
                note,
                powerHp,
                transmission,
                body,
                tankLiters,
                batteryKwh,
                bootLiters,
                price,
                drive,
                fuelConsumption,
                electricConsumption,
                electricSharePercent,
                insurancePerYear,
                taxPerYear,
                maintenancePerYear,
                acquisition,
                costItems,
                customValues);
    }

    /** The same car with {@code id}. */
    public CarCandidate withId(long newId) {
        return new CarCandidate(
                newId,
                make,
                model,
                variant,
                dealer,
                offerUrl,
                condition,
                firstRegistration,
                mileageKm,
                archived,
                note,
                powerHp,
                transmission,
                body,
                tankLiters,
                batteryKwh,
                bootLiters,
                price,
                drive,
                fuelConsumption,
                electricConsumption,
                electricSharePercent,
                insurancePerYear,
                taxPerYear,
                maintenancePerYear,
                acquisition,
                costItems,
                customValues);
    }

    /**
     * Checks every field and returns the car normalized: texts stripped (blank = none), the fields that don't belong to
     * the condition or the drive dropped, decimals at their scale.
     *
     * @param fields the custom fields stored now, by id
     * @throws CarCostViolation for the first wrong field
     */
    public CarCandidate checked(Map<Long, CarCustomField> fields) {
        String mk = strip(make);
        require(mk != null, "make", "Bitte die Marke eingeben.");
        require(mk.length() <= MAKE_MAX, "make", "Die Marke ist länger als " + MAKE_MAX + " Zeichen.");
        String md = strip(model);
        require(md != null, "model", "Bitte das Modell eingeben.");
        require(md.length() <= MODEL_MAX, "model", "Das Modell ist länger als " + MODEL_MAX + " Zeichen.");
        String vr = strip(variant);
        require(vr == null || vr.length() <= MODEL_MAX, "variant", "Die Variante ist länger als 60 Zeichen.");
        String dl = strip(dealer);
        require(dl == null || dl.length() <= MODEL_MAX, "dealer", "Der Händler ist länger als 60 Zeichen.");
        String url = strip(offerUrl);
        require(
                url == null || (HTTP_URL.matcher(url).matches() && url.length() <= 2000),
                "offerUrl",
                "Der Link muss mit http:// oder https:// beginnen.");
        require(condition != null, "condition", "Bitte neu oder gebraucht wählen.");
        boolean used = condition == Condition.USED;
        require(
                !used || mileageKm == null || (mileageKm >= 0 && mileageKm <= 2_000_000),
                "mileageKm",
                "Der Kilometerstand muss zwischen 0 und 2.000.000 liegen.");
        String nt = strip(note);
        require(nt == null || nt.length() <= NOTE_MAX, "note", "Die Notiz ist länger als " + NOTE_MAX + " Zeichen.");
        require(
                powerHp == null || (powerHp > 0 && powerHp <= 3000),
                "powerHp",
                "Die PS müssen zwischen 1 und 3.000 liegen.");
        require(price != null && price.isPositive(), "price", "Der Preis muss größer als 0 sein.");
        require(drive != null, "drive", "Bitte den Antrieb wählen.");

        BigDecimal fuel = null;
        Integer tank = null;
        if (drive.burnsFuel()) {
            require(fuelConsumption != null, "fuelConsumption", "Bitte den Verbrauch in l/100 km eingeben.");
            fuel = Decimals.check(
                    fuelConsumption, "fuelConsumption", "Der Verbrauch", 1, new BigDecimal("0.1"), MAX_CONSUMPTION);
            require(
                    tankLiters == null || (tankLiters > 0 && tankLiters <= 1000),
                    "tankLiters",
                    "Der Tank muss zwischen 1 und 1.000 l liegen.");
            tank = tankLiters;
        }
        BigDecimal electric = null;
        BigDecimal battery = null;
        if (drive.charges()) {
            require(
                    electricConsumption != null,
                    "electricConsumption",
                    "Bitte den Stromverbrauch in kWh/100 km eingeben.");
            electric = Decimals.check(
                    electricConsumption,
                    "electricConsumption",
                    "Der Stromverbrauch",
                    1,
                    new BigDecimal("0.1"),
                    MAX_CONSUMPTION);
            battery = Decimals.checkOptional(
                    batteryKwh, "batteryKwh", "Der Akku", 1, new BigDecimal("0.1"), new BigDecimal("9999.9"));
        }
        Integer share = null;
        if (drive == Drive.PLUGIN_HYBRID) {
            require(
                    electricSharePercent != null && electricSharePercent >= 0 && electricSharePercent <= 100,
                    "electricSharePercent",
                    "Der elektrische Anteil muss zwischen 0 und 100 % liegen.");
            share = electricSharePercent;
        }
        require(
                bootLiters == null || (bootLiters > 0 && bootLiters <= 10_000),
                "bootLiters",
                "Der Kofferraum muss zwischen 1 und 10.000 l liegen.");
        checkYearly(insurancePerYear, "insurancePerYear", "Die Versicherung");
        checkYearly(taxPerYear, "taxPerYear", "Die Steuer");
        checkYearly(maintenancePerYear, "maintenancePerYear", "Die Wartung");

        require(acquisition != null, "acquisition.kind", "Bitte die Erwerbsart wählen.");
        CarAcquisition acq = acquisition.checked(price);

        require(
                costItems.size() <= MAX_COST_ITEMS,
                "costItems",
                "Höchstens " + MAX_COST_ITEMS + " weitere Kostenposten sind möglich.");
        List<CostItem> items = new ArrayList<>(costItems.size());
        for (int i = 0; i < costItems.size(); i++) {
            CostItem item = costItems.get(i);
            String name = strip(item.name());
            require(name != null, "costItems[" + i + "].name", "Bitte einen Namen für den Posten eingeben.");
            require(
                    name.length() <= COST_ITEM_NAME_MAX,
                    "costItems[" + i + "].name",
                    "Der Name ist länger als " + COST_ITEM_NAME_MAX + " Zeichen.");
            checkYearly(item.amountPerYear(), "costItems[" + i + "].amountPerYear", "Der Betrag");
            items.add(new CostItem(name, item.amountPerYear()));
        }

        List<CustomValue> values = new ArrayList<>(customValues.size());
        Set<Long> seen = new HashSet<>();
        for (int i = 0; i < customValues.size(); i++) {
            CustomValue value = customValues.get(i);
            String path = "customValues[" + i + "]";
            CarCustomField field = fields.get(value.fieldId());
            require(
                    field != null && seen.add(value.fieldId()),
                    path + ".fieldId",
                    "Dieses Feld gibt es nicht mehr. Bitte neu laden.");
            if (field.kind() == CarCustomField.Kind.NUMBER) {
                if (value.numberValue() == null) {
                    continue; // empty input = no value
                }
                BigDecimal number = Decimals.check(
                        value.numberValue(),
                        path + ".numberValue",
                        "„" + field.name() + "“",
                        2,
                        MAX_NUMBER.negate(),
                        MAX_NUMBER);
                values.add(new CustomValue(value.fieldId(), number, null));
            } else {
                String text = strip(value.textValue());
                if (text == null) {
                    continue;
                }
                require(
                        text.length() <= TEXT_VALUE_MAX,
                        path + ".textValue",
                        "„" + field.name() + "“ ist länger als " + TEXT_VALUE_MAX + " Zeichen.");
                values.add(new CustomValue(value.fieldId(), null, text));
            }
        }

        return new CarCandidate(
                id,
                mk,
                md,
                vr,
                dl,
                url,
                condition,
                used ? firstRegistration : null,
                used ? mileageKm : null,
                archived,
                nt,
                powerHp,
                transmission,
                body,
                tank,
                battery,
                bootLiters,
                price,
                drive,
                fuel,
                electric,
                share,
                insurancePerYear,
                taxPerYear,
                maintenancePerYear,
                acq,
                items,
                values);
    }

    private static void checkYearly(Money amount, String field, String label) {
        require(amount != null && !amount.isNegative(), field, label + " fehlt oder ist negativ (0 = keine).");
    }

    /** Blank = none; otherwise stripped. */
    static String strip(String text) {
        return text == null || text.isBlank() ? null : text.strip();
    }
}
