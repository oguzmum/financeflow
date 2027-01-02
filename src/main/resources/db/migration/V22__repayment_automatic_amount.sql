-- Repayment plans (WP-58, ADR-0015): the monthly amount can be computed from what each month leaves on the main account.
-- Expand-only: a constraint is relaxed, one new column with a default.

ALTER TABLE repayment_settings
    ALTER COLUMN monthly_amount DROP NOT NULL, -- NULL = automatic
    ADD COLUMN buffer bigint NOT NULL DEFAULT 0, -- cents an automatic amount leaves on the main account every month
    ADD CONSTRAINT repayment_settings_buffer_not_negative CHECK (buffer >= 0);
