package financeflow.portfolio.domain;

import financeflow.shared.Money;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;

/**
 * The market value of one depot at the end of one day (ADR-0011 §2): the latest valuation up to that day plus the
 * booked net flows since, or the booked balance before the first valuation. An estimate, never a booking.
 *
 * @param value the market value
 * @param booked the booked balance at {@code date} ("eingezahlt")
 * @param asOf the date of the valuation it is based on; {@code null} before the first valuation (basis: booked)
 * @param bookedAtValuation the booked balance at {@code asOf}; {@code null} without a valuation
 */
public record MarketValue(
        long accountId, LocalDate date, Money value, Money booked, LocalDate asOf, Money bookedAtValuation) {

    /** Before the first valuation: the booked balance. */
    public static MarketValue booked(long accountId, LocalDate date, Money booked) {
        return new MarketValue(accountId, date, booked, booked, null, null);
    }

    /** Based on a valuation (rather than the booked balance). */
    public boolean fromValuation() {
        return asOf != null;
    }

    /** After the valuation's date: valuation + flows since ("fortgeschrieben"). */
    public boolean carriedForward() {
        return asOf != null && date.isAfter(asOf);
    }

    /** Booked net flows since the valuation (deposits − withdrawals), 0 without a valuation. */
    public Money flowsSinceValuation() {
        return asOf == null ? Money.ZERO : booked.minus(bookedAtValuation);
    }

    /** Market value − booked balance ("Kursgewinn"); 0 without a valuation. */
    public Money gain() {
        return value.minus(booked);
    }

    /** {@link #gain()} in ‰ of the booked balance, half up; {@code null} if the booked balance is ≤ 0. */
    public Integer gainPermille() {
        return permille(gain(), booked);
    }

    /** {@code part} in ‰ of {@code whole}, half up (away from zero); {@code null} if {@code whole} is ≤ 0. */
    public static Integer permille(Money part, Money whole) {
        if (!whole.isPositive()) {
            return null;
        }
        return BigDecimal.valueOf(part.cents())
                .multiply(BigDecimal.valueOf(1000))
                .divide(BigDecimal.valueOf(whole.cents()), 0, RoundingMode.HALF_UP)
                .intValueExact();
    }
}
