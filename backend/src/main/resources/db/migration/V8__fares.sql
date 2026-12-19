-- Configurable, simulated fares. A rule set holds every rate; exactly one ACTIVE set applies on
-- any date. Bookings store the computed fare, so later changes never alter an existing booking.

CREATE TABLE fare_rule_set (
    id             bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    name           varchar(100) NOT NULL UNIQUE,
    status         varchar(20)  NOT NULL CHECK (status IN ('DRAFT', 'ACTIVE', 'RETIRED')),
    effective_from date         NOT NULL,
    effective_to   date,
    -- Children in this age range pay this share of the base fare (other charges in full).
    child_age_from smallint     NOT NULL CHECK (child_age_from >= 0),
    child_age_to   smallint     NOT NULL,
    child_base_pct numeric(5,2) NOT NULL CHECK (child_base_pct BETWEEN 0 AND 100),
    notes          text,
    version        integer      NOT NULL DEFAULT 0,
    created_at     timestamptz  NOT NULL,
    updated_at     timestamptz  NOT NULL,
    CHECK (effective_to IS NULL OR effective_to >= effective_from),
    CHECK (child_age_to >= child_age_from),
    CONSTRAINT fare_rule_set_active_no_overlap EXCLUDE USING gist (
        daterange(effective_from, effective_to, '[]') WITH &&
    ) WHERE (status = 'ACTIVE')
);

CREATE TABLE fare_class_rate (
    rule_set_id        bigint        NOT NULL REFERENCES fare_rule_set (id) ON DELETE CASCADE,
    travel_class       varchar(3)    NOT NULL REFERENCES travel_class (code),
    min_chargeable_km  integer       NOT NULL CHECK (min_chargeable_km >= 0),
    reservation_charge numeric(10,2) NOT NULL CHECK (reservation_charge >= 0),
    superfast_charge   numeric(10,2) NOT NULL CHECK (superfast_charge >= 0),
    gst_pct            numeric(5,2)  NOT NULL CHECK (gst_pct BETWEEN 0 AND 100),
    PRIMARY KEY (rule_set_id, travel_class)
);

-- Base fare per km, tapering with distance: [from_km, to_km).
CREATE TABLE fare_distance_slab (
    rule_set_id  bigint       NOT NULL,
    travel_class varchar(3)   NOT NULL,
    from_km      integer      NOT NULL CHECK (from_km >= 0),
    to_km        integer      NOT NULL,
    rate_per_km  numeric(8,4) NOT NULL CHECK (rate_per_km >= 0),
    PRIMARY KEY (rule_set_id, travel_class, from_km),
    FOREIGN KEY (rule_set_id, travel_class) REFERENCES fare_class_rate (rule_set_id, travel_class) ON DELETE CASCADE,
    CHECK (from_km < to_km)
);

-- Tatkal charge: a share of the base fare, kept between a minimum and maximum. No row: no Tatkal in that class.
CREATE TABLE tatkal_fare_rule (
    rule_set_id  bigint        NOT NULL,
    travel_class varchar(3)    NOT NULL,
    pct_of_base  numeric(5,2)  NOT NULL CHECK (pct_of_base BETWEEN 0 AND 100),
    min_charge   numeric(10,2) NOT NULL CHECK (min_charge >= 0),
    max_charge   numeric(10,2) NOT NULL,
    PRIMARY KEY (rule_set_id, travel_class),
    FOREIGN KEY (rule_set_id, travel_class) REFERENCES fare_class_rate (rule_set_id, travel_class) ON DELETE CASCADE,
    CHECK (max_charge >= min_charge)
);

-- Seed: one active, clearly simulated rule set with round illustrative numbers.
-- These are NOT Indian Railways or IRCTC fares.
INSERT INTO fare_rule_set (name, status, effective_from, child_age_from, child_age_to, child_base_pct, notes, created_at, updated_at)
VALUES ('Simulated fares 2026', 'ACTIVE', DATE '2020-01-01', 5, 11, 50,
        'Illustrative values for the Berthline simulation. Not Indian Railways or IRCTC fares.', now(), now());

INSERT INTO fare_class_rate (rule_set_id, travel_class, min_chargeable_km, reservation_charge, superfast_charge, gst_pct)
SELECT id, c.code, c.min_km, c.reservation, c.superfast, c.gst
FROM fare_rule_set, (VALUES
    ('SL', 200, 20.00, 30.00, 0.00),
    ('3A', 300, 40.00, 45.00, 5.00),
    ('2A', 300, 50.00, 45.00, 5.00),
    ('1A', 300, 60.00, 75.00, 5.00),
    ('CC', 150, 40.00, 45.00, 5.00),
    ('EC', 150, 60.00, 75.00, 5.00)
) AS c(code, min_km, reservation, superfast, gst)
WHERE name = 'Simulated fares 2026';

INSERT INTO fare_distance_slab (rule_set_id, travel_class, from_km, to_km, rate_per_km)
SELECT id, s.code, s.from_km, s.to_km, s.rate
FROM fare_rule_set, (VALUES
    ('SL', 0, 500, 0.4500), ('SL', 500, 1000, 0.4000), ('SL', 1000, 2500, 0.3500), ('SL', 2500, 5000, 0.3000),
    ('3A', 0, 500, 1.2000), ('3A', 500, 1000, 1.0500), ('3A', 1000, 2500, 0.9500), ('3A', 2500, 5000, 0.8500),
    ('2A', 0, 500, 1.7500), ('2A', 500, 1000, 1.5500), ('2A', 1000, 2500, 1.4000), ('2A', 2500, 5000, 1.2500),
    ('1A', 0, 500, 3.0000), ('1A', 500, 1000, 2.7000), ('1A', 1000, 2500, 2.4000), ('1A', 2500, 5000, 2.1000),
    ('CC', 0, 500, 0.9500), ('CC', 500, 1000, 0.8500), ('CC', 1000, 2500, 0.7500), ('CC', 2500, 5000, 0.6500),
    ('EC', 0, 500, 2.0000), ('EC', 500, 1000, 1.8000), ('EC', 1000, 2500, 1.6000), ('EC', 2500, 5000, 1.4000)
) AS s(code, from_km, to_km, rate)
WHERE name = 'Simulated fares 2026';

INSERT INTO tatkal_fare_rule (rule_set_id, travel_class, pct_of_base, min_charge, max_charge)
SELECT id, t.code, t.pct, t.min_charge, t.max_charge
FROM fare_rule_set, (VALUES
    ('SL', 30.00, 100.00, 200.00),
    ('3A', 30.00, 300.00, 400.00),
    ('2A', 30.00, 400.00, 500.00),
    ('CC', 30.00, 100.00, 225.00),
    ('EC', 30.00, 400.00, 500.00)
) AS t(code, pct, min_charge, max_charge)
WHERE name = 'Simulated fares 2026';
