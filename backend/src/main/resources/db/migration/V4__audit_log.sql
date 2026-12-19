-- Who changed what, and when. Written in the same transaction as the change it records.
CREATE TABLE audit_log (
    id           bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    actor_id     bigint REFERENCES app_user (id),   -- NULL for system actions such as scheduled jobs
    action       varchar(60) NOT NULL,              -- e.g. STATION_UPDATED
    entity_type  varchar(60) NOT NULL,              -- e.g. STATION
    entity_id    varchar(64) NOT NULL,
    before_state jsonb,                             -- NULL when the entity was created
    after_state  jsonb,                             -- NULL when the entity was deleted
    request_id   varchar(64),                       -- matches the X-Request-Id in the application log
    ip_address   varchar(45),
    created_at   timestamptz NOT NULL
);

CREATE INDEX audit_log_entity_idx  ON audit_log (entity_type, entity_id, created_at DESC);
CREATE INDEX audit_log_actor_idx   ON audit_log (actor_id, created_at DESC);
CREATE INDEX audit_log_created_idx ON audit_log (created_at DESC);

-- Append-only: history that can be edited is not an audit trail. This holds even for
-- a bug in the application or someone connected with the application's own account.
CREATE FUNCTION audit_log_is_append_only() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'audit_log is append-only' USING ERRCODE = 'integrity_constraint_violation';
END;
$$;

CREATE TRIGGER audit_log_no_change
    BEFORE UPDATE OR DELETE ON audit_log
    FOR EACH ROW EXECUTE FUNCTION audit_log_is_append_only();

CREATE TRIGGER audit_log_no_truncate
    BEFORE TRUNCATE ON audit_log
    FOR EACH STATEMENT EXECUTE FUNCTION audit_log_is_append_only();
