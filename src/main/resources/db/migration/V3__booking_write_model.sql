-- Booking write model (WP-35): duplicate protection, change history, the single balance rule.

-- ---------------------------------------------------------------------------------------------------------------------
-- QA-12: a retried or double-submitted capture must not create a second booking. The client generates one key per
-- capture form; the same key always yields the same booking. NULL for bookings without a capture (migration).
-- Expand-only change: nullable column + constraint, existing rows stay valid.
-- ---------------------------------------------------------------------------------------------------------------------
ALTER TABLE booking
    ADD COLUMN capture_key uuid,
    ADD CONSTRAINT booking_capture_key_unique UNIQUE (capture_key);

-- ---------------------------------------------------------------------------------------------------------------------
-- QA-13: history of every change to a booking. Written by a trigger, so no write path (app, migration, psql) can skip
-- it. Holds the row as it was *before* the change; the current state is the booking itself.
-- No FK to booking on purpose: the history of a deleted booking must stay.
-- ---------------------------------------------------------------------------------------------------------------------
CREATE TABLE booking_history
(
    id         bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    booking_id bigint      NOT NULL,
    operation  text        NOT NULL,
    old_row    jsonb       NOT NULL,
    changed_at timestamptz NOT NULL DEFAULT now(),

    CONSTRAINT booking_history_operation_valid CHECK (operation IN ('update', 'delete'))
);
CREATE INDEX booking_history_booking_idx ON booking_history (booking_id);

CREATE FUNCTION record_booking_history() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    INSERT INTO booking_history (booking_id, operation, old_row)
    VALUES (OLD.id, lower(TG_OP), to_jsonb(OLD));
    RETURN NULL; -- AFTER trigger: return value is ignored
END
$$;

CREATE TRIGGER booking_record_history
    AFTER UPDATE OR DELETE
    ON booking
    FOR EACH ROW
EXECUTE FUNCTION record_booking_history();

-- ---------------------------------------------------------------------------------------------------------------------
-- The single balance rule (ADR-0002 §4, ADR-0003 rule 5): one signed movement per account side of a booking.
-- Balance of an account = SUM(amount) over its movements. Every balance in the app reads from here.
-- ---------------------------------------------------------------------------------------------------------------------
CREATE VIEW account_movement AS
SELECT b.id           AS booking_id,
       b.account_id   AS account_id,
       b.booking_date AS booking_date,
       CASE
           WHEN b.kind = 'income' THEN b.amount
           WHEN b.kind IN ('expense', 'transfer') THEN -b.amount
           WHEN b.direction = 'increase' THEN b.amount -- correction
           ELSE -b.amount -- correction, decrease
           END        AS amount
FROM booking b
UNION ALL
SELECT b.id, b.to_account_id, b.booking_date, b.amount -- transfer, target side
FROM booking b
WHERE b.kind = 'transfer';
