-- Repayment plans (WP-57, ADR-0015): an account whose monthly transfers count as spent, e.g. pocket money.
-- Expand-only: one new nullable column.

ALTER TABLE repayment_settings
    ADD COLUMN spending_account_id bigint,
    ADD CONSTRAINT repayment_settings_spending_fk
        FOREIGN KEY (spending_account_id) REFERENCES account (id) ON DELETE RESTRICT;
