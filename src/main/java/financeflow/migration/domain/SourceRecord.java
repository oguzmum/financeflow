package financeflow.migration.domain;

import financeflow.shared.Money;
import java.time.LocalDateTime;

/**
 * One parsed source line: typed, but still in the source's terms (account and category <em>names</em>, the source row
 * type). Mapping to FinanceFlow accounts and categories is WP-23.
 *
 * @param period booking date as chosen in Money Manager plus a time of day without business meaning (only used to
 *     pair transfer halves, CSV spec §3.1)
 * @param account the account of this row's side
 * @param category main category; for transfers the counter-account
 * @param subcategory {@code null} if empty
 * @param note {@code null} if empty
 * @param amount always positive, already rounded to cents
 * @param description {@code null} if empty; may contain personal data (CSV spec Q-2), never log it
 */
public record SourceRecord(
        LocalDateTime period,
        String account,
        String category,
        String subcategory,
        String note,
        Money amount,
        SourceType type,
        String description) {

    /** Category Money Manager uses for "modify balance" rows, in both variants (CSV spec §3.2). */
    public static final String MODIFIED_BALANCE = "Modified Bal.";

    /**
     * A balance correction in either form: type {@code Income Balance}/{@code Expense Balance}, or type
     * {@code Income}/{@code Exp.} with category {@code Modified Bal.} (ADR-0002 rule 7). Never income or expense.
     */
    public boolean isBalanceCorrection() {
        return type == SourceType.INCOME_BALANCE
                || type == SourceType.EXPENSE_BALANCE
                || MODIFIED_BALANCE.equals(category);
    }

    public boolean isTransfer() {
        return type == SourceType.TRANSFER_IN || type == SourceType.TRANSFER_OUT;
    }

    /** Real income or expense: the only rows whose category has to be mapped. */
    public boolean needsCategoryMapping() {
        return !isTransfer() && !isBalanceCorrection();
    }
}
