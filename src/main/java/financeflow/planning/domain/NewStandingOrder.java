package financeflow.planning.domain;

import static financeflow.planning.domain.StandingOrderRuleViolation.require;

import financeflow.shared.Money;
import java.time.LocalDate;

/**
 * The content of a new standing order (ADR-0009 §1). The constructor checks every single-row rule the database also
 * enforces (same field combinations as a booking, ADR-0002), so invalid input fails with a clear message before any
 * SQL runs. Rules that need other rows (accounts, categories) are the ledger's and are checked by the service.
 *
 * @param amount the first amount version, valid from {@code anchorDate}
 */
public record NewStandingOrder(
        String name,
        StandingOrderKind kind,
        long accountId,
        Long toAccountId,
        Long categoryId,
        Interval interval,
        LocalDate anchorDate,
        LocalDate endDate,
        Money amount,
        String note) {

    public static final int NAME_MAX = 60;
    public static final int NOTE_MAX = 200;

    public NewStandingOrder {
        name = name == null ? null : name.strip();
        note = StandingOrder.normalizeNote(note);

        require(name != null && !name.isEmpty(), "Der Name fehlt.");
        require(name.length() <= NAME_MAX, "Der Name ist länger als " + NAME_MAX + " Zeichen.");
        require(kind != null, "Die Art fehlt.");
        require(
                (kind == StandingOrderKind.TRANSFER) == (toAccountId != null),
                "Nur ein Übertrag hat ein Zielkonto, und er braucht eins.");
        require(toAccountId == null || toAccountId != accountId, "Ein Übertrag braucht zwei verschiedene Konten.");
        require(
                (kind != StandingOrderKind.TRANSFER) == (categoryId != null),
                "Nur Einnahmen und Ausgaben haben eine Kategorie, und sie brauchen eine.");
        require(interval != null, "Der Rhythmus fehlt.");
        require(anchorDate != null, "Die erste Ausführung fehlt.");
        StandingOrder.checkDetails(anchorDate, endDate, note);
        require(amount != null && amount.isPositive(), "Der Betrag muss größer als 0 sein.");
    }
}
