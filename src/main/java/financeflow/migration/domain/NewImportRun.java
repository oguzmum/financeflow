package financeflow.migration.domain;

/** What the commit records about itself (ADR-0013 §5), before it books. */
public record NewImportRun(
        String fileName,
        ImportPeriod period,
        boolean incomplete,
        boolean firstImport,
        int dataLines,
        int income,
        int expenses,
        int transfers,
        int corrections,
        int ignored,
        int replaced) {}
