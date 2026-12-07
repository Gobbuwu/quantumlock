# QuantumLock

A REST API, web dashboard and Java/Spring SDK that let small development teams use NIST post-quantum
cryptography (ML-KEM-1024 key exchange and ML-DSA-65 signatures) without cryptography expertise.

Capstone Prototype (INFO34049), group 269_09.

**Quickest start:** install the [prerequisites](#prerequisites), then [run the demo](#run-the-demo):

| | Once | Every time |
|---|---|---|
| **Windows** | double-click `demo\setup.cmd` | double-click `demo\start.cmd` |
| **macOS and Linux** | `demo/setup.sh` | `demo/start.sh` |

Then open http://127.0.0.1:4173 and paste the API key that setup gave you.

## Contents

- [Repository layout](#repository-layout)
- [Prerequisites](#prerequisites)
- [Run the demo](#run-the-demo) (setup, start, remove, options, [TLS on this computer](#tls-on-this-computer-optional))
- Set up by hand instead:
  - [1. Create the local database (once)](#1-create-the-local-database-once)
  - [2. Set the password and the master key (once)](#2-set-the-password-and-the-master-key-once)
  - [3. Run the backend](#3-run-the-backend) (API key, endpoints, settings, rate limits)
- [4. Run the tests](#4-run-the-tests) (including the [end-to-end test](#end-to-end-test-fresh-setup))
- [Versions](#versions)
- [Working together](#working-together)
- [AI use](#ai-use)

## Repository layout

| Folder | What | Role | Jira |
|---|---|---|---|
| `backend/` | Spring Boot REST API | Backend / API | KAN-11 (2.1), KAN-15 (3.2), KAN-17 (3.4) |
| `database/` | PostgreSQL schema and sample data | Data & Security | KAN-12 (2.2) |
| `dashboard/` | React dashboard | Frontend / Dashboard | KAN-13 (2.3) |
| `e2e/` | End-to-end test on a fresh setup | Testing | KAN-24 (6.3) |
| `sdk/` | Java client, Spring Boot starter and sample app ([sdk/README.md](sdk/README.md)) | Backend / API | KAN-21 (5.1) |
| `demo/` | Scripts that set up and start the whole demo on one computer | Demo | KAN-26 (7.1) |

## Prerequisites

| Need | Version | Get it |
|---|---|---|
| Git, to clone the repository (or download the ZIP from GitHub instead) | any | [git-scm.com](https://git-scm.com) |
| JDK | 21 or later. GitHub Actions tests with 21, and the Windows demo also ran on JDK 25 (Nov 23, 2026) | [Temurin](https://adoptium.net) |
| PostgreSQL, with the password of its administrator user `postgres` | 16 or later (the demo scripts need psql 16), tested with 16 | |
| Node.js, for the dashboard | 22 or later | [nodejs.org](https://nodejs.org) |

Maven does not need to be installed. The Maven Wrapper in `backend/` downloads the right version on the first run:
type `mvnw` on Windows or `./mvnw` on macOS and Linux wherever you would type `mvn`.

The demo scripts and `run-tests.cmd` find JDK 21 by themselves. When you type `mvnw` yourself, it uses the Java in
`JAVA_HOME`, or the one on the PATH when `JAVA_HOME` is not set. If `java -version` shows a version older than 21,
point `JAVA_HOME` at your JDK 21 folder first, for example in PowerShell:
`$env:JAVA_HOME = 'C:\Program Files\Eclipse Adoptium\<jdk-21 folder>'`.

> [!WARNING]
> The Windows PostgreSQL installer can leave the database listening on every network interface. QuantumLock itself
> listens on this computer only, but on a laptop that joins other networks, keep the database private too: set
> `listen_addresses = 'localhost'` in `postgresql.conf` (in the PostgreSQL `data` folder) and restart the PostgreSQL
> service, or make sure the firewall blocks port 5432.

## Run the demo

The scripts in `demo/` do steps 1 to 3 below in one go and start the dashboard as well. This is the quickest way to
show QuantumLock on a new computer.

| | Set up (once) | Start (every time) | Remove |
|---|---|---|---|
| **Windows** (double-click) | `demo\setup.cmd` | `demo\start.cmd` | `demo\remove.cmd` |
| **macOS and Linux** | `demo/setup.sh` | `demo/start.sh` | `demo/remove.sh` |

### Setup

Setup asks for the password of the PostgreSQL user `postgres` once. It then:

1. creates the database and user `quantumlock` with a random password
2. loads the tables and demo data
3. writes `backend/.env` with that password and a random `MASTER_KEY`
4. builds the backend
5. issues the first API key

It shows the key masked (`ql_test_...` and its last four characters), so a screenshot of the window does not
expose it:

| Press | What happens |
|---|---|
| **C** | copies the key (Windows keeps this copy out of clipboard history) |
| **S** | shows the key |
| **Enter** | finishes, which clears the clipboard again |

The key cannot be shown again later, so keep it somewhere safe. Setup needs a terminal window for this;
`--show-key` (`-ShowKey` on Windows) prints the key instead, for scripts whose output stays private. The database
password and `MASTER_KEY` are never shown, and `backend/.env` is readable by you only.

Setup never overwrites anything: it stops if `backend/.env`, the database or the user already exists. If a step
fails, it removes what it had created, so it can simply be run again.

### Start

Start builds the backend and the dashboard when needed, starts both and prints the address.

1. Open http://127.0.0.1:4173, paste the API key and generate a key pair.
2. Press Ctrl+C to stop both. On Windows the window may then ask "Terminate batch job (Y/N)?": both answers are
   fine, the demo has already stopped.

Both listen on this computer only, and the dashboard is the production build with its content security policy.

### Remove

`demo\remove.cmd` (or `demo/remove.sh`) deletes the database, its user and `backend/.env` again, after you type
the database name. Every key pair stored in it is lost. It only removes a database that setup created: the settings
file must name that database and user, so a database set up by hand (steps 1 to 3) is never touched.

Stop the demo first (Ctrl+C in its window): the database cannot be removed while the backend is connected to it.

To remove a database set up by hand, run this as the PostgreSQL admin user, then delete `backend/.env` yourself.
Every key pair stored in it is lost. On Windows `psql` is in `C:\Program Files\PostgreSQL\<version>\bin` when it is
not on the PATH.

```bash
psql -h 127.0.0.1 -U postgres -d postgres -c "DROP DATABASE quantumlock;" -c "DROP ROLE quantumlock;"
```

### Options

Options, for example to keep a second demo next to your own setup:

| Option | Windows | macOS and Linux |
|---|---|---|
| Database name | `-DbName <name>` | `--db-name <name>` |
| Settings file | `-EnvFile <path>` | `--env-file <path>` |
| Print the API key instead of masking it | `-ShowKey` | `--show-key` |
| Run over TLS (setup only, see [below](#tls-on-this-computer-optional)) | `-Tls` | `--tls` |

The administrator connection can be changed with the usual `PGHOST`, `PGPORT`, `PGUSER` and `PGPASSWORD` variables.
With PostgreSQL from Homebrew on a Mac (`brew install postgresql@16`), the administrator is your macOS user, not
`postgres`, and needs no password: run `PGUSER="$USER" PGREQUIREAUTH=none demo/setup.sh`, and the same for
`demo/remove.sh`. Without a password the scripts cannot check that they reach the real server, and any account on
the Mac can open the database, so setting a password (SCRAM, the PostgreSQL default) is safer.
GitHub Actions runs the scripts on Linux and macOS (with the bash 3.2 that comes with macOS) on every pull request
that touches them (`.github/workflows/demo.yml`).

### TLS on this computer (optional)

By default the API and the dashboard speak plain HTTP, on this computer only. `demo/setup.sh --tls`
(`demo\setup.cmd -Tls` on Windows) sets the demo up to speak HTTPS only instead (KAN-59). It is a choice made at
setup: the default is unchanged, and an existing setup stays as it is.

What setup adds with `--tls`:

- The backend makes its own private key and certificate (`new-tls-certificate`). No certificate authority is
  involved: the certificate is for `localhost`, `127.0.0.1` and `::1` only and cannot sign other certificates.
- The two go into `backend/.env.tls-key.pem` and `backend/.env.tls-cert.pem`, readable by you only and never shown.
  `backend/.env` gets `TLS_ENABLED=true` and the two paths. `demo/remove` deletes both files again.

What start then does:

- The backend and the dashboard answer over `https://` only, with TLS 1.3 only. Plain HTTP gets no answer.
- The dashboard and the start script trust exactly that certificate when they talk to the backend, and no
  certificate authority. A program that takes a port and poses as the backend gets nothing from them.
- It prints `https://127.0.0.1:4173` and the certificate's SHA-256 fingerprint.

Your browser has never seen this certificate, so it warns ("not private", "not secure"). Open the certificate the
browser shows on that page, compare its SHA-256 fingerprint with the one start printed and continue only if they are
the same. A browser that is let past the warning without that check still encrypts, but no longer proves who answers.

Other clients are given the certificate file:

```bash
curl --cacert backend/.env.tls-cert.pem https://127.0.0.1:8080/api/v1/health
```

The Java SDK takes it as `trustedCertificate` (see [sdk/README.md](sdk/README.md#tls-with-the-backends-own-certificate)).
Never share the private key file, and never commit either file (git ignores both).

<details>
<summary><b>More about TLS: checks, limits, adding the certificate to a browser, doing it by hand</b></summary>

**Checked on every pull request** (Linux and macOS, `demo.yml` and `e2e.yml`): the demo scripts (bash and PowerShell)
and the whole end-to-end test run a second time with TLS. A real browser, the SDK's sample app and curl each trust
only the new certificate, and plain HTTP, TLS 1.2, a client that trusts the usual certificate authorities and a client
that trusts another certificate from the same command all get nothing.

**Unverified:** TLS mode has not been run on a real Windows computer yet. GitHub Actions runs the PowerShell scripts
with PowerShell 7 on Linux and macOS only. Do a dry run before relying on it there.

**Limits:**

- The certificate proves which program answers, not more. Any program running as you can read the key file, as it
  can read `backend/.env`.
- The certificate is valid for 397 days. After that, make a new one (by hand as below, or `demo/remove` and
  `demo/setup --tls`, which also empties the database).
- It is for this computer only. Reaching the API from another computer needs more than TLS, see
  [SECURITY.md](SECURITY.md#before-the-api-is-reachable-from-another-computer).
- The API sends no `Strict-Transport-Security` header, on purpose: it would make the browser refuse plain
  `http://localhost` on every port, also for other programs on this computer.

**Adding the certificate to a browser's trusted certificates** removes the warning for good. These commands are
from the vendors' documentation and have not been tried for this project (unverified). Chrome reads certificates
that a user adds to the Windows "Trusted Root Certification Authorities" store of the current user, and macOS
keychain certificates set to "Always Trust"
([Chrome Root Store FAQ](https://chromium.googlesource.com/chromium/src/+/main/net/data/ssl/chrome_root_store/faq.md)).

```
certutil -user -addstore Root backend\.env.tls-cert.pem                    (Windows; undo: certutil -user -delstore Root "QuantumLock on this computer")
security add-trusted-cert -r trustRoot -p ssl -k ~/Library/Keychains/login.keychain-db backend/.env.tls-cert.pem    (macOS; undo in Keychain Access)
```

Sources: [certutil](https://learn.microsoft.com/windows-server/administration/windows-commands/certutil),
[security(1)](https://opensource.apple.com/source/Security/Security-57336.1.9/SecurityTool/security.1.auto.html).
Remove the certificate from the store again when you remove the demo.

**By hand** (macOS and Linux), for a backend set up with steps 1 to 3. Build the backend first (`./mvnw package` in
`backend/`), then:

```bash
cd backend
(umask 077 && java -jar target/quantumlock-backend-*.jar new-tls-certificate > tls.pem \
  && sed -n '/BEGIN PRIVATE KEY/,/END PRIVATE KEY/p' tls.pem > .env.tls-key.pem \
  && sed -n '/BEGIN CERTIFICATE/,/END CERTIFICATE/p' tls.pem > .env.tls-cert.pem && rm tls.pem)
```

Add these three lines to `backend/.env` (full paths; on Windows written with `/`, as in `D:/quantumlock/backend/...`)
and restart the backend:

```
TLS_ENABLED=true
TLS_CERTIFICATE=/full/path/to/backend/.env.tls-cert.pem
TLS_PRIVATE_KEY=/full/path/to/backend/.env.tls-key.pem
```

For the dashboard, `vite.config.js` reads `QL_API_TARGET=https://127.0.0.1:8080`, `QL_API_CA` (the certificate
file) and, to serve the dashboard itself over HTTPS, `QL_TLS_CERTIFICATE` and `QL_TLS_PRIVATE_KEY`.

</details>

To set things up by hand instead, follow steps 1 to 3.

## 1. Create the local database (once)

Run as the PostgreSQL admin user (in a terminal, the "SQL Shell (psql)" app or the pgAdmin query tool).
Choose your own password and put it in place of `<your password>`:

```sql
CREATE USER quantumlock WITH PASSWORD '<your password>';
CREATE DATABASE quantumlock OWNER quantumlock;
```

Then create the tables and load the demo data, from the repository folder:

```bash
psql -h 127.0.0.1 -U quantumlock -d quantumlock -f database/schema.sql
psql -h 127.0.0.1 -U quantumlock -d quantumlock -f database/seed.sql
```

> [!NOTE]
> **Already have a database from before Dec 7, 2026?** Run the upgrade scripts once, as the PostgreSQL admin user.
> The first lets the audit log accept key revocations (KAN-30, for databases from before Nov 23). The second adds the
> table where the rate limits are counted (KAN-58): without it the backend stops at startup with a message that names
> the script. Both are safe to run again:
>
> ```bash
> psql -h 127.0.0.1 -U postgres -d quantumlock -v ON_ERROR_STOP=1 -f database/upgrades/001-revoke-action.sql
> psql -h 127.0.0.1 -U postgres -d quantumlock -v ON_ERROR_STOP=1 -f database/upgrades/002-request-counts.sql
> ```
>
> A database made by the demo setup can be made new instead: `demo/remove`, then `demo/setup` (this deletes its key
> pairs and API keys).

## 2. Set the password and the master key (once)

Copy `backend/.env.example` to `backend/.env` and fill in two values:

```
DB_PASSWORD=<your password>
MASTER_KEY=<32 random bytes, Base64>
```

`MASTER_KEY` encrypts every private key the backend stores. Create it on your own computer with one of these
commands and paste the output:

- Windows PowerShell: `$b = New-Object byte[] 32; [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($b); [Convert]::ToBase64String($b)`
- macOS or Linux: `openssl rand -base64 32`

> [!IMPORTANT]
> Keep a copy somewhere safe: if the master key is lost, the stored private keys can no longer be used.

`backend/.env` is ignored by git, so both values stay on your computer. Neither has a default: without them the
backend stops at startup with a message such as `Could not resolve placeholder 'MASTER_KEY'`.
Environment variables with the same names work too. The other settings are listed under
[Settings](#settings).

## 3. Run the backend

```bash
cd backend
./mvnw spring-boot:run        # Windows: mvnw spring-boot:run
```

Then open:

- Health check: http://127.0.0.1:8080/api/v1/health should return `"status": "UP"`, `"database": "UP"` and `"cryptoProvider": "UP"`
- API docs (Swagger UI): http://127.0.0.1:8080/swagger-ui.html, where you can try the [endpoints](#endpoints)

### First API key

Every endpoint except the health check needs an API key in the `X-API-Key` header. Issue the first key for the
demo team from `database/seed.sql` once (the backend does not need to be running):

```bash
cd backend
./mvnw spring-boot:run "-Dspring-boot.run.arguments=issue-api-key"     # Windows: mvnw spring-boot:run "-Dspring-boot.run.arguments=issue-api-key"
```

For another team, add its account id after a space (not a comma):
`"-Dspring-boot.run.arguments=issue-api-key <account id>"`.

The key (`ql_test_...`) is printed once and only its hash is stored, so copy it somewhere safe and never commit it.
In Swagger UI click **Authorize** and paste it. With a key you can also create more keys (`POST /api/v1/api-keys`),
list them (`GET /api/v1/api-keys`) and revoke one (`DELETE /api/v1/api-keys/{apiKeyId}`). A team can have at most
10 keys that are not revoked (`API_KEYS_MAX_ACTIVE`); revoke one to make room for another. A team can also create
at most 20 keys in any 24 hours (`API_KEYS_MAX_CREATED_PER_DAY`), revoked or not.

If a key was stolen, revoke all of the team's keys without the API, then issue a new one (the backend does not need
to be running, and the account id can follow after a space as above):

```bash
./mvnw spring-boot:run "-Dspring-boot.run.arguments=revoke-api-keys"
```

### Endpoints

| Endpoint | What it does |
|---|---|
| `POST /api/v1/keys/generate` | Makes a key pair: `{"algorithm": "ML-KEM-1024"}` or `{"algorithm": "ML-DSA-65"}` |
| `GET /api/v1/keys` and `GET /api/v1/keys/{keyPairId}` | Lists your team's key pairs one page at a time, or reads one |
| `POST /api/v1/keys/{keyPairId}/encapsulate` | ML-KEM-1024: returns a fresh `sharedSecret` and its `ciphertext` |
| `POST /api/v1/keys/{keyPairId}/decapsulate` | ML-KEM-1024: returns the `sharedSecret` from a `ciphertext` |
| `POST /api/v1/keys/{keyPairId}/sign` | ML-DSA-65: returns a `signature` for a message |
| `POST /api/v1/keys/{keyPairId}/verify` | ML-DSA-65: returns `{"valid": true}` or `{"valid": false}` |
| `POST /api/v1/keys/{keyPairId}/rotate` | Replaces a key pair; the old one keeps a grace period |
| `GET /api/v1/rotation-settings` | This server's default and longest grace period, in days |
| `POST /api/v1/keys/{keyPairId}/revoke` | Stops a key pair for good |
| `GET /api/v1/audit-logs` | Reads your team's audit log, newest first |
| `POST /api/v1/api-keys`, `GET /api/v1/api-keys` and `DELETE /api/v1/api-keys/{apiKeyId}` | Creates, lists and revokes API keys |

<details>
<summary><b>Endpoint details</b> (request bodies, sizes, grace period, audit log paging)</summary>

- `POST /api/v1/keys/generate` with `{"algorithm": "ML-KEM-1024"}` or `{"algorithm": "ML-DSA-65"}`
- `GET /api/v1/keys` lists your team's key pairs, newest first, one page at a time (KAN-45):
  `{"keyPairs": [...], "nextBefore": "..."}`. `limit` is 1 to 100 (default 50). When there are older key pairs,
  pass `nextBefore` as `before` to get the next page; on the last page it is `null`. Before KAN-45 the answer was a
  bare list. `GET /api/v1/keys/{keyPairId}` reads one key pair.
- `POST /api/v1/keys/{keyPairId}/encapsulate` (no body) returns a fresh `sharedSecret` and the `ciphertext` that
  carries it; `POST /api/v1/keys/{keyPairId}/decapsulate` with `{"ciphertext": "..."}` returns the same
  `sharedSecret`. ML-KEM-1024 key pairs only. A sender can also encapsulate with the public key on their own
  computer and send only the ciphertext. The `sharedSecret` is the 32-byte FIPS 203 output K with no extra key
  derivation, so it matches what any other FIPS 203 ML-KEM library computes.
- `POST /api/v1/keys/{keyPairId}/sign` with `{"message": "...", "context": "..."}` returns a 3309-byte
  `signature`; `POST /api/v1/keys/{keyPairId}/verify` with `{"message": "...", "signature": "...", "context": "..."}`
  returns `{"valid": true}` or `{"valid": false}`. ML-DSA-65 key pairs only (FIPS 204). All values are Base64. The
  message is 1 byte to 32 KiB. The optional context string (at most 255 bytes) ties a signature to one purpose, such
  as "invoices": a signature only verifies with the same context. Anyone can also verify with the public key on
  their own computer, using any FIPS 204 library.
- `POST /api/v1/keys/{keyPairId}/rotate` with an optional `{"gracePeriodDays": 7}` makes a new key pair of the
  same algorithm and returns it. The old one becomes `rotated` and points to its replacement (`replacedBy`). Until
  its `gracePeriodEndsAt` it can still decapsulate and verify, so data made for it before can still be read, but it
  can no longer encapsulate, sign or be rotated again. The default grace period is 7 days and the most a caller may
  ask for is 90. Both can be changed in `backend/.env` (`ROTATION_GRACE_DAYS`, `ROTATION_MAX_GRACE_DAYS`, see
  `.env.example`). 0 ends the old key pair's use at once.
- `GET /api/v1/rotation-settings` returns `{"defaultGracePeriodDays": 7, "maxGracePeriodDays": 90}`: this server's
  two settings, so a client (the dashboard, the SDK's `rotationSettings()`) can show them and check a grace period
  before it sends one, instead of assuming 7 and 90.
- `POST /api/v1/keys/{keyPairId}/revoke` stops an active or rotated key pair for good. It cannot be undone, and
  the key pair stays in the list, marked `revoked`, for the record.
- `GET /api/v1/audit-logs` lists your team's audit log, newest first: every generate, encapsulate, decapsulate,
  sign, verify, rotate and revoke call, with its time, `success` or `failure`, the key pair and the API key used.
  Optional filters: `keyPairId`, `action` and `status` (`success` or `failure`). `limit` is 1 to 100 (default 50).
  When there are older rows the answer has a `nextBefore` value: pass it as `before` to get the next page. The log
  holds no messages, secrets or key material, and it can only be read, never changed through the API.
- `POST /api/v1/api-keys`, `GET /api/v1/api-keys` and `DELETE /api/v1/api-keys/{apiKeyId}` create, list and
  revoke your team's API keys. Creating a key answers 409 `{"error": "api_key_limit_reached"}` once the team has `API_KEYS_MAX_ACTIVE` keys
  that are not revoked (default 10), and 409 `{"error": "api_key_daily_limit_reached"}` once
  `API_KEYS_MAX_CREATED_PER_DAY` keys were created for it in the last 24 hours (default 20). The `issue-api-key`
  command skips both caps, because it is the way back in when every key is lost, and says so when the team is over
  the first.
- A team can store at most `KEY_PAIRS_MAX_PER_TEAM` key pairs (default 1000). Rotated and revoked key pairs count,
  because their rows stay for the audit log. At the cap, generating and rotating answer 409
  `{"error": "key_pair_limit_reached"}` and change nothing; raise the setting to go on.

</details>

### Settings

The backend listens on this computer only (`127.0.0.1`) and answers only to the host names `localhost` and
`127.0.0.1`. That is on purpose, see [SECURITY.md](SECURITY.md). Other settings are listed in `backend/.env.example`.
Set any of them in `backend/.env` (or as an environment variable) and restart the backend:

| Setting | Default | What it does |
|---|---|---|
| `DB_PASSWORD` | none, required | Password of the PostgreSQL user `quantumlock` |
| `MASTER_KEY` | none, required | Encrypts every private key the backend stores (32 random bytes, Base64) |
| `DB_URL` | `jdbc:postgresql://127.0.0.1:5432/quantumlock` | Database to connect to |
| `DB_REQUIRE_AUTH` | `scram-sha-256` | How the backend may log in to PostgreSQL. Change it only for a server that needs no password, such as Homebrew's default (`none`); see [SECURITY.md](SECURITY.md) |
| `DB_USERNAME` | `quantumlock` | Database user |
| `PORT` | `8080` | Port the backend listens on |
| `API_DOCS_ENABLED` | `true` | `false` switches off Swagger UI and the OpenAPI document |
| `MAX_REQUEST_BYTES` | `65536` | Largest request body in bytes; larger requests get 413 |
| `ROTATION_GRACE_DAYS` | `7` | Days a rotated key pair can still decapsulate and verify when the caller does not say (0 to 3650) |
| `ROTATION_MAX_GRACE_DAYS` | `90` | The most a caller may ask for (0 to 3650) |
| `RATE_LIMIT_PER_MINUTE` | `120` | Requests one team may make in any 60 seconds, all its API keys together (1 to 1000000) |
| `RATE_LIMIT_PER_DAY` | `20000` | Requests one team may make in any 24 hours, all its API keys together (1 to 1000000000) |
| `RATE_LIMIT_FAILED_CHECKS_PER_MINUTE` | `20` | Failed API-key checks one client address may cause in any 60 seconds (1 to 1000000) |
| `API_KEYS_MAX_ACTIVE` | `10` | API keys a team may have that are not revoked (1 to 1000); creating one more gets 409 |
| `API_KEYS_MAX_CREATED_PER_DAY` | `20` | API keys created for a team in any 24 hours, revoked or not (1 to 1000); creating one more gets 409 |
| `KEY_PAIRS_MAX_PER_TEAM` | `1000` | Key pairs a team may have stored, whatever their state (1 to 1000000); generating or rotating at the cap gets 409 |
| `AUDIT_RETENTION_DAYS` | `0` | `0` keeps audit entries for ever. `30` to `3650` deletes entries older than that many days, once an hour |
| `TLS_ENABLED` | `false` | `true` makes the backend answer over HTTPS only (TLS 1.3 only). Needs the next two. See [TLS on this computer](#tls-on-this-computer-optional) |
| `TLS_CERTIFICATE` | none | Path of the PEM file with the backend's certificate, the file clients are given to trust |
| `TLS_PRIVATE_KEY` | none | Path of the PEM file with the certificate's private key. Secret, readable by you only |
| `SERVER_ADDRESS` | `127.0.0.1` | Leave alone unless you know why you are changing it (see [SECURITY.md](SECURITY.md)) |
| `ALLOWED_HOSTS` | `localhost,127.0.0.1` | Leave alone unless you know why you are changing it (see [SECURITY.md](SECURITY.md)) |

### Rate limits

Requests are rate limited:

- Each team may make 120 requests in any 60 seconds (`RATE_LIMIT_PER_MINUTE`) and 20,000 in any 24 hours
  (`RATE_LIMIT_PER_DAY`), all its API keys together. These counts are kept in the database, so restarting the
  backend does not start them again.
- A client address that fails the API-key check 20 times in 60 seconds (`RATE_LIMIT_FAILED_CHECKS_PER_MINUTE`) gets
  429 for its failed checks until enough of them are over a minute old; a valid key is never refused because of its
  address.
- The windows roll: there is no turn of the minute or of the day at which a limit starts again.
- Every such answer is 429 `{"error": "rate_limited"}` with a `Retry-After` header that gives the seconds to wait.
  After the limit per day that can be up to 25 hours.
- A request that a browser marks as coming from another web site gets 403 `{"error": "cross_site_request"}` and
  does not count as a failed check.
- A refused request does nothing and is not audited.
- The health check and the API docs are not limited.

Set any of the three values in `backend/.env` (ranges in the table above) and restart the backend to change it.

## 4. Run the tests

```bash
cd backend
./mvnw verify                 # Windows: mvnw verify
```

On Windows you can also double-click `run-tests.cmd` in the repository root. It runs the same command and writes
the output to `test-result.txt`.

Tests use an in-memory H2 database, so PostgreSQL does not need to be running. GitHub Actions runs the same build
on Linux and macOS on every pull request and every push to main (`.github/workflows/backend-ci.yml`, started by `ci.yml`).

The dashboard has its own tests: run `npm ci` and then `npm test` in `dashboard/` (see
[dashboard/README.md](dashboard/README.md)). Stop the demo before `npm ci`: on Windows it cannot replace files that
the running dashboard uses.

The Java SDK in `sdk/` has its own tests and CI. See [sdk/README.md](sdk/README.md#tests).

<details>
<summary><b>What the backend tests cover</b></summary>

- the health endpoint and the Swagger docs (`HealthControllerTest`, `ApiDocsDisabledTest`), and that many health
  checks take one database connection, not one each (`HealthCheckReuseTest`)
- the storage caps per team: key pairs (`KeyPairLimitTest`), API keys created per day (`ApiKeyDailyLimitTest`) and
  the optional audit log retention (`AuditRetentionTest`)
- key generation through the API, including that the stored private key is encrypted, still works after
  decryption and is never returned, and that one team cannot see another team's keys (`KeyApiTest`)
- API-key authentication: every kind of bad key gets the same 401, keys in the URL are ignored, revocation
  works at once and only the hash is stored (`ApiKeyAuthTest`, `ApiKeysTest`, `IssueApiKeyCommandTest`)
- ML-KEM-1024 key exchange through the API: round trips, a client encapsulating on its own, a tampered ciphertext,
  malformed input, wrong key types, other teams' keys and the audit log (`KeyExchangeApiTest`)
- the private-key encryption: tampering, a moved ciphertext and a wrong master key are all detected (`PrivateKeyEncryptorTest`)
- attacks over real HTTP against the running application: forged Host header, oversized body, TRACE,
  path tricks, information leaks (`ApiSecurityTest`)
- the decisions inside the security filters (`SecurityFiltersTest`) and the secure defaults in `application.yml` (`SecureDefaultsTest`)
- rate limiting: the counting itself, including the rolling window, a memory cap and 8 threads at once
  (`RateLimiterTest`), the team limits kept in the database, including a restart, the limit per day and requests at
  the same moment (`TeamRequestLimitsTest`, `DailyRateLimitTest`), and through
  the API the 429 answer, per-team and per-address limits, that a valid key is never locked out, that cross-site
  requests get 403 without counting, that a refused request does nothing and that forwarding
  headers cannot dodge the limit (`RateLimitTest`), and that out-of-range settings are refused (`RateLimitSettingsTest`)
- ML-KEM-1024 key generation, encapsulation and decapsulation against NIST's own FIPS 203 test vectors, run
  through the application's code (`MlKem1024KnownAnswerTest`)
- ML-KEM-1024 and ML-DSA-65 round trips (`PostQuantumSmokeTest`) and how Bouncy Castle reacts to tampered
  ciphertexts, malformed keys and forged signatures (`PostQuantumMisuseTest`)
- ML-DSA-65 signatures through the API: round trips, an independent verifier, tampered messages, signatures and
  contexts, the size limits, malformed input, wrong key types, other teams' keys and the audit log (`SignatureApiTest`)
- ML-DSA-65 key generation, signing and verification against NIST's own FIPS 204 test vectors, run through the
  application's code (`MlDsa65KnownAnswerTest`)
- key rotation and revocation: what each state allows, the grace period and its end, bad grace periods, two
  rotations (or a rotation and a revocation) at the same moment, other teams' keys and the audit log
  (`KeyRotationApiTest`), and the server's own grace period settings with values that are not the defaults
  (`RotationSettingsApiTest`)
- the audit log API: every field, newest first, paging that never repeats or skips a row (also while new rows
  arrive and when times are equal), the filters, the limits, other teams' rows and cursors and every bad
  parameter (`AuditLogApiTest`)
- TLS on this computer: the certificate the backend makes (names, validity, not a certificate authority, its key),
  the `new-tls-certificate` command, and the real web server with TLS on: a client that trusts the certificate gets
  through over TLS 1.3, while plain HTTP, TLS 1.2 and clients that trust anything else do not (`LocalCertificateTest`,
  `NewTlsCertificateCommandTest`, `TlsServerTest`)

</details>

### End-to-end test (fresh setup)

`e2e/run.sh` starts everything from nothing and checks the whole product through a real browser, the SDK and the
database. To run it yourself (macOS or Linux; not yet tried on Windows), with a PostgreSQL superuser:

```bash
cd dashboard && npm ci && npx playwright install chromium && cd ..
PGHOST=127.0.0.1 PGUSER=postgres PGPASSWORD=<postgres password> ./e2e/run.sh
```

`./e2e/run.sh --tls` runs the same test with [TLS on this computer](#tls-on-this-computer-optional): the backend makes
its own certificate, the browser, the SDK and curl each trust only that certificate, and plain HTTP, TLS 1.2 and
clients without the certificate must get nothing.

GitHub Actions runs both on Linux and macOS on every pull request that touches the backend, dashboard, database or SDK
(`.github/workflows/e2e.yml`).

<details>
<summary><b>What the end-to-end test does</b></summary>

1. **Fresh setup:** a new database and user (both named `quantumlock_e2e`), the schema and demo data, the backend
   on port 18080, one API key and the dashboard's production build (with its content security policy) on port 15173.
2. **Dashboard in a real browser (Playwright):** refuses a wrong key, generates an ML-KEM-1024 and an ML-DSA-65
   key pair, sees both in the list and checks that the API key is kept only in memory unless "Remember" is ticked.
   It then generates a third ML-DSA-65 key pair, signs a message and verifies it (a changed message must be
   refused), rotates it, revokes the old one, reads its audit log and exports it as CSV, all through the
   dashboard. With the ML-KEM-1024 key pair it encapsulates, decapsulates the same ciphertext (same secret) and a
   changed one (a different secret).
3. **Accessibility:** axe-core then checks every view for accessibility problems at desktop and phone width in both
   themes, and the keyboard test checks the skip link and the sideways-scrolling audit table. Any content security
   policy violation fails the test.
4. **Java SDK:** next, the Java SDK's sample app generates an ML-KEM-1024 key pair and agrees on a shared secret
   through the API, then generates an ML-DSA-65 one, signs a message, verifies it and checks that a changed copy is
   refused. A wrong key must be refused with 401.
5. **Rotation, upgrade and audit log API:** the script then rotates the sample app's ML-KEM key pair, revokes the
   replacement, checks that the rotated key cannot be rotated again and runs the database upgrade script twice. It
   reads the whole audit log through the API, 7 rows a page, and one filtered page, and the key pair list 2 a page.
6. **Database checks:** last, it checks in the database that all seven private keys are stored encrypted, that the
   rotated key pair points to its replacement with a 1-day grace period, that every generate, encapsulate,
   decapsulate, sign, verify, rotate and revoke call was audited and that the audit log API returned every row
   exactly once, newest first.

The database password, `MASTER_KEY` and API key are random for every run and never printed. The script refuses to
run if a database or user named `quantumlock_e2e` already exists, and removes both at the end.

</details>

## Versions

| Component | Version |
|---|---|
| Java | 21 |
| Spring Boot | 4.2.0 |
| springdoc-openapi | 3.2.0 |
| Bouncy Castle (bcprov-jdk18on) | 1.87 |
| PostgreSQL JDBC driver, H2 | managed by Spring Boot |

## Working together

- Create a branch per Jira task and put the key in its name, for example `KAN-15-key-generation`.
- Open a pull request into `main`; merge when the `summary` check passes. It is the one check the branch rule
  requires: `.github/workflows/ci.yml` runs the backend, dashboard, SDK, demo and end-to-end checks that the change
  needs and passes only when all of them pass. A renamed file counts under its old and its new path, and a change
  to `ci.yml` or to a shared action in `.github/actions/` runs every check.
- Move the Jira task to Done when it is merged.
- Read the checklist in [SECURITY.md](SECURITY.md) before building the key and API-key endpoints (tasks 3.2 to 3.4).

## AI use

Parts of this code were drafted with the help of Claude AI and reviewed by Quang Dung Le, as allowed by the course AI policy.
