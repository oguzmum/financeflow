package financeflow.portfolio.domain;

import financeflow.shared.Money;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The figures of one valuation per position (ADR-0011 §2, WP-49): share of the position values (cash not included),
 * change since the previous valuation and the derived price per unit. Pure calculation.
 */
public final class ValuationAnalysis {

    /** Shares are in ‰ and add up to exactly this (100,0 %). */
    public static final int TOTAL_PERMILLE = 1000;

    private ValuationAnalysis() {}

    public enum Status {
        /** In this and in the previous valuation (or there is no previous one). */
        HELD,
        /** Not in the previous valuation. */
        NEW,
        /** In the previous valuation only: value 0 now, e.g. sold. */
        REMOVED
    }

    /**
     * One position of the valuation.
     *
     * @param units {@code null} if not given
     * @param price {@code value / units} in € with 4 decimals; {@code null} without units
     * @param sharePermille of the position values of the valuation (cash not included)
     * @param change against the previous valuation; {@code null} without a previous valuation
     * @param changePermille {@code change} in ‰ of the previous value; {@code null} if that was 0 or there is none
     */
    public record Line(
            long positionId,
            Money value,
            BigDecimal units,
            BigDecimal price,
            int sharePermille,
            Money change,
            Integer changePermille,
            Status status) {}

    /**
     * @param positionOrder ids of all positions of the depot in list order (archived ones too); lines of positions not
     *     in it come last
     * @param previous the valuation before {@code valuation}, {@code null} if it is the first
     * @return the lines of {@code valuation}, then the positions only {@code previous} had, in position order
     */
    public static List<Line> analyse(Valuation valuation, Valuation previous, List<Long> positionOrder) {
        List<Long> ids = new ArrayList<>();
        for (long id : positionOrder) {
            if (valuation.line(id).isPresent()
                    || (previous != null && previous.line(id).isPresent())) {
                ids.add(id);
            }
        }
        valuation.lines().stream()
                .map(Valuation.Line::positionId)
                .filter(id -> !ids.contains(id))
                .forEach(ids::add);
        if (previous != null) {
            previous.lines().stream()
                    .map(Valuation.Line::positionId)
                    .filter(id -> !ids.contains(id))
                    .forEach(ids::add);
        }

        List<Money> values = ids.stream()
                .map(id -> valuation.line(id).map(Valuation.Line::value).orElse(Money.ZERO))
                .toList();
        List<Integer> shares = shares(values);

        List<Line> lines = new ArrayList<>(ids.size());
        for (int i = 0; i < ids.size(); i++) {
            long id = ids.get(i);
            Valuation.Line now = valuation.line(id).orElse(null);
            Valuation.Line before = previous == null ? null : previous.line(id).orElse(null);
            Money value = values.get(i);
            Status status = previous == null || (now != null && before != null)
                    ? Status.HELD
                    : now == null ? Status.REMOVED : Status.NEW;
            Money change = null;
            Integer changePermille = null;
            if (previous != null) {
                Money old = before == null ? Money.ZERO : before.value();
                change = value.minus(old);
                changePermille = MarketValue.permille(change, old);
            }
            BigDecimal units = now == null ? null : now.units();
            lines.add(new Line(id, value, units, price(value, units), shares.get(i), change, changePermille, status));
        }
        return lines;
    }

    /**
     * Shares of {@code values} in ‰ with the largest remainder method ({@link Money#allocate}), so they add up to
     * exactly 1000; all 0 if the values add up to 0.
     */
    public static List<Integer> shares(List<Money> values) {
        if (values.isEmpty()) {
            return List.of();
        }
        if (values.stream().noneMatch(Money::isPositive)) {
            return values.stream().map(v -> 0).toList();
        }
        List<Long> ratios = values.stream().map(v -> Math.max(0, v.cents())).toList();
        return Money.ofCents(TOTAL_PERMILLE).allocate(ratios).stream()
                .map(m -> (int) m.cents())
                .toList();
    }

    /** Shares by key, e.g. per savings plan ETF; see {@link #shares(List)}. */
    public static <K> Map<K, Integer> shares(Map<K, Money> values) {
        List<K> keys = new ArrayList<>(values.keySet());
        List<Integer> shares = shares(keys.stream().map(values::get).toList());
        Map<K, Integer> result = new java.util.LinkedHashMap<>();
        for (int i = 0; i < keys.size(); i++) {
            result.put(keys.get(i), shares.get(i));
        }
        return result;
    }

    /** {@code value / units} in € with 4 decimals, half up; {@code null} without units. */
    public static BigDecimal price(Money value, BigDecimal units) {
        if (units == null || units.signum() <= 0) {
            return null;
        }
        return BigDecimal.valueOf(value.cents(), 2).divide(units, 4, RoundingMode.HALF_UP);
    }
}
