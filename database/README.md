# Database (task 2.2, KAN-12)

- `schema.sql`: the accounts, api_keys, key_pairs and audit_logs tables from the RRD ER diagram, and the
  request_counts table of the rate limits (KAN-58). The header of the file lists where it differs from the diagram
  and why.
- `seed.sql`: demo data (two made-up teams). Key pairs are created through the API instead, because their
  private keys must be encrypted with your own `MASTER_KEY`.

Both scripts are tested on PostgreSQL 16, and the backend tests build their H2 database from the same two files.

Run them once against the local `quantumlock` database created in the main README, for example:

```
psql -h localhost -U quantumlock -d quantumlock -f database/schema.sql
psql -h localhost -U quantumlock -d quantumlock -f database/seed.sql
```

The backend does not create tables itself (`spring.jpa.hibernate.ddl-auto: none`), so these scripts are the single source of the schema.
To start over, drop and recreate the database, then run both scripts again.

## Upgrades

A database created from an older `schema.sql` is brought up to date with the scripts in `upgrades/`, in number order.
Each one is safe to run more than once and changes nothing on a database that already has it. Run them as the
PostgreSQL admin user (or the database owner):

```
psql -h localhost -U postgres -d quantumlock -v ON_ERROR_STOP=1 -f database/upgrades/001-revoke-action.sql
psql -h localhost -U postgres -d quantumlock -v ON_ERROR_STOP=1 -f database/upgrades/002-request-counts.sql
```

| Script | Needed by databases created before | What it does |
|---|---|---|
| `001-revoke-action.sql` | Nov 23, 2026 (KAN-30) | lets the audit log record key revocations (`revoke`) |
| `002-request-counts.sql` | Dec 7, 2026 (KAN-58) | adds the `request_counts` table, where the rate limits are counted |

Without 001, revoking a key pair fails with 500 `operation_failed` and changes nothing. Everything else keeps working.
Without 002 the backend does not start: it stops with a message that names the script. A database made by
`demo/setup` can also be made new instead, with `demo/remove` and then `demo/setup` (this deletes its key pairs and
API keys).

Security rules for these scripts (details in [SECURITY.md](../SECURITY.md)):

- `seed.sql` holds made-up demo data only. Never real API keys, real private keys or real people.
- `api_keys` stores a hash of each API key, never the key itself.
- `key_pairs` stores private keys encrypted, never as plain bytes.
