package financeflow.migration.domain;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.util.Collection;
import java.util.Locale;
import java.util.stream.Collectors;

/** German labels for months and dates in import problems ("Dezember 2026", "06.12.2026"). */
public final class Months {

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");

    private Months() {}

    public static String label(YearMonth month) {
        return month.getMonth().getDisplayName(TextStyle.FULL, Locale.GERMAN) + " " + month.getYear();
    }

    public static String labels(Collection<YearMonth> months) {
        return months.stream().sorted().map(Months::label).collect(Collectors.joining(", "));
    }

    public static String date(LocalDate date) {
        return DATE.format(date);
    }
}
