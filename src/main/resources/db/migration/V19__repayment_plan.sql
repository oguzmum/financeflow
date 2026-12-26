-- Repayment plans (WP-57, ADR-0015), owned by the planning module. The scenarios are computed on request; stored are the
-- general assumptions (one row), the chosen plan per financing, and which extra payments a plan created.
-- Expand-only: two new tables, one new column with a default.

CREATE TABLE repayment_settings
(
    id                 smallint    NOT NULL DEFAULT 1 PRIMARY KEY,
    main_account_id    bigint      NOT NULL, -- pays the transfers and the living costs
    monthly_amount     bigint      NOT NULL, -- cents put aside per month
    first_account_id   bigint,               -- gets the monthly amount in first_month instead
    first_month        date,                 -- stored as the 1st of the month
    reserve_account_id bigint      NOT NULL,
    reserve_target     bigint      NOT NULL,
    savings_account_id bigint      NOT NULL,
    depot_account_id   bigint      NOT NULL,
    savings_share      bigint      NOT NULL, -- of monthly_amount, when not saving for the balloon payment
    living_costs       bigint      NOT NULL, -- per month
    return_permille    integer     NOT NULL,
    gains_tax_permille integer     NOT NULL,
    savings_permille   integer     NOT NULL,
    fee_permille       integer     NOT NULL,
    loan_permille      integer     NOT NULL,
    loan_months        integer     NOT NULL,
    created_at         timestamptz NOT NULL DEFAULT now(),
    updated_at         timestamptz NOT NULL DEFAULT now(),

    CONSTRAINT repayment_settings_single_row CHECK (id = 1),
    CONSTRAINT repayment_settings_first_complete CHECK ((first_account_id IS NULL) = (first_month IS NULL)),
    CONSTRAINT repayment_settings_amounts_not_negative
        CHECK (monthly_amount >= 0 AND reserve_target >= 0 AND living_costs >= 0),
    CONSTRAINT repayment_settings_share_range CHECK (savings_share BETWEEN 0 AND monthly_amount),
    CONSTRAINT repayment_settings_return_range CHECK (return_permille BETWEEN -200 AND 200),
    CONSTRAINT repayment_settings_tax_range CHECK (gains_tax_permille BETWEEN 0 AND 500),
    CONSTRAINT repayment_settings_savings_range CHECK (savings_permille BETWEEN 0 AND 200),
    CONSTRAINT repayment_settings_fee_range CHECK (fee_permille BETWEEN 0 AND 100),
    CONSTRAINT repayment_settings_loan_range CHECK (loan_permille BETWEEN 0 AND 300),
    CONSTRAINT repayment_settings_months_range CHECK (loan_months BETWEEN 1 AND 360),
    CONSTRAINT repayment_settings_main_fk FOREIGN KEY (main_account_id) REFERENCES account (id) ON DELETE RESTRICT,
    CONSTRAINT repayment_settings_first_fk FOREIGN KEY (first_account_id) REFERENCES account (id) ON DELETE RESTRICT,
    CONSTRAINT repayment_settings_reserve_fk FOREIGN KEY (reserve_account_id) REFERENCES account (id) ON DELETE RESTRICT,
    CONSTRAINT repayment_settings_savings_fk FOREIGN KEY (savings_account_id) REFERENCES account (id) ON DELETE RESTRICT,
    CONSTRAINT repayment_settings_depot_fk FOREIGN KEY (depot_account_id) REFERENCES account (id) ON DELETE RESTRICT
);
CREATE TRIGGER repayment_settings_set_updated_at
    BEFORE UPDATE
    ON repayment_settings
    FOR EACH ROW
EXECUTE FUNCTION set_updated_at();

CREATE TABLE repayment_plan
(
    financing_id      bigint      NOT NULL PRIMARY KEY, -- at most one plan per financing
    scenario          text        NOT NULL,
    source_account_id bigint,
    once_amount       bigint      NOT NULL,
    once_date         date,                             -- also the day of the yearly ones
    yearly_amount     bigint      NOT NULL,
    savings_monthly   bigint,                           -- NULL = computed
    created_at        timestamptz NOT NULL DEFAULT now(),
    updated_at        timestamptz NOT NULL DEFAULT now(),

    CONSTRAINT repayment_plan_scenario_valid
        CHECK (scenario IN ('finance', 'save', 'continue', 'once', 'yearly')),
    CONSTRAINT repayment_plan_amounts_not_negative
        CHECK (once_amount >= 0 AND yearly_amount >= 0 AND savings_monthly >= 0),
    CONSTRAINT repayment_plan_extra_complete
        CHECK ((once_amount = 0 AND yearly_amount = 0) OR (once_date IS NOT NULL AND source_account_id IS NOT NULL)),
    CONSTRAINT repayment_plan_financing_fk FOREIGN KEY (financing_id) REFERENCES financing (id) ON DELETE CASCADE,
    CONSTRAINT repayment_plan_source_fk FOREIGN KEY (source_account_id) REFERENCES account (id) ON DELETE RESTRICT
);
CREATE TRIGGER repayment_plan_set_updated_at
    BEFORE UPDATE
    ON repayment_plan
    FOR EACH ROW
EXECUTE FUNCTION set_updated_at();

ALTER TABLE financing_extra_payment
    ADD COLUMN from_plan boolean NOT NULL DEFAULT false; -- created by the repayment plan, changes with it
