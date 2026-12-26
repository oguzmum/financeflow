-- One-off payment (ADR-0010, amendment of 2026-12-26), owned by the planning module.
-- An installment of 0 means "no monthly rate": the whole amount is paid once, on first_due_date = last_due_date.
-- Expand-only: the check gets wider, existing rows stay valid.

ALTER TABLE financing_terms
    DROP CONSTRAINT financing_terms_installment_positive,
    ADD CONSTRAINT financing_terms_installment_not_negative CHECK (installment >= 0);
