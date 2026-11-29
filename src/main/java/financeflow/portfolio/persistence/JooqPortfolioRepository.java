package financeflow.portfolio.persistence;

import static financeflow.ledger.schema.Tables.ACCOUNT;
import static financeflow.ledger.schema.Tables.HOLDING_POSITION;
import static financeflow.ledger.schema.Tables.HOLDING_VALUATION;
import static financeflow.ledger.schema.Tables.HOLDING_VALUATION_LINE;
import static financeflow.ledger.schema.Tables.SAVINGS_PLAN_ETF;

import financeflow.portfolio.domain.Holdings;
import financeflow.portfolio.domain.PortfolioRepository;
import financeflow.portfolio.domain.Position;
import financeflow.portfolio.domain.Valuation;
import financeflow.shared.Money;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Repository;

/**
 * jOOQ adapter for {@link PortfolioRepository}. Name, ISIN, ETF link and position are unique per account with deferred
 * constraints, so a list can be rewritten row by row and is checked at commit. Reads {@code savings_plan_etf} only.
 */
@Repository
class JooqPortfolioRepository implements PortfolioRepository {

    private final DSLContext dsl;

    JooqPortfolioRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Override
    public Map<Long, List<Position>> positions(Collection<Long> accountIds) {
        Map<Long, List<Position>> result = new HashMap<>();
        if (accountIds.isEmpty()) {
            return result;
        }
        dsl.selectFrom(HOLDING_POSITION)
                .where(HOLDING_POSITION.ACCOUNT_ID.in(accountIds))
                .orderBy(HOLDING_POSITION.ACCOUNT_ID, HOLDING_POSITION.POSITION)
                .forEach(r -> result.computeIfAbsent(r.getAccountId(), k -> new ArrayList<>())
                        .add(new Position(
                                r.getId(), r.getName(), r.getIsin(), r.getSavingsPlanEtfId(), r.getArchived())));
        return result;
    }

    @Override
    public Set<Long> positionIdsWithLines(long accountId) {
        return dsl.selectDistinct(HOLDING_VALUATION_LINE.POSITION_ID)
                .from(HOLDING_VALUATION_LINE)
                .join(HOLDING_POSITION)
                .on(HOLDING_POSITION.ID.eq(HOLDING_VALUATION_LINE.POSITION_ID))
                .where(HOLDING_POSITION.ACCOUNT_ID.eq(accountId))
                .fetchSet(HOLDING_VALUATION_LINE.POSITION_ID);
    }

    @Override
    public void replacePositions(long accountId, List<Position> positions) {
        List<Long> kept =
                positions.stream().map(Position::id).filter(Objects::nonNull).toList();
        dsl.deleteFrom(HOLDING_POSITION)
                .where(HOLDING_POSITION.ACCOUNT_ID.eq(accountId))
                .and(HOLDING_POSITION.ID.notIn(kept))
                .execute();
        for (int index = 0; index < positions.size(); index++) {
            Position p = positions.get(index);
            if (p.id() == null) {
                insert(accountId, p, index);
            } else {
                dsl.update(HOLDING_POSITION)
                        .set(HOLDING_POSITION.NAME, p.name())
                        .set(HOLDING_POSITION.ISIN, p.isin())
                        .set(HOLDING_POSITION.SAVINGS_PLAN_ETF_ID, p.savingsPlanEtfId())
                        .set(HOLDING_POSITION.ARCHIVED, p.archived())
                        .set(HOLDING_POSITION.POSITION, index)
                        .where(HOLDING_POSITION.ID.eq(p.id()))
                        .and(HOLDING_POSITION.ACCOUNT_ID.eq(accountId))
                        .execute();
            }
        }
    }

    @Override
    public long appendPosition(long accountId, Position position) {
        Integer last = dsl.select(DSL.max(HOLDING_POSITION.POSITION))
                .from(HOLDING_POSITION)
                .where(HOLDING_POSITION.ACCOUNT_ID.eq(accountId))
                .fetchOne(0, Integer.class);
        return insert(accountId, position, last == null ? 0 : last + 1);
    }

    private long insert(long accountId, Position p, int index) {
        return dsl.insertInto(HOLDING_POSITION)
                .set(HOLDING_POSITION.ACCOUNT_ID, accountId)
                .set(HOLDING_POSITION.NAME, p.name())
                .set(HOLDING_POSITION.ISIN, p.isin())
                .set(HOLDING_POSITION.SAVINGS_PLAN_ETF_ID, p.savingsPlanEtfId())
                .set(HOLDING_POSITION.ARCHIVED, p.archived())
                .set(HOLDING_POSITION.POSITION, index)
                .returning(HOLDING_POSITION.ID)
                .fetchOne(HOLDING_POSITION.ID);
    }

    @Override
    public Map<Long, List<Valuation>> valuations(Collection<Long> accountIds) {
        Map<Long, List<Valuation>> result = new HashMap<>();
        if (accountIds.isEmpty()) {
            return result;
        }
        Map<Long, List<Valuation.Line>> lines = new HashMap<>();
        dsl.select(
                        HOLDING_VALUATION_LINE.VALUATION_ID,
                        HOLDING_VALUATION_LINE.POSITION_ID,
                        HOLDING_VALUATION_LINE.VALUE,
                        HOLDING_VALUATION_LINE.UNITS)
                .from(HOLDING_VALUATION_LINE)
                .join(HOLDING_VALUATION)
                .on(HOLDING_VALUATION.ID.eq(HOLDING_VALUATION_LINE.VALUATION_ID))
                .where(HOLDING_VALUATION.ACCOUNT_ID.in(accountIds))
                .orderBy(HOLDING_VALUATION_LINE.VALUATION_ID, HOLDING_VALUATION_LINE.POSITION_ID)
                .forEach(r -> lines.computeIfAbsent(r.value1(), k -> new ArrayList<>())
                        .add(new Valuation.Line(r.value2(), Money.ofCents(r.value3()), units(r.value4()))));
        dsl.selectFrom(HOLDING_VALUATION)
                .where(HOLDING_VALUATION.ACCOUNT_ID.in(accountIds))
                .orderBy(HOLDING_VALUATION.ACCOUNT_ID, HOLDING_VALUATION.VALUATION_DATE)
                .forEach(r -> result.computeIfAbsent(r.getAccountId(), k -> new ArrayList<>())
                        .add(new Valuation(
                                r.getId(),
                                r.getAccountId(),
                                r.getValuationDate(),
                                Money.ofCents(r.getCash()),
                                r.getNote(),
                                lines.getOrDefault(r.getId(), List.of()))));
        return result;
    }

    @Override
    public Map<Long, NavigableMap<LocalDate, Money>> valuationTotals(Collection<Long> accountIds) {
        Map<Long, NavigableMap<LocalDate, Money>> result = new HashMap<>();
        if (accountIds.isEmpty()) {
            return result;
        }
        Field<BigDecimal> lines = DSL.coalesce(
                DSL.field(DSL.select(DSL.sum(HOLDING_VALUATION_LINE.VALUE))
                        .from(HOLDING_VALUATION_LINE)
                        .where(HOLDING_VALUATION_LINE.VALUATION_ID.eq(HOLDING_VALUATION.ID))),
                DSL.inline(BigDecimal.ZERO));
        dsl.select(HOLDING_VALUATION.ACCOUNT_ID, HOLDING_VALUATION.VALUATION_DATE, HOLDING_VALUATION.CASH, lines)
                .from(HOLDING_VALUATION)
                .join(ACCOUNT)
                .on(ACCOUNT.ID.eq(HOLDING_VALUATION.ACCOUNT_ID))
                .where(HOLDING_VALUATION.ACCOUNT_ID.in(accountIds))
                .and(ACCOUNT.KIND.eq("brokerage"))
                .forEach(r -> result.computeIfAbsent(r.value1(), k -> new TreeMap<>())
                        .put(r.value2(), Money.ofCents(r.value3() + r.value4().longValueExact())));
        return result;
    }

    @Override
    public Optional<Valuation> valuation(long id) {
        return dsl.selectFrom(HOLDING_VALUATION)
                .where(HOLDING_VALUATION.ID.eq(id))
                .fetchOptional()
                .map(r -> new Valuation(
                        r.getId(),
                        r.getAccountId(),
                        r.getValuationDate(),
                        Money.ofCents(r.getCash()),
                        r.getNote(),
                        dsl.selectFrom(HOLDING_VALUATION_LINE)
                                .where(HOLDING_VALUATION_LINE.VALUATION_ID.eq(id))
                                .orderBy(HOLDING_VALUATION_LINE.POSITION_ID)
                                .fetch(l -> new Valuation.Line(
                                        l.getPositionId(), Money.ofCents(l.getValue()), units(l.getUnits())))));
    }

    @Override
    public long insertValuation(Valuation valuation) {
        long id = dsl.insertInto(HOLDING_VALUATION)
                .set(HOLDING_VALUATION.ACCOUNT_ID, valuation.accountId())
                .set(HOLDING_VALUATION.VALUATION_DATE, valuation.date())
                .set(HOLDING_VALUATION.CASH, valuation.cash().cents())
                .set(HOLDING_VALUATION.NOTE, valuation.note())
                .returning(HOLDING_VALUATION.ID)
                .fetchOne(HOLDING_VALUATION.ID);
        insertLines(id, valuation.lines());
        return id;
    }

    @Override
    public void updateValuation(Valuation valuation) {
        dsl.update(HOLDING_VALUATION)
                .set(HOLDING_VALUATION.VALUATION_DATE, valuation.date())
                .set(HOLDING_VALUATION.CASH, valuation.cash().cents())
                .set(HOLDING_VALUATION.NOTE, valuation.note())
                .where(HOLDING_VALUATION.ID.eq(valuation.id()))
                .execute();
        dsl.deleteFrom(HOLDING_VALUATION_LINE)
                .where(HOLDING_VALUATION_LINE.VALUATION_ID.eq(valuation.id()))
                .execute();
        insertLines(valuation.id(), valuation.lines());
    }

    private void insertLines(long valuationId, List<Valuation.Line> lines) {
        for (Valuation.Line line : lines) {
            dsl.insertInto(HOLDING_VALUATION_LINE)
                    .set(HOLDING_VALUATION_LINE.VALUATION_ID, valuationId)
                    .set(HOLDING_VALUATION_LINE.POSITION_ID, line.positionId())
                    .set(HOLDING_VALUATION_LINE.VALUE, line.value().cents())
                    .set(HOLDING_VALUATION_LINE.UNITS, line.units())
                    .execute();
        }
    }

    @Override
    public void deleteValuation(long id) {
        dsl.deleteFrom(HOLDING_VALUATION).where(HOLDING_VALUATION.ID.eq(id)).execute();
    }

    @Override
    public Map<Long, Holdings.EtfRef> etfs() {
        Map<Long, Holdings.EtfRef> result = new LinkedHashMap<>();
        dsl.select(SAVINGS_PLAN_ETF.ID, SAVINGS_PLAN_ETF.NAME, SAVINGS_PLAN_ETF.ISIN)
                .from(SAVINGS_PLAN_ETF)
                .orderBy(SAVINGS_PLAN_ETF.POSITION)
                .forEach(r -> result.put(r.value1(), new Holdings.EtfRef(r.value1(), r.value2(), r.value3())));
        return result;
    }

    @Override
    public Map<Long, Integer> linkedPositions() {
        Map<Long, Integer> result = new HashMap<>();
        dsl.select(HOLDING_POSITION.SAVINGS_PLAN_ETF_ID, DSL.count())
                .from(HOLDING_POSITION)
                .where(HOLDING_POSITION.SAVINGS_PLAN_ETF_ID.isNotNull())
                .groupBy(HOLDING_POSITION.SAVINGS_PLAN_ETF_ID)
                .forEach(r -> result.put(r.value1(), r.value2()));
        return result;
    }

    /** Units as stored ({@code numeric(18,6)}) without trailing zeros, so {@code 12.500000} reads as {@code 12.5}. */
    private static BigDecimal units(BigDecimal units) {
        if (units == null) {
            return null;
        }
        BigDecimal stripped = units.stripTrailingZeros();
        return stripped.scale() < 0 ? stripped.setScale(0) : stripped;
    }
}
