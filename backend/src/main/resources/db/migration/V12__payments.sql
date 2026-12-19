-- Payments, gateway callbacks and refunds, plus the tables of the SIMULATED payment gateway.
-- No real payment is ever made: the gateway is a stand-in that behaves like an external one
-- (asynchronous, signed, possibly duplicated or missing callbacks).

-- ---- our side ------------------------------------------------------------------------------

CREATE TABLE payment (
    id                 bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    public_ref         uuid          NOT NULL UNIQUE,
    booking_id         bigint        NOT NULL REFERENCES booking (id),
    user_id            bigint        NOT NULL REFERENCES app_user (id),
    amount             numeric(12,2) NOT NULL CHECK (amount > 0),
    currency           char(3)       NOT NULL DEFAULT 'INR',
    status             varchar(12)   NOT NULL CHECK (status IN ('INITIATED', 'PENDING', 'SUCCESS', 'FAILED', 'TIMED_OUT')),
    gateway_session_id uuid          UNIQUE,
    confirmed_booking  boolean       NOT NULL DEFAULT false,   -- this payment is the one that confirmed the booking
    created_at         timestamptz   NOT NULL,
    updated_at         timestamptz   NOT NULL,
    completed_at       timestamptz
);

-- A booking is confirmed by one payment at most (any other money taken is refunded), and only one
-- attempt is open at a time.
ALTER TABLE payment ADD CONSTRAINT payment_confirmed_needs_success CHECK (NOT confirmed_booking OR status = 'SUCCESS');
CREATE UNIQUE INDEX payment_one_confirming_per_booking ON payment (booking_id) WHERE confirmed_booking;
CREATE UNIQUE INDEX payment_one_open_per_booking ON payment (booking_id) WHERE status IN ('INITIATED', 'PENDING');
CREATE INDEX payment_open_idx ON payment (updated_at) WHERE status IN ('INITIATED', 'PENDING');
CREATE INDEX payment_booking_idx ON payment (booking_id);

-- Every callback we accept, once: a repeated event id is recognised and ignored.
CREATE TABLE payment_callback_event (
    id                 bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    gateway_event_id   varchar(80) NOT NULL UNIQUE,
    gateway_session_id uuid        NOT NULL,
    status             varchar(12) NOT NULL,
    payload            jsonb       NOT NULL,
    outcome            varchar(40),          -- what we did with it, for investigation
    received_at        timestamptz NOT NULL
);

CREATE TABLE refund (
    id                bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    public_ref        uuid          NOT NULL UNIQUE,
    booking_id        bigint        NOT NULL REFERENCES booking (id),
    payment_id        bigint        NOT NULL REFERENCES payment (id),
    amount            numeric(12,2) NOT NULL CHECK (amount > 0),
    reason            varchar(30)   NOT NULL CHECK (reason IN ('PAYMENT_AFTER_EXPIRY', 'CANCELLATION')),
    status            varchar(10)   NOT NULL CHECK (status IN ('PENDING', 'PROCESSED', 'FAILED')),
    attempts          integer       NOT NULL DEFAULT 0,
    gateway_refund_id uuid,
    created_at        timestamptz   NOT NULL,
    processed_at      timestamptz,
    CHECK ((status = 'PROCESSED') = (gateway_refund_id IS NOT NULL))
);

-- A late payment is refunded exactly once.
CREATE UNIQUE INDEX refund_one_late_payment_refund ON refund (payment_id) WHERE reason = 'PAYMENT_AFTER_EXPIRY';
CREATE INDEX refund_booking_idx ON refund (booking_id);
CREATE INDEX refund_pending_idx ON refund (created_at) WHERE status = 'PENDING';

-- ---- the simulated gateway's own tables (it would be another company's system) ---------------

CREATE TABLE gateway_session (
    id            uuid          PRIMARY KEY,
    merchant_ref  varchar(64)   NOT NULL UNIQUE,
    amount        numeric(12,2) NOT NULL,
    currency      char(3)       NOT NULL,
    status        varchar(12)   NOT NULL CHECK (status IN ('CREATED', 'PENDING', 'SUCCESS', 'FAILED', 'TIMED_OUT')),
    callback_url  varchar(300)  NOT NULL,
    created_at    timestamptz   NOT NULL,
    updated_at    timestamptz   NOT NULL
);

CREATE TABLE gateway_refund (
    id           uuid          PRIMARY KEY,
    merchant_ref varchar(64)   NOT NULL UNIQUE,   -- the merchant's refund reference: a retried request is not paid twice
    session_id   uuid          NOT NULL REFERENCES gateway_session (id),
    amount     numeric(12,2) NOT NULL,
    created_at timestamptz   NOT NULL
);
