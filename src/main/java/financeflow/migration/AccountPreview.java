package financeflow.migration;

import financeflow.shared.Money;
import java.time.LocalDate;

/**
 * One account in the preview (ADR-0008 §4), for comparing with Money Manager (S-2.2).
 *
 * @param closedOn {@code null} for open accounts
 * @param balanceAtClose balance on {@code closedOn}, {@code null} for open accounts
 * @param created the import creates it
 */
public record AccountPreview(String name, Money balance, LocalDate closedOn, Money balanceAtClose, boolean created) {}
