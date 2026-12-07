-- Upgrade 002 (KAN-58): adds the request_counts table, where the rate limits are now counted, to a database created
-- before Dec 7, 2026. Databases created from the current schema.sql already have it; running this on them changes
-- nothing. Safe to run more than once. Run it as the user that owns the tables or as postgres, for example:
--     psql -h 127.0.0.1 -U postgres -d quantumlock -v ON_ERROR_STOP=1 -f database/upgrades/002-request-counts.sql

BEGIN;

-- No "already exists, skipping" notice on a database that has the table.
SET LOCAL client_min_messages = warning;

CREATE TABLE IF NOT EXISTS request_counts (
    account_id    UUID     NOT NULL REFERENCES accounts (account_id),
    slot_seconds  INTEGER  NOT NULL CHECK (slot_seconds IN (1, 3600)),
    slot          BIGINT   NOT NULL,
    requests      INTEGER  NOT NULL CHECK (requests > 0),
    PRIMARY KEY (account_id, slot_seconds, slot)
);

-- Run as postgres, the new table would belong to postgres and the backend's own user could not use it. It gets the
-- owner of the accounts table, the same as every other table.
DO $$
DECLARE
    table_owner name;
BEGIN
    SELECT tableowner INTO STRICT table_owner
      FROM pg_tables WHERE schemaname = current_schema() AND tablename = 'accounts';
    EXECUTE format('ALTER TABLE request_counts OWNER TO %I', table_owner);
END
$$;

COMMIT;
