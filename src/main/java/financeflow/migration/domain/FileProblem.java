package financeflow.migration.domain;

/**
 * A defect in the migration file. Blocks the import (ADR-0008 §2, step 2).
 *
 * @param location where in the file, e.g. {@code accounts[2].parent}
 */
public record FileProblem(String location, String message) {

    @Override
    public String toString() {
        return location + ": " + message;
    }
}
