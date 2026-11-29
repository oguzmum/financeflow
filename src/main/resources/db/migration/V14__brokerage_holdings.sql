-- Brokerage holdings and market value (WP-49, FR-ACC-4, ADR-0011), owned by the portfolio module. Positions of a
-- brokerage account and valuations by hand on reporting dates (Stichtage). The market value is never a booking and
-- never stored: it is computed at read time from the valuations plus the booked flows since (ADR-0011 §2).
-- Expand-only: three new tables. Amounts in cents (ADR-0001).

-- ---------------------------------------------------------------------------------------------------------------------
-- holding_position: one position (ETF, stock, bond …) of a depot. Saved as a whole list per account, like the savings
-- plan's ETF list, so the unique constraints are DEFERRABLE. That the account is a brokerage account, the ISIN check
-- digit and the limit of 50 positions per account are checked by the service. Deleting a savings plan ETF clears the
-- link; a position with valuation lines can't be deleted (archive it instead).
-- ---------------------------------------------------------------------------------------------------------------------
CREATE TABLE holding_position
(
    id                  bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    account_id          bigint      NOT NULL,
    name                text        NOT NULL,
    name_key            text        NOT NULL GENERATED ALWAYS AS (lower(name)) STORED, -- unique per account ignoring case
    isin                text,
    savings_plan_etf_id bigint,
    archived            boolean     NOT NULL DEFAULT false,
    position            integer     NOT NULL, -- sort order within the account, 0-based
    created_at          timestamptz NOT NULL DEFAULT now(),
    updated_at          timestamptz NOT NULL DEFAULT now(),

    CONSTRAINT holding_position_account_fk FOREIGN KEY (account_id) REFERENCES account (id),
    CONSTRAINT holding_position_etf_fk FOREIGN KEY (savings_plan_etf_id)
        REFERENCES savings_plan_etf (id) ON DELETE SET NULL,
    CONSTRAINT holding_position_name_length CHECK (char_length(name) BETWEEN 1 AND 60),
    CONSTRAINT holding_position_isin_format CHECK (isin ~ '^[A-Z]{2}[A-Z0-9]{9}[0-9]$'),
    CONSTRAINT holding_position_position_not_negative CHECK (position >= 0),
    CONSTRAINT holding_position_name_unique UNIQUE (account_id, name_key) DEFERRABLE INITIALLY DEFERRED,
    CONSTRAINT holding_position_isin_unique UNIQUE (account_id, isin) DEFERRABLE INITIALLY DEFERRED,
    CONSTRAINT holding_position_etf_unique UNIQUE (account_id, savings_plan_etf_id) DEFERRABLE INITIALLY DEFERRED,
    CONSTRAINT holding_position_position_unique UNIQUE (account_id, position) DEFERRABLE INITIALLY DEFERRED
);
CREATE INDEX holding_position_etf_idx ON holding_position (savings_plan_etf_id);
CREATE TRIGGER holding_position_set_updated_at
    BEFORE UPDATE
    ON holding_position
    FOR EACH ROW
EXECUTE FUNCTION set_updated_at();

-- ---------------------------------------------------------------------------------------------------------------------
-- holding_valuation: the values of a depot on one reporting date, as of the end of that day (bookings dated on it are
-- already in it). cash = money on the depot's clearing account at the broker, may be negative. Not in the future
-- (checked by the service, "today" is Europe/Berlin).
-- ---------------------------------------------------------------------------------------------------------------------
CREATE TABLE holding_valuation
(
    id             bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    account_id     bigint      NOT NULL,
    valuation_date date        NOT NULL,
    cash           bigint      NOT NULL DEFAULT 0,
    note           text,
    created_at     timestamptz NOT NULL DEFAULT now(),
    updated_at     timestamptz NOT NULL DEFAULT now(),

    CONSTRAINT holding_valuation_account_fk FOREIGN KEY (account_id) REFERENCES account (id),
    CONSTRAINT holding_valuation_note_length CHECK (char_length(note) BETWEEN 1 AND 200),
    CONSTRAINT holding_valuation_date_unique UNIQUE (account_id, valuation_date)
);
CREATE TRIGGER holding_valuation_set_updated_at
    BEFORE UPDATE
    ON holding_valuation
    FOR EACH ROW
EXECUTE FUNCTION set_updated_at();

-- ---------------------------------------------------------------------------------------------------------------------
-- holding_valuation_line: the value of one position on the valuation's date, units optional. A position without a
-- line counts as 0 there (e.g. sold). The position belongs to the valuation's account (checked by the service).
-- ---------------------------------------------------------------------------------------------------------------------
CREATE TABLE holding_valuation_line
(
    valuation_id bigint         NOT NULL,
    position_id  bigint         NOT NULL,
    value        bigint         NOT NULL,
    units        numeric(18, 6),

    CONSTRAINT holding_valuation_line_pk PRIMARY KEY (valuation_id, position_id),
    CONSTRAINT holding_valuation_line_valuation_fk FOREIGN KEY (valuation_id)
        REFERENCES holding_valuation (id) ON DELETE CASCADE,
    CONSTRAINT holding_valuation_line_position_fk FOREIGN KEY (position_id) REFERENCES holding_position (id),
    CONSTRAINT holding_valuation_line_value_not_negative CHECK (value >= 0),
    CONSTRAINT holding_valuation_line_units_positive CHECK (units > 0)
);
CREATE INDEX holding_valuation_line_position_idx ON holding_valuation_line (position_id);
