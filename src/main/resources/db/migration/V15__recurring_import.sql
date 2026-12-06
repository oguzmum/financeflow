-- Recurring Money Manager import (WP-52, ADR-0013), owned by the migration module. Every import is recorded with its
-- period; lineage is per import; the mappings of the first import's file move into the database. Existing lineage
-- rows (a migration before WP-52) become one import record.

-- ---------------------------------------------------------------------------------------------------------------------
-- import_run: one committed import (ADR-0013 §5). Counts as written at the time; later imports may replace its
-- bookings (then fewer lineage rows remain).
-- ---------------------------------------------------------------------------------------------------------------------
CREATE TABLE import_run
(
    id            bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    file_name     text        NOT NULL,
    period_from   date        NOT NULL,
    period_to     date        NOT NULL,
    incomplete    boolean     NOT NULL, -- the month of period_to hadn't ended on the import day ("unvollständig")
    first_import  boolean     NOT NULL, -- into the empty ledger, with the migration file
    data_lines    integer     NOT NULL,
    income        integer     NOT NULL,
    expenses      integer     NOT NULL,
    transfers     integer     NOT NULL,
    corrections   integer     NOT NULL,
    ignored       integer     NOT NULL,
    replaced      integer     NOT NULL, -- bookings in the period deleted before booking
    imported_at   timestamptz NOT NULL DEFAULT now(),
    created_at    timestamptz NOT NULL DEFAULT now(),
    updated_at    timestamptz NOT NULL DEFAULT now(),

    CONSTRAINT import_run_file_name_length CHECK (char_length(file_name) BETWEEN 1 AND 255),
    CONSTRAINT import_run_period_valid CHECK (period_from <= period_to),
    CONSTRAINT import_run_counts_not_negative
        CHECK (data_lines >= 0 AND income >= 0 AND expenses >= 0 AND transfers >= 0 AND corrections >= 0
            AND ignored >= 0 AND replaced >= 0)
);
CREATE TRIGGER import_run_set_updated_at
    BEFORE UPDATE
    ON import_run
    FOR EACH ROW
EXECUTE FUNCTION set_updated_at();

-- ---------------------------------------------------------------------------------------------------------------------
-- import_source_row: lineage per import, key (import_run_id, line_no). row_date = the CSV row's date, so a replace can
-- remove the ignored lines of earlier imports in its period (booked lines go with their booking, FK cascade).
-- ---------------------------------------------------------------------------------------------------------------------
ALTER TABLE import_source_row
    ADD COLUMN import_run_id bigint,
    ADD COLUMN row_date      date;

INSERT INTO import_run (file_name, period_from, period_to, incomplete, first_import, data_lines, income, expenses,
                        transfers, corrections, ignored, replaced, imported_at)
SELECT 'Migration (vor WP-52)',
       coalesce(min(b.booking_date), current_date),
       coalesce(max(b.booking_date), current_date),
       false,
       true,
       count(*),
       count(*) FILTER (WHERE b.kind = 'income'),
       count(*) FILTER (WHERE b.kind = 'expense'),
       count(DISTINCT b.id) FILTER (WHERE b.kind = 'transfer'),
       count(*) FILTER (WHERE b.kind = 'correction'),
       count(*) FILTER (WHERE s.rejection_reason IS NOT NULL),
       0,
       min(s.created_at)
FROM import_source_row s
         LEFT JOIN booking b ON b.id = s.booking_id
HAVING count(*) > 0;

UPDATE import_source_row s
SET import_run_id = (SELECT max(id) FROM import_run),
    row_date      = (SELECT b.booking_date FROM booking b WHERE b.id = s.booking_id);

ALTER TABLE import_source_row
    ALTER COLUMN import_run_id SET NOT NULL,
    DROP CONSTRAINT import_source_row_pkey,
    ADD CONSTRAINT import_source_row_pkey PRIMARY KEY (import_run_id, line_no),
    ADD CONSTRAINT import_source_row_run_fk FOREIGN KEY (import_run_id) REFERENCES import_run (id);
CREATE INDEX import_source_row_row_date_idx ON import_source_row (row_date);

-- ---------------------------------------------------------------------------------------------------------------------
-- Mappings (ADR-0013 §6): Money Manager names → FinanceFlow ids. Written by the first import (from the file) and by
-- later imports (chosen in the wizard). Deleting the account or category deletes the mapping; the next import asks
-- again.
-- ---------------------------------------------------------------------------------------------------------------------
CREATE TABLE import_account_mapping
(
    source_name text        PRIMARY KEY,
    account_id  bigint      NOT NULL,
    created_at  timestamptz NOT NULL DEFAULT now(),
    updated_at  timestamptz NOT NULL DEFAULT now(),

    CONSTRAINT import_account_mapping_account_fk FOREIGN KEY (account_id) REFERENCES account (id) ON DELETE CASCADE,
    CONSTRAINT import_account_mapping_source_name_not_empty CHECK (char_length(source_name) > 0)
);
CREATE INDEX import_account_mapping_account_idx ON import_account_mapping (account_id);
CREATE TRIGGER import_account_mapping_set_updated_at
    BEFORE UPDATE
    ON import_account_mapping
    FOR EACH ROW
EXECUTE FUNCTION set_updated_at();

CREATE TABLE import_category_mapping
(
    source_type        text        NOT NULL, -- 'Exp.' or 'Income' (CSV spec §4.2)
    source_category    text        NOT NULL,
    source_subcategory text        NOT NULL DEFAULT '', -- '' = row without subcategory
    category_id        bigint      NOT NULL,
    created_at         timestamptz NOT NULL DEFAULT now(),
    updated_at         timestamptz NOT NULL DEFAULT now(),

    CONSTRAINT import_category_mapping_pkey PRIMARY KEY (source_type, source_category, source_subcategory),
    CONSTRAINT import_category_mapping_category_fk FOREIGN KEY (category_id) REFERENCES category (id) ON DELETE CASCADE,
    CONSTRAINT import_category_mapping_type_valid CHECK (source_type IN ('Exp.', 'Income'))
);
CREATE INDEX import_category_mapping_category_idx ON import_category_mapping (category_id);
CREATE TRIGGER import_category_mapping_set_updated_at
    BEFORE UPDATE
    ON import_category_mapping
    FOR EACH ROW
EXECUTE FUNCTION set_updated_at();

CREATE TABLE import_ignore_rule
(
    raw_line   text        PRIMARY KEY,
    reason     text        NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),

    CONSTRAINT import_ignore_rule_reason_not_empty CHECK (char_length(reason) > 0)
);
