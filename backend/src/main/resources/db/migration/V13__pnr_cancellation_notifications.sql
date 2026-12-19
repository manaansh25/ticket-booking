-- PNR numbers, cancellations (full or per passenger) with their refunds, RAC/WL promotion, and
-- notifications (in-app, plus a SIMULATED email log: nothing is ever sent).

-- ---- PNR -------------------------------------------------------------------------------------
-- Ten random digits, given when the booking is confirmed. Bookings confirmed before this
-- migration get one now, so that every confirmed booking has a PNR.
UPDATE booking SET pnr = (1000000000 + floor(random() * 9000000000))::bigint::text
WHERE pnr IS NULL AND status IN ('CONFIRMED', 'PARTIALLY_CANCELLED', 'CANCELLED');

ALTER TABLE booking
    ADD CONSTRAINT booking_pnr_format CHECK (pnr IS NULL OR pnr ~ '^[1-9][0-9]{9}$'),
    ADD CONSTRAINT booking_pnr_when_confirmed
        CHECK (status NOT IN ('CONFIRMED', 'PARTIALLY_CANCELLED', 'CANCELLED') OR pnr IS NOT NULL);

-- ---- promotion -------------------------------------------------------------------------------
-- An RAC passenger moved to a confirmed berth leaves their RAC place as PROMOTED.
ALTER TABLE seat_allocation DROP CONSTRAINT seat_allocation_status_check;
ALTER TABLE seat_allocation ADD CONSTRAINT seat_allocation_status_check
    CHECK (status IN ('HELD', 'CONFIRMED', 'RELEASED', 'EXPIRED', 'CANCELLED', 'PROMOTED'));

-- ---- cancellations ---------------------------------------------------------------------------
CREATE TABLE cancellation (
    id                     bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    public_ref             uuid          NOT NULL UNIQUE,
    booking_id             bigint        NOT NULL REFERENCES booking (id),
    requested_by           bigint        REFERENCES app_user (id),
    hours_before_departure numeric(8,2)  NOT NULL,
    fare_total             numeric(12,2) NOT NULL CHECK (fare_total >= 0),
    charge_total           numeric(12,2) NOT NULL CHECK (charge_total >= 0),
    refund_total           numeric(12,2) NOT NULL CHECK (refund_total >= 0),
    created_at             timestamptz   NOT NULL,
    CHECK (refund_total = fare_total - charge_total)
);

CREATE INDEX cancellation_booking_idx ON cancellation (booking_id);

-- A passenger is cancelled at most once (unique), with the charge worked out for them.
CREATE TABLE cancellation_passenger (
    cancellation_id      bigint        NOT NULL REFERENCES cancellation (id),
    booking_passenger_id bigint        NOT NULL UNIQUE REFERENCES booking_passenger (id),
    status_before        varchar(3)    NOT NULL CHECK (status_before IN ('CNF', 'RAC', 'WL')),
    fare                 numeric(12,2) NOT NULL CHECK (fare >= 0),
    charge               numeric(12,2) NOT NULL CHECK (charge >= 0),
    refund               numeric(12,2) NOT NULL CHECK (refund >= 0),
    rule                 varchar(40)   NOT NULL,
    PRIMARY KEY (cancellation_id, booking_passenger_id),
    CHECK (refund = fare - charge)
);

-- A cancellation is refunded at most once.
ALTER TABLE refund
    ADD COLUMN cancellation_id bigint REFERENCES cancellation (id),
    ADD CONSTRAINT refund_cancellation_link CHECK ((reason = 'CANCELLATION') = (cancellation_id IS NOT NULL));
CREATE UNIQUE INDEX refund_one_per_cancellation ON refund (cancellation_id) WHERE cancellation_id IS NOT NULL;

-- ---- notifications ---------------------------------------------------------------------------
CREATE TABLE notification (
    id          bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id     bigint        NOT NULL REFERENCES app_user (id),
    kind        varchar(30)   NOT NULL,
    title       varchar(120)  NOT NULL,
    body        varchar(1000) NOT NULL,
    booking_ref uuid,
    created_at  timestamptz   NOT NULL,
    read_at     timestamptz
);

CREATE INDEX notification_user_idx ON notification (user_id, created_at DESC, id DESC);
CREATE INDEX notification_unread_idx ON notification (user_id) WHERE read_at IS NULL;

-- SIMULATED email: what would have been sent is written here instead.
CREATE TABLE email_log (
    id              bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    notification_id bigint        NOT NULL REFERENCES notification (id),
    to_address      varchar(254)  NOT NULL,
    subject         varchar(150)  NOT NULL,
    body            varchar(2000) NOT NULL,
    created_at      timestamptz   NOT NULL
);

CREATE INDEX email_log_notification_idx ON email_log (notification_id);
