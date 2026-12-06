package financeflow.reporting;

import financeflow.shared.Money;
import java.time.LocalDate;
import java.util.List;

/**
 * The income or expenses view of a {@link Period} (WP-54): category × year, with subtotals per main category and per
 * cost type and the period sum. The same tree and visibility rules as the {@link YearReport}; every value is a sum of
 * the bookings {@link IncomeExpenseReport#periodCell} lists, cut off at {@link #cutoff()}. Never the planned wishlist
 * line.
 *
 * @param years the columns, oldest first
 * @param cutoff the last day that counts (today, or 31 December of the last year)
 */
public record PeriodReport(
        Period period,
        ReportKind kind,
        Scope scope,
        LocalDate cutoff,
        List<Integer> years,
        List<Group> groups,
        YearAmounts total) {

    public PeriodReport {
        years = List.copyOf(years);
        groups = List.copyOf(groups);
    }

    /** @param costType {@code null} for income */
    public record Group(CostType costType, List<MainCategory> mains, YearAmounts subtotal) {

        public Group {
            mains = List.copyOf(mains);
        }
    }

    public record MainCategory(long id, String name, boolean archived, List<Row> rows, YearAmounts subtotal) {

        public MainCategory {
            rows = List.copyOf(rows);
        }
    }

    /** @param name {@code null} for the "(ohne Unterkategorie)" row */
    public record Row(long categoryId, String name, boolean archived, YearAmounts amounts) {}

    /**
     * One row: a sum per year of the period and the period sum.
     *
     * @param years in the order of {@link PeriodReport#years()}
     */
    public record YearAmounts(List<Money> years, Money sum) {

        public YearAmounts {
            years = List.copyOf(years);
        }

        /** @param cents one per year, the period sum last */
        static YearAmounts of(long[] cents) {
            return new YearAmounts(
                    java.util.stream.LongStream.of(cents)
                            .limit(cents.length - 1L)
                            .mapToObj(Money::ofCents)
                            .toList(),
                    Money.ofCents(cents[cents.length - 1]));
        }
    }
}
