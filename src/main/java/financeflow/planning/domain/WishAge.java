package financeflow.planning.domain;

import java.time.LocalDate;
import java.time.Period;

/**
 * How long a wish has been on the list, as German text (FR-WL-2): days up to two weeks, then weeks up to two months,
 * then months, from a year on years and months. "3 Tage", "5 Wochen", "4 Monate", "1 Jahr 2 Monate".
 */
public final class WishAge {

    private WishAge() {}

    public static String text(LocalDate from, LocalDate to) {
        long days = Math.max(0, to.toEpochDay() - from.toEpochDay());
        if (days < 14) {
            return days == 1 ? "1 Tag" : days + " Tage";
        }
        Period period = Period.between(from, to);
        long months = period.toTotalMonths();
        if (months < 2) {
            long weeks = days / 7;
            return weeks + " Wochen";
        }
        if (months < 12) {
            return months + " Monate";
        }
        long years = months / 12;
        long rest = months % 12;
        String yearText = years == 1 ? "1 Jahr" : years + " Jahre";
        if (rest == 0) return yearText;
        return yearText + " " + (rest == 1 ? "1 Monat" : rest + " Monate");
    }
}
