-- Car cost calculator (WP-47, FR-CAR-1…3), owned by the planning module. A pure calculator: candidate cars with their
-- vehicle and cost data, free extra cost lines, user-defined fields and the global comparison parameters. Every cost
-- figure is computed on request; nothing computed is stored. No link to bookings, standing orders or financings.
-- Amounts in cents (ADR-0001), percentages with one decimal as ‰ (like WP-46).

-- ---------------------------------------------------------------------------------------------------------------------
-- car_comparison_settings: exactly one row. Usage and prices for all cars, plus the standard purchase that every car
-- without its own dealer offer uses (resolved at calculation time, so changing it recalculates those cars).
-- ---------------------------------------------------------------------------------------------------------------------
CREATE TABLE car_comparison_settings
(
    id                            smallint      NOT NULL DEFAULT 1 PRIMARY KEY,
    km_per_year                   integer       NOT NULL DEFAULT 15000,
    holding_months                integer       NOT NULL DEFAULT 72,
    fuel_price                    numeric(6, 3) NOT NULL DEFAULT 1.800, -- €/l
    electricity_price             numeric(6, 3) NOT NULL DEFAULT 0.350, -- €/kWh
    opportunity_rate              numeric(5, 2) NOT NULL DEFAULT 0,     -- % p.a., "Alternativzins"
    default_acquisition           text          NOT NULL DEFAULT 'financing',
    default_down_payment_permille integer       NOT NULL DEFAULT 200,
    default_interest_rate         numeric(6, 3) NOT NULL DEFAULT 3.990, -- % p.a.
    default_term_months           integer       NOT NULL DEFAULT 48,
    default_balloon_permille      integer       NOT NULL DEFAULT 350,   -- of the price
    default_resale_permille       integer       NOT NULL DEFAULT 400,   -- value after the holding period, of the price
    created_at                    timestamptz   NOT NULL DEFAULT now(),
    updated_at                    timestamptz   NOT NULL DEFAULT now(),

    CONSTRAINT car_comparison_settings_single_row CHECK (id = 1),
    CONSTRAINT car_comparison_settings_km_range CHECK (km_per_year BETWEEN 1000 AND 100000),
    CONSTRAINT car_comparison_settings_holding_range CHECK (holding_months BETWEEN 12 AND 180),
    CONSTRAINT car_comparison_settings_fuel_price_not_negative CHECK (fuel_price >= 0),
    CONSTRAINT car_comparison_settings_electricity_price_not_negative CHECK (electricity_price >= 0),
    CONSTRAINT car_comparison_settings_opportunity_range CHECK (opportunity_rate BETWEEN 0 AND 15),
    CONSTRAINT car_comparison_settings_acquisition_valid CHECK (default_acquisition IN ('cash', 'financing')),
    CONSTRAINT car_comparison_settings_down_range CHECK (default_down_payment_permille BETWEEN 0 AND 1000),
    CONSTRAINT car_comparison_settings_rate_range CHECK (default_interest_rate BETWEEN 0 AND 30),
    CONSTRAINT car_comparison_settings_term_range CHECK (default_term_months BETWEEN 6 AND 120),
    CONSTRAINT car_comparison_settings_balloon_range CHECK (default_balloon_permille BETWEEN 0 AND 900),
    CONSTRAINT car_comparison_settings_resale_range CHECK (default_resale_permille BETWEEN 0 AND 1000)
);
CREATE TRIGGER car_comparison_settings_set_updated_at
    BEFORE UPDATE
    ON car_comparison_settings
    FOR EACH ROW
EXECUTE FUNCTION set_updated_at();

INSERT INTO car_comparison_settings DEFAULT VALUES;

-- ---------------------------------------------------------------------------------------------------------------------
-- car_candidate: one offer. No unique name: the same model from two dealers is two cars. The acquisition is a sum type
-- in one table: the fields of the chosen kind, the others NULL, one CHECK per kind.
-- ---------------------------------------------------------------------------------------------------------------------
CREATE TABLE car_candidate
(
    id                     bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    -- identity
    make                   text          NOT NULL,
    model                  text          NOT NULL,
    variant                text,
    dealer                 text,
    offer_url              text,
    condition              text          NOT NULL,
    first_registration     date, -- year-month, stored as the 1st of the month; used cars only
    mileage_km             integer,
    archived               boolean       NOT NULL DEFAULT false,
    note                   text,
    -- vehicle data
    power_hp               integer,
    transmission           text,
    body                   text,
    tank_liters            integer,
    battery_kwh            numeric(5, 1), -- net
    boot_liters            integer,
    -- cost data
    price                  bigint        NOT NULL, -- offer price incl. extras
    drive                  text          NOT NULL,
    fuel_consumption       numeric(4, 1), -- l/100 km
    electric_consumption   numeric(4, 1), -- kWh/100 km
    electric_share_percent integer,       -- plug-in only
    insurance_per_year     bigint        NOT NULL DEFAULT 0,
    tax_per_year           bigint        NOT NULL DEFAULT 0,
    maintenance_per_year   bigint        NOT NULL DEFAULT 0, -- maintenance, tyres, inspection
    -- acquisition
    acquisition            text          NOT NULL DEFAULT 'standard',
    resale_value           bigint,        -- standard, cash, financing; NULL = the standard %
    down_payment           bigint,        -- financing
    interest_rate          numeric(6, 3), -- financing, % p.a.
    term_months            integer,       -- financing, leasing
    balloon                bigint,        -- financing, 0 = no balloon
    installment_override   bigint,        -- financing, the rate from the offer
    special_payment        bigint,        -- leasing (Sonderzahlung)
    monthly_rate           bigint,        -- leasing
    km_limit_per_year      integer,       -- leasing
    excess_km_price        numeric(5, 3), -- leasing, €/km
    fees                   bigint,        -- leasing: transfer, registration, return
    created_at             timestamptz   NOT NULL DEFAULT now(),
    updated_at             timestamptz   NOT NULL DEFAULT now(),

    CONSTRAINT car_candidate_make_length CHECK (char_length(make) BETWEEN 1 AND 40),
    CONSTRAINT car_candidate_model_length CHECK (char_length(model) BETWEEN 1 AND 60),
    CONSTRAINT car_candidate_variant_length CHECK (char_length(variant) BETWEEN 1 AND 60),
    CONSTRAINT car_candidate_dealer_length CHECK (char_length(dealer) BETWEEN 1 AND 60),
    CONSTRAINT car_candidate_offer_url_http CHECK (offer_url ~ '^https?://' AND char_length(offer_url) <= 2000),
    CONSTRAINT car_candidate_condition_valid CHECK (condition IN ('new', 'used')),
    CONSTRAINT car_candidate_used_fields
        CHECK (condition = 'used' OR (first_registration IS NULL AND mileage_km IS NULL)),
    CONSTRAINT car_candidate_first_registration_month CHECK (extract(day FROM first_registration) = 1),
    CONSTRAINT car_candidate_mileage_not_negative CHECK (mileage_km >= 0),
    CONSTRAINT car_candidate_note_length CHECK (char_length(note) BETWEEN 1 AND 2000),
    CONSTRAINT car_candidate_power_positive CHECK (power_hp > 0),
    CONSTRAINT car_candidate_transmission_valid CHECK (transmission IN ('manual', 'automatic')),
    CONSTRAINT car_candidate_body_valid
        CHECK (body IN ('small', 'compact', 'sedan', 'estate', 'suv', 'van', 'coupe', 'convertible', 'other')),
    CONSTRAINT car_candidate_tank_positive CHECK (tank_liters > 0),
    CONSTRAINT car_candidate_battery_positive CHECK (battery_kwh > 0),
    CONSTRAINT car_candidate_boot_positive CHECK (boot_liters > 0),
    CONSTRAINT car_candidate_price_positive CHECK (price > 0),
    CONSTRAINT car_candidate_drive_valid CHECK (drive IN ('combustion', 'electric', 'plugin_hybrid')),
    CONSTRAINT car_candidate_fuel_consumption_positive CHECK (fuel_consumption > 0),
    CONSTRAINT car_candidate_electric_consumption_positive CHECK (electric_consumption > 0),
    CONSTRAINT car_candidate_electric_share_range CHECK (electric_share_percent BETWEEN 0 AND 100),
    CONSTRAINT car_candidate_running_costs_not_negative
        CHECK (insurance_per_year >= 0 AND tax_per_year >= 0 AND maintenance_per_year >= 0),

    -- One CHECK per drive: which consumption and storage fields it has
    CONSTRAINT car_candidate_combustion_fields
        CHECK (drive <> 'combustion' OR (fuel_consumption IS NOT NULL AND electric_consumption IS NULL
            AND electric_share_percent IS NULL AND battery_kwh IS NULL)),
    CONSTRAINT car_candidate_electric_fields
        CHECK (drive <> 'electric' OR (electric_consumption IS NOT NULL AND fuel_consumption IS NULL
            AND electric_share_percent IS NULL AND tank_liters IS NULL)),
    CONSTRAINT car_candidate_plugin_fields
        CHECK (drive <> 'plugin_hybrid' OR (fuel_consumption IS NOT NULL AND electric_consumption IS NOT NULL
            AND electric_share_percent IS NOT NULL)),

    CONSTRAINT car_candidate_acquisition_valid CHECK (acquisition IN ('standard', 'cash', 'financing', 'leasing')),
    CONSTRAINT car_candidate_amounts_not_negative
        CHECK (resale_value >= 0 AND down_payment >= 0 AND balloon >= 0 AND special_payment >= 0 AND fees >= 0),
    CONSTRAINT car_candidate_installment_override_positive CHECK (installment_override > 0),
    CONSTRAINT car_candidate_monthly_rate_positive CHECK (monthly_rate > 0),
    CONSTRAINT car_candidate_interest_rate_range CHECK (interest_rate BETWEEN 0 AND 30),
    CONSTRAINT car_candidate_km_limit_positive CHECK (km_limit_per_year > 0),
    CONSTRAINT car_candidate_excess_km_price_not_negative CHECK (excess_km_price >= 0),

    -- One CHECK per acquisition kind: its fields set, the fields of the other kinds NULL
    CONSTRAINT car_candidate_standard_fields
        CHECK (acquisition <> 'standard' OR (down_payment IS NULL AND interest_rate IS NULL AND term_months IS NULL
            AND balloon IS NULL AND installment_override IS NULL AND special_payment IS NULL
            AND monthly_rate IS NULL AND km_limit_per_year IS NULL AND excess_km_price IS NULL AND fees IS NULL)),
    CONSTRAINT car_candidate_cash_fields
        CHECK (acquisition <> 'cash' OR (down_payment IS NULL AND interest_rate IS NULL AND term_months IS NULL
            AND balloon IS NULL AND installment_override IS NULL AND special_payment IS NULL
            AND monthly_rate IS NULL AND km_limit_per_year IS NULL AND excess_km_price IS NULL AND fees IS NULL)),
    CONSTRAINT car_candidate_financing_fields
        CHECK (acquisition <> 'financing' OR (down_payment IS NOT NULL AND interest_rate IS NOT NULL
            AND term_months BETWEEN 6 AND 120 AND balloon IS NOT NULL AND special_payment IS NULL
            AND monthly_rate IS NULL AND km_limit_per_year IS NULL AND excess_km_price IS NULL AND fees IS NULL)),
    CONSTRAINT car_candidate_leasing_fields
        CHECK (acquisition <> 'leasing' OR (special_payment IS NOT NULL AND monthly_rate IS NOT NULL
            AND term_months BETWEEN 6 AND 60 AND km_limit_per_year IS NOT NULL AND excess_km_price IS NOT NULL
            AND fees IS NOT NULL AND resale_value IS NULL AND down_payment IS NULL AND interest_rate IS NULL
            AND balloon IS NULL AND installment_override IS NULL))
);
CREATE INDEX car_candidate_archived_idx ON car_candidate (archived);
CREATE TRIGGER car_candidate_set_updated_at
    BEFORE UPDATE
    ON car_candidate
    FOR EACH ROW
EXECUTE FUNCTION set_updated_at();

-- ---------------------------------------------------------------------------------------------------------------------
-- car_cost_item: free extra cost lines of a car (parking, ADAC, wallbox …), up to 10 (checked by the service).
-- ---------------------------------------------------------------------------------------------------------------------
CREATE TABLE car_cost_item
(
    id              bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    candidate_id    bigint  NOT NULL,
    name            text    NOT NULL,
    amount_per_year bigint  NOT NULL,
    position        integer NOT NULL, -- 0-based

    CONSTRAINT car_cost_item_candidate_fk FOREIGN KEY (candidate_id) REFERENCES car_candidate (id) ON DELETE CASCADE,
    CONSTRAINT car_cost_item_name_length CHECK (char_length(name) BETWEEN 1 AND 40),
    CONSTRAINT car_cost_item_amount_not_negative CHECK (amount_per_year >= 0),
    CONSTRAINT car_cost_item_position_range CHECK (position BETWEEN 0 AND 9),
    CONSTRAINT car_cost_item_position_unique UNIQUE (candidate_id, position)
);

-- ---------------------------------------------------------------------------------------------------------------------
-- Custom fields (EAV light): field definitions plus typed values per car. Up to 20 fields (checked by the service).
-- Deleting a field deletes its values. That a value matches its field's kind is checked by the service.
-- ---------------------------------------------------------------------------------------------------------------------
CREATE TABLE car_custom_field
(
    id       bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    name     text    NOT NULL,
    name_key text    NOT NULL GENERATED ALWAYS AS (lower(name)) STORED, -- unique ignoring case
    kind     text    NOT NULL,
    unit     text,
    position integer NOT NULL, -- 0-based

    CONSTRAINT car_custom_field_name_length CHECK (char_length(name) BETWEEN 1 AND 30),
    CONSTRAINT car_custom_field_kind_valid CHECK (kind IN ('number', 'text')),
    CONSTRAINT car_custom_field_unit_length CHECK (char_length(unit) BETWEEN 1 AND 10),
    CONSTRAINT car_custom_field_position_not_negative CHECK (position >= 0),
    CONSTRAINT car_custom_field_name_unique UNIQUE (name_key) DEFERRABLE INITIALLY DEFERRED,
    CONSTRAINT car_custom_field_position_unique UNIQUE (position) DEFERRABLE INITIALLY DEFERRED
);

CREATE TABLE car_custom_value
(
    candidate_id bigint NOT NULL,
    field_id     bigint NOT NULL,
    number_value numeric(14, 2),
    text_value   text,

    CONSTRAINT car_custom_value_pk PRIMARY KEY (candidate_id, field_id),
    CONSTRAINT car_custom_value_candidate_fk FOREIGN KEY (candidate_id) REFERENCES car_candidate (id) ON DELETE CASCADE,
    CONSTRAINT car_custom_value_field_fk FOREIGN KEY (field_id) REFERENCES car_custom_field (id) ON DELETE CASCADE,
    CONSTRAINT car_custom_value_one_value CHECK ((number_value IS NULL) <> (text_value IS NULL)),
    CONSTRAINT car_custom_value_text_length CHECK (char_length(text_value) BETWEEN 1 AND 100)
);
CREATE INDEX car_custom_value_field_idx ON car_custom_value (field_id);
