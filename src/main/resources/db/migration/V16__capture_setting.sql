-- Capture toggle (WP-53, PLAN-2026-12 Q18-Q20), owned by the ledger module.
-- While Money Manager is the source of the bookings, capturing in FinanceFlow is switched off: no capture, edit or
-- delete through the API, and standing orders and financings book nothing. The switch lives in the database so it can
-- be changed in the app; it is off on every new installation.

-- ---------------------------------------------------------------------------------------------------------------------
-- capture_setting: exactly one row.
-- enabled_since: the day it was last switched on (Europe/Berlin). Standing orders and financings book no due date
-- before it, so switching on never books the months that came from Money Manager in the meantime.
-- ---------------------------------------------------------------------------------------------------------------------
CREATE TABLE capture_setting
(
    id            boolean     NOT NULL DEFAULT true PRIMARY KEY,
    enabled       boolean     NOT NULL DEFAULT false,
    enabled_since date,
    updated_at    timestamptz NOT NULL DEFAULT now(),

    CONSTRAINT capture_setting_one_row CHECK (id),
    CONSTRAINT capture_setting_since_when_enabled CHECK (NOT enabled OR enabled_since IS NOT NULL)
);

INSERT INTO capture_setting DEFAULT VALUES;
