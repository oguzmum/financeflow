package financeflow.planning.persistence;

import static financeflow.ledger.schema.Tables.ACCOUNT_MOVEMENT;
import static financeflow.ledger.schema.Tables.BOOKING;
import static financeflow.ledger.schema.Tables.FINANCING_OCCURRENCE;
import static financeflow.ledger.schema.Tables.STANDING_ORDER_OCCURRENCE;

import financeflow.planning.domain.Projection;
import financeflow.planning.domain.ProjectionRepository;
import financeflow.shared.Money;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Repository;

/**
 * jOOQ adapter for {@link ProjectionRepository}. Signs come from the {@code account_movement} view, so the ADR-0002
 * balance rule lives in one place; the variable spending reads {@code booking} for the kind.
 */
@Repository
class JooqProjectionRepository implements ProjectionRepository {

    private final DSLContext dsl;

    JooqProjectionRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Override
    public List<Projection.Movement> bookingsAfter(LocalDate date) {
        return dsl.select(
                        ACCOUNT_MOVEMENT.BOOKING_ID,
                        ACCOUNT_MOVEMENT.BOOKING_DATE,
                        ACCOUNT_MOVEMENT.ACCOUNT_ID,
                        ACCOUNT_MOVEMENT.AMOUNT)
                .from(ACCOUNT_MOVEMENT)
                .where(ACCOUNT_MOVEMENT.BOOKING_DATE.gt(date))
                .orderBy(ACCOUNT_MOVEMENT.BOOKING_DATE, ACCOUNT_MOVEMENT.BOOKING_ID)
                .fetch(r -> new Projection.Movement("booking:" + r.value1(), r.value2(), r.value3(), r.value4()));
    }

    @Override
    public Map<Long, Money> variableNet(LocalDate from, LocalDate to) {
        // SUM over the raw bigint (the Money converter doesn't apply to aggregates)
        Field<Long> cents = DSL.field(BOOKING.AMOUNT.getQualifiedName(), Long.class);
        Field<BigDecimal> net =
                DSL.sum(DSL.when(BOOKING.KIND.eq("income"), cents).otherwise(cents.neg()));
        Map<Long, Money> result = new HashMap<>();
        dsl.select(BOOKING.ACCOUNT_ID, net)
                .from(BOOKING)
                .where(BOOKING.KIND.in("income", "expense"))
                .and(BOOKING.BOOKING_DATE.between(from, to))
                .andNotExists(DSL.selectOne()
                        .from(STANDING_ORDER_OCCURRENCE)
                        .where(STANDING_ORDER_OCCURRENCE.BOOKING_ID.eq(BOOKING.ID)))
                // financing payments are planned too (WP-42): counted when due, not as variable spending
                .andNotExists(DSL.selectOne()
                        .from(FINANCING_OCCURRENCE)
                        .where(FINANCING_OCCURRENCE.BOOKING_ID.eq(BOOKING.ID)))
                .groupBy(BOOKING.ACCOUNT_ID)
                .forEach(r -> result.put(r.value1(), Money.ofCents(r.value2().longValueExact())));
        return result;
    }

    @Override
    public Map<Long, LocalDate> firstBookingDates() {
        Map<Long, LocalDate> result = new HashMap<>();
        dsl.select(ACCOUNT_MOVEMENT.ACCOUNT_ID, DSL.min(ACCOUNT_MOVEMENT.BOOKING_DATE))
                .from(ACCOUNT_MOVEMENT)
                .groupBy(ACCOUNT_MOVEMENT.ACCOUNT_ID)
                .forEach(r -> result.put(r.value1(), r.value2()));
        return result;
    }
}
