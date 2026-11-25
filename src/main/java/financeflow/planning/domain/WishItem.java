package financeflow.planning.domain;

import static financeflow.planning.domain.WishlistRuleViolation.Rule.WISH_INVALID;
import static financeflow.planning.domain.WishlistRuleViolation.Rule.WISH_STATUS;

import financeflow.shared.Money;
import java.time.LocalDate;
import java.util.Objects;

/**
 * A wish with its status (FR-WL-1 to FR-WL-3). Immutable: every transition returns a new item. Mirrors the status
 * {@code CHECK}s of {@code wish_item}: open has no closing fields; bought has {@code closedOn} and {@code paidPrice};
 * dropped has {@code closedOn} and optionally a {@code dropReason}. {@code closedOn} is never before {@code addedOn}.
 *
 * <p>Transitions: open → bought, open → dropped, bought/dropped → open (reopen clears the closing fields). Age and
 * highlight are derived from "today" on every read, never stored.
 */
public record WishItem(
        long id, WishDraft content, WishStatus status, LocalDate closedOn, Money paidPrice, String dropReason) {

    public WishItem {
        Objects.requireNonNull(content, "content");
        Objects.requireNonNull(status, "status");
        boolean fieldsMatch = switch (status) {
            case OPEN -> closedOn == null && paidPrice == null && dropReason == null;
            case BOUGHT -> closedOn != null && paidPrice != null && dropReason == null;
            case DROPPED -> closedOn != null && paidPrice == null;
        };
        if (!fieldsMatch) {
            throw new IllegalArgumentException("closing fields don't match status " + status);
        }
        if (closedOn != null && closedOn.isBefore(content.addedOn())) {
            throw new WishlistRuleViolation(WISH_INVALID, "Das Datum darf nicht vor „Seit“ liegen.");
        }
        if (paidPrice != null && paidPrice.isNegative()) {
            throw new WishlistRuleViolation(WISH_INVALID, "Der bezahlte Preis darf nicht negativ sein.");
        }
    }

    public static WishItem open(long id, WishDraft content) {
        return new WishItem(id, content, WishStatus.OPEN, null, null, null);
    }

    public boolean isOpen() {
        return status == WishStatus.OPEN;
    }

    /** The expected price if set, else the list price: what the wish will probably cost. */
    public Money countedPrice() {
        return content.expectedPrice() != null ? content.expectedPrice() : content.price();
    }

    /** Counts into the planned wishlist expense: open and not excluded. Bought ones show up through their booking. */
    public boolean countsAsPlanned() {
        return isOpen() && !content.excludeFromExpenses();
    }

    /** Days on the list: until today while open, until {@code closedOn} once closed. */
    public long ageDays(LocalDate today) {
        LocalDate end = isOpen() ? today : closedOn;
        return Math.max(0, end.toEpochDay() - content.addedOn().toEpochDay());
    }

    public String ageText(LocalDate today) {
        return WishAge.text(content.addedOn(), isOpen() ? today : closedOn);
    }

    /** Only open wishes are highlighted (FR-WL-2). */
    public Highlight highlight(WishlistSettings settings, LocalDate today) {
        return isOpen() ? settings.highlight(ageDays(today)) : Highlight.NONE;
    }

    /** New content, same status. The closing date of a closed wish must still be on or after "Seit". */
    public WishItem edit(WishDraft newContent, LocalDate today) {
        newContent.checkNew(today);
        return new WishItem(id, newContent, status, closedOn, paidPrice, dropReason);
    }

    /**
     * Open → bought.
     *
     * @param paid default: the counted price
     * @param on default: today
     */
    public WishItem buy(Money paid, LocalDate on, LocalDate today) {
        requireStatus(WishStatus.OPEN, "Nur offene Wünsche lassen sich als gekauft markieren.");
        LocalDate date = closingDate(on, today);
        return new WishItem(id, content, WishStatus.BOUGHT, date, paid != null ? paid : countedPrice(), null);
    }

    /** Changes paid price or purchase date of a bought wish; {@code null} keeps the current value. */
    public WishItem editPurchase(Money paid, LocalDate on, LocalDate today) {
        requireStatus(WishStatus.BOUGHT, "Nur gekaufte Wünsche haben einen bezahlten Preis.");
        LocalDate date = on != null ? closingDate(on, today) : closedOn;
        return new WishItem(id, content, WishStatus.BOUGHT, date, paid != null ? paid : paidPrice, null);
    }

    /** Open → dropped, with an optional reason. */
    public WishItem drop(LocalDate on, String reason, LocalDate today) {
        requireStatus(WishStatus.OPEN, "Nur offene Wünsche lassen sich verwerfen.");
        return new WishItem(id, content, WishStatus.DROPPED, closingDate(on, today), null, reason);
    }

    /** Bought or dropped → open again: date, paid price and reason are cleared. */
    public WishItem reopen() {
        if (isOpen()) {
            throw new WishlistRuleViolation(WISH_STATUS, "Der Wunsch ist schon offen.");
        }
        return open(id, content);
    }

    private LocalDate closingDate(LocalDate on, LocalDate today) {
        LocalDate date = on != null ? on : today;
        if (date.isAfter(today)) {
            throw new WishlistRuleViolation(WISH_INVALID, "Das Datum darf nicht in der Zukunft liegen.");
        }
        return date;
    }

    private void requireStatus(WishStatus expected, String message) {
        if (status != expected) {
            throw new WishlistRuleViolation(WISH_STATUS, message);
        }
    }
}
