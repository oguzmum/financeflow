package financeflow.shared;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.regex.Pattern;

/**
 * German money text (C-6, ADR-0001): formatting as {@code 1.234,56 €} and parsing the Money Manager CSV amount format.
 *
 * <p>Formatting is done by hand instead of {@code NumberFormat}, so the output doesn't depend on the JDK's locale data.
 * It matches the frontend's {@code Intl.NumberFormat('de-DE', {style: 'currency', currency: 'EUR'})}, including the
 * no-break space before {@code €}.
 */
public final class MoneyFormat {

    /** U+00A0, the separator {@code Intl.NumberFormat} puts between number and {@code €}. */
    public static final char NO_BREAK_SPACE = ' ';

    /** Largest accepted distance between a CSV amount and its rounded cents value (ADR-0001 §6). */
    static final BigDecimal MAX_CSV_DEVIATION = new BigDecimal("0.000001");

    /** CSV spec §2: decimal comma, no thousands separator, no sign. Any number of decimals (float artifacts). */
    private static final Pattern CSV_AMOUNT = Pattern.compile("\\d+(,\\d+)?");

    private MoneyFormat() {}

    /** {@code 123456} → {@code "1.234,56 €"}, {@code -5} → {@code "-0,05 €"} (with a no-break space before €). */
    public static String format(Money money) {
        long cents = money.cents();
        // Long.MIN_VALUE has no positive counterpart, so work on the digits of the absolute value as text
        String digits = Long.toString(cents).replace("-", "");
        if (digits.length() < 3) {
            digits = "0".repeat(3 - digits.length()) + digits;
        }
        String euros = digits.substring(0, digits.length() - 2);
        String fraction = digits.substring(digits.length() - 2);

        StringBuilder text = new StringBuilder();
        if (cents < 0) {
            text.append('-');
        }
        for (int i = 0; i < euros.length(); i++) {
            if (i > 0 && (euros.length() - i) % 3 == 0) {
                text.append('.');
            }
            text.append(euros.charAt(i));
        }
        return text.append(',')
                .append(fraction)
                .append(NO_BREAK_SPACE)
                .append('€')
                .toString();
    }

    /**
     * Parses an amount from the Money Manager CSV export ({@code "6,14"}, {@code "46"}, {@code "12,5"},
     * {@code "7,90000000000009"}) as a decimal, never as a float, and rounds it half-up to cents.
     *
     * @throws IllegalArgumentException if the text isn't in the CSV format (e.g. contains a {@code .} or a sign), or if
     *     rounding moves it by {@link #MAX_CSV_DEVIATION} or more: that's not a float artifact but real fractions of a
     *     cent, which is an import error; or if it is zero (CSV amounts are always positive)
     */
    public static Money parseCsvAmount(String text) {
        if (text == null || !CSV_AMOUNT.matcher(text).matches()) {
            throw new IllegalArgumentException("not a CSV amount (digits, optional decimal comma): '" + text + "'");
        }
        BigDecimal exact = new BigDecimal(text.replace(',', '.'));
        BigDecimal rounded = exact.setScale(2, RoundingMode.HALF_UP);
        if (exact.subtract(rounded).abs().compareTo(MAX_CSV_DEVIATION) >= 0) {
            throw new IllegalArgumentException("CSV amount '" + text + "' is not a whole number of cents");
        }
        Money money = Money.ofCents(rounded.movePointRight(2).longValueExact());
        if (!money.isPositive()) {
            throw new IllegalArgumentException("CSV amount '" + text + "' is not positive (CSV spec: always > 0)");
        }
        return money;
    }
}
