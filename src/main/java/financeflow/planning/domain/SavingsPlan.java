package financeflow.planning.domain;

import financeflow.shared.Money;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The rules of the savings plan's ETF list (FR-ETF-1) and the split of the monthly savings rate (FR-ETF-2).
 *
 * <p>Aggregate invariant: the target shares add up to exactly 1000 ‰ (100,0 %), or the list is empty. It is checked
 * on the whole list, which is always saved as a whole.
 */
public final class SavingsPlan {

    public static final int TOTAL_PERMILLE = 1000;

    private SavingsPlan() {}

    /**
     * Checks a complete new list and returns it normalized (see {@link SavingsPlanEtf#normalized()}).
     *
     * @param storedIds ids of the ETFs stored now; an ETF with any other id is rejected
     * @throws SavingsPlanViolation for the first field that is wrong, in list order, the sum last
     */
    public static List<SavingsPlanEtf> check(List<SavingsPlanEtf> etfs, Set<Long> storedIds) {
        List<SavingsPlanEtf> normalized = new ArrayList<>(etfs.size());
        Map<String, String> names = new HashMap<>();
        Map<String, String> isins = new HashMap<>();
        Set<Long> ids = new HashSet<>();
        for (int i = 0; i < etfs.size(); i++) {
            SavingsPlanEtf etf = etfs.get(i).normalized();
            String field = "etfs[" + i + "]";
            if (etf.id() != null && (!storedIds.contains(etf.id()) || !ids.add(etf.id()))) {
                throw new SavingsPlanViolation(field + ".id", "Dieses ETF gibt es nicht mehr. Bitte neu laden.");
            }
            checkName(etf, field, names);
            checkIsin(etf, field, isins);
            if (etf.status() == null) {
                throw new SavingsPlanViolation(field + ".status", "Bitte „gehalten“ oder „geplant“ wählen.");
            }
            if (etf.targetPermille() < 0 || etf.targetPermille() > TOTAL_PERMILLE) {
                throw new SavingsPlanViolation(
                        field + ".targetPermille", "Der Anteil muss zwischen 0,0 und 100,0 % liegen.");
            }
            if (etf.note() != null && etf.note().length() > SavingsPlanEtf.NOTE_MAX) {
                throw new SavingsPlanViolation(
                        field + ".note", "Die Notiz ist länger als " + SavingsPlanEtf.NOTE_MAX + " Zeichen.");
            }
            normalized.add(etf);
        }
        int sum = sumPermille(normalized);
        if (!normalized.isEmpty() && sum != TOTAL_PERMILLE) {
            throw new SavingsPlanViolation("etfs", sumMessage(sum));
        }
        return normalized;
    }

    private static void checkName(SavingsPlanEtf etf, String field, Map<String, String> names) {
        if (etf.name() == null || etf.name().isEmpty()) {
            throw new SavingsPlanViolation(field + ".name", "Bitte einen Namen eingeben.");
        }
        if (etf.name().length() > SavingsPlanEtf.NAME_MAX) {
            throw new SavingsPlanViolation(
                    field + ".name", "Der Name ist länger als " + SavingsPlanEtf.NAME_MAX + " Zeichen.");
        }
        if (names.putIfAbsent(etf.name().toLowerCase(Locale.ROOT), etf.name()) != null) {
            throw new SavingsPlanViolation(
                    field + ".name", "Den Namen „" + etf.name() + "“ gibt es schon in der Liste.");
        }
    }

    private static void checkIsin(SavingsPlanEtf etf, String field, Map<String, String> isins) {
        if (etf.isin() == null) {
            return;
        }
        if (!Isin.isValid(etf.isin())) {
            throw new SavingsPlanViolation(
                    field + ".isin",
                    "„" + etf.isin() + "“ ist keine gültige ISIN (12 Zeichen: Länderkürzel, 9 Buchstaben oder Ziffern,"
                            + " Prüfziffer).");
        }
        String other = isins.putIfAbsent(etf.isin(), etf.name());
        if (other != null) {
            throw new SavingsPlanViolation(
                    field + ".isin", "Die ISIN " + etf.isin() + " steht schon bei „" + other + "“.");
        }
    }

    public static int sumPermille(List<SavingsPlanEtf> etfs) {
        return etfs.stream().mapToInt(SavingsPlanEtf::targetPermille).sum();
    }

    /** "Die Anteile ergeben 95,0 %, es fehlen noch 5,0 %." */
    static String sumMessage(int sum) {
        String difference = percent(Math.abs(TOTAL_PERMILLE - sum));
        return sum < TOTAL_PERMILLE
                ? "Die Anteile ergeben " + percent(sum) + ", es fehlen noch " + difference + "."
                : "Die Anteile ergeben " + percent(sum) + ", das sind " + difference + " zu viel.";
    }

    /** 125 → "12,5 %" */
    static String percent(int permille) {
        return (permille / 10) + "," + (permille % 10) + " %";
    }

    /**
     * Splits the monthly savings rate by the target shares (FR-ETF-2): whole euros with the largest remainder method
     * ({@link Money#allocate}), so the shares add up to the rate exactly. The cents of a rate that isn't whole euros
     * go to the ETF with the largest share, the first in list order on a tie. An ETF with 0 % gets 0 €.
     *
     * @param etfs a list at exactly 100,0 %
     * @return one amount per ETF, in list order
     */
    public static List<Money> allocate(Money rate, List<SavingsPlanEtf> etfs) {
        if (!rate.isPositive()) {
            throw new SavingsPlanViolation("rate", "Die Sparrate muss größer als 0 sein.");
        }
        if (etfs.isEmpty()) {
            throw new SavingsPlanViolation("etfs", "Es gibt noch keine ETFs im Sparplan.");
        }
        int sum = sumPermille(etfs);
        if (sum != TOTAL_PERMILLE) {
            throw new SavingsPlanViolation("etfs", sumMessage(sum));
        }
        List<Long> ratios = etfs.stream().map(e -> (long) e.targetPermille()).toList();
        // Money.allocate splits integer units; here the unit is one euro
        List<Long> cents = new ArrayList<>(Money.ofCents(rate.cents() / 100).allocate(ratios).stream()
                .map(euros -> Math.multiplyExact(euros.cents(), 100))
                .toList());
        int largest = 0;
        for (int i = 1; i < etfs.size(); i++) {
            if (etfs.get(i).targetPermille() > etfs.get(largest).targetPermille()) {
                largest = i;
            }
        }
        cents.set(largest, cents.get(largest) + rate.cents() % 100);
        return cents.stream().map(Money::ofCents).toList();
    }
}
