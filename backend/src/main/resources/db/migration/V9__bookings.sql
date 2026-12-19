-- Bookings, their passengers and status history, plus idempotency records for safe retries.

CREATE TABLE booking (
    id                     bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    public_ref             uuid         NOT NULL UNIQUE,     -- what users and URLs see; ids are never exposed
    pnr                    char(10)     UNIQUE,              -- assigned on confirmation (Phase 9)
    user_id                bigint       NOT NULL REFERENCES app_user (id),
    run_id                 bigint       NOT NULL REFERENCES train_run (id),
    from_seq               smallint     NOT NULL CHECK (from_seq >= 0),
    to_seq                 smallint     NOT NULL,
    boarding_station_id    bigint       NOT NULL REFERENCES station (id),
    destination_station_id bigint       NOT NULL REFERENCES station (id),
    -- A snapshot for display and tickets; the run's timetable is frozen, so it cannot go stale.
    train_number           varchar(5)   NOT NULL,
    train_name             varchar(100) NOT NULL,
    boarding_code          varchar(8)   NOT NULL,
    boarding_name          varchar(100) NOT NULL,
    destination_code       varchar(8)   NOT NULL,
    destination_name       varchar(100) NOT NULL,
    departure_at           timestamp    NOT NULL,            -- local station time (India)
    arrival_at             timestamp    NOT NULL,
    journey_date           date         NOT NULL,            -- the date at the boarding station
    travel_class           varchar(3)   NOT NULL REFERENCES travel_class (code),
    quota                  varchar(10)  NOT NULL CHECK (quota IN ('GENERAL', 'TATKAL')),
    allocation_mode        varchar(6)   NOT NULL CHECK (allocation_mode IN ('MANUAL', 'AUTO')),
    status                 varchar(20)  NOT NULL CHECK (status IN ('LOCKED', 'PAYMENT_PENDING', 'CONFIRMED',
                               'PAYMENT_FAILED', 'EXPIRED', 'CANCELLED', 'PARTIALLY_CANCELLED')),
    hold_expires_at        timestamptz,
    fare_total             numeric(12,2) NOT NULL CHECK (fare_total >= 0),
    fare_breakdown         jsonb        NOT NULL,            -- the quote as computed when the seats were held
    version                integer      NOT NULL DEFAULT 0,
    created_at             timestamptz  NOT NULL,
    updated_at             timestamptz  NOT NULL,
    confirmed_at           timestamptz,
    cancelled_at           timestamptz,
    CHECK (from_seq < to_seq),
    CHECK (status NOT IN ('LOCKED', 'PAYMENT_PENDING') OR hold_expires_at IS NOT NULL),
    UNIQUE (id, run_id, from_seq, to_seq)   -- lets seat_allocation prove it covers exactly this journey
);

CREATE INDEX booking_user_idx ON booking (user_id, created_at DESC);
CREATE INDEX booking_open_holds_idx ON booking (hold_expires_at) WHERE status IN ('LOCKED', 'PAYMENT_PENDING');

CREATE TABLE booking_passenger (
    id               bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    booking_id       bigint        NOT NULL REFERENCES booking (id) ON DELETE CASCADE,
    ordinal          smallint      NOT NULL CHECK (ordinal BETWEEN 1 AND 6),
    name             varchar(60)   NOT NULL CHECK (btrim(name) <> ''),
    age              smallint      NOT NULL CHECK (age BETWEEN 5 AND 125),   -- under 5 travel free without a seat
    gender           char(1)       NOT NULL CHECK (gender IN ('M', 'F', 'T')),
    berth_preference varchar(2)    CHECK (berth_preference IN ('LB', 'MB', 'UB', 'SL', 'SU', 'WS', 'MS', 'AS')),
    status           varchar(3)    NOT NULL CHECK (status IN ('CNF', 'RAC', 'WL', 'CAN')),
    coach_code       varchar(5),
    seat_no          smallint,
    berth_type       varchar(2),
    fare             numeric(12,2) NOT NULL CHECK (fare >= 0),
    UNIQUE (booking_id, ordinal),
    UNIQUE (id, booking_id)
);

CREATE TABLE booking_status_history (
    id          bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    booking_id  bigint      NOT NULL REFERENCES booking (id) ON DELETE CASCADE,
    from_status varchar(20),
    to_status   varchar(20) NOT NULL,
    reason      varchar(60) NOT NULL,
    actor_id    bigint REFERENCES app_user (id),
    at          timestamptz NOT NULL
);

CREATE INDEX booking_status_history_booking_idx ON booking_status_history (booking_id, at);

-- Every allocation of a booking covers exactly the booking's run and journey, and belongs to one of
-- its passengers; a passenger holds at most one active seat.
ALTER TABLE seat_allocation
    ADD CONSTRAINT seat_allocation_booking_fk
        FOREIGN KEY (booking_id, run_id, from_seq, to_seq) REFERENCES booking (id, run_id, from_seq, to_seq),
    ADD CONSTRAINT seat_allocation_passenger_fk
        FOREIGN KEY (booking_passenger_id, booking_id) REFERENCES booking_passenger (id, booking_id),
    ADD CONSTRAINT seat_allocation_booking_pair CHECK ((booking_id IS NULL) = (booking_passenger_id IS NULL));

CREATE UNIQUE INDEX seat_allocation_one_active_per_passenger
    ON seat_allocation (booking_passenger_id) WHERE status IN ('HELD', 'CONFIRMED');

-- A client retrying the same request with the same Idempotency-Key gets the first result back
-- instead of a second booking. The record is written in the same transaction as the result.
CREATE TABLE idempotency_record (
    id              bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id         bigint      NOT NULL REFERENCES app_user (id),
    operation       varchar(40) NOT NULL,
    idem_key        varchar(64) NOT NULL,
    request_hash    varchar(64) NOT NULL,          -- SHA-256 of the request body
    status          varchar(12) NOT NULL CHECK (status IN ('IN_PROGRESS', 'COMPLETED')),
    response_status smallint,
    response_body   jsonb,
    created_at      timestamptz NOT NULL,
    expires_at      timestamptz NOT NULL,
    UNIQUE (user_id, operation, idem_key)
);

CREATE INDEX idempotency_record_expiry_idx ON idempotency_record (expires_at);
