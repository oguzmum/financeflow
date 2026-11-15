package financeflow.migration.domain;

/** Port for the lineage table {@code import_source_row} (QA-2): every CSV data line, exactly once. */
public interface ImportLineage {

    /** Serializes migration transactions (double-clicked Confirm, two tabs): the second waits for the first. */
    void lock();

    void imported(int lineNo, String raw, long bookingId);

    void rejected(int lineNo, String raw, String reason);

    int count();
}
