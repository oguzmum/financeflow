package financeflow.migration.domain;

import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.TreeSet;

/**
 * The gap rule (ADR-0013 §3), pure logic: the months of all earlier imports plus the new period must form one unbroken
 * range, and an import that goes beyond an incomplete month must start with it.
 */
public final class ImportCoverage {

    /** An earlier import as far as the gap rule cares. */
    public record Covered(ImportPeriod period, boolean incomplete) {}

    private ImportCoverage() {}

    /** @return problems in German, empty if the new period fits */
    public static List<String> problems(List<Covered> earlier, ImportPeriod next) {
        if (earlier.isEmpty()) {
            return List.of();
        }
        List<String> problems = new ArrayList<>();
        TreeSet<YearMonth> months = new TreeSet<>(next.months());
        earlier.forEach(c -> months.addAll(c.period().months()));
        List<YearMonth> missing = new ArrayList<>();
        for (YearMonth m = months.first(); m.isBefore(months.last()); m = m.plusMonths(1)) {
            if (!months.contains(m)) {
                missing.add(m);
            }
        }
        if (!missing.isEmpty()) {
            problems.add("Lücke: " + Months.labels(missing) + (missing.size() == 1 ? " fehlt" : " fehlen")
                    + ". Bitte einen Export, der " + (missing.size() == 1 ? "diesen Monat" : "diese Monate")
                    + " mit abdeckt.");
        }

        Optional<Covered> latest =
                earlier.stream().max(Comparator.comparing(c -> c.period().to()));
        latest.filter(Covered::incomplete).ifPresent(open -> {
            YearMonth openMonth = open.period().lastMonth();
            if (next.lastMonth().isAfter(openMonth) && next.firstMonth().isAfter(openMonth)) {
                problems.add(Months.label(openMonth) + " war beim letzten Import unvollständig. Der neue Export muss"
                        + " mit diesem Monat beginnen, damit er vollständig ersetzt wird.");
            }
        });
        return problems;
    }
}
