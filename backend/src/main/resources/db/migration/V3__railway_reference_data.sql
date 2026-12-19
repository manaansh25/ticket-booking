-- Railway reference data: where it came from, stations, trains and timetables.
-- Every timetable is a numbered, immutable-once-published version of a train's route,
-- so bookings made against one version are never corrupted by a later edit.

CREATE TABLE data_source (
    id           bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    name         varchar(100) NOT NULL UNIQUE,
    url          varchar(500),
    license      varchar(200),
    retrieved_at timestamptz,
    notes        text,
    created_at   timestamptz  NOT NULL,
    updated_at   timestamptz  NOT NULL
);

CREATE TABLE import_job (
    id          bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    source_id   bigint      NOT NULL REFERENCES data_source (id),
    kind        varchar(20) NOT NULL CHECK (kind IN ('STATIONS', 'TRAINS', 'ROUTES')),
    status      varchar(20) NOT NULL CHECK (status IN ('PENDING', 'VALIDATED', 'APPLIED', 'FAILED')),
    stats       jsonb       NOT NULL DEFAULT '{}',   -- counts: read, valid, inserted, updated, rejected
    errors      jsonb       NOT NULL DEFAULT '[]',   -- row-level validation problems
    created_by  bigint REFERENCES app_user (id) ON DELETE SET NULL,
    started_at  timestamptz,
    finished_at timestamptz,
    created_at  timestamptz NOT NULL
);

CREATE INDEX import_job_source_idx ON import_job (source_id);

CREATE TABLE station (
    id         bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    code       varchar(8)   NOT NULL UNIQUE CHECK (code ~ '^[A-Z0-9]{2,8}$'),
    name       varchar(100) NOT NULL CHECK (btrim(name) <> ''),
    state      varchar(60),
    latitude   numeric(9, 6) CHECK (latitude  BETWEEN -90  AND 90),
    longitude  numeric(9, 6) CHECK (longitude BETWEEN -180 AND 180),
    active     boolean      NOT NULL DEFAULT true,
    source_id  bigint REFERENCES data_source (id),
    version    integer      NOT NULL DEFAULT 0,
    created_at timestamptz  NOT NULL,
    updated_at timestamptz  NOT NULL
);

-- Prefix search for station autocomplete ("del" finds Delhi stations).
CREATE INDEX station_name_prefix_idx ON station (lower(name) varchar_pattern_ops);

CREATE TABLE train (
    id         bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    number     varchar(5)   NOT NULL UNIQUE CHECK (number ~ '^[0-9]{4,5}$'),
    name       varchar(100) NOT NULL CHECK (btrim(name) <> ''),
    category   varchar(30)  NOT NULL CHECK (category IN
               ('RAJDHANI', 'SHATABDI', 'DURONTO', 'SUPERFAST', 'MAIL_EXPRESS', 'EXPRESS', 'PASSENGER', 'OTHER')),
    active     boolean      NOT NULL DEFAULT true,
    source_id  bigint REFERENCES data_source (id),
    version    integer      NOT NULL DEFAULT 0,
    created_at timestamptz  NOT NULL,
    updated_at timestamptz  NOT NULL
);

CREATE INDEX train_name_prefix_idx ON train (lower(name) varchar_pattern_ops);

CREATE TABLE route_version (
    id             bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    train_id       bigint      NOT NULL REFERENCES train (id),
    version_no     integer     NOT NULL CHECK (version_no >= 1),
    status         varchar(20) NOT NULL CHECK (status IN ('DRAFT', 'PUBLISHED', 'RETIRED')),
    -- Days the train starts from its origin: Monday = 1, Tuesday = 2, Wednesday = 4 ... Sunday = 64.
    running_days   smallint    NOT NULL CHECK (running_days BETWEEN 0 AND 127),
    effective_from date        NOT NULL,
    effective_to   date,                                   -- NULL = no end date
    version        integer     NOT NULL DEFAULT 0,
    created_at     timestamptz NOT NULL,
    updated_at     timestamptz NOT NULL,
    UNIQUE (train_id, version_no),
    CHECK (effective_to IS NULL OR effective_to >= effective_from),
    -- Published timetables of one train may not overlap in time: on any date exactly one applies.
    -- A DRAFT can overlap anything (it is being prepared) and RETIRED versions are history.
    CONSTRAINT route_version_published_no_overlap EXCLUDE USING gist (
        train_id WITH =,
        daterange(effective_from, effective_to, '[]') WITH &&
    ) WHERE (status = 'PUBLISHED')
);

CREATE TABLE route_stop (
    id               bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    route_version_id bigint   NOT NULL REFERENCES route_version (id) ON DELETE CASCADE,
    seq              smallint NOT NULL CHECK (seq >= 0),   -- 0 = origin; segments are numbered the same way
    station_id       bigint   NOT NULL REFERENCES station (id),
    -- Local clock times. "Day" counts calendar days after the day the train leaves its origin
    -- (0 = same day), so arriving 00:20 after a 22:00 start is day 1. Arrival and departure
    -- have separate days because a halt can cross midnight.
    arrival_time     time,
    arrival_day      smallint CHECK (arrival_day >= 0),
    departure_time   time,
    departure_day    smallint CHECK (departure_day >= 0),
    distance_km      integer  NOT NULL CHECK (distance_km >= 0),   -- from the origin
    boarding_allowed   boolean NOT NULL DEFAULT true,
    deboarding_allowed boolean NOT NULL DEFAULT true,
    UNIQUE (route_version_id, seq),
    -- Searching by station needs one position per station; circular routes are not modelled.
    UNIQUE (route_version_id, station_id),
    CHECK (arrival_time IS NOT NULL OR departure_time IS NOT NULL),
    CHECK ((arrival_time IS NULL) = (arrival_day IS NULL)),
    CHECK ((departure_time IS NULL) = (departure_day IS NULL)),
    -- A train cannot leave before it arrives.
    CHECK (arrival_time IS NULL OR departure_time IS NULL
           OR departure_day > arrival_day
           OR (departure_day = arrival_day AND departure_time >= arrival_time))
);

-- "Which routes stop at this station?" is the first step of every train search.
CREATE INDEX route_stop_station_idx ON route_stop (station_id, route_version_id);
CREATE INDEX route_version_train_status_idx ON route_version (train_id, status);
