-- Where a timetable came from, and which parts of it are not taken directly from that source.
-- The application shows these flags to users so estimates are never presented as fact.
ALTER TABLE route_version
    ADD COLUMN source_id            bigint REFERENCES data_source (id),
    ADD COLUMN distances_estimated  boolean NOT NULL DEFAULT false,
    ADD COLUMN running_days_assumed boolean NOT NULL DEFAULT false;

-- An import of a whole dataset (stations, trains and timetables together).
ALTER TABLE import_job DROP CONSTRAINT import_job_kind_check;
ALTER TABLE import_job ADD CONSTRAINT import_job_kind_check
    CHECK (kind IN ('STATIONS', 'TRAINS', 'ROUTES', 'FULL'));
