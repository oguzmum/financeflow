package financeflow.migration.domain;

/**
 * Port: "give me source rows" (ADR-0008 §8). One adapter (Money Manager CSV); the port exists to keep parsing out of
 * the migration logic and to test that logic with hand-made rows, not for other sources.
 */
public interface SourceReader {

    /** Never throws for bad content: every problem is reported in the result. */
    SourceReadResult read(byte[] content);
}
