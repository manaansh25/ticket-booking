CREATE TABLE app_user (
    id              bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    email           varchar(254) NOT NULL,
    password_hash   varchar(100) NOT NULL,
    full_name       varchar(100) NOT NULL,
    phone           varchar(20),
    role            varchar(20)  NOT NULL CHECK (role IN ('USER', 'ADMIN')),
    status          varchar(20)  NOT NULL CHECK (status IN ('ACTIVE', 'LOCKED', 'DISABLED')),
    tatkal_verified boolean      NOT NULL DEFAULT false,
    version         integer      NOT NULL DEFAULT 0,
    created_at      timestamptz  NOT NULL,
    updated_at      timestamptz  NOT NULL
);

-- Case-insensitive uniqueness, enforced by the database so concurrent sign-ups cannot duplicate.
CREATE UNIQUE INDEX app_user_email_uk ON app_user (lower(email));

CREATE TABLE refresh_token (
    id             bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id        bigint      NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    token_hash     varchar(64) NOT NULL UNIQUE,   -- SHA-256 of the token; the token itself is never stored
    family_id      uuid        NOT NULL,          -- all rotations descending from one sign-in
    expires_at     timestamptz NOT NULL,
    revoked_at     timestamptz,
    replaced_by_id bigint      REFERENCES refresh_token (id) ON DELETE SET NULL,
    created_at     timestamptz NOT NULL
);

CREATE INDEX refresh_token_user_idx   ON refresh_token (user_id);
CREATE INDEX refresh_token_family_idx ON refresh_token (family_id);
