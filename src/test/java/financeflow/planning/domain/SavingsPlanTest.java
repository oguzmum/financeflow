package financeflow.planning.domain;

import static financeflow.planning.domain.EtfStatus.HELD;
import static financeflow.planning.domain.EtfStatus.PLANNED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import financeflow.shared.Money;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.LongRange;
import org.junit.jupiter.api.Test;

/** ETF list rules (FR-ETF-1), ISIN check digit and the split of the savings rate (FR-ETF-2). */
class SavingsPlanTest {

    private static SavingsPlanEtf etf(String name, int permille) {
        return new SavingsPlanEtf(null, name, null, HELD, permille, null);
    }

    private static SavingsPlanViolation violation(List<SavingsPlanEtf> etfs) {
        try {
            SavingsPlan.check(etfs, Set.of());
        } catch (SavingsPlanViolation e) {
            return e;
        }
        throw new AssertionError("no violation");
    }

    // --- list rules --------------------------------------------------------------------------------------------------

    @Test
    void sumMustBeExactly1000() {
        assertThat(SavingsPlan.check(List.of(etf("Welt", 700), etf("Schwellenländer", 300)), Set.of()))
                .hasSize(2);

        SavingsPlanViolation tooLittle = violation(List.of(etf("Welt", 700), etf("Schwellenländer", 299)));
        assertThat(tooLittle.field()).isEqualTo("etfs");
        assertThat(tooLittle).hasMessage("Die Anteile ergeben 99,9 %, es fehlen noch 0,1 %.");

        SavingsPlanViolation tooMuch = violation(List.of(etf("Welt", 700), etf("Schwellenländer", 301)));
        assertThat(tooMuch).hasMessage("Die Anteile ergeben 100,1 %, das sind 0,1 % zu viel.");
    }

    @Test
    void emptyListIsValidAndZeroPercentStays() {
        assertThat(SavingsPlan.check(List.of(), Set.of())).isEmpty();
        assertThat(SavingsPlan.check(List.of(etf("Welt", 1000), etf("Dividenden", 0)), Set.of()))
                .extracting(SavingsPlanEtf::targetPermille)
                .containsExactly(1000, 0);
    }

    @Test
    void namesAreRequiredShortAndUniqueIgnoringCase() {
        assertThat(violation(List.of(etf("  ", 1000))).field()).isEqualTo("etfs[0].name");
        assertThat(violation(List.of(etf("x".repeat(61), 1000))).field()).isEqualTo("etfs[0].name");
        SavingsPlanViolation duplicate = violation(List.of(etf("Welt-ETF", 500), etf(" welt-etf ", 500)));
        assertThat(duplicate.field()).isEqualTo("etfs[1].name");
        assertThat(duplicate).hasMessage("Den Namen „welt-etf“ gibt es schon in der Liste.");
    }

    @Test
    void isinIsNormalizedCheckedAndUnique() {
        List<SavingsPlanEtf> checked = SavingsPlan.check(
                List.of(new SavingsPlanEtf(null, " Apple ", " us0378331005 ", HELD, 1000, "  ")), Set.of());
        assertThat(checked.getFirst()).isEqualTo(new SavingsPlanEtf(null, "Apple", "US0378331005", HELD, 1000, null));

        SavingsPlanViolation wrongDigit =
                violation(List.of(new SavingsPlanEtf(null, "A", "US0378331006", HELD, 1000, null)));
        assertThat(wrongDigit.field()).isEqualTo("etfs[0].isin");

        SavingsPlanViolation duplicate = violation(List.of(
                new SavingsPlanEtf(null, "A", "US0378331005", HELD, 500, null),
                new SavingsPlanEtf(null, "B", "US0378331005", PLANNED, 500, null)));
        assertThat(duplicate.field()).isEqualTo("etfs[1].isin");
        assertThat(duplicate).hasMessage("Die ISIN US0378331005 steht schon bei „A“.");
    }

    @Test
    void percentageOutOfRangeAndUnknownIdsAreRejected() {
        assertThat(violation(List.of(etf("A", 1001))).field()).isEqualTo("etfs[0].targetPermille");
        assertThat(violation(List.of(etf("A", -1), etf("B", 1001))).field()).isEqualTo("etfs[0].targetPermille");
        assertThat(violation(List.of(new SavingsPlanEtf(7L, "A", null, HELD, 1000, null)))
                        .field())
                .isEqualTo("etfs[0].id");
    }

    @Test
    void isinCheckDigit() {
        assertThat(Isin.isValid("US0378331005")).isTrue();
        assertThat(Isin.isValid("DE0007164600")).isTrue();
        assertThat(Isin.isValid("IE00B4L5Y983")).isTrue();
        assertThat(Isin.isValid("IE00B4L5Y984")).isFalse();
        assertThat(Isin.isValid("DE000716460")).isFalse(); // 11 characters
        assertThat(Isin.isValid("1E00B4L5Y983")).isFalse(); // country code must be letters
    }

    // --- allocation --------------------------------------------------------------------------------------------------

    private static List<Long> euros(List<Money> amounts) {
        return amounts.stream().map(Money::cents).toList();
    }

    @Test
    void wholeEurosByLargestRemainder() {
        // 500 € at 70 / 17,5 / 12,5 / 0 %: 350 + 87,50 + 62,50 → one euro left, to the first of the equal remainders
        List<SavingsPlanEtf> etfs =
                List.of(etf("Welt", 700), etf("Schwellenländer", 175), etf("Small Caps", 125), etf("Dividenden", 0));
        assertThat(euros(SavingsPlan.allocate(Money.ofCents(50_000), etfs)))
                .containsExactly(35_000L, 8_800L, 6_200L, 0L);
    }

    @Test
    void centRemainderGoesToTheLargestShareFirstByPosition() {
        List<SavingsPlanEtf> etfs = List.of(etf("A", 250), etf("B", 375), etf("C", 375));
        // 100,99 €: 25 + 37,5 + 37,5 → 25 + 38 + 37; the 99 ct go to B (largest share, first on the tie)
        assertThat(euros(SavingsPlan.allocate(Money.ofCents(10_099), etfs))).containsExactly(2_500L, 3_899L, 3_700L);
    }

    @Test
    void allocationNeedsAPositiveRateAndAListAt100() {
        assertThatThrownBy(() -> SavingsPlan.allocate(Money.ZERO, List.of(etf("A", 1000))))
                .isInstanceOf(SavingsPlanViolation.class);
        assertThatThrownBy(() -> SavingsPlan.allocate(Money.ofCents(100), List.of()))
                .isInstanceOf(SavingsPlanViolation.class);
        assertThatThrownBy(() -> SavingsPlan.allocate(Money.ofCents(100), List.of(etf("A", 999))))
                .isInstanceOf(SavingsPlanViolation.class);
    }

    @Property
    void allocationNeverLosesOrCreatesAEuro(
            @ForAll @LongRange(min = 1, max = 100_000_000) long rate, @ForAll("plans") List<Integer> permilles) {
        List<SavingsPlanEtf> etfs = new ArrayList<>();
        for (int i = 0; i < permilles.size(); i++) {
            etfs.add(etf("ETF " + i, permilles.get(i)));
        }
        List<Money> amounts = SavingsPlan.allocate(Money.ofCents(rate), etfs);

        assertThat(Money.sum(amounts)).isEqualTo(Money.ofCents(rate));
        int largest = 0;
        for (int i = 0; i < etfs.size(); i++) {
            if (permilles.get(i) > permilles.get(largest)) {
                largest = i;
            }
        }
        for (int i = 0; i < etfs.size(); i++) {
            if (permilles.get(i) == 0) {
                assertThat(amounts.get(i)).isEqualTo(Money.ZERO);
            }
            if (i != largest) {
                assertThat(amounts.get(i).cents() % 100).isZero();
            }
        }
    }

    /** 1 to 8 shares in ‰ that add up to 1000, zeros included. */
    @Provide
    Arbitrary<List<Integer>> plans() {
        return Arbitraries.integers()
                .between(0, 1000)
                .list()
                .ofMinSize(0)
                .ofMaxSize(7)
                .map(cuts -> {
                    List<Integer> sorted = new ArrayList<>(cuts);
                    sorted.add(0);
                    sorted.add(1000);
                    sorted.sort(Integer::compare);
                    List<Integer> shares = new ArrayList<>();
                    for (int i = 1; i < sorted.size(); i++) {
                        shares.add(sorted.get(i) - sorted.get(i - 1));
                    }
                    return shares;
                });
    }
}
