-- Financing & installments (WP-42, ADR-0010). Owned by the planning module; it writes bookings only through the
-- ledger's BookingService, like standing orders. Expand-only: five new tables, nothing existing changes.
-- The schedule (interest, principal, remaining debt) is computed on request and never stored.

-- ---------------------------------------------------------------------------------------------------------------------
-- financing: the contract figures (ADR-0010 §1). Account, category, principal and dates are fixed after creation.
-- ---------------------------------------------------------------------------------------------------------------------
CREATE TABLE financing
(
    id             bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    name           text        NOT NULL,
    account_id     bigint      NOT NULL, -- pays the rates
    category_id    bigint      NOT NULL, -- expense category of the produced bookings
    category_kind  text        NOT NULL DEFAULT 'expense',
    principal      bigint      NOT NULL, -- cents (ADR-0001), amount at the start
    first_due_date date        NOT NULL, -- anchor of the monthly due dates (month-end rule of ADR-0009 §2)
    last_due_date  date,                 -- last regular payment = balloon / end of term; NULL = until paid off
    book_from      date        NOT NULL, -- due dates before it are never booked (ADR-0009 §4)
    note           text,
    booking_error  text,                 -- German message of the last failed booking; NULL once booking works again
    capture_key    uuid,                 -- Idempotency-Key of the create form (QA-12)
    created_at     timestamptz NOT NULL DEFAULT now(),
    updated_at     timestamptz NOT NULL DEFAULT now(),

    CONSTRAINT financing_name_length CHECK (char_length(name) BETWEEN 1 AND 60),
    CONSTRAINT financing_category_kind_expense CHECK (category_kind = 'expense'),
    CONSTRAINT financing_principal_positive CHECK (principal > 0),
    CONSTRAINT financing_last_after_first CHECK (last_due_date >= first_due_date),
    CONSTRAINT financing_note_length CHECK (char_length(note) BETWEEN 1 AND 200),
    CONSTRAINT financing_booking_error_not_empty CHECK (char_length(booking_error) > 0),
    CONSTRAINT financing_capture_key_unique UNIQUE (capture_key),

    CONSTRAINT financing_account_fk FOREIGN KEY (account_id) REFERENCES account (id) ON DELETE RESTRICT,
    -- Same pattern as booking B5: only an expense category fits
    CONSTRAINT financing_category_kind_fk FOREIGN KEY (category_id, category_kind)
        REFERENCES category (id, kind) ON DELETE RESTRICT
);
CREATE INDEX financing_account_idx ON financing (account_id);
CREATE INDEX financing_category_idx ON financing (category_id);
CREATE TRIGGER financing_set_updated_at
    BEFORE UPDATE
    ON financing
    FOR EACH ROW
EXECUTE FUNCTION set_updated_at();

-- ---------------------------------------------------------------------------------------------------------------------
-- financing_terms: interest rate and installment from valid_from on (terms versions). The first row starts at
-- first_due_date and is never assumed; later rows may be an assumed follow-up rate after the fixed-rate period.
-- ---------------------------------------------------------------------------------------------------------------------
CREATE TABLE financing_terms
(
    financing_id  bigint       NOT NULL,
    valid_from    date         NOT NULL,
    interest_rate numeric(6, 3) NOT NULL, -- % p.a.
    installment   bigint       NOT NULL,  -- cents
    assumed       boolean      NOT NULL DEFAULT false,
    created_at    timestamptz  NOT NULL DEFAULT now(),

    CONSTRAINT financing_terms_pk PRIMARY KEY (financing_id, valid_from),
    CONSTRAINT financing_terms_rate_not_negative CHECK (interest_rate >= 0),
    CONSTRAINT financing_terms_installment_positive CHECK (installment > 0),
    CONSTRAINT financing_terms_financing_fk FOREIGN KEY (financing_id) REFERENCES financing (id) ON DELETE CASCADE
);

-- ---------------------------------------------------------------------------------------------------------------------
-- financing_extra_payment: one-off special repayment (Sondertilgung); the installment stays, the term gets shorter.
-- ---------------------------------------------------------------------------------------------------------------------
CREATE TABLE financing_extra_payment
(
    financing_id bigint      NOT NULL,
    due_date     date        NOT NULL,
    amount       bigint      NOT NULL, -- cents
    created_at   timestamptz NOT NULL DEFAULT now(),

    CONSTRAINT financing_extra_payment_pk PRIMARY KEY (financing_id, due_date),
    CONSTRAINT financing_extra_payment_positive CHECK (amount > 0),
    CONSTRAINT financing_extra_payment_financing_fk FOREIGN KEY (financing_id)
        REFERENCES financing (id) ON DELETE CASCADE
);

-- ---------------------------------------------------------------------------------------------------------------------
-- financing_balance_check: remaining debt from the bank statement; the schedule restarts from it.
-- ---------------------------------------------------------------------------------------------------------------------
CREATE TABLE financing_balance_check
(
    financing_id bigint      NOT NULL,
    check_date   date        NOT NULL,
    remaining    bigint      NOT NULL, -- cents
    created_at   timestamptz NOT NULL DEFAULT now(),

    CONSTRAINT financing_balance_check_pk PRIMARY KEY (financing_id, check_date),
    CONSTRAINT financing_balance_check_not_negative CHECK (remaining >= 0),
    CONSTRAINT financing_balance_check_financing_fk FOREIGN KEY (financing_id)
        REFERENCES financing (id) ON DELETE CASCADE
);

-- ---------------------------------------------------------------------------------------------------------------------
-- financing_occurrence: what happened to a payment (ADR-0010 §3, same rules as standing_order_occurrence). The primary
-- key is the guard against double bookings.
-- ---------------------------------------------------------------------------------------------------------------------
CREATE TABLE financing_occurrence
(
    financing_id bigint      NOT NULL,
    due_date     date        NOT NULL,
    kind         text        NOT NULL,
    status       text        NOT NULL,
    booking_id   bigint,
    created_at   timestamptz NOT NULL DEFAULT now(),
    updated_at   timestamptz NOT NULL DEFAULT now(),

    CONSTRAINT financing_occurrence_pk PRIMARY KEY (financing_id, due_date, kind),
    CONSTRAINT financing_occurrence_kind_valid CHECK (kind IN ('installment', 'extra')),
    CONSTRAINT financing_occurrence_status_valid CHECK (status IN ('booked', 'skipped')),
    CONSTRAINT financing_occurrence_booked_iff_booking CHECK ((status = 'booked') = (booking_id IS NOT NULL)),
    CONSTRAINT financing_occurrence_booking_unique UNIQUE (booking_id),
    CONSTRAINT financing_occurrence_financing_fk FOREIGN KEY (financing_id)
        REFERENCES financing (id) ON DELETE CASCADE,
    -- Deleting a produced booking in the transaction list turns the row into "skipped" (trigger below)
    CONSTRAINT financing_occurrence_booking_fk FOREIGN KEY (booking_id)
        REFERENCES booking (id) ON DELETE SET NULL
);

CREATE FUNCTION financing_occurrence_skip_deleted() RETURNS trigger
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

CREATE TRIGGER financing_occurrence_before_update
    BEFORE UPDATE
    ON financing_occurrence
    FOR EACH ROW
EXECUTE FUNCTION financing_occurrence_skip_deleted();
