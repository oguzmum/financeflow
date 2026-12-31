package financeflow.migration.domain;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The period an export covers (ADR-0013 §2), from its file name {@code CASHBOOK_<from>~<to>.csv}. The file is the
 * truth for this period: a later import replaces every booking dated in it.
 */
public record ImportPeriod(LocalDate from, LocalDate to) {

    /** Money Manager's name; a browser may add " (1)" or similar before the extension when downloading twice. */
    private static final Pattern FILE_NAME =
            Pattern.compile(".*?(\\d{4}-\\d{2}-\\d{2})~(\\d{4}-\\d{2}-\\d{2}).*\\.csv", Pattern.CASE_INSENSITIVE);

    public ImportPeriod {
        if (from.isAfter(to)) {
            throw new IllegalArgumentException("period ends before it starts");
        }
    }

    /** @return empty if the name carries no {@code <from>~<to>} dates or they are invalid or reversed */
    public static Optional<ImportPeriod> fromFileName(String fileName) {
        if (fileName == null) {
            return Optional.empty();
        }
        Matcher m = FILE_NAME.matcher(fileName.strip());
        if (!m.matches()) {
            return Optional.empty();
        }
        try {
            LocalDate from = LocalDate.parse(m.group(1));
            LocalDate to = LocalDate.parse(m.group(2));
            return from.isAfter(to) ? Optional.empty() : Optional.of(new ImportPeriod(from, to));
        } catch (DateTimeParseException e) {
            return Optional.empty();
        }
    }

    public boolean contains(LocalDate date) {
        return !date.isBefore(from) && !date.isAfter(to);
    }

    public YearMonth firstMonth() {
        return YearMonth.from(from);
    }

    public YearMonth lastMonth() {
        return YearMonth.from(to);
    }

    /** Every month the period touches, in order. */
    public List<YearMonth> months() {
        List<YearMonth> months = new ArrayList<>();
        for (YearMonth m = firstMonth(); !m.isAfter(lastMonth()); m = m.plusMonths(1)) {
            months.add(m);
        }
        return months;
    }

    /** "Unvollständig" (F4): the last month hasn't ended on {@code today}. */
    public boolean isIncomplete(LocalDate today) {
        return !today.isAfter(lastMonth().atEndOfMonth());
    }

    /**
     * The shape rules (ADR-0013 §2): whole months, except that an import that reaches back to the beginning may start on
     * any day and the running month may end on any day; nothing after the running month.
     *
     * @param anyStart nothing was imported before this period, so a late start in its first month loses nothing
     * @return problems in German, empty if the period is fine
     */
    public List<String> shapeProblems(LocalDate today, boolean anyStart) {
        List<String> problems = new ArrayList<>();
        if (!anyStart && from.getDayOfMonth() != 1) {
            problems.add("Der Zeitraum beginnt am " + Months.date(from)
                    + ". Importiert werden ganze Monate: Der Export muss am 1. eines Monats beginnen.");
        }
        YearMonth running = YearMonth.from(today);
        if (lastMonth().isAfter(running)) {
            problems.add(
                    "Der Zeitraum reicht bis " + Months.label(lastMonth()) + ", also über den laufenden Monat hinaus.");
        } else if (lastMonth().isBefore(running) && !to.equals(lastMonth().atEndOfMonth())) {
            problems.add("Der Zeitraum endet am " + Months.date(to) + ", mitten im Monat. Nur der laufende Monat darf"
                    + " unvollständig sein.");
        }
        return problems;
    }
}
