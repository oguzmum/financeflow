package financeflow.migration;

import financeflow.migration.domain.ImportPeriod;
import financeflow.migration.domain.MigrationPlan;
import java.util.List;

/**
 * Everything one run of {@link MigrationRunner} needs: the plan plus what ADR-0013 adds around it.
 *
 * @param choices mappings chosen in the wizard; empty for the first import
 */
record ImportJob(
        MigrationPlan plan, String fileName, ImportPeriod period, boolean incomplete, List<MappingChoice> choices) {

    ImportJob {
        choices = List.copyOf(choices);
    }

    /** Into the empty ledger, with the migration file (ADR-0013 §1). */
    boolean firstImport() {
        return plan.file() != null;
    }
}
