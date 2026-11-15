package financeflow.migration.persistence;

import static financeflow.ledger.schema.Tables.IMPORT_SOURCE_ROW;

import financeflow.migration.domain.ImportLineage;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Repository;

/**
 * The only SQL the migration module owns (ADR-0005): {@code import_source_row}, plus a transaction-scoped advisory
 * lock. Everything else goes through ledger's public API.
 */
@Repository
class JooqImportLineage implements ImportLineage {

    /** Arbitrary but fixed key for {@code pg_advisory_xact_lock}: "only one migration transaction at a time". */
    private static final long MIGRATION_LOCK = 0x46464d4947L; // "FFMIG"

    private final DSLContext dsl;

    JooqImportLineage(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Override
    public void lock() {
        dsl.select(DSL.function("pg_advisory_xact_lock", Object.class, DSL.val(MIGRATION_LOCK)))
                .fetch();
    }

    @Override
    public void imported(int lineNo, String raw, long bookingId) {
        dsl.insertInto(IMPORT_SOURCE_ROW)
                .set(IMPORT_SOURCE_ROW.LINE_NO, lineNo)
                .set(IMPORT_SOURCE_ROW.RAW_LINE, raw)
                .set(IMPORT_SOURCE_ROW.BOOKING_ID, bookingId)
                .execute();
    }

    @Override
    public void rejected(int lineNo, String raw, String reason) {
        dsl.insertInto(IMPORT_SOURCE_ROW)
                .set(IMPORT_SOURCE_ROW.LINE_NO, lineNo)
                .set(IMPORT_SOURCE_ROW.RAW_LINE, raw)
                .set(IMPORT_SOURCE_ROW.REJECTION_REASON, reason)
                .execute();
    }

    @Override
    public int count() {
        return dsl.fetchCount(IMPORT_SOURCE_ROW);
    }
}
