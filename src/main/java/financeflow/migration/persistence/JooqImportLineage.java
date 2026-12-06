package financeflow.migration.persistence;

import static financeflow.ledger.schema.Tables.BOOKING;
import static financeflow.ledger.schema.Tables.IMPORT_RUN;
import static financeflow.ledger.schema.Tables.IMPORT_SOURCE_ROW;

import financeflow.ledger.domain.BookingKind;
import financeflow.ledger.schema.tables.records.ImportRunRecord;
import financeflow.migration.domain.BookingInPeriod;
import financeflow.migration.domain.ImportLineage;
import financeflow.migration.domain.ImportPeriod;
import financeflow.migration.domain.ImportRun;
import financeflow.migration.domain.NewImportRun;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Repository;

/**
 * SQL the migration module owns (ADR-0005, ADR-0013 §5): {@code import_run}, {@code import_source_row}, plus a
 * transaction-scoped advisory lock. Bookings are only read here (ledger's schema is exposed read-only); every write to
 * the ledger goes through its public API.
 */
@Repository
class JooqImportLineage implements ImportLineage {

    /** Arbitrary but fixed key for {@code pg_advisory_xact_lock}: "only one import transaction at a time". */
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
    public long startRun(NewImportRun run) {
        return dsl.insertInto(IMPORT_RUN)
                .set(IMPORT_RUN.FILE_NAME, run.fileName())
                .set(IMPORT_RUN.PERIOD_FROM, run.period().from())
                .set(IMPORT_RUN.PERIOD_TO, run.period().to())
                .set(IMPORT_RUN.INCOMPLETE, run.incomplete())
                .set(IMPORT_RUN.FIRST_IMPORT, run.firstImport())
                .set(IMPORT_RUN.DATA_LINES, run.dataLines())
                .set(IMPORT_RUN.INCOME, run.income())
                .set(IMPORT_RUN.EXPENSES, run.expenses())
                .set(IMPORT_RUN.TRANSFERS, run.transfers())
                .set(IMPORT_RUN.CORRECTIONS, run.corrections())
                .set(IMPORT_RUN.IGNORED, run.ignored())
                .set(IMPORT_RUN.REPLACED, run.replaced())
                .returning(IMPORT_RUN.ID)
                .fetchSingle(IMPORT_RUN.ID);
    }

    @Override
    public void imported(long runId, int lineNo, String raw, LocalDate date, long bookingId) {
        dsl.insertInto(IMPORT_SOURCE_ROW)
                .set(IMPORT_SOURCE_ROW.IMPORT_RUN_ID, runId)
                .set(IMPORT_SOURCE_ROW.LINE_NO, lineNo)
                .set(IMPORT_SOURCE_ROW.RAW_LINE, raw)
                .set(IMPORT_SOURCE_ROW.ROW_DATE, date)
                .set(IMPORT_SOURCE_ROW.BOOKING_ID, bookingId)
                .execute();
    }

    @Override
    public void rejected(long runId, int lineNo, String raw, LocalDate date, String reason) {
        dsl.insertInto(IMPORT_SOURCE_ROW)
                .set(IMPORT_SOURCE_ROW.IMPORT_RUN_ID, runId)
                .set(IMPORT_SOURCE_ROW.LINE_NO, lineNo)
                .set(IMPORT_SOURCE_ROW.RAW_LINE, raw)
                .set(IMPORT_SOURCE_ROW.ROW_DATE, date)
                .set(IMPORT_SOURCE_ROW.REJECTION_REASON, reason)
                .execute();
    }

    @Override
    public int count(long runId) {
        return dsl.fetchCount(IMPORT_SOURCE_ROW, IMPORT_SOURCE_ROW.IMPORT_RUN_ID.eq(runId));
    }

    @Override
    public List<ImportRun> runs() {
        Field<Integer> remaining = DSL.field(
                DSL.selectCount().from(IMPORT_SOURCE_ROW).where(IMPORT_SOURCE_ROW.IMPORT_RUN_ID.eq(IMPORT_RUN.ID)));
        return dsl.select(IMPORT_RUN.asterisk(), remaining)
                .from(IMPORT_RUN)
                .orderBy(IMPORT_RUN.IMPORTED_AT.desc(), IMPORT_RUN.ID.desc())
                .fetch(r -> toRun(r.into(IMPORT_RUN), r.get(remaining)));
    }

    @Override
    public List<BookingInPeriod> bookingsIn(ImportPeriod period) {
        Field<Boolean> imported = DSL.field(
                DSL.exists(DSL.selectOne().from(IMPORT_SOURCE_ROW).where(IMPORT_SOURCE_ROW.BOOKING_ID.eq(BOOKING.ID))));
        return dsl.select(
                        BOOKING.ID,
                        BOOKING.BOOKING_DATE,
                        BOOKING.KIND,
                        BOOKING.AMOUNT,
                        BOOKING.ACCOUNT_ID,
                        BOOKING.TO_ACCOUNT_ID,
                        BOOKING.CATEGORY_ID,
                        BOOKING.NOTE,
                        imported)
                .from(BOOKING)
                .where(BOOKING.BOOKING_DATE.between(period.from(), period.to()))
                .orderBy(BOOKING.BOOKING_DATE, BOOKING.ID)
                .fetch(r -> new BookingInPeriod(
                        r.get(BOOKING.ID),
                        r.get(BOOKING.BOOKING_DATE),
                        BookingKind.valueOf(r.get(BOOKING.KIND).toUpperCase(Locale.ROOT)),
                        r.get(BOOKING.AMOUNT),
                        r.get(BOOKING.ACCOUNT_ID),
                        r.get(BOOKING.TO_ACCOUNT_ID),
                        r.get(BOOKING.CATEGORY_ID),
                        r.get(BOOKING.NOTE),
                        r.get(imported)));
    }

    @Override
    public void deleteRejectedIn(ImportPeriod period) {
        dsl.deleteFrom(IMPORT_SOURCE_ROW)
                .where(IMPORT_SOURCE_ROW.BOOKING_ID.isNull())
                .and(IMPORT_SOURCE_ROW.ROW_DATE.between(period.from(), period.to()))
                .execute();
    }

    private static ImportRun toRun(ImportRunRecord r, int remaining) {
        return new ImportRun(
                r.getId(),
                r.getFileName(),
                new ImportPeriod(r.getPeriodFrom(), r.getPeriodTo()),
                r.getIncomplete(),
                r.getFirstImport(),
                r.getDataLines(),
                r.getIncome(),
                r.getExpenses(),
                r.getTransfers(),
                r.getCorrections(),
                r.getIgnored(),
                r.getReplaced(),
                r.getImportedAt().toInstant(),
                remaining);
    }
}
