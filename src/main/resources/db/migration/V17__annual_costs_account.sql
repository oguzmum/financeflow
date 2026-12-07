-- Annual-costs account (WP-55), owned by the ledger module.
-- The account I put money aside on for the yearly costs. The standing-orders overview recommends a monthly transfer
-- only for transfers into this account (ADR-0009, amended by WP-55). At most one account carries the mark.

ALTER TABLE account
    ADD COLUMN annual_costs_reserve boolean NOT NULL DEFAULT false;

CREATE UNIQUE INDEX account_one_annual_costs_reserve ON account (annual_costs_reserve) WHERE annual_costs_reserve;
