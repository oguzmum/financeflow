-- Mapping backfill (ADR-0013 §6, amended), owned by the migration module.
-- V15 created the mapping tables empty: an installation whose first import ran before V15 had bookings but no mappings,
-- so the next import asked for every account and category again. Every imported line still knows its Money Manager
-- names and the booking it became, so the mappings can be derived from the lineage. Mappings that exist already win.

-- Money Manager's columns: Period;Accounts;Category;Subcategory;Note;EUR;Income/Expense;... The names are trimmed and
-- NFC-normalized like the CSV reader does. Lines with quoted fields are skipped: they can't be split safely in SQL, and
-- an unknown name is only asked for once.
CREATE TEMPORARY TABLE import_backfill ON COMMIT DROP AS
SELECT normalize(btrim(split_part(s.raw_line, ';', 2)), NFC) AS account_name,
       normalize(btrim(split_part(s.raw_line, ';', 3)), NFC) AS category_name,
       normalize(btrim(split_part(s.raw_line, ';', 4)), NFC) AS subcategory_name,
       btrim(split_part(s.raw_line, ';', 7))                 AS source_type,
       b.id                                                  AS booking_id,
       b.account_id,
       b.to_account_id,
       b.category_id
FROM import_source_row s
         JOIN booking b ON b.id = s.booking_id
WHERE strpos(s.raw_line, '"') = 0;

-- A booking edited or re-assigned after the import can point elsewhere, so the most frequent target wins.
INSERT INTO import_account_mapping (source_name, account_id)
SELECT DISTINCT ON (account_name) account_name, target
FROM (SELECT account_name,
             CASE WHEN source_type = 'Transfer-In' THEN to_account_id ELSE account_id END AS target,
             count(*)                                                                     AS uses,
             max(booking_id)                                                              AS latest
      FROM import_backfill
      GROUP BY 1, 2) t
WHERE account_name <> '' AND target IS NOT NULL
ORDER BY account_name, uses DESC, latest DESC
ON CONFLICT DO NOTHING;

INSERT INTO import_category_mapping (source_type, source_category, source_subcategory, category_id)
SELECT DISTINCT ON (source_type, category_name, subcategory_name) source_type, category_name, subcategory_name, category_id
FROM (SELECT f.source_type, f.category_name, f.subcategory_name, f.category_id, count(*) AS uses, max(f.booking_id) AS latest
      FROM import_backfill f
               JOIN category c ON c.id = f.category_id
          AND c.kind = CASE f.source_type WHEN 'Exp.' THEN 'expense' WHEN 'Income' THEN 'income' END
      GROUP BY 1, 2, 3, 4) t
WHERE category_name <> ''
ORDER BY source_type, category_name, subcategory_name, uses DESC, latest DESC
ON CONFLICT DO NOTHING;
