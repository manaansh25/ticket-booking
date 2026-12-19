-- Tatkal booking rules per class group (simulation settings, editable by administrators).
-- Tatkal opens a number of days before the date the train leaves its ORIGIN station, at a set
-- time in India, and is booked with automatic allocation only from Tatkal-quota seats.

CREATE TABLE tatkal_policy (
    class_group                varchar(6)  PRIMARY KEY CHECK (class_group IN ('AC', 'NON_AC')),
    opens_days_before          smallint    NOT NULL CHECK (opens_days_before BETWEEN 0 AND 10),
    opens_at_time              time        NOT NULL,              -- India time
    max_passengers             smallint    NOT NULL CHECK (max_passengers BETWEEN 1 AND 6),
    requires_verified_user     boolean     NOT NULL,              -- only accounts marked tatkal_verified
    refund_on_confirmed_cancel boolean     NOT NULL,              -- used by cancellations (Phase 9)
    active                     boolean     NOT NULL,
    version                    integer     NOT NULL DEFAULT 0,
    updated_at                 timestamptz NOT NULL
);

INSERT INTO tatkal_policy (class_group, opens_days_before, opens_at_time, max_passengers, requires_verified_user,
                           refund_on_confirmed_cancel, active, updated_at)
VALUES ('AC',     1, '10:00', 4, false, false, true, now()),
       ('NON_AC', 1, '11:00', 4, false, false, true, now());
