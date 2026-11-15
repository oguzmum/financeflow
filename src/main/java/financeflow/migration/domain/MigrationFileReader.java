package financeflow.migration.domain;

/** Port: reads and validates the migration file (ADR-0008 §2, step 2). Never throws for bad content. */
public interface MigrationFileReader {

    MigrationFileResult read(byte[] content);
}
