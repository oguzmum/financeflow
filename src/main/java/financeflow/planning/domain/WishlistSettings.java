package financeflow.planning.domain;

import static financeflow.planning.domain.WishlistRuleViolation.Rule.WISHLIST_SETTINGS_INVALID;

/**
 * The wishlist settings (exactly one row): the two highlight thresholds and the category the planned wishlist expense
 * shows up under in the expenses view.
 *
 * @param noticeDays from this age on an open wish is "lange" (1–3650)
 * @param longDays from this age on it is "sehr lange" (1–3650, greater than {@code noticeDays})
 * @param plannedCategoryId an expense category (main or sub); {@code null} = no planned line in the expenses view
 */
public record WishlistSettings(int noticeDays, int longDays, Long plannedCategoryId) {

    public static final int MAX_DAYS = 3650;
    public static final WishlistSettings DEFAULTS = new WishlistSettings(90, 365, null);

    public WishlistSettings {
        if (noticeDays < 1 || noticeDays > MAX_DAYS || longDays < 1 || longDays > MAX_DAYS) {
            throw invalid("Die Schwellen liegen zwischen 1 und " + MAX_DAYS + " Tagen.");
        }
        if (longDays <= noticeDays) {
            throw invalid("„Sehr lange“ muss später beginnen als „lange“.");
        }
    }

    /** The highlight of an open wish of this age; closed wishes never get one (FR-WL-2). */
    public Highlight highlight(long ageDays) {
        if (ageDays >= longDays) return Highlight.LONG;
        if (ageDays >= noticeDays) return Highlight.NOTICE;
        return Highlight.NONE;
    }

    public WishlistSettings withPlannedCategory(Long categoryId) {
        return new WishlistSettings(noticeDays, longDays, categoryId);
    }

    private static WishlistRuleViolation invalid(String message) {
        return new WishlistRuleViolation(WISHLIST_SETTINGS_INVALID, message);
    }
}
