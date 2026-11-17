-- Values the restore check compares (ADR-0007 §3): row count per table, plus the sum of all account balances from the
-- single balance rule (view account_movement). Output: one "name|value" line each, sorted, so two runs diff cleanly.
-- Dynamic counts go through query_to_xml, so this also runs in a read-only transaction and on an empty schema.
SELECT name || '|' || value
FROM (SELECT 'rows.' || t.table_name AS name,
             (xpath('/row/c/text()',
                    query_to_xml(format('SELECT count(*) AS c FROM %I.%I', t.table_schema, t.table_name),
                                 false, true, '')))[1]::text AS value
      FROM information_schema.tables t
      WHERE t.table_schema = 'public'
        AND t.table_type = 'BASE TABLE'
      UNION ALL
      SELECT 'balance.sum',
             CASE
                 WHEN to_regclass('public.account_movement') IS NULL THEN 'none'
                 ELSE (xpath('/row/c/text()',
                             query_to_xml('SELECT coalesce(sum(amount), 0) AS c FROM public.account_movement',
                                          false, true, '')))[1]::text
                 END) v
ORDER BY name;
