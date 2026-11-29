package financeflow.portfolio.domain;

import financeflow.shared.Money;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/**
 * The values of one depot on a reporting date (ADR-0011 §1), as of the end of that day: bookings dated on it are
 * already in it.
 *
 * @param id {@code null} for a valuation that isn't stored yet
 * @param cash money on the depot's clearing account at the broker; may be negative
 * @param note {@code null} if none
 * @param lines one per position with a value; a position without a line counts as 0 (e.g. sold)
 */
public record Valuation(Long id, long accountId, LocalDate date, Money cash, String note, List<Line> lines) {

    public static final int NOTE_MAX = 200;

    public Valuation {
        lines = List.copyOf(lines);
    }

    /**
     * @param value ≥ 0
     * @param units {@code null} if not given, else &gt; 0 with up to 6 decimals
     */
    public record Line(long positionId, Money value, BigDecimal units) {}

    /** Sum of the line values plus cash. */
    public Money marketValue() {
        return Money.sum(lines.stream().map(Line::value).toList()).plus(cash);
    }

    public Optional<Line> line(long positionId) {
        return lines.stream().filter(l -> l.positionId() == positionId).findFirst();
    }
}
