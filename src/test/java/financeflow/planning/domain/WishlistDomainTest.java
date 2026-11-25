package financeflow.planning.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import financeflow.planning.domain.WishlistRuleViolation.Rule;
import financeflow.shared.Money;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** Wishlist rules (WP-48): age, highlight, counted price, planned expense, transitions, settings, summary. */
class WishlistDomainTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 25);
    private static final WishlistSettings SETTINGS = new WishlistSettings(90, 365, 7L);

    private static WishDraft draft(String name, long price, Long expected, LocalDate addedOn) {
        return new WishDraft(
                name,
                Money.ofCents(price),
                expected == null ? null : Money.ofCents(expected),
                addedOn,
                null,
                Priority.MEDIUM,
                null,
                null,
                false);
    }

    private static WishItem open(long id, long price, Long expected, LocalDate addedOn) {
        return WishItem.open(id, draft("Wunsch " + id, price, expected, addedOn));
    }

    private static WishItem excluded(long id, long price) {
        WishDraft d = draft("Ausgeschlossen", price, null, TODAY);
        return WishItem.open(
                id, new WishDraft(d.name(), d.price(), null, d.addedOn(), null, Priority.LOW, null, null, true));
    }

    @Nested
    class AgeAndHighlight {

        @Test
        void openWishesAgeUntilTodayClosedOnesUntilClosedOn() {
            WishItem wish = open(1, 100_00, null, TODAY.minusDays(40));
            assertThat(wish.ageDays(TODAY)).isEqualTo(40);
            WishItem bought = wish.buy(null, TODAY.minusDays(10), TODAY);
            assertThat(bought.ageDays(TODAY)).isEqualTo(30);
            assertThat(bought.ageDays(TODAY.plusYears(1))).isEqualTo(30);
        }

        @Test
        void highlightStartsExactlyAtTheThresholds() {
            assertThat(open(1, 1, null, TODAY.minusDays(89)).highlight(SETTINGS, TODAY))
                    .isEqualTo(Highlight.NONE);
            assertThat(open(1, 1, null, TODAY.minusDays(90)).highlight(SETTINGS, TODAY))
                    .isEqualTo(Highlight.NOTICE);
            assertThat(open(1, 1, null, TODAY.minusDays(364)).highlight(SETTINGS, TODAY))
                    .isEqualTo(Highlight.NOTICE);
            assertThat(open(1, 1, null, TODAY.minusDays(365)).highlight(SETTINGS, TODAY))
                    .isEqualTo(Highlight.LONG);
        }

        @Test
        void closedWishesAreNeverHighlighted() {
            WishItem old = open(1, 1, null, TODAY.minusYears(3));
            assertThat(old.buy(null, TODAY, TODAY).highlight(SETTINGS, TODAY)).isEqualTo(Highlight.NONE);
            assertThat(old.drop(TODAY, null, TODAY).highlight(SETTINGS, TODAY)).isEqualTo(Highlight.NONE);
        }

        @Test
        void ageReadsAsDaysWeeksMonthsAndYears() {
            assertThat(WishAge.text(TODAY, TODAY)).isEqualTo("0 Tage");
            assertThat(WishAge.text(TODAY.minusDays(1), TODAY)).isEqualTo("1 Tag");
            assertThat(WishAge.text(TODAY.minusDays(3), TODAY)).isEqualTo("3 Tage");
            assertThat(WishAge.text(TODAY.minusDays(13), TODAY)).isEqualTo("13 Tage");
            assertThat(WishAge.text(TODAY.minusDays(14), TODAY)).isEqualTo("2 Wochen");
            assertThat(WishAge.text(TODAY.minusDays(35), TODAY)).isEqualTo("5 Wochen");
            assertThat(WishAge.text(TODAY.minusMonths(4), TODAY)).isEqualTo("4 Monate");
            assertThat(WishAge.text(TODAY.minusYears(1), TODAY)).isEqualTo("1 Jahr");
            assertThat(WishAge.text(TODAY.minusMonths(14), TODAY)).isEqualTo("1 Jahr 2 Monate");
            assertThat(WishAge.text(TODAY.minusMonths(25), TODAY)).isEqualTo("2 Jahre 1 Monat");
        }
    }

    @Nested
    class PricesAndPlannedExpense {

        @Test
        void countedPriceIsTheExpectedPriceIfSet() {
            assertThat(open(1, 500_00, null, TODAY).countedPrice()).isEqualTo(Money.ofCents(500_00));
            assertThat(open(1, 500_00, 380_00L, TODAY).countedPrice()).isEqualTo(Money.ofCents(380_00));
            assertThat(open(1, 500_00, 0L, TODAY).countedPrice()).isEqualTo(Money.ZERO);
        }

        @Test
        void plannedExpenseCountsOpenNotExcludedWishesByCountedPrice() {
            List<WishItem> wishes = List.of(
                    open(1, 100_00, null, TODAY.minusDays(5)),
                    open(2, 500_00, 380_00L, TODAY.minusDays(9)),
                    excluded(3, 900_00),
                    open(4, 70_00, null, TODAY).buy(Money.ofCents(65_00), TODAY, TODAY),
                    open(5, 40_00, null, TODAY).drop(TODAY, "doch nicht", TODAY));

            PlannedWishlist planned = PlannedWishlist.of(wishes, 7L, YearMonth.from(TODAY));

            assertThat(planned.total()).isEqualTo(Money.ofCents(480_00));
            assertThat(planned.items()).extracting(PlannedWishlist.Item::id).containsExactly(2L, 1L);
            assertThat(planned.shows()).isTrue();
            assertThat(PlannedWishlist.of(wishes, null, YearMonth.from(TODAY)).shows())
                    .isFalse();
            assertThat(PlannedWishlist.of(List.of(excluded(3, 900_00)), 7L, YearMonth.from(TODAY))
                            .shows())
                    .isFalse();
        }
    }

    @Nested
    class Transitions {

        @Test
        void buyDefaultsToCountedPriceAndToday() {
            WishItem bought = open(1, 500_00, 380_00L, TODAY.minusDays(30)).buy(null, null, TODAY);
            assertThat(bought.status()).isEqualTo(WishStatus.BOUGHT);
            assertThat(bought.paidPrice()).isEqualTo(Money.ofCents(380_00));
            assertThat(bought.closedOn()).isEqualTo(TODAY);
            assertThat(bought.countsAsPlanned()).isFalse();
        }

        @Test
        void dropKeepsTheReasonAndReopenClearsEverything() {
            WishItem dropped = open(1, 100_00, null, TODAY.minusDays(30)).drop(TODAY.minusDays(1), "zu teuer", TODAY);
            assertThat(dropped.status()).isEqualTo(WishStatus.DROPPED);
            assertThat(dropped.dropReason()).isEqualTo("zu teuer");

            WishItem reopened = dropped.reopen();
            assertThat(reopened.status()).isEqualTo(WishStatus.OPEN);
            assertThat(reopened.closedOn()).isNull();
            assertThat(reopened.dropReason()).isNull();

            WishItem again = reopened.buy(Money.ofCents(90_00), TODAY, TODAY).reopen();
            assertThat(again.paidPrice()).isNull();
            assertThat(again.closedOn()).isNull();
            assertThat(again.countsAsPlanned()).isTrue();
        }

        @Test
        void onlyOpenWishesCanBeBoughtOrDroppedAndOnlyClosedOnesReopened() {
            WishItem wish = open(1, 100_00, null, TODAY.minusDays(3));
            WishItem bought = wish.buy(null, TODAY, TODAY);
            assertRule(() -> bought.buy(null, TODAY, TODAY), Rule.WISH_STATUS);
            assertRule(() -> bought.drop(TODAY, null, TODAY), Rule.WISH_STATUS);
            assertRule(wish::reopen, Rule.WISH_STATUS);
            assertRule(() -> wish.editPurchase(Money.ZERO, TODAY, TODAY), Rule.WISH_STATUS);
        }

        @Test
        void closingDateIsNotBeforeAddedNorInTheFuture() {
            WishItem wish = open(1, 100_00, null, TODAY.minusDays(3));
            assertRule(() -> wish.buy(null, TODAY.minusDays(4), TODAY), Rule.WISH_INVALID);
            assertRule(() -> wish.drop(TODAY.plusDays(1), null, TODAY), Rule.WISH_INVALID);
            assertThat(wish.buy(null, TODAY.minusDays(3), TODAY).ageDays(TODAY)).isZero();

            // editing "Seit" past the purchase date is rejected too
            WishItem bought = wish.buy(null, TODAY.minusDays(1), TODAY);
            assertRule(() -> bought.edit(draft("x", 1, null, TODAY), TODAY), Rule.WISH_INVALID);
        }

        @Test
        void contentRules() {
            assertRule(() -> draft("x", 0, null, TODAY), Rule.WISH_INVALID);
            assertRule(() -> draft("x", 1, -1L, TODAY), Rule.WISH_INVALID);
            assertRule(() -> draft(" ", 1, null, TODAY), Rule.WISH_INVALID);
            assertRule(() -> draft("x", 1, null, TODAY.plusDays(1)).checkNew(TODAY), Rule.WISH_INVALID);
            assertRule(() -> open(1, 1, null, TODAY).buy(Money.ofCents(-1), TODAY, TODAY), Rule.WISH_INVALID);
        }
    }

    @Test
    void settingsNeedLongAfterNoticeWithinRange() {
        assertRule(() -> new WishlistSettings(90, 90, null), Rule.WISHLIST_SETTINGS_INVALID);
        assertRule(() -> new WishlistSettings(100, 90, null), Rule.WISHLIST_SETTINGS_INVALID);
        assertRule(() -> new WishlistSettings(0, 90, null), Rule.WISHLIST_SETTINGS_INVALID);
        assertRule(() -> new WishlistSettings(1, 3651, null), Rule.WISHLIST_SETTINGS_INVALID);
        assertThat(new WishlistSettings(1, 3650, null).longDays()).isEqualTo(3650);
    }

    @Test
    void summaryCountsTotalsPerPriorityAndBoughtYears() {
        WishItem high = WishItem.open(
                1,
                new WishDraft(
                        "Rad",
                        Money.ofCents(1000_00),
                        Money.ofCents(800_00),
                        TODAY.minusDays(100),
                        null,
                        Priority.HIGH,
                        null,
                        null,
                        false));
        List<WishItem> wishes = List.of(
                high,
                open(2, 200_00, null, TODAY.minusDays(1)),
                excluded(3, 50_00),
                open(4, 100_00, null, LocalDate.of(2026, 1, 1))
                        .buy(Money.ofCents(90_00), LocalDate.of(2026, 1, 11), TODAY),
                open(5, 100_00, null, LocalDate.of(2026, 1, 1))
                        .buy(Money.ofCents(80_00), LocalDate.of(2026, 1, 22), TODAY),
                open(6, 300_00, null, LocalDate.of(2025, 3, 1))
                        .buy(Money.ofCents(300_00), LocalDate.of(2025, 3, 2), TODAY),
                open(7, 40_00, null, TODAY.minusDays(9)).drop(TODAY, null, TODAY));

        WishlistSummary s = WishlistSummary.of(wishes, TODAY);

        assertThat(s.openCount()).isEqualTo(3);
        assertThat(s.boughtCount()).isEqualTo(3);
        assertThat(s.droppedCount()).isEqualTo(1);
        assertThat(s.openListTotal()).isEqualTo(Money.ofCents(1250_00));
        assertThat(s.openCountedTotal()).isEqualTo(Money.ofCents(1050_00));
        assertThat(s.plannedExpense()).isEqualTo(Money.ofCents(1000_00));
        assertThat(s.perPriority())
                .containsEntry(Priority.HIGH, Money.ofCents(1000_00))
                .containsEntry(Priority.MEDIUM, Money.ofCents(200_00))
                .containsEntry(Priority.LOW, Money.ofCents(50_00));
        assertThat(s.boughtYears())
                .containsExactly(
                        new WishlistSummary.BoughtYear(2026, 2, Money.ofCents(170_00), 16), // (10 + 21) / 2 = 15.5
                        new WishlistSummary.BoughtYear(2025, 1, Money.ofCents(300_00), 1));
        assertThat(s.droppedListTotal()).isEqualTo(Money.ofCents(40_00));
    }

    private static void assertRule(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, Rule rule) {
        assertThatThrownBy(call)
                .isInstanceOf(WishlistRuleViolation.class)
                .extracting(e -> ((WishlistRuleViolation) e).rule())
                .isEqualTo(rule);
    }
}
