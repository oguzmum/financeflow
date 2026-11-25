package financeflow.planning.domain;

import java.util.List;
import java.util.Optional;

/** Port for wishes and the wishlist settings. The database enforces the status {@code CHECK}s too. */
public interface WishlistRepository {

    long insert(WishDraft draft);

    Optional<WishItem> find(long id);

    /** All wishes of every status, by ID. */
    List<WishItem> all();

    /** Writes content, status and closing fields. */
    void update(WishItem item);

    /** @return false if it didn't exist */
    boolean delete(long id);

    /** The one settings row; the defaults if it is missing. */
    WishlistSettings settings();

    void saveSettings(WishlistSettings settings);

    /** A category merge (WP-45): the planned category moves from {@code fromId} to {@code toId}. */
    void repointPlannedCategory(long fromId, long toId);
}
