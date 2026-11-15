package financeflow.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class MoneyTest {

    private static Money ct(long cents) {
        return Money.ofCents(cents);
    }

    // --- arithmetic & comparison -------------------------------------------------------------------------------------

    @Test
    void arithmetic() {
        assertThat(ct(614).plus(ct(386))).isEqualTo(ct(1000));
        assertThat(ct(614).minus(ct(1000))).isEqualTo(ct(-386));
        assertThat(ct(614).negate()).isEqualTo(ct(-614));
        assertThat(Money.sum(List.of(ct(1), ct(2), ct(3)))).isEqualTo(ct(6));
        assertThat(Money.sum(List.of())).isEqualTo(Money.ZERO);
    }

    @Test
    void comparison() {
        assertThat(ct(-1)).isLessThan(Money.ZERO).isLessThan(ct(1));
        assertThat(ct(-1).isNegative()).isTrue();
        assertThat(Money.ZERO.isZero()).isTrue();
        assertThat(ct(1).isPositive()).isTrue();
        assertThat(Money.ZERO.isPositive()).isFalse();
    }

    @Test
    void overflowThrowsInsteadOfWrapping() {
        assertThatThrownBy(() -> ct(Long.MAX_VALUE).plus(ct(1))).isInstanceOf(ArithmeticException.class);
        assertThatThrownBy(() -> ct(Long.MIN_VALUE).minus(ct(1))).isInstanceOf(ArithmeticException.class);
        assertThatThrownBy(() -> ct(Long.MIN_VALUE).negate()).isInstanceOf(ArithmeticException.class);
    }

    // --- allocation (ADR-0001 §7) ------------------------------------------------------------------------------------

    @Test
    void allocateThirdsGivesTheExtraCentToTheFirstShare() {
        assertThat(ct(10_000).allocate(List.of(1L, 1L, 1L))).containsExactly(ct(3334), ct(3333), ct(3333));
    }

    @Test
    void allocateGivesLeftoverCentsToLargestRemainders() {
        // 1,00 € by 33/33/34 → exact 33/33/34, nothing left over
        assertThat(ct(100).allocate(List.of(33L, 33L, 34L))).containsExactly(ct(33), ct(33), ct(34));
        // 0,10 € by 1/6 : 2/6 : 3/6 → exact 1.67/3.33/5 → floors 1/3/5 (= 9), remainder .67 > .33 → 2/3/5
        assertThat(ct(10).allocate(List.of(1L, 2L, 3L))).containsExactly(ct(2), ct(3), ct(5));
    }

    @Test
    void allocateWithZeroRatioGivesZeroShare() {
        assertThat(ct(500).allocate(List.of(0L, 1L))).containsExactly(Money.ZERO, ct(500));
    }

    @Test
    void allocateNegativeValueStillAddsUp() {
        assertThat(ct(-100).allocate(List.of(1L, 1L, 1L))).containsExactly(ct(-33), ct(-33), ct(-34));
    }

    @Test
    void allocateRejectsInvalidRatios() {
        assertThatThrownBy(() -> ct(100).allocate(List.of())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ct(100).allocate(List.of(0L, 0L))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ct(100).allocate(List.of(-1L, 2L))).isInstanceOf(IllegalArgumentException.class);
    }

    // --- formatting --------------------------------------------------------------------------------------------------

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "0           | 0,00 €",
                "5           | 0,05 €",
                "614         | 6,14 €",
                "4600        | 46,00 €",
                "123456      | 1.234,56 €",
                "100000000   | 1.000.000,00 €",
                "-5          | -0,05 €",
                "-123456     | -1.234,56 €",
            })
    void formatsGerman(long cents, String expected) {
        assertThat(MoneyFormat.format(ct(cents))).isEqualTo(expected.replace(' ', MoneyFormat.NO_BREAK_SPACE));
    }

    @Test
    void formatsExtremeValues() {
        assertThat(MoneyFormat.format(ct(Long.MIN_VALUE))).startsWith("-92.233.720.368.547.758,08");
        assertThat(MoneyFormat.format(ct(Long.MAX_VALUE))).startsWith("92.233.720.368.547.758,07");
    }

    // --- CSV parsing (CSV spec §2, Q-3 to Q-5) -----------------------------------------------------------------------

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "46                | 4600",
                "12,5              | 1250",
                "6,14              | 614",
                "7,90000000000009  | 790",
                "7,89999999999999  | 790",
                "1234,56           | 123456",
                "0,01              | 1",
            })
    void parsesCsvAmounts(String text, long expectedCents) {
        assertThat(MoneyFormat.parseCsvAmount(text)).isEqualTo(ct(expectedCents));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "1.234,56",
                "1.5",
                "-6,14",
                "+6,14",
                "6,",
                ",5",
                " 6,14",
                "6,14 €",
                "abc",
                "0",
                "0,00",
                // real fractions of a cent, not float artifacts
                "6,145",
                "6,141",
                "0,001",
                "0,000001"
            })
    void rejectsInvalidCsvAmounts(String text) {
        assertThatThrownBy(() -> MoneyFormat.parseCsvAmount(text)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsNullCsvAmount() {
        assertThatThrownBy(() -> MoneyFormat.parseCsvAmount(null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void acceptsDeviationJustBelowTheLimit() {
        assertThat(MoneyFormat.parseCsvAmount("6,1400009")).isEqualTo(ct(614));
        assertThatThrownBy(() -> MoneyFormat.parseCsvAmount("6,140001")).isInstanceOf(IllegalArgumentException.class);
    }
}
