# Security

QuantumLock stores and uses cryptographic keys, so security rules apply from the first commit.
This file says what is protected today, what is not protected yet, and the rules for the tasks that come next.

## Where the project stands

The backend generates and stores key pairs (task 3.2), with private keys encrypted at rest (task 3.1).
Every endpoint except the health check and the API documentation needs an API key (task 3.3), and each
request acts only for the team that owns the key. The backend must still stay reachable from the developer's
own computer only. That is the default and it is enforced by the settings below. On that computer it speaks plain
HTTP by default, or HTTPS only when set up with TLS (KAN-59, see "TLS on this computer" in the README).

## What is in place

| Risk | Protection | Where |
|---|---|---|
| Anyone on the same network calls the API | The server listens on `127.0.0.1` only | `server.address` in `application.yml` |
| A web page attacks the local API through the developer's browser (DNS rebinding) | Requests whose Host header is not `localhost` or `127.0.0.1` get 400 | `AllowedHostsFilter` |
| A well-known database password | No default password. The app does not start without `DB_PASSWORD`, which lives in a git-ignored `.env` file | `application.yml`, `.env.example`, `.gitignore` |
| Huge request bodies exhaust memory | Bodies over 64 KB are refused with 413, or cut off while streaming when the length was not declared. Form posts have the same limit and file uploads are switched off | `RequestSizeLimitFilter`, `application.yml` |
| Stalled connections hold server threads | Silent connections are closed after 10 seconds | `server.tomcat.connection-timeout` |
| Error messages reveal internals | Error responses contain a status code only: no exception, message, stack trace or requested path. The health check answers UP or DOWN, never a version | `spring.web.error.*`, `HealthController` |
| Clickjacking, content sniffing, cached secrets, script injection | `X-Frame-Options: DENY`, `X-Content-Type-Options: nosniff`, `Referrer-Policy: no-referrer`, `Cache-Control: no-store` and a `default-src 'none'` content security policy on every response except the Swagger UI page | `SecurityHeadersFilter` |
| Script injection or framing in the dashboard | The production build is served with a content security policy that allows script, styles, fonts, images and API calls from the dashboard's own address only, no inline script and no framing, plus `nosniff`, `DENY` framing and `no-referrer`. The end-to-end test fails on any violation and checks that an injected inline script does not run | `dashboard/vite.config.js`, `dashboard/e2e/` |
| Other web sites read API responses | No CORS permission is given to any origin | Spring default, checked in `ApiSecurityTest` |
| A hostile web page sends requests to the local API, for example image loads | A request whose `Sec-Fetch-Site` header is not `same-origin` or `none`, or whose `Origin` is not on the Host allow list, gets 403 `cross_site_request` before its key is checked and is not counted as a failed check. The dashboard reaches the API through its own server, so its requests are same-origin; the SDK, curl and the demo scripts send neither header | `ApiKeyAuthFilter` |
| API documentation exposed where it should not be | `API_DOCS_ENABLED=false` switches off Swagger UI and the OpenAPI document | `application.yml` |
| Vulnerable or tampered dependencies | Versions are pinned, Dependabot watches Maven and GitHub Actions, the CI workflow has read-only permissions and its actions are pinned to exact commits. The Maven wrapper refuses a Maven download whose SHA-256 does not match the pinned value | `pom.xml`, `.github/`, `maven-wrapper.properties` |
| A stolen database exposes private keys | Every private key is encrypted with AES-256-GCM under `MASTER_KEY`, which is never stored in the database or the repository. The key pair id and account id are bound into the encryption, so a ciphertext copied to another row or account does not decrypt | `PrivateKeyEncryptor`, `EncryptionConfig` |
| Private keys leak through the API or the logs | Responses carry only the id, algorithm, status, public key and time. Failures are logged by type only | `KeyPairResponse`, `KeyService` |
| Anyone on the computer uses the API | Every path except `/api/v1/health` and the API docs needs a valid key in the `X-API-Key` header. Missing, malformed, unknown, revoked or duplicated keys all get the same 401 `{"error":"unauthorized"}`. A key in the URL is ignored | `ApiKeyAuthFilter`, `ApiKeyService` |
| A stolen database exposes API keys | Keys are 32 bytes from `SecureRandom`, shown once and stored only as their SHA-256 hash, compared with `MessageDigest.isEqual`. A revoked key stops working on the next request | `ApiKeys`, `api_keys.key_hash` |
| Bad input crashes or probes the key exchange | Ciphertexts are decoded as strict Base64 and must be exactly 1568 bytes before Bouncy Castle sees them. Keys are loaded with the `ML-KEM-1024` key factory only. Every malformed input gets the same 400 `invalid_request`; a tampered but well-formed ciphertext gets a normal answer with a different secret (FIPS 203 implicit rejection). Library failures become a fixed 500 `operation_failed`, logged by type only. Every call is audited | `KeyExchangeService` |
| One team reads another team's keys | Every key lookup includes the account id. Another team's key, an unknown id and a malformed id all get the same 404 | `KeyPairRepository`, `ApiExceptionHandler` |
| One team reads another team's audit log | Every audit query and cursor lookup includes the account id. Another team's key pair gives an empty page and another team's cursor the same 400 as an unknown one. The log is read only and holds no key material | `AuditLogService`, `AuditLogQuery` |
| A retired or compromised key pair stays in use | Rotation replaces a key pair: the old one can only decapsulate and verify, and only until its grace period ends (default 7 days, at most 90). Revocation stops a key pair at once and for good. Every operation checks the state first, and a refused one gets 400 `key_not_active` and is audited. Status changes lock the row, so two at the same moment run one after the other | `KeyPairAccess`, `KeyService`, `KeyPairStore` |
| Loosely typed input changes meaning | Number fields take JSON numbers only and whole ones: `"7"`, `7.5` and `true` are refused with 400, not turned into 7 | `spring.jackson.*` in `application.yml` |
| An application using the SDK leaks its API key or a shared secret | The Java SDK sends the key in the `X-API-Key` header only, refuses plain `http://` except on the same computer, never follows redirects, times out every call and checks every answer strictly. The key and secrets never appear in `toString()`, exception messages or logs, and `SharedSecret` can be wiped | `sdk/quantumlock-client` |
| Floods of requests or API-key guessing | Each team may make 120 requests in any 60 seconds and 20,000 in any 24 hours, all its API keys together, so creating new keys brings no new requests and creating a key counts as a request (KAN-54). The windows roll, so there is no turn of the minute at which a limit starts again, and the team counts are rows of the `request_counts` table, so a restart does not start them again and they need no table in memory that could fill up (KAN-58). Each count is decided with the team's account row locked, a refused request is not counted, and a request that cannot be counted (the database fails) is refused with 503. A client address that fails the API-key check 20 times in 60 seconds gets 429 for its failed checks until enough of them are over a minute old, but a valid key is always checked first and never refused because of its address: every local program shares 127.0.0.1, so one of them must not lock out the others (KAN-36). A key carries 256 random bits, so guessing stays impractical without a lock. Both get 429 `rate_limited` with `Retry-After`, before any other work. Counting uses the connection's address only, never a forwarding header. Failed checks are counted in memory on purpose, so that a caller without a key can never cause a database write. At most 10,000 addresses are tracked: when the table is full, new ones are refused until a minute has passed, so a flood cannot use up memory. A team has at most 86 count rows, whatever its limits. The limits are settings (`RATE_LIMIT_PER_MINUTE`, `RATE_LIMIT_PER_DAY`, `RATE_LIMIT_FAILED_CHECKS_PER_MINUTE`) | `RollingWindow`, `TeamRequestLimits`, `RateLimiter`, `ApiKeyAuthFilter` |
| One API key creates API keys without end | A team can have at most `API_KEYS_MAX_ACTIVE` keys that are not revoked (default 10, 1 to 1000). Creating one more gets 409 `api_key_limit_reached` and creates nothing. The count and the insert run with the team's account row locked, so requests at the same moment cannot both pass. Only the `issue-api-key` command skips the cap (KAN-46). Under the same lock, a team can create at most `API_KEYS_MAX_CREATED_PER_DAY` keys in any 24 hours (default 20, 1 to 1000), revoked or not, so creating and revoking in turn cannot fill the table either: 409 `api_key_daily_limit_reached` (KAN-57) | `ApiKeyService`, `ApiKeySettings` |
| One team fills the database | A team can store at most `KEY_PAIRS_MAX_PER_TEAM` key pairs (default 1000, 1 to 1000000). Rotated and revoked ones count, because their rows stay. At the cap, generating and rotating get 409 `key_pair_limit_reached`, before any key is generated, and change nothing; the refusal is audited. The count and the insert run with the team's account row locked, so requests at the same moment cannot both take the last place. Audit rows grow by at most `RATE_LIMIT_PER_DAY` a day per team, and with `AUDIT_RETENTION_DAYS` set (30 to 3650; default 0 keeps everything) entries older than that are deleted once an hour, which bounds the total. Request counts are at most 86 rows per team (KAN-57, KAN-58) | `KeyPairStore`, `KeyPairSettings`, `AuditRetention`, `TeamRequestLimits` |
| Health checks use up the database connections | The health check is public and not rate limited, and each look at the database takes a connection. It asks the database at most once in two seconds, one request at a time; requests in between get the last answer without waiting (KAN-57) | `HealthController` |
| The API key shows on screen, in a screenshot or in a saved log | Demo setup shows a new key masked (`ql_test_...` and the last four characters) and prints it in full only when the person presses S or passes `--show-key`. C copies it: on Windows the copy is marked so it stays out of clipboard history and is not synced to other devices, and Enter clears the clipboard if it still holds the key. The key reaches a clipboard tool through standard input only, never a command line or a file. Without a terminal, setup stops before it changes anything. The dashboard's key field stays masked unless Show is pressed, hides again when the form is sent and is not a password field, so browsers do not offer to save the key | `demo/common.ps1`, `demo/common.sh`, `ApiKeyForm` |
| Another account on the computer reads the demo's secrets | Setup creates `backend/.env` already restricted to the current user (mode 600, or on Windows an ACL for the current user only with nothing inherited), as part of creating it, and never over an existing file. The bash script fills a private temporary file and hard-links it into place, and the PowerShell script creates and fills the file in one step, so a pipe or a link that another account puts at the path while setup runs receives nothing and stops setup (KAN-56). Database passwords reach psql through its environment (`\getenv`), never its command line, where other users could see them in the process list | `demo/common.ps1`, `demo/setup.sh`, `e2e/run.sh` |
| A program that takes the PostgreSQL port while the server is stopped poses as the database | The backend's database driver (`requireAuth`) and the scripts' psql (`PGREQUIREAUTH`, so psql 16 or later is required) log in with SCRAM-SHA-256 only. It never sends the password and makes the server prove that it knows it, so an impostor that asks for the password in cleartext or as MD5, or asks for no login at all, gets refused before any password or query is sent. `DB_REQUIRE_AUTH` (default `scram-sha-256`) changes the rule only for a server without passwords, such as Homebrew's default, which already lets every account on the computer in. A `requireAuth` written into `DB_URL` would replace the setting, so never put one there. Addresses default to `127.0.0.1`, not `localhost`, so nothing tries an IPv6 address PostgreSQL may not hold (KAN-53) | `DatabaseAuthConfig`, `demo/common.sh`, `demo/common.ps1`, `e2e/run.sh` |
| A program takes the backend or dashboard port while the demo builds, and poses as it | The start scripts refuse a port that is already in use. After that they trust the address only once the backend or the dashboard has written in its own log that it listens on that port, which it cannot do if the port was taken (KAN-53) | `demo/start.sh`, `demo/start.ps1` |
| A program that holds the backend's port poses as the API, or traffic on this computer is read | Optional, chosen at setup (`demo/setup --tls`, or `TLS_ENABLED` with `TLS_CERTIFICATE` and `TLS_PRIVATE_KEY`): the backend and the dashboard answer over HTTPS only, with TLS 1.3 only. The backend makes its own key (P-256) and certificate with the `new-tls-certificate` command: for `localhost`, `127.0.0.1` and `::1` only, valid 397 days, and marked (critical) as not a certificate authority, so it cannot sign certificates for other names even if someone adds it to a certificate store. The command prints both and writes nothing: setup puts each into a new file that only the current user can read, the same way as `backend/.env`, and never shows the key. Clients trust that one certificate and no certificate authority: the SDK (`trustedCertificate`), the dashboard's `/api` proxy (`QL_API_CA`) and the start scripts (`demo/tls-check.mjs`), each of which sends nothing, not even the API key, to a server that cannot prove it holds the key. No `Strict-Transport-Security` header is sent, because it would switch every `http://localhost` port in that browser to HTTPS (KAN-59) | `LocalCertificate`, `NewTlsCertificateCommand`, `application.yml`, `TrustedCertificate` (SDK), `dashboard/vite.config.js`, demo scripts |
| A browser reaches another program through the IPv6 loopback address | Links and start messages use `127.0.0.1`, the address QuantumLock listens on, and not `localhost`, which a browser may try as `::1` first (KAN-53) | `README.md`, `dashboard/README.md`, demo scripts |
| Secrets or keys committed by accident | `.env` files and key files (`*.pem`, `*.key`, `*.p12`, `*.jks`) are ignored by git | `.gitignore` |

## How it is checked

`mvn verify` runs these on every push (GitHub Actions) and locally:

- `EncryptionConfigTest` checks that the backend does not start without a valid `MASTER_KEY` and never prints the value.
- `MlKem1024KnownAnswerTest` checks key generation, encapsulation and decapsulation against all 60 ML-KEM-1024
  test vectors in NIST's ACVP-Server repository (FIPS 203), including implicit rejection of modified
  ciphertexts. The shared secret is the FIPS 203 output K itself: Bouncy Castle's default extra key
  derivation is turned off so other FIPS 203 libraries get the same secret.
- `KeyExchangeApiTest` round-trips encapsulation and decapsulation through the API and with an independent
  FIPS 203 client (Bouncy Castle's low-level ML-KEM API), and checks implicit rejection, malformed and weaker-parameter ciphertexts, wrong key
  types, inactive keys, team isolation and the audit entries.
- `ApiKeyAuthTest` checks every way of failing the API-key check, keys in the URL, revocation, that only
  the hash is stored and that a key acts for its own team only. `ApiKeysTest` checks the key format and hashing.
- `ApiSecurityTest` starts the application and attacks it over real HTTP connections: forged Host headers,
  an oversized body, the TRACE method, a path trick against the header rules, a cross-origin request,
  probes for developer and configuration paths, and checks for leaked versions or stack traces.
- `SecurityFiltersTest` tests the decisions inside the filters, including a 5 MB body that must be cut off
  after 64 KB plus one byte.
- `RateLimiterTest` checks the counting with a fake clock: the exact limit, the wait, no second allowance at the turn
  of a minute, 20,000 calls at random moments with never more than the limit in any 60 seconds, refused events not
  counted, the memory cap and exactly 100 allowed out of 800 calls from 8 threads. `TeamRequestLimitsTest` checks the
  same for the team counts in the database, and also that a restart gives no new allowance, the limit per day, that
  old rows are deleted and exactly 50 allowed out of 160 calls from 8 threads. `DailyRateLimitTest` checks the limit
  per day through the API, and `SecurityFiltersTest` that a request that cannot be counted gets 503 and runs
  nothing. `RateLimitTest` checks the limits through
  the API: 429 with `Retry-After`, no work done for a refused request, one limit shared by all keys of a team, other
  teams unaffected, no new requests from newly created keys, a blocked address that still accepts a valid key, cross-site requests refused without counting,
  forwarding headers ignored and the health check never limited.
- `KeyPairLimitTest` checks the cap on stored key pairs: generating stops at the cap, rotated and revoked key pairs
  count, a rotation at the cap changes nothing, refusals are audited, and of 8 requests at once with room for one
  exactly one passes. `ApiKeyDailyLimitTest` checks the same for API keys created in 24 hours, and that revoking
  makes no room. `AuditRetentionTest` checks that nothing is deleted by default, only older entries when set, and
  that the setting cannot go below 30 days. `HealthCheckReuseTest` checks that 500 health checks take one database
  connection and that a slow database does not make the others wait.
- `DatabaseAuthConfigTest` points the real PostgreSQL driver at a fake server that asks for a cleartext password, and
  at one that asks for no login at all: without the setting the driver sends the password to the first and queries
  to the second, with it the driver refuses both and sends nothing.
- `SecureDefaultsTest` fails the build if someone gives `DB_PASSWORD` a default, opens the listen address
  or switches error details back on.
- `PostQuantumMisuseTest` feeds Bouncy Castle tampered ciphertexts, malformed and swapped keys, corrupted
  stored private keys and forged signatures, and pins down how it reacts.
- `demo/ci-test.sh` (GitHub Actions `demo.yml`, for the bash and the PowerShell scripts) runs the API key hand-over
  in a pseudo-terminal and presses keys: only the masked key appears until S, finishing without copying or showing
  warns first, C copies through a stand-in clipboard and Enter clears it, and setup without a terminal changes nothing.
  It also puts a pipe, three kinds of link and a file where a secret file should go: each is refused with nothing
  written to it, and a free path gets a file that only the current user can read.
- `LocalCertificateTest`, `NewTlsCertificateCommandTest` and `TlsServerTest` check TLS on this computer (KAN-59):
  the certificate is for `localhost`, `127.0.0.1` and `::1` only, is not a certificate authority and belongs to the
  key printed with it, and the real web server with TLS on answers a client that trusts that certificate over
  TLS 1.3 and refuses plain HTTP, TLS 1.2, a client that trusts the usual certificate authorities and a client that
  trusts another certificate. `SecureDefaultsTest` keeps TLS 1.3 the only version. The SDK's `TrustedCertificateTest`
  checks that the client sends nothing to a server with another certificate or another name. The demo script test
  and the end-to-end test both run a second time with TLS on every pull request (`demo/ci-test.sh sh tls`,
  `e2e/run.sh --tls`), with a real browser, the SDK and curl each trusting only the new certificate.
- The SDK's own tests (`cd sdk && mvn verify`, GitHub Actions `sdk-ci.yml`) check the header, the refused URLs
  and redirects, every error code, strict response checks and that no key or secret shows up in any message.

## Known limits

Nothing here makes the application impossible to attack. These gaps are known and accepted for now:

- **The key hand-over relies on the person.** Once shown with S, the key stays in the terminal's scrollback. On macOS
  and Linux a clipboard manager may keep a copy, because there is no common way to mark it private; the PowerShell
  script therefore offers C on Windows only. The backend's own `issue-api-key` command, used when setting up by
  hand, still prints the key in full.
- **The failed-check limit lives in memory, per backend.** It restarts at zero when the backend restarts, and two
  backends would each count separately. That is deliberate: storing it would let a caller without a key cause
  database writes. A restart needs access to the computer, and guessing a key stays impractical without the limit
  (256 random bits). Behind a reverse proxy every client has the proxy's address: the proxy must then do the
  per-address limiting, or `RATE_LIMIT_FAILED_CHECKS_PER_MINUTE` must be raised. The team limits are in the
  database and are not affected (KAN-58).
- **The limits count by the second and by the hour.** A request is remembered by the second (limit per minute) or
  the hour (limit per day) it fell in, so a team can be made to wait up to one second, or one hour, longer than its
  exact times would need. It is never allowed one request too many.
- **Every request with a valid key writes to the database** (its count), also a read. Fine on one computer; a busy
  hosted version would keep these counts in a store built for it.
- **The audit log is kept for ever unless `AUDIT_RETENTION_DAYS` is set.** It grows by at most `RATE_LIMIT_PER_DAY`
  rows a day per team. Deleting audit entries removes evidence, so retention is off by default and cannot be set
  below 30 days. A hosted version would archive old entries instead of deleting them.
- **A team at `KEY_PAIRS_MAX_PER_TEAM` cannot rotate.** A rotation stores one more key pair, and key pairs are never
  deleted. The person running the backend raises the setting. A hosted version needs a way to archive old key pairs.
- **The number of teams is not capped**, because the API cannot create a team: teams are rows added to the database
  by hand. A hosted version with sign-up needs its own limit there.
- **The health check can be up to two seconds old.** A database that has just stopped or come back is reported that
  much later.
- All API keys of a team share its rate limit, so one busy program, or a stolen key, can use up the team's requests
  for the next minute, or the next day, including the request that would revoke the stolen key. Other teams are not affected.
  The `revoke-api-keys` command revokes all of a team's keys without the API, and `issue-api-key` then gives a new
  one; both need the same access to the computer as running the backend.
- Audit row ids are one sequence for all teams, so the gap between two of a team's ids shows roughly how much
  other teams did in between. Acceptable on one computer; a hosted service should return opaque ids instead.
- Creating and revoking API keys is not in the audit log yet: `audit_logs.action` allows only key-pair actions.
- Any API key of a team can create and revoke that team's API keys; there is no separate admin permission. Since
  KAN-46 a team can have at most `API_KEYS_MAX_ACTIVE` keys that are not revoked (default 10), so one key can no
  longer create keys without end, but a stolen key can still create a replacement while there is room. A hosted
  version needs an admin permission for key management, and audit rows for creating and revoking keys.
- Anyone who can run the backend on the computer can issue a key with `issue-api-key`. That person can also
  read the database and `.env`, so this gives them nothing new.
- **An impostor database can still try to guess a weak password.** In SCRAM the server picks how hard the password
  is to test, and neither psql nor the driver insists on a minimum, so an impostor that runs SCRAM itself receives
  an answer it can test guesses against on its own computer. The random 48-character password setup creates cannot
  be guessed this way; the PostgreSQL administrator's own password should be just as hard.
- **Without TLS, nothing proves which program holds a port.** In the default setup a program of another account on
  the same computer that holds port 8080 while the backend is stopped receives the API key of anyone who sends one
  there, from the SDK, curl or Swagger UI, and can answer with made-up results. The start scripts and the database
  setting above cover the demo's own start. Setting the demo up with TLS (KAN-59) closes it for the SDK, the
  dashboard's server and curl, which then trust only the backend's own certificate.
- **TLS is off unless chosen at setup.** The default traffic is plain HTTP, which is acceptable only because it
  never leaves the computer. Encapsulate and decapsulate return the shared secret in the response, so TLS is
  required before the API leaves the computer.
- **With TLS, a browser still has to be shown the certificate once.** No certificate authority signed it, so the
  browser warns. The person must compare the SHA-256 fingerprint the browser shows with the one the start script
  prints, or add the certificate to the browser's trusted certificates. Someone who clicks past the warning without
  that check gets encryption but no proof of who answers.
- **The TLS private key is a file.** It is readable by the current user only, like `backend/.env`, so any program
  running as that user can read it and then pose as the backend to that user's clients. A stolen key is no use for
  any other name, and cannot sign other certificates.
- **TLS mode has not been run on Windows yet.** GitHub Actions runs the PowerShell scripts on Linux and macOS only.
- A client that announces a body and then stays silent occupies one server thread for up to 10 seconds
  (20 seconds if it stalls in the middle of a body). A reverse proxy is the usual protection.
- Requests that Tomcat itself refuses before they reach the application (malformed HTTP, for example two
  Host headers) get Tomcat's plain error page. It contains only the status line, but not the security headers.
- The Host check protects against browsers. A program on the same computer can send any Host header it likes,
  which is why the listen address and, later, API keys matter.

## Before the API is reachable from another computer

All of these, not some of them:

1. API-key authentication on every endpoint except the health check (done in task 3.3).
2. TLS with a certificate for the real host name, directly (`TLS_ENABLED`, `TLS_CERTIFICATE` and `TLS_PRIVATE_KEY`,
   so far tested only with the backend's own certificate for this computer) or through a reverse proxy. Private keys
   and shared secrets travel in responses.
3. `SERVER_ADDRESS` and `ALLOWED_HOSTS` set to the real address and host name, nothing wider.
4. `API_DOCS_ENABLED=false`.
5. Rate limiting, at least on failed API-key checks (done in KAN-31, but see the note on reverse proxies above).
6. A strong, unique database password and a database that is not reachable from outside.

## Rules for the next tasks

### Key generation and storage (tasks 3.1 and 3.2)

- Done in tasks 3.1 and 3.2: private keys are encrypted before they are stored (AES-256-GCM, a fresh random
  12-byte nonce per record), and the master key comes from `MASTER_KEY`, never from the repository or the database.
- Private keys, shared secrets and API keys are never written to logs, error messages or the audit log.
  The audit log records who did what to which key id.
- Reload stored keys through `KeyFactory`. Bouncy Castle 1.87 rejects a stored private key that was altered
  (`corruptedStoredPrivateKeyIsRejected`). Treat that as an error, never fall back to "best effort".
- Every database read of a key includes the owner: look up by key id **and** account id, and answer 404
  for a key that belongs to someone else. Never trust an account id sent by the client.
- Use Spring Data methods or `@Query` with parameters. Never build SQL by joining strings.

### API keys (task 3.3)

Done in task 3.3. Keep these true:

- Generate API keys with `SecureRandom`, at least 32 random bytes. Show a key once, store only its SHA-256 hash.
- Compare hashes with `MessageDigest.isEqual` (constant time).
- Accept the key in a request header only, never in the URL (URLs end up in logs and browser history).
- Deny by default: a request without a valid key gets the same 401 whatever the reason.
- A custom header also protects against cross-site requests, because browsers will not send it without CORS permission.

### Encapsulation, decapsulation and signatures (task 3.4 and later)

Done for encapsulation and decapsulation in task 3.4 and for signatures in KAN-29. Keep these true:

- Decode Base64 strictly and check sizes before calling the library: an ML-KEM-1024 public key is 1568 bytes
  (1590 in the X.509 encoding the API returns),
  a ciphertext 1568 bytes, an ML-DSA-65 signature 3309 bytes. A ciphertext of the wrong length makes
  Bouncy Castle throw an unchecked `IllegalArgumentException`, which would otherwise become a 500.
- Parse every key a client sends with `KeyFactory.getInstance("ML-KEM-1024", "BC")`. The general `"ML-KEM"`
  key factory also accepts ML-KEM-512 and ML-KEM-768 keys, so with it a client could quietly lower the
  security level (`weakerParameterSetIsAcceptedByTheGeneralKeyFactory`, `mlKem1024KeyFactoryRejectsWeakerParameterSets`).
  Signature keys are parsed the same way, with the `"ML-DSA-65"` key factory and signature only.
- Answer every kind of bad crypto input with the same 400 and a fixed error code. Never pass on the library's
  exception message.
- Decapsulation of a tampered ciphertext does not fail, it returns a different secret (FIPS 203 implicit
  rejection). Keep it that way: do not add a "ciphertext was invalid" answer, which would tell an attacker
  something the algorithm is designed to hide.
- Create one `SecureRandom` and let it seed itself. Never seed it with fixed or time-based values.
- Signing is hedged (randomized), the FIPS 204 default, so the same message gives a new signature every time.
  The deterministic variant is used only in the NIST test vectors.
- A signature that does not match is an answer (`"valid": false`), not an error, and is audited as a successful
  check. Only a malformed request gets the 400.
- Messages are 1 byte to 32 KiB and context strings at most 255 bytes (FIPS 204), so a request with a message,
  a signature and a context stays under the 64 KiB body limit. Nothing a client sends to sign or verify is
  stored or logged.

### Key rotation and revocation (KAN-30)

Done in KAN-30. Keep these true:

- Check the key pair's state on every operation, in `KeyPairAccess`: active allows everything; rotated allows only
  decapsulate and verify, and only before `grace_period_ends_at`; revoked allows nothing. New operations must be
  added to that one rule, not checked on their own.
- Change a key pair's status only inside `KeyPairStore`, with the row locked (`findForUpdate`) and the audit entry in
  the same transaction, so a status change and its record are written together or not at all.
- Generate the replacement key before taking the lock, so the lock is held for a few writes only. A replacement that
  loses the race is never saved.
- Revocation cannot be undone, and revoked rows are kept: the audit log refers to them.
- Done in KAN-49: clients read the grace period settings from `GET /api/v1/rotation-settings` (API key required,
  same values for every team, no secret) and never build in 7 or 90. The dashboard sends no `gracePeriodDays` when
  the field is empty, so the server's `ROTATION_GRACE_DAYS` applies. The server still checks every value.

### Audit log API (KAN-32)

Done in KAN-32. Keep these true:

- Every audit query includes the caller's account id. Another team's key pair gives an empty page and another
  team's cursor the same 400 as a cursor that does not exist, so neither tells whether it exists.
- The API reads the log only. No endpoint changes or deletes audit rows, and reading the log is not itself audited,
  so paging cannot fill it.
- Every query parameter is checked strictly (one spelling per value) and any bad value gets the same 400
  `invalid_request`, which repeats nothing from the request.
- Never add messages, signatures, shared secrets or key material to audit rows: the API returns every column.

### Key pair list pages (KAN-45)

Done in KAN-45. Keep these true:

- The list is cut by keyset (time, then id), never by offset, and every query includes the caller's account id.
  Another team's key pair as a cursor gets the same 400 as an id that does not exist, so it tells nothing.
- `limit` and `before` are checked strictly (one spelling per value) and any bad value gets the same 400
  `invalid_request`, which repeats nothing from the request.
- The SDK's `listKeyPairs()` stops after 10,000 key pairs, so a broken or hostile API cannot keep it paging forever.

### Limit on API keys (KAN-46)

Done in KAN-46. Keep these true:

- `POST /api/v1/api-keys` counts the team's keys that are not revoked and creates one only below
  `API_KEYS_MAX_ACTIVE` (1 to 1000, the backend does not start with another value). Over it: 409
  `api_key_limit_reached` and nothing is created.
- The count and the insert run in one transaction with the team's account row locked (`findForUpdate`), so two
  requests at the same moment cannot both pass the check. `ApiKeyLimitTest` sends 8 at once with room for one;
  without the lock all 8 got through on PostgreSQL.
- Only the `issue-api-key` command skips the cap, and it says so. Never let an API call skip it.
- Added in KAN-57, under the same lock: at most `API_KEYS_MAX_CREATED_PER_DAY` keys created for a team in any 24
  hours, counting revoked keys and keys made by the command (`ApiKeyDailyLimitTest`). The same pattern caps stored
  key pairs (`KeyPairStore`, `KeyPairLimitTest`): lock the account row, count, then insert, and always lock the
  account row before a key pair row.

### SDK (task 5.1 and later)

Done in task 5.1. Keep these true when the SDK grows:

- Send the API key in the `X-API-Key` header only. Never log it, print it or put it in an exception message,
  and never repeat a refused setting in an error.
- Refuse plain `http://` to any other computer, and never follow redirects.
- Check every answer: exact lengths (32-byte secret, 1568-byte ciphertext), the key pair id asked for, and a
  size limit. Never copy the response body or a parser message into an exception.
- Return secrets in an object that hides itself and can be wiped, never as a plain `byte[]` or `String`.

### Dashboard (task 2.3 and later)

- Allow exactly the dashboard's origin in CORS. Never `*`.
- Keep the content security policy of the production build (`vite.config.js`) free of `'unsafe-inline'`,
  `'unsafe-eval'` and other sites. If a new feature needs another source, add only that source. The end-to-end
  test fails on any violation, so a change that breaks the policy is found at once.
- No API key in the React source or in any committed file. Done in task 4.2: the user types the key in, it is kept
  in memory (or, if they choose, in `sessionStorage` until the tab closes) and sent only in the `X-API-Key` header.
- Done in KAN-34: the key field is masked. Show reveals it only on request and the field hides it again
  when the form is sent. Never print a whole API key where the person did not ask for it.
- Done in KAN-39: the key field is a text field masked with CSS (`-webkit-text-security`), not a password field.
  Browsers offer to save anything typed into a password field as a login, whatever `autocomplete` says, and an API
  key does not belong in a password manager. Needs Firefox 114 or later for the masking. Do not turn it back into a
  password field.
- Done in KAN-33: what is typed into Sign and Verify stays in component state only, never in storage, the address
  or a log. Revoking asks for a second, explicit confirmation. The page offers only what a key pair's state allows,
  but the API's checks stay the rule: the page must never be the only check.
- Done in KAN-44: Encapsulate and Decapsulate in the dashboard. The shared secret is a key: it stays in component
  state only, is hidden until Show is pressed, starts hidden again for every new result and has no copy button
  (a copied secret stays in the clipboard history). Answers of the wrong size are not shown. A changed ciphertext is
  shown as "not the same secret", never as an error, so the page adds nothing to FIPS 203 implicit rejection.
- Done in KAN-47: the audit log CSV export is built in the browser from the audit log API, so it shows nothing the
  API does not already show to that API key and adds no endpoint. Every field is checked against the one shape the
  API gives it (a number, a UTC time, a fixed word or a key ID) before it goes into the file, and a row of any other
  shape stops the export with nothing downloaded. So no cell can start a spreadsheet formula (CSV injection). Keep
  that check if a column is added. One export reads at most 5,000 rows (50 requests), well under the rate limit.
  The file holds key IDs and API key IDs, never key material or an API key.
- Done in KAN-50: the restyle keeps the policy as it was. Fonts (pinned `@fontsource` packages) and the grain
  texture are files served by the dashboard. The cursor ring and the magnetic buttons set only CSS custom properties
  from pointer coordinates through the CSSOM (`style.setProperty`), never a `style` attribute, and read no field
  values. Page transitions snapshot the page only in the browser's memory; the key field is still masked then.
- Done in KAN-51: the lock-on cursor replaces the KAN-50 ring and magnetic buttons under the same rules. The
  decrypting label is drawn from a `data-cipher` attribute by CSS with empty alternative text, so the button's real
  label stays in the page for screen readers and is never replaced. It only scrambles button labels, never a field.

## Reporting a problem

Please do not open a public issue for a security problem. Use "Report a vulnerability" on the repository's
Security tab if it is available, or tell the team directly.

The key-handling security review (KAN-22) and its evidence are in [docs/security-review.md](docs/security-review.md).
