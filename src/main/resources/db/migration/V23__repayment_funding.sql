-- One repayment plan for all financings (WP-59, ADR-0015 §4): where the money for a payment due in one sum comes from.
-- Without a row it is saved up on the savings account of the plan. Expand-only: one new table.

CREATE TABLE repayment_funding
(
    financing_id bigint      NOT NULL PRIMARY KEY,
    kind         text        NOT NULL,
    account_id   bigint      NOT NULL, -- where it is saved up, or which existing money pays
    created_at   timestamptz NOT NULL DEFAULT now(),
    updated_at   timestamptz NOT NULL DEFAULT now(),

    CONSTRAINT repayment_funding_kind_valid CHECK (kind IN ('save', 'existing')),
    CONSTRAINT repayment_funding_financing_fk FOREIGN KEY (financing_id) REFERENCES financing (id) ON DELETE CASCADE,
    CONSTRAINT repayment_funding_account_fk FOREIGN KEY (account_id) REFERENCES account (id) ON DELETE RESTRICT
);
CREATE TRIGGER repayment_funding_set_updated_at
    BEFORE UPDATE
    ON repayment_funding
    FOR EACH ROW
EXECUTE FUNCTION set_updated_at();
