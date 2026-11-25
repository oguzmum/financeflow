package financeflow.planning.domain;

import static financeflow.planning.domain.WishlistRuleViolation.Rule.WISH_INVALID;

import financeflow.shared.Money;
import java.time.LocalDate;
import java.util.Objects;

/**
 * The editable content of a wish (FR-WL-1), as entered in the form. Lengths and the URL scheme are also checked by the
 * contract and the database; the date and amount rules are checked here.
 *
 * @param price list price, positive
 * @param expectedPrice what I'll probably pay (sale, used), {@code null} if not set; may be 0
 * @param addedOn since when it is on the list; editable so an old list can be carried over, never in the future
 */
public record WishDraft(
        String name,
        Money price,
        Money expectedPrice,
        LocalDate addedOn,
        String reason,
        Priority priority,
        String url,
        String note,
        boolean excludeFromExpenses) {

    public WishDraft {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(price, "price");
        Objects.requireNonNull(addedOn, "addedOn");
        Objects.requireNonNull(priority, "priority");
        if (name.isBlank()) {
            throw new WishlistRuleViolation(WISH_INVALID, "Der Name fehlt.");
        }
        if (!price.isPositive()) {
            throw new WishlistRuleViolation(WISH_INVALID, "Der Preis muss größer als 0 sein.");
        }
        if (expectedPrice != null && expectedPrice.isNegative()) {
            throw new WishlistRuleViolation(WISH_INVALID, "Der erwartete Preis darf nicht negativ sein.");
        }
    }

    /** Checks a new wish: "Seit" must not lie after {@code today}. */
    public void checkNew(LocalDate today) {
        if (addedOn.isAfter(today)) {
            throw new WishlistRuleViolation(WISH_INVALID, "„Seit“ darf nicht in der Zukunft liegen.");
        }
    }
}
