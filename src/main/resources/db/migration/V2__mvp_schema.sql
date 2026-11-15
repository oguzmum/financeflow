-- MVP schema (WP-20), implemented from docs/diagrams/er-mvp.md.
-- Invariant IDs (A1, B5, ...) refer to the tables in er-mvp.md. Every constraint is named so tests and error
-- handling can tell them apart.

-- updated_at is maintained by a trigger, not by the app: one rule that no write path (jOOQ, migration, psql) can forget.
CREATE FUNCTION set_updated_at() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    NEW.updated_at := now();
    RETURN NEW;
END
$$;

-- ---------------------------------------------------------------------------------------------------------------------
-- account (ADR-0003)
-- ---------------------------------------------------------------------------------------------------------------------
CREATE TABLE account
(
    id            bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    name          text        NOT NULL,
    kind          text        NOT NULL,
    scope         text        NOT NULL,
    parent_id     bigint,
    is_top_level  boolean     NOT NULL,
    parent_is_top boolean,
    closed_on     date,
    created_at    timestamptz NOT NULL DEFAULT now(),
    updated_at    timestamptz NOT NULL DEFAULT now(),

    CONSTRAINT account_name_length CHECK (char_length(name) BETWEEN 1 AND 60),               -- A1
    CONSTRAINT account_kind_valid CHECK (kind IN ('checking', 'savings', 'cash', 'brokerage')), -- A2
    CONSTRAINT account_scope_valid CHECK (scope IN ('private', 'business')),                    -- A2
    CONSTRAINT account_top_level_iff_no_parent CHECK (is_top_level = (parent_id IS NULL)),      -- A3

    -- A4-A6: one level only, and a sub-account has its parent's scope. Done declaratively instead of with a trigger
    -- (ADR-0003 option A): the child's FK points at (id, is_top_level, scope) of its parent.
    --   * parent_is_top is always true (or NULL without a parent), so the parent must have is_top_level = true (A4).
    --   * The child's own scope is an FK column, so it must equal the parent's (A5). ON UPDATE CASCADE copies a
    --     parent's new scope to its children; a child can't change its scope on its own.
    --   * If a parent with children becomes a sub-account, the cascade sets the children's parent_is_top to false,
    --     which account_parent_is_top rejects (A6).
    CONSTRAINT account_parent_is_top CHECK (parent_is_top),
    CONSTRAINT account_parent_is_top_iff_parent CHECK ((parent_id IS NULL) = (parent_is_top IS NULL)),
    CONSTRAINT account_id_level_scope_key UNIQUE (id, is_top_level, scope), -- A7: FK target, redundant with the PK
    CONSTRAINT account_parent_fk FOREIGN KEY (parent_id, parent_is_top, scope)
        REFERENCES account (id, is_top_level, scope) ON UPDATE CASCADE ON DELETE RESTRICT
);
-- A1: unique case-insensitive across all accounts, including closed ones
CREATE UNIQUE INDEX account_name_unique ON account (lower(name));
CREATE TRIGGER account_set_updated_at
    BEFORE UPDATE
    ON account
    FOR EACH ROW
EXECUTE FUNCTION set_updated_at();

-- ---------------------------------------------------------------------------------------------------------------------
-- category (ADR-0004)
-- ---------------------------------------------------------------------------------------------------------------------
CREATE TABLE category
(
    id             bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    name           text        NOT NULL,
    kind           text        NOT NULL,
    parent_id      bigint,
    is_main        boolean     NOT NULL,
    parent_is_main boolean,
    cost_type      text,
    archived       boolean     NOT NULL DEFAULT false,
    created_at     timestamptz NOT NULL DEFAULT now(),
    updated_at     timestamptz NOT NULL DEFAULT now(),

    CONSTRAINT category_name_length CHECK (char_length(name) BETWEEN 1 AND 60), -- C1
    CONSTRAINT category_kind_valid CHECK (kind IN ('income', 'expense')),       -- C2
    CONSTRAINT category_main_iff_no_parent CHECK (is_main = (parent_id IS NULL)),

    -- C3: same pattern as account A4-A6. One level only, a subcategory has its parent's kind
    CONSTRAINT category_parent_is_main CHECK (parent_is_main),
    CONSTRAINT category_parent_is_main_iff_parent CHECK ((parent_id IS NULL) = (parent_is_main IS NULL)),
    CONSTRAINT category_id_main_kind_key UNIQUE (id, is_main, kind),
    CONSTRAINT category_parent_fk FOREIGN KEY (parent_id, parent_is_main, kind)
        REFERENCES category (id, is_main, kind) ON UPDATE CASCADE ON DELETE RESTRICT,

    -- C4: cost type exactly on expense main categories
    CONSTRAINT category_cost_type_valid CHECK (cost_type IN ('fixed', 'variable')),
    CONSTRAINT category_cost_type_iff_expense_main CHECK ((cost_type IS NOT NULL) = (kind = 'expense' AND is_main)),

    CONSTRAINT category_id_kind_key UNIQUE (id, kind) -- C5: FK target for booking_category_kind_fk (B5)
);
-- C1: unique among siblings (same kind, same parent), case-insensitive. NULLS NOT DISTINCT: main categories are siblings
CREATE UNIQUE INDEX category_sibling_name_unique ON category (kind, parent_id, lower(name)) NULLS NOT DISTINCT;
CREATE TRIGGER category_set_updated_at
    BEFORE UPDATE
    ON category
    FOR EACH ROW
EXECUTE FUNCTION set_updated_at();

-- ---------------------------------------------------------------------------------------------------------------------
-- booking (ADR-0001, ADR-0002, ADR-0004)
-- ---------------------------------------------------------------------------------------------------------------------
CREATE TABLE booking
(
    id            bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    kind          text        NOT NULL,
    booking_date  date        NOT NULL,
    amount        bigint      NOT NULL, -- cents (ADR-0001)
    account_id    bigint      NOT NULL,
    to_account_id bigint,
    category_id   bigint,
    direction     text,
    note          text,
    description   text,
    created_at    timestamptz NOT NULL DEFAULT now(),
    updated_at    timestamptz NOT NULL DEFAULT now(),

    CONSTRAINT booking_kind_valid CHECK (kind IN ('income', 'expense', 'transfer', 'correction')), -- B1
    CONSTRAINT booking_amount_positive CHECK (amount > 0),                                         -- B1
    CONSTRAINT booking_target_iff_transfer CHECK ((kind = 'transfer') = (to_account_id IS NOT NULL)), -- B2
    CONSTRAINT booking_target_differs CHECK (to_account_id <> account_id),                         -- B2
    CONSTRAINT booking_category_iff_income_expense
        CHECK ((kind IN ('income', 'expense')) = (category_id IS NOT NULL)),                       -- B3
    CONSTRAINT booking_direction_iff_correction CHECK ((kind = 'correction') = (direction IS NOT NULL)), -- B4
    CONSTRAINT booking_direction_valid CHECK (direction IN ('increase', 'decrease')),              -- B4
    CONSTRAINT booking_note_length CHECK (char_length(note) BETWEEN 1 AND 200),                    -- B6
    CONSTRAINT booking_description_length CHECK (char_length(description) BETWEEN 1 AND 2000),     -- B6

    CONSTRAINT booking_account_fk FOREIGN KEY (account_id) REFERENCES account (id) ON DELETE RESTRICT,
    CONSTRAINT booking_to_account_fk FOREIGN KEY (to_account_id) REFERENCES account (id) ON DELETE RESTRICT,
    -- B5: booking kind = category kind. MATCH SIMPLE (default) skips the check when category_id is NULL (transfers,
    -- corrections). ON UPDATE NO ACTION (default): a category with bookings can't change its kind.
    -- ON DELETE RESTRICT: a category with bookings can't be deleted (C6).
    CONSTRAINT booking_category_kind_fk FOREIGN KEY (category_id, kind)
        REFERENCES category (id, kind) ON DELETE RESTRICT
);
CREATE TRIGGER booking_set_updated_at
    BEFORE UPDATE
    ON booking
    FOR EACH ROW
EXECUTE FUNCTION set_updated_at();

-- ---------------------------------------------------------------------------------------------------------------------
-- import_source_row (Import context, QA-2). Lineage of the one-time Money Manager migration, droppable after cutover
-- ---------------------------------------------------------------------------------------------------------------------
CREATE TABLE import_source_row
(
    line_no          integer PRIMARY KEY, -- I1: line in the CSV file
    raw_line         text        NOT NULL,
    booking_id       bigint,
    rejection_reason text,
    created_at       timestamptz NOT NULL DEFAULT now(),
    updated_at       timestamptz NOT NULL DEFAULT now(),

    CONSTRAINT import_source_row_line_no_positive CHECK (line_no > 0),
    CONSTRAINT import_source_row_rejection_reason_not_empty CHECK (char_length(rejection_reason) > 0),
    CONSTRAINT import_source_row_booked_xor_rejected CHECK ((booking_id IS NULL) <> (rejection_reason IS NULL)), -- I2
    -- I4: lineage only, deleting a migrated booking later must not be blocked
    CONSTRAINT import_source_row_booking_fk FOREIGN KEY (booking_id) REFERENCES booking (id) ON DELETE CASCADE
);
CREATE TRIGGER import_source_row_set_updated_at
    BEFORE UPDATE
    ON import_source_row
    FOR EACH ROW
EXECUTE FUNCTION set_updated_at();

-- ---------------------------------------------------------------------------------------------------------------------
-- Indexes (er-mvp.md "Indexes"). Revisit only with a measured query > 100 ms (ADR-0003 rule 6)
-- ---------------------------------------------------------------------------------------------------------------------
CREATE INDEX booking_kind_date_idx ON booking (kind, booking_date);
CREATE INDEX booking_account_idx ON booking (account_id);
CREATE INDEX booking_to_account_idx ON booking (to_account_id) WHERE to_account_id IS NOT NULL;
CREATE INDEX booking_category_idx ON booking (category_id) WHERE category_id IS NOT NULL;
CREATE INDEX import_source_row_booking_idx ON import_source_row (booking_id);
