-- Savings plan: the ETF list with target percentages (WP-46, FR-ETF-1). Owned by the planning module. Only the list is
-- stored; the € per ETF and the compound interest are computed on request. Expand-only: one new table.
--
-- The sum of all target_permille must be exactly 1000. A row CHECK can't see the other rows, so the service checks it
-- and always saves the list as a whole in one transaction. The unique constraints are DEFERRABLE so a list that swaps
-- two names, ISINs or positions can be written row by row and is checked at commit.

CREATE TABLE savings_plan_etf
(
    id              bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    name            text        NOT NULL,
    name_key        text        NOT NULL GENERATED ALWAYS AS (lower(name)) STORED, -- unique ignoring case
    isin            text,                                                          -- upper case, check digit checked in the service
    status          text        NOT NULL,
    target_permille integer     NOT NULL, -- 0-1000; shown as % with one decimal (125 = 12,5 %)
    position        integer     NOT NULL, -- sort order, 0-based
    note            text,
    created_at      timestamptz NOT NULL DEFAULT now(),
    updated_at      timestamptz NOT NULL DEFAULT now(),

    CONSTRAINT savings_plan_etf_name_length CHECK (char_length(name) BETWEEN 1 AND 60),
    CONSTRAINT savings_plan_etf_isin_format CHECK (isin ~ '^[A-Z]{2}[A-Z0-9]{9}[0-9]$'),
    CONSTRAINT savings_plan_etf_status_valid CHECK (status IN ('held', 'planned')),
    CONSTRAINT savings_plan_etf_target_range CHECK (target_permille BETWEEN 0 AND 1000),
    CONSTRAINT savings_plan_etf_position_not_negative CHECK (position >= 0),
    CONSTRAINT savings_plan_etf_note_length CHECK (char_length(note) BETWEEN 1 AND 200),
    CONSTRAINT savings_plan_etf_name_unique UNIQUE (name_key) DEFERRABLE INITIALLY DEFERRED,
    CONSTRAINT savings_plan_etf_isin_unique UNIQUE (isin) DEFERRABLE INITIALLY DEFERRED, -- NULLs don't collide
    CONSTRAINT savings_plan_etf_position_unique UNIQUE (position) DEFERRABLE INITIALLY DEFERRED
);
CREATE TRIGGER savings_plan_etf_set_updated_at
    BEFORE UPDATE
    ON savings_plan_etf
    FOR EACH ROW
EXECUTE FUNCTION set_updated_at();
