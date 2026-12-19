-- RAC and waiting list (simulated rules, see docs/ARCHITECTURE.md section 11).
--
-- A passenger's status at booking (booked_status) is kept for the ticket; their current status
-- (status) moves on as cancellations promote them. RAC passengers share a side lower berth
-- (seat_allocation slots 1 and 2); waiting-list passengers have no seat, only a number.

ALTER TABLE booking_passenger
    ADD COLUMN booked_status varchar(3),
    ADD COLUMN rac_no        integer CHECK (rac_no >= 1),
    ADD COLUMN wl_no         integer CHECK (wl_no >= 1);

UPDATE booking_passenger SET booked_status = status;

ALTER TABLE booking_passenger
    ALTER COLUMN booked_status SET NOT NULL,
    ADD CONSTRAINT booking_passenger_booked_status_check CHECK (booked_status IN ('CNF', 'RAC', 'WL')),
    ADD CONSTRAINT booking_passenger_rac_number CHECK ((booked_status = 'RAC') = (rac_no IS NOT NULL)),
    ADD CONSTRAINT booking_passenger_wl_number CHECK ((booked_status = 'WL') = (wl_no IS NOT NULL)),
    -- Confirmed and RAC passengers have a berth; waiting-list passengers do not.
    ADD CONSTRAINT booking_passenger_seat_when_seated CHECK (status NOT IN ('CNF', 'RAC') OR (coach_code IS NOT NULL AND seat_no IS NOT NULL)),
    ADD CONSTRAINT booking_passenger_no_seat_when_waiting CHECK (status <> 'WL' OR (coach_code IS NULL AND seat_no IS NULL));

-- One queue per run, class and quota. A waiting-list number is given once and never reused; a
-- passenger's current position is their rank among entries still WAITING.
CREATE TABLE waitlist_entry (
    id                   bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    run_id               bigint      NOT NULL REFERENCES train_run (id),
    travel_class         varchar(3)  NOT NULL REFERENCES travel_class (code),
    quota                varchar(10) NOT NULL CHECK (quota IN ('GENERAL', 'TATKAL')),
    from_seq             smallint    NOT NULL,
    to_seq               smallint    NOT NULL,
    booking_id           bigint      NOT NULL,
    booking_passenger_id bigint      NOT NULL UNIQUE,
    wl_no                integer     NOT NULL CHECK (wl_no >= 1),
    status               varchar(10) NOT NULL CHECK (status IN ('WAITING', 'PROMOTED', 'CANCELLED', 'EXPIRED')),
    created_at           timestamptz NOT NULL,
    updated_at           timestamptz NOT NULL,
    -- The entry covers exactly its booking's run and journey, for one of its passengers.
    FOREIGN KEY (booking_id, run_id, from_seq, to_seq) REFERENCES booking (id, run_id, from_seq, to_seq),
    FOREIGN KEY (booking_passenger_id, booking_id) REFERENCES booking_passenger (id, booking_id),
    UNIQUE (run_id, travel_class, quota, wl_no)
);

CREATE INDEX waitlist_entry_queue_idx ON waitlist_entry (run_id, travel_class, quota, status, wl_no);
CREATE INDEX waitlist_entry_booking_idx ON waitlist_entry (booking_id);
