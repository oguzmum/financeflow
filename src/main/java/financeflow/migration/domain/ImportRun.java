package financeflow.migration.domain;

import java.time.Instant;

/**
 * A committed import (ADR-0013 §5), as listed under "Bisherige Importe".
 *
 * @param remainingLines lineage rows still there; fewer than {@code dataLines} once a later import replaced part of it
 */
public record ImportRun(
        long id,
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
        int replaced,
        Instant importedAt,
        int remainingLines) {}
