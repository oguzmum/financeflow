-- Wishlist (WP-48, FR-WL-1 to FR-WL-3), owned by the planning module (ADR-0005, ADR-0009 §1).
-- Age and highlight are computed at read time and never stored.

-- ---------------------------------------------------------------------------------------------------------------------
-- wish_item: one wish with its status. Bought and dropped items stay as history (FR-WL-3).
-- Amounts in cents (ADR-0001). No unique name: the same thing can be wished for again after it was dropped.
-- ---------------------------------------------------------------------------------------------------------------------
CREATE TABLE wish_item
(
    id                    bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    name                  text        NOT NULL,
    price                 bigint      NOT NULL, -- list price
    expected_price        bigint,               -- "werde ich wahrscheinlich zahlen"
    added_on              date        NOT NULL DEFAULT current_date,
    reason                text,
    priority              text        NOT NULL DEFAULT 'medium',
    url                   text,
    note                  text,
    exclude_from_expenses boolean     NOT NULL DEFAULT false,
    status                text        NOT NULL DEFAULT 'open',
    closed_on             date,
    paid_price            bigint,
    drop_reason           text,
    created_at            timestamptz NOT NULL DEFAULT now(),
    updated_at            timestamptz NOT NULL DEFAULT now(),

    CONSTRAINT wish_item_name_length CHECK (char_length(name) BETWEEN 1 AND 80),
    CONSTRAINT wish_item_price_positive CHECK (price > 0),
    CONSTRAINT wish_item_expected_price_not_negative CHECK (expected_price >= 0),
    CONSTRAINT wish_item_reason_length CHECK (char_length(reason) BETWEEN 1 AND 200),
    CONSTRAINT wish_item_priority_valid CHECK (priority IN ('high', 'medium', 'low')),
    CONSTRAINT wish_item_url_http CHECK (url ~ '^https?://' AND char_length(url) <= 2000),
    CONSTRAINT wish_item_note_length CHECK (char_length(note) BETWEEN 1 AND 2000),
    CONSTRAINT wish_item_status_valid CHECK (status IN ('open', 'bought', 'dropped')),
    CONSTRAINT wish_item_paid_price_not_negative CHECK (paid_price >= 0),
    CONSTRAINT wish_item_drop_reason_length CHECK (char_length(drop_reason) BETWEEN 1 AND 200),
    CONSTRAINT wish_item_closed_after_added CHECK (closed_on >= added_on),

    -- One CHECK per status: which closing fields it has
    CONSTRAINT wish_item_open_fields
        CHECK (status <> 'open' OR (closed_on IS NULL AND paid_price IS NULL AND drop_reason IS NULL)),
    CONSTRAINT wish_item_bought_fields
        CHECK (status <> 'bought' OR (closed_on IS NOT NULL AND paid_price IS NOT NULL AND drop_reason IS NULL)),
    CONSTRAINT wish_item_dropped_fields
        CHECK (status <> 'dropped' OR (closed_on IS NOT NULL AND paid_price IS NULL))
);
CREATE INDEX wish_item_status_idx ON wish_item (status);
CREATE TRIGGER wish_item_set_updated_at
    BEFORE UPDATE
    ON wish_item
    FOR EACH ROW
EXECUTE FUNCTION set_updated_at();

-- ---------------------------------------------------------------------------------------------------------------------
-- wishlist_settings: exactly one row. planned_category = the expense category the planned wishlist line shows up
-- under in the expenses view; NULL = no planned line. Deleting that category clears it (ON DELETE SET NULL), an
-- archived one keeps working. That it is an expense category is checked by the app (category kinds never change).
-- ---------------------------------------------------------------------------------------------------------------------
CREATE TABLE wishlist_settings
(
    id                  smallint    NOT NULL DEFAULT 1 PRIMARY KEY,
    notice_days         integer     NOT NULL DEFAULT 90,
    long_days           integer     NOT NULL DEFAULT 365,
    planned_category_id bigint,
    created_at          timestamptz NOT NULL DEFAULT now(),
    updated_at          timestamptz NOT NULL DEFAULT now(),

    CONSTRAINT wishlist_settings_single_row CHECK (id = 1),
    CONSTRAINT wishlist_settings_notice_days_range CHECK (notice_days BETWEEN 1 AND 3650),
    CONSTRAINT wishlist_settings_long_days_range CHECK (long_days BETWEEN 1 AND 3650),
    CONSTRAINT wishlist_settings_long_after_notice CHECK (long_days > notice_days),
    CONSTRAINT wishlist_settings_planned_category_fk FOREIGN KEY (planned_category_id)
        REFERENCES category (id) ON DELETE SET NULL
);
CREATE TRIGGER wishlist_settings_set_updated_at
    BEFORE UPDATE
    ON wishlist_settings
    FOR EACH ROW
EXECUTE FUNCTION set_updated_at();

INSERT INTO wishlist_settings DEFAULT VALUES;
