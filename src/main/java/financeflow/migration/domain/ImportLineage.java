package financeflow.migration.domain;

import java.time.LocalDate;
import java.util.List;

/**
 * Port for the import records ({@code import_run}) and the lineage table {@code import_source_row} (QA-2, ADR-0013 §5):
 * every CSV data line of an import, exactly once.
 */
public interface ImportLineage {

    /** Serializes import transactions (double-clicked Confirm, two tabs): the second waits for the first. */
    void lock();

    /** @return the new import's id */
    long startRun(NewImportRun run);

    void imported(long runId, int lineNo, String raw, LocalDate date, long bookingId);

    void rejected(long runId, int lineNo, String raw, LocalDate date, String reason);

    /** Lineage rows of one import. */
    int count(long runId);

    /** All imports, newest first. */
    List<ImportRun> runs();

    /** Every booking dated in the period, by date. */
    List<BookingInPeriod> bookingsIn(ImportPeriod period);

    /** Removes ignored lines of earlier imports dated in the period (their bookings' lines go by cascade). */
    void deleteRejectedIn(ImportPeriod period);
}
