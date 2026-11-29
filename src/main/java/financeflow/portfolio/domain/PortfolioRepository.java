package financeflow.portfolio.domain;

import financeflow.shared.Money;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Optional;
import java.util.Set;

/** Port for positions and valuations (WP-49). Implemented with jOOQ in the adapter. */
public interface PortfolioRepository {

    /** Per account, its positions in list order (archived ones too); accounts without positions are missing. */
    Map<Long, List<Position>> positions(Collection<Long> accountIds);

    /** Ids of the account's positions that have at least one valuation line. */
    Set<Long> positionIdsWithLines(long accountId);

    /**
     * Makes the account's stored list equal to {@code positions}, in the caller's transaction: positions with an id are
     * updated, those without are inserted, stored ones missing from the list are deleted. Positions follow the order.
     */
    void replacePositions(long accountId, List<Position> positions);

    /** Appends a new position at the end of the account's list; returns its id. */
    long appendPosition(long accountId, Position position);

    /** Per account, its valuations with their lines, oldest first; accounts without valuations are missing. */
    Map<Long, List<Valuation>> valuations(Collection<Long> accountIds);

    /**
     * Per account, the market value (lines + cash) of each valuation by date, in one query. Only accounts that are
     * {@code brokerage} accounts now (a depot changed to another kind falls back to its booked balance).
     */
    Map<Long, NavigableMap<LocalDate, Money>> valuationTotals(Collection<Long> accountIds);

    Optional<Valuation> valuation(long id);

    /** @return the new id */
    long insertValuation(Valuation valuation);

    /** Replaces date, cash, note and all lines. */
    void updateValuation(Valuation valuation);

    void deleteValuation(long id);

    /** The savings plan's ETFs by id (read only; the planning module owns them). */
    Map<Long, Holdings.EtfRef> etfs();

    /** Per savings plan ETF, how many positions link to it; ETFs without links are missing. */
    Map<Long, Integer> linkedPositions();
}
