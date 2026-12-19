-- Journey-segment seat inventory (docs/ARCHITECTURE.md section 6).
--
-- A train run is one departure of a train from its origin on one date, frozen to the timetable
-- and composition in force that day. A seat allocation gives one seat of that run to one passenger
-- for the half-open range of route segments [from_seq, to_seq): getting off at stop 2 and getting
-- on at stop 2 do not overlap. Seats are therefore never simply "booked" or "free".

-- Lets a run require that its timetable belongs to its own train (route_version is from V3).
ALTER TABLE route_version ADD CONSTRAINT route_version_id_train_uk UNIQUE (id, train_id);

CREATE TABLE train_run (
    id               bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    train_id         bigint      NOT NULL REFERENCES train (id),
    origin_date      date        NOT NULL,       -- the date the train leaves its first station
    route_version_id bigint      NOT NULL,
    composition_id   bigint      NOT NULL,
    status           varchar(20) NOT NULL CHECK (status IN ('SCHEDULED', 'CHARTED', 'CANCELLED', 'DEPARTED')),
    booking_opens_at timestamptz NOT NULL,
    created_at       timestamptz NOT NULL,
    UNIQUE (train_id, origin_date),
    FOREIGN KEY (route_version_id, train_id) REFERENCES route_version (id, train_id),
    FOREIGN KEY (composition_id, train_id) REFERENCES composition (id, train_id),
    UNIQUE (id, composition_id)               -- target of seat_allocation's run/seat consistency key
);

CREATE INDEX train_run_origin_date_idx ON train_run (origin_date);

-- One row per run, class and quota. Created when first needed. Automatic allocation locks it
-- (SELECT ... FOR UPDATE) so concurrent allocators for one class take turns, and it numbers the
-- waiting list and RAC without gaps or duplicates (Phase 5).
CREATE TABLE run_class_quota (
    run_id       bigint      NOT NULL REFERENCES train_run (id) ON DELETE CASCADE,
    travel_class varchar(3)  NOT NULL REFERENCES travel_class (code),
    quota        varchar(10) NOT NULL CHECK (quota IN ('GENERAL', 'TATKAL')),
    wl_next_no   integer     NOT NULL DEFAULT 1 CHECK (wl_next_no >= 1),
    rac_next_no  integer     NOT NULL DEFAULT 1 CHECK (rac_next_no >= 1),
    PRIMARY KEY (run_id, travel_class, quota)
);

CREATE TABLE seat_allocation (
    id                   bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    run_id               bigint      NOT NULL,
    composition_id       bigint      NOT NULL,
    composition_seat_id  bigint      NOT NULL,
    quota                varchar(10) NOT NULL,
    rac_berth            boolean     NOT NULL,
    -- A normal seat has one place (slot 1). An RAC berth is shared: slots 1 and 2.
    slot                 smallint    NOT NULL DEFAULT 1 CHECK (slot IN (1, 2)),
    from_seq             smallint    NOT NULL CHECK (from_seq >= 0),
    to_seq               smallint    NOT NULL,
    kind                 varchar(3)  NOT NULL CHECK (kind IN ('CNF', 'RAC')),
    status               varchar(10) NOT NULL CHECK (status IN ('HELD', 'CONFIRMED', 'RELEASED', 'EXPIRED', 'CANCELLED')),
    expires_at           timestamptz,
    booking_id           bigint,               -- foreign keys added with the booking tables (Phase 5)
    booking_passenger_id bigint,
    created_at           timestamptz NOT NULL,
    updated_at           timestamptz NOT NULL,

    CHECK (from_seq < to_seq),
    CHECK (status <> 'HELD' OR expires_at IS NOT NULL),     -- every hold has an end
    CHECK ((kind = 'RAC') = rac_berth),                      -- RAC passengers on RAC berths, and only they
    CHECK (slot = 1 OR kind = 'RAC'),

    -- The seat must belong to this run's composition, and the allocation must carry the seat's real
    -- quota and RAC flag (so General and Tatkal inventory cannot be mixed up).
    FOREIGN KEY (run_id, composition_id) REFERENCES train_run (id, composition_id),
    FOREIGN KEY (composition_seat_id, composition_id, quota, rac_berth)
        REFERENCES composition_seat (id, composition_id, quota, rac_berth),

    -- THE double-booking guard: no two active (held or confirmed) allocations of the same place on
    -- the same seat of the same run may cover overlapping segments. PostgreSQL checks this against
    -- concurrent transactions too: a second writer waits for the first and then fails or succeeds.
    CONSTRAINT seat_allocation_no_overlap EXCLUDE USING gist (
        run_id              WITH =,
        composition_seat_id WITH =,
        slot                WITH =,
        int4range(from_seq, to_seq) WITH &&
    ) WHERE (status IN ('HELD', 'CONFIRMED'))
);

CREATE INDEX seat_allocation_booking_idx ON seat_allocation (booking_id);
CREATE INDEX seat_allocation_hold_expiry_idx ON seat_allocation (expires_at) WHERE status = 'HELD';
