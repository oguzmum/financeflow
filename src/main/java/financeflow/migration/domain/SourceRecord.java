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
        String description) {}
