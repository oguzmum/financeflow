-- Standing orders & recurring items (WP-39, ADR-0009). Owned by the planning module; it writes bookings only through
-- the ledger's BookingService. Expand-only: three new tables, nothing existing changes.

-- ---------------------------------------------------------------------------------------------------------------------
-- standing_order: the template (ADR-0009 §1). Only the amount is versioned (standing_order_amount); changing anything
-- else means ending the order and creating a new one.
-- ---------------------------------------------------------------------------------------------------------------------
CREATE TABLE standing_order
(
    id            bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    name          text        NOT NULL,
    kind          text        NOT NULL,
    account_id    bigint      NOT NULL,
    to_account_id bigint,
    category_id   bigint,
    interval      text        NOT NULL,
    anchor_date   date        NOT NULL, -- first due date; defines the day (and for yearly the month)
    end_date      date,                 -- inclusive
    book_from     date        NOT NULL, -- due dates before it are never booked (ADR-0009 §4)
    note          text,
    booking_error text,                 -- German message of the last failed booking; NULL once booking works again
    capture_key   uuid,                 -- Idempotency-Key of the create form (QA-12)
    created_at    timestamptz NOT NULL DEFAULT now(),
    updated_at    timestamptz NOT NULL DEFAULT now(),

    CONSTRAINT standing_order_name_length CHECK (char_length(name) BETWEEN 1 AND 60),
    CONSTRAINT standing_order_kind_valid CHECK (kind IN ('income', 'expense', 'transfer')),
    CONSTRAINT standing_order_interval_valid CHECK (interval IN ('monthly', 'quarterly', 'half_yearly', 'yearly')),
    CONSTRAINT standing_order_target_iff_transfer CHECK ((kind = 'transfer') = (to_account_id IS NOT NULL)),
    CONSTRAINT standing_order_target_differs CHECK (to_account_id <> account_id),
    CONSTRAINT standing_order_category_iff_income_expense
        CHECK ((kind IN ('income', 'expense')) = (category_id IS NOT NULL)),
    CONSTRAINT standing_order_end_after_anchor CHECK (end_date >= anchor_date),
    CONSTRAINT standing_order_note_length CHECK (char_length(note) BETWEEN 1 AND 200),
    CONSTRAINT standing_order_booking_error_not_empty CHECK (char_length(booking_error) > 0),
    CONSTRAINT standing_order_capture_key_unique UNIQUE (capture_key),

    CONSTRAINT standing_order_account_fk FOREIGN KEY (account_id) REFERENCES account (id) ON DELETE RESTRICT,
    CONSTRAINT standing_order_to_account_fk FOREIGN KEY (to_account_id) REFERENCES account (id) ON DELETE RESTRICT,
    -- Same pattern as booking B5: order kind = category kind; skipped for transfers (category_id NULL)
    CONSTRAINT standing_order_category_kind_fk FOREIGN KEY (category_id, kind)
        REFERENCES category (id, kind) ON DELETE RESTRICT
);
CREATE INDEX standing_order_account_idx ON standing_order (account_id);
CREATE INDEX standing_order_to_account_idx ON standing_order (to_account_id) WHERE to_account_id IS NOT NULL;
CREATE INDEX standing_order_category_idx ON standing_order (category_id) WHERE category_id IS NOT NULL;
CREATE TRIGGER standing_order_set_updated_at
    BEFORE UPDATE
    ON standing_order
    FOR EACH ROW
EXECUTE FUNCTION set_updated_at();

-- ---------------------------------------------------------------------------------------------------------------------
-- standing_order_amount: amount versions with a valid-from date (temporal property, ADR-0009 §1). The amount on a due
-- date is the one of the latest version with valid_from <= due date. The first version starts at anchor_date.
-- ---------------------------------------------------------------------------------------------------------------------
CREATE TABLE standing_order_amount
(
    standing_order_id bigint      NOT NULL,
    valid_from        date        NOT NULL,
    amount            bigint      NOT NULL, -- cents (ADR-0001)
    capture_key       uuid,                 -- Idempotency-Key of the "amount change" form (QA-12)
    created_at        timestamptz NOT NULL DEFAULT now(),

    CONSTRAINT standing_order_amount_pk PRIMARY KEY (standing_order_id, valid_from),
    CONSTRAINT standing_order_amount_positive CHECK (amount > 0),
    CONSTRAINT standing_order_amount_capture_key_unique UNIQUE (capture_key),
    CONSTRAINT standing_order_amount_order_fk FOREIGN KEY (standing_order_id)
        REFERENCES standing_order (id) ON DELETE CASCADE
);

-- ---------------------------------------------------------------------------------------------------------------------
-- standing_order_occurrence: what happened to a due date (ADR-0009 §3). A due date without a row is still open.
-- The primary key is the guard against double bookings: one row per (order, due date), whatever retries or second
-- instances do. A row is never removed by the generator, so a skipped or deleted occurrence is never booked again.
-- ---------------------------------------------------------------------------------------------------------------------
CREATE TABLE standing_order_occurrence
(
    standing_order_id bigint      NOT NULL,
    due_date          date        NOT NULL,
    status            text        NOT NULL,
    booking_id        bigint,
    created_at        timestamptz NOT NULL DEFAULT now(),
    updated_at        timestamptz NOT NULL DEFAULT now(),

    CONSTRAINT standing_order_occurrence_pk PRIMARY KEY (standing_order_id, due_date),
    CONSTRAINT standing_order_occurrence_status_valid CHECK (status IN ('booked', 'skipped')),
    CONSTRAINT standing_order_occurrence_booked_iff_booking CHECK ((status = 'booked') = (booking_id IS NOT NULL)),
    CONSTRAINT standing_order_occurrence_booking_unique UNIQUE (booking_id), -- origin lookup: one occurrence per booking
    CONSTRAINT standing_order_occurrence_order_fk FOREIGN KEY (standing_order_id)
        REFERENCES standing_order (id) ON DELETE CASCADE,
    -- A produced booking stays an ordinary booking: deleting it in the transaction list is allowed. The row stays and
    -- turns into "skipped" (trigger below), so the generator never creates it again (ADR-0009 §3).
    CONSTRAINT standing_order_occurrence_booking_fk FOREIGN KEY (booking_id)
        REFERENCES booking (id) ON DELETE SET NULL
);

-- ON DELETE SET NULL runs as an UPDATE on this table, so a BEFORE UPDATE trigger sees it before the CHECK does.
CREATE FUNCTION standing_order_occurrence_skip_deleted() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    IF NEW.booking_id IS NULL AND NEW.status = 'booked' THEN
        NEW.status := 'skipped';
    END IF;
    NEW.updated_at := now();
    RETURN NEW;
END
$$;

CREATE TRIGGER standing_order_occurrence_before_update
    BEFORE UPDATE
    ON standing_order_occurrence
    FOR EACH ROW
EXECUTE FUNCTION standing_order_occurrence_skip_deleted();
