-- Coaches and seats: travel classes, coach layouts (templates of seats), and each train's
-- composition (which coaches it runs with). composition_seat is the physical seat identity that
-- bookings will reference, so once a composition is published its seats never change.

CREATE TABLE travel_class (
    code         varchar(3)  PRIMARY KEY,
    name         varchar(40) NOT NULL,
    is_ac        boolean     NOT NULL,
    coach_prefix varchar(2)  NOT NULL,    -- coach codes of this class start with it, e.g. B1 for 3A
    sort_order   smallint    NOT NULL UNIQUE
);

INSERT INTO travel_class (code, name, is_ac, coach_prefix, sort_order) VALUES
    ('1A', 'AC First Class',      true,  'H', 1),
    ('2A', 'AC 2 Tier',           true,  'A', 2),
    ('3A', 'AC 3 Tier',           true,  'B', 3),
    ('EC', 'Executive Chair Car', true,  'E', 4),
    ('CC', 'AC Chair Car',        true,  'C', 5),
    ('SL', 'Sleeper',             false, 'S', 6);

CREATE TABLE coach_layout (
    id           bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    code         varchar(30)  NOT NULL UNIQUE CHECK (code ~ '^[A-Z0-9][A-Z0-9-]{1,29}$'),
    travel_class varchar(3)   NOT NULL REFERENCES travel_class (code),
    name         varchar(100) NOT NULL CHECK (btrim(name) <> ''),
    -- Drawing grid for the seat map: columns run along the coach, rows across it.
    grid_rows    smallint     NOT NULL CHECK (grid_rows BETWEEN 1 AND 12),
    grid_cols    smallint     NOT NULL CHECK (grid_cols BETWEEN 1 AND 60),
    status       varchar(20)  NOT NULL CHECK (status IN ('DRAFT', 'ACTIVE', 'RETIRED')),
    version      integer      NOT NULL DEFAULT 0,
    created_at   timestamptz  NOT NULL,
    updated_at   timestamptz  NOT NULL,
    UNIQUE (id, travel_class)             -- target of the class-consistency foreign key below
);

CREATE TABLE layout_seat (
    id          bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    layout_id   bigint     NOT NULL REFERENCES coach_layout (id) ON DELETE CASCADE,
    seat_no     smallint   NOT NULL CHECK (seat_no BETWEEN 1 AND 200),
    berth_type  varchar(2) NOT NULL CHECK (berth_type IN ('LB', 'MB', 'UB', 'SL', 'SU', 'WS', 'MS', 'AS')),
    bay_no      smallint   CHECK (bay_no >= 1),           -- bay, cabin or seat row the seat belongs to
    cabin_code  varchar(4),                               -- 1A cabins and coupes
    grid_row    smallint   NOT NULL CHECK (grid_row >= 0),
    grid_col    smallint   NOT NULL CHECK (grid_col >= 0),
    rac_capable boolean    NOT NULL DEFAULT false,        -- may be shared by two RAC passengers
    UNIQUE (layout_id, seat_no),
    UNIQUE (layout_id, grid_row, grid_col),
    UNIQUE (id, layout_id),
    CHECK (NOT rac_capable OR berth_type = 'SL')          -- only side lower berths are shared under RAC
);

CREATE TABLE composition (
    id             bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    train_id       bigint      NOT NULL REFERENCES train (id),
    version_no     integer     NOT NULL CHECK (version_no >= 1),
    status         varchar(20) NOT NULL CHECK (status IN ('DRAFT', 'PUBLISHED', 'RETIRED')),
    effective_from date        NOT NULL,
    effective_to   date,
    version        integer     NOT NULL DEFAULT 0,
    created_at     timestamptz NOT NULL,
    updated_at     timestamptz NOT NULL,
    UNIQUE (train_id, version_no),
    CHECK (effective_to IS NULL OR effective_to >= effective_from),
    UNIQUE (id, train_id),                -- lets a train run require route and composition of the same train
    CONSTRAINT composition_published_no_overlap EXCLUDE USING gist (
        train_id WITH =,
        daterange(effective_from, effective_to, '[]') WITH &&
    ) WHERE (status = 'PUBLISHED')
);

CREATE TABLE composition_coach (
    id             bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    composition_id bigint     NOT NULL REFERENCES composition (id) ON DELETE CASCADE,
    position       smallint   NOT NULL CHECK (position >= 0),           -- order in the rake
    coach_code     varchar(5) NOT NULL CHECK (coach_code ~ '^[A-Z]{1,2}[0-9]{1,2}$'),
    travel_class   varchar(3) NOT NULL REFERENCES travel_class (code),
    layout_id      bigint     NOT NULL,
    -- The coach's class must be its layout's class.
    FOREIGN KEY (layout_id, travel_class) REFERENCES coach_layout (id, travel_class),
    UNIQUE (composition_id, coach_code),
    UNIQUE (composition_id, position),
    UNIQUE (id, layout_id),
    UNIQUE (id, composition_id)
);

CREATE TABLE composition_seat (
    id                   bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    composition_coach_id bigint      NOT NULL,
    composition_id       bigint      NOT NULL,
    layout_id            bigint      NOT NULL,
    layout_seat_id       bigint      NOT NULL,
    quota                varchar(10) NOT NULL DEFAULT 'GENERAL' CHECK (quota IN ('GENERAL', 'TATKAL')),
    rac_berth            boolean     NOT NULL DEFAULT false,   -- reserved for RAC passengers
    -- The seat must come from the layout its coach uses (both keys share layout_id).
    FOREIGN KEY (composition_coach_id, layout_id) REFERENCES composition_coach (id, layout_id) ON DELETE CASCADE,
    FOREIGN KEY (layout_seat_id, layout_id) REFERENCES layout_seat (id, layout_id),
    -- The seat belongs to its coach's composition, so an allocation can prove it uses its run's seats.
    FOREIGN KEY (composition_coach_id, composition_id) REFERENCES composition_coach (id, composition_id) ON DELETE CASCADE,
    UNIQUE (composition_coach_id, layout_seat_id),
    -- Target of seat_allocation's key: an allocation must match the seat's composition, quota and RAC flag.
    UNIQUE (id, composition_id, quota, rac_berth),
    CHECK (NOT rac_berth OR quota = 'GENERAL')                 -- RAC belongs to the general quota
);

CREATE INDEX composition_seat_layout_seat_idx ON composition_seat (layout_seat_id);
CREATE INDEX composition_coach_layout_idx ON composition_coach (layout_id);
CREATE INDEX composition_train_status_idx ON composition (train_id, status);
