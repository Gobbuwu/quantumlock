#!/usr/bin/env bash
# End-to-end test of QuantumLock on a fresh setup (KAN-20, KAN-24, KAN-25, KAN-29, KAN-30).
#
# Builds everything from nothing: a new PostgreSQL database and user, the schema and demo data, the backend,
# one API key and the dashboard. A real browser then uses the dashboard (dashboard/e2e/), the Java SDK's sample app
# (sdk/sample-app) agrees on a shared secret and signs and verifies a message through the API, and the database is
# checked directly at the end.
#
# Needs: Java 21, Node 22 or later, psql, openssl, curl, and a PostgreSQL server reachable with a superuser
# through the usual PGHOST, PGPORT, PGUSER and PGPASSWORD variables. The script creates its own database and
# user (both named quantumlock_e2e) and refuses to run if they already exist, so it never touches another
# database. It removes both when it finishes.
#
# Secrets: the database password, MASTER_KEY and API key are random for every run, are never printed and are
# deleted at the end. On GitHub Actions they are also masked in the log.
#
#   e2e/run.sh          the default: plain HTTP on 127.0.0.1
#   e2e/run.sh --tls    the same test with TLS on this computer (KAN-59): the backend makes its own certificate, the
#                       backend and the dashboard answer over https:// (TLS 1.3) only, and the browser, the SDK and
#                       curl are each given that certificate as the only one they trust. It also checks that
#                       plain HTTP, TLS 1.2 and clients without the certificate get nothing.

set -euo pipefail

TLS=false
SCHEME=http
case "${1:-}" in
  '') ;;
  --tls) TLS=true; SCHEME=https ;;
  *) echo "Usage: e2e/run.sh [--tls]" >&2; exit 2 ;;
esac
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
DB_NAME=quantumlock_e2e
BACKEND_PORT="${E2E_BACKEND_PORT:-18080}"
DASHBOARD_PORT="${E2E_DASHBOARD_PORT:-15173}"
WORK="$(mktemp -d)"
chmod 700 "$WORK"
BACKEND_PID=""
DASHBOARD_PID=""
CREATED_DB=false
# Log in to the database with SCRAM-SHA-256 only, so an impostor on its port gets nothing (KAN-53). Needs psql 16.
export PGREQUIREAUTH="${PGREQUIREAUTH:-scram-sha-256}"

log() { printf '\n== %s\n' "$*"; }
mask() { if [ "${GITHUB_ACTIONS:-}" = "true" ]; then echo "::add-mask::$1"; fi; }

cleanup() {
  local status=$?
  [ -n "$DASHBOARD_PID" ] && kill "$DASHBOARD_PID" 2>/dev/null || true
  [ -n "$BACKEND_PID" ] && kill "$BACKEND_PID" 2>/dev/null || true
  wait 2>/dev/null || true
  if [ "$CREATED_DB" = true ]; then
    psql -X -q -v ON_ERROR_STOP=1 -d postgres -c "DROP DATABASE IF EXISTS $DB_NAME" -c "DROP ROLE IF EXISTS $DB_NAME" >/dev/null || true
  fi
  if [ $status -ne 0 ] && [ -f "$WORK/backend.log" ]; then
    echo "Backend log (last 40 lines):"
    tail -n 40 "$WORK/backend.log"
  fi
  rm -rf "$WORK"
  exit $status
}
trap cleanup EXIT

# curl, and with TLS the certificate it trusts instead of the usual certificate authorities (set once it exists).
CURL=(curl)

wait_for() { # url, seconds
  for _ in $(seq "$2"); do
    if "${CURL[@]}" -fsS -o /dev/null "$1" 2>/dev/null; then return 0; fi
    sleep 1
  done
  echo "Timed out waiting for $1" >&2
  return 1
}

log "Fresh database"
if [ -n "$(psql -X -tA -d postgres -c "SELECT 1 FROM pg_database WHERE datname = '$DB_NAME' UNION SELECT 1 FROM pg_roles WHERE rolname = '$DB_NAME'")" ]; then
  echo "A database or user named $DB_NAME already exists. Remove it first; this script only uses a fresh one." >&2
  exit 1
fi
DB_PASSWORD="$(openssl rand -hex 24)"
MASTER_KEY="$(openssl rand -base64 32)"
mask "$DB_PASSWORD"; mask "$MASTER_KEY"
CREATED_DB=true
# The password reaches psql through its environment, not the command line, so other users cannot see it (KAN-37).
QL_E2E_DB_PASSWORD="$DB_PASSWORD" psql -X -q -v ON_ERROR_STOP=1 -d postgres <<'SQL'
\getenv pw QL_E2E_DB_PASSWORD
CREATE ROLE quantumlock_e2e LOGIN PASSWORD :'pw';
CREATE DATABASE quantumlock_e2e OWNER quantumlock_e2e;
SQL
export PGDATABASE="$DB_NAME"
APP_PGUSER="$DB_NAME"
PGPASSWORD="$DB_PASSWORD" psql -X -q -v ON_ERROR_STOP=1 -U "$APP_PGUSER" -f "$ROOT/database/schema.sql"
PGPASSWORD="$DB_PASSWORD" psql -X -q -v ON_ERROR_STOP=1 -U "$APP_PGUSER" -f "$ROOT/database/seed.sql"

log "Build the backend"
(cd "$ROOT/backend" && ./mvnw -B -q package -DskipTests)
JAR="$(ls "$ROOT"/backend/target/quantumlock-backend-*.jar | grep -v -- '-plain' | head -n 1)"

# The backend reads these from the environment. It runs from $WORK, so a developer's backend/.env is not used.
export DB_URL="jdbc:postgresql://${PGHOST:-127.0.0.1}:${PGPORT:-5432}/$DB_NAME"
export DB_USERNAME="$APP_PGUSER" DB_PASSWORD MASTER_KEY PORT="$BACKEND_PORT" DB_REQUIRE_AUTH="$PGREQUIREAUTH"
# Grace period settings that are not the defaults (7 and 90), so the browser test shows that the dashboard uses the
# server's settings (KAN-49) instead of numbers of its own.
export ROTATION_GRACE_DAYS=3 ROTATION_MAX_GRACE_DAYS=30

if [ "$TLS" = true ]; then
  log "Make the TLS private key and certificate"
  # The backend prints both. They go into the private work folder, are never printed and are deleted at the end.
  (umask 077 && cd "$WORK" && java -jar "$JAR" new-tls-certificate >"$WORK/tls.pem" 2>/dev/null)
  (umask 077 && sed -n '/^-----BEGIN PRIVATE KEY-----$/,/^-----END PRIVATE KEY-----$/p' "$WORK/tls.pem" >"$WORK/tls-key.pem" &&
    sed -n '/^-----BEGIN CERTIFICATE-----$/,/^-----END CERTIFICATE-----$/p' "$WORK/tls.pem" >"$WORK/tls-cert.pem")
  rm -f "$WORK/tls.pem"
  [ -s "$WORK/tls-key.pem" ] && [ -s "$WORK/tls-cert.pem" ] || { echo "No TLS key or certificate was made" >&2; exit 1; }
  export TLS_ENABLED=true TLS_CERTIFICATE="$WORK/tls-cert.pem" TLS_PRIVATE_KEY="$WORK/tls-key.pem"
  CURL=(curl --cacert "$WORK/tls-cert.pem")
fi

log "Issue one API key"
(cd "$WORK" && java -jar "$JAR" issue-api-key >"$WORK/issued.txt" 2>"$WORK/issue.err") || { cat "$WORK/issue.err" >&2; exit 1; }
E2E_API_KEY="$(grep -Eo 'ql_test_[A-Za-z0-9_-]{43}' "$WORK/issued.txt" | head -n 1)"
rm -f "$WORK/issued.txt"
[ -n "$E2E_API_KEY" ] || { echo "No API key was issued" >&2; exit 1; }
mask "$E2E_API_KEY"

log "Start the backend on 127.0.0.1:$BACKEND_PORT"
(cd "$WORK" && exec java -jar "$JAR" >"$WORK/backend.log" 2>&1) &
BACKEND_PID=$!
wait_for "$SCHEME://127.0.0.1:$BACKEND_PORT/api/v1/health" 90

log "Build the dashboard and serve the production build on 127.0.0.1:$DASHBOARD_PORT"
# The production build is what gets demonstrated, and only it carries the content security policy (vite.config.js).
(cd "$ROOT/dashboard" && ./node_modules/.bin/vite build >"$WORK/dashboard-build.log" 2>&1) || { cat "$WORK/dashboard-build.log" >&2; exit 1; }
# Vite is started directly, not through npx, so $DASHBOARD_PID is Vite itself and the cleanup can stop it.
# With TLS the dashboard trusts only the backend's certificate for its /api calls and is itself served with it.
DASHBOARD_ENV=(QL_API_TARGET="$SCHEME://127.0.0.1:$BACKEND_PORT")
BROWSER_ENV=(E2E_BASE_URL="$SCHEME://127.0.0.1:$DASHBOARD_PORT")
if [ "$TLS" = true ]; then
  DASHBOARD_ENV+=(QL_API_CA="$TLS_CERTIFICATE" QL_TLS_CERTIFICATE="$TLS_CERTIFICATE" QL_TLS_PRIVATE_KEY="$TLS_PRIVATE_KEY")
  # The test browser accepts this certificate's key and no other certificate that is not from a certificate authority.
  BROWSER_ENV+=(E2E_TLS_CERTIFICATE="$TLS_CERTIFICATE")
fi
(cd "$ROOT/dashboard" && exec env "${DASHBOARD_ENV[@]}" ./node_modules/.bin/vite preview --port "$DASHBOARD_PORT" --strictPort \
  >"$WORK/dashboard.log" 2>&1) &
DASHBOARD_PID=$!
wait_for "$SCHEME://127.0.0.1:$DASHBOARD_PORT/" 60

if [ "$TLS" = true ]; then
  log "Only TLS 1.3 with the backend's own certificate gets an answer"
  for port in "$BACKEND_PORT" "$DASHBOARD_PORT"; do
    url="127.0.0.1:$port/api/v1/health"
    "${CURL[@]}" -fsS -o /dev/null "https://$url" || { echo "Port $port did not answer over TLS with the certificate" >&2; exit 1; }
    if curl -fsS -o /dev/null "https://$url" 2>/dev/null; then echo "Port $port was accepted without its certificate" >&2; exit 1; fi
    if "${CURL[@]}" -fsS -o /dev/null --tls-max 1.2 "https://$url" 2>/dev/null; then echo "Port $port accepted TLS 1.2" >&2; exit 1; fi
    if curl -fsS -o /dev/null "http://$url" 2>/dev/null; then echo "Port $port answered over plain HTTP" >&2; exit 1; fi
  done
  echo "Plain HTTP, TLS 1.2 and a client without the certificate were refused on both ports"
fi

log "Browser test"
(cd "$ROOT/dashboard" && env E2E_API_KEY="$E2E_API_KEY" "${BROWSER_ENV[@]}" \
  npx playwright test --config e2e/playwright.config.js)

log "SDK sample app (KAN-25, KAN-29)"
# The Java SDK's sample app runs against the same backend, with the same API key: it generates an ML-KEM-1024 key pair,
# encapsulates and decapsulates, then generates an ML-DSA-65 key pair, signs a message and verifies it and a changed
# copy. It exits with 0 only when both shared secrets match, the signature is valid and the changed copy is refused.
(cd "$ROOT/sdk" && ./mvnw -B -q package -DskipTests)
SAMPLE_JAR="$ROOT/sdk/sample-app/target/quantumlock-sample-app-0.1.0-SNAPSHOT.jar"
run_sample() { # api key; prints the app's output, returns its exit code
  (cd "$WORK" && QUANTUMLOCK_API_URL="$SCHEME://127.0.0.1:$BACKEND_PORT" QUANTUMLOCK_API_KEY="$1" \
    QUANTUMLOCK_TRUSTED_CERTIFICATE="${SAMPLE_CERTIFICATE-${TLS_CERTIFICATE:-}}" java -jar "$SAMPLE_JAR" 2>&1)
}
SAMPLE_STATUS=0
SAMPLE_OUT="$(run_sample "$E2E_API_KEY")" || SAMPLE_STATUS=$?
if grep -qF -- "$E2E_API_KEY" <<<"$SAMPLE_OUT"; then
  echo "The sample app printed the API key" >&2
  exit 1
fi
grep 'QuantumLockDemo' <<<"$SAMPLE_OUT" || true
if [ "$SAMPLE_STATUS" -ne 0 ] || ! grep -q 'Shared secrets match: true' <<<"$SAMPLE_OUT" \
    || ! grep -q 'Signature: 3309 bytes. Signature valid: true. Changed message accepted: false' <<<"$SAMPLE_OUT"; then
  echo "The sample app failed (exit code $SAMPLE_STATUS)" >&2
  exit 1
fi
SAMPLE_KEY_ID="$(grep -Eo 'Generated ML-KEM-1024 key pair [0-9a-f-]{36}' <<<"$SAMPLE_OUT" | grep -Eo '[0-9a-f-]{36}$' || true)"
SIGNING_KEY_ID="$(grep -Eo 'Generated ML-DSA-65 key pair [0-9a-f-]{36}' <<<"$SAMPLE_OUT" | grep -Eo '[0-9a-f-]{36}$' || true)"
[ -n "$SAMPLE_KEY_ID" ] && [ -n "$SIGNING_KEY_ID" ] || { echo "The sample app did not report its key pairs" >&2; exit 1; }

# A well-formed key that was never issued must be refused, and the app must say so without showing the key.
WRONG_KEY="ql_test_$(openssl rand -base64 32 | tr '+/' '-_' | tr -d '=\n' | cut -c1-43)"
WRONG_STATUS=0
WRONG_OUT="$(run_sample "$WRONG_KEY")" || WRONG_STATUS=$?
if [ "$WRONG_STATUS" -ne 1 ] || ! grep -q 'QuantumLock API error 401 unauthorized' <<<"$WRONG_OUT" \
    || grep -qF -- "$WRONG_KEY" <<<"$WRONG_OUT"; then
  echo "A wrong API key was not refused as expected (exit code $WRONG_STATUS)" >&2
  exit 1
fi
echo "A wrong API key is refused with 401 and exit code 1"

if [ "$TLS" = true ]; then
  # Without the certificate the SDK trusts the usual certificate authorities, none of which signed this one: it
  # must give up before it sends anything, and must not show the API key.
  NO_CERT_STATUS=0
  NO_CERT_OUT="$(SAMPLE_CERTIFICATE="" run_sample "$E2E_API_KEY")" || NO_CERT_STATUS=$?
  if [ "$NO_CERT_STATUS" -eq 0 ] || ! grep -q 'could not reach the QuantumLock API' <<<"$NO_CERT_OUT" \
      || grep -qF -- "$E2E_API_KEY" <<<"$NO_CERT_OUT"; then
    echo "The SDK without the certificate was not refused as expected (exit code $NO_CERT_STATUS)" >&2
    exit 1
  fi
  echo "The SDK without the backend's certificate refuses to talk to it"
fi

log "Key rotation and revocation (KAN-30)"
# On real PostgreSQL, where the row lock and the audit action check matter: the sample app's ML-KEM key pair is
# rotated with a 1-day grace period, then its replacement is revoked. The API key goes to curl in a file, never on
# the command line. The database upgrade scripts must also be safe to run on a database that already has them, twice.
printf 'X-API-Key: %s\n' "$E2E_API_KEY" >"$WORK/api-key-header"
api() { # method path [json body]; prints the response body, fails on an HTTP error
  "${CURL[@]}" -fsS -X "$1" -H @"$WORK/api-key-header" -H 'Content-Type: application/json' ${3:+--data "$3"} \
    "$SCHEME://127.0.0.1:$BACKEND_PORT$2"
}
ROTATED="$(api POST "/api/v1/keys/$SAMPLE_KEY_ID/rotate" '{"gracePeriodDays":1}')"
REPLACEMENT_ID="$(grep -Eo '"keyPairId":"[0-9a-f-]{36}"' <<<"$ROTATED" | grep -Eo '[0-9a-f-]{36}')"
[ -n "$REPLACEMENT_ID" ] && [ "$REPLACEMENT_ID" != "$SAMPLE_KEY_ID" ] || { echo "Rotation did not return a new key pair" >&2; exit 1; }
REVOKED="$(api POST "/api/v1/keys/$REPLACEMENT_ID/revoke")"
grep -q '"status":"revoked"' <<<"$REVOKED" || { echo "Revocation failed" >&2; exit 1; }
ROTATE_AGAIN="$("${CURL[@]}" -sS -o /dev/null -w '%{http_code}' -X POST -H @"$WORK/api-key-header" \
  "$SCHEME://127.0.0.1:$BACKEND_PORT/api/v1/keys/$SAMPLE_KEY_ID/rotate")"
[ "$ROTATE_AGAIN" = 400 ] || { echo "A rotated key pair was rotated again (HTTP $ROTATE_AGAIN)" >&2; exit 1; }

log "Audit log API (KAN-32)"
# Pages through the whole audit log, 7 rows at a time, and keeps the row ids in order. The database check below
# compares them with the table itself. Then one filtered page: the two rotate rows of the sample's key pair.
AUDIT_IDS=""
CURSOR=""
for _ in $(seq 1 100); do
  PAGE="$(api GET "/api/v1/audit-logs?limit=7${CURSOR:+&before=$CURSOR}")"
  AUDIT_IDS="$AUDIT_IDS$(grep -Eo '"id":"[0-9]+"' <<<"$PAGE" | grep -Eo '[0-9]+' | tr '\n' ',')"
  CURSOR="$(grep -Eo '"nextBefore":"[0-9]+"' <<<"$PAGE" | grep -Eo '[0-9]+' || true)"
  [ -n "$CURSOR" ] || break
done
AUDIT_IDS="${AUDIT_IDS%,}"
ROTATE_ROWS="$(api GET "/api/v1/audit-logs?keyPairId=$SAMPLE_KEY_ID&action=rotate" | grep -Eo '"status":"[a-z]+"' | tr '\n' ' ')"
[ "$ROTATE_ROWS" = '"status":"failure" "status":"success" ' ] ||
  { echo "Filtered audit log page is wrong: $ROTATE_ROWS" >&2; exit 1; }
echo "Read $(tr ',' '\n' <<<"$AUDIT_IDS" | grep -c .) audit rows through the API; the rotate filter found the refused and the successful rotation"

log "Key pair list pages (KAN-45)"
# Pages through the key pair list, 2 at a time, keeping the ids in order. The database check compares them with the table.
KEY_IDS=""
CURSOR=""
for _ in $(seq 1 100); do
  PAGE="$(api GET "/api/v1/keys?limit=2${CURSOR:+&before=$CURSOR}")"
  KEY_IDS="$KEY_IDS$(grep -Eo '"keyPairId":"[0-9a-f-]{36}"' <<<"$PAGE" | grep -Eo '[0-9a-f-]{36}' | tr '\n' ',')"
  CURSOR="$(grep -Eo '"nextBefore":"[0-9a-f-]{36}"' <<<"$PAGE" | grep -Eo '[0-9a-f-]{36}' || true)"
  [ -n "$CURSOR" ] || break
done
KEY_IDS="${KEY_IDS%,}"
echo "Read $(tr ',' '\n' <<<"$KEY_IDS" | grep -c .) key pairs through the API, 2 a page"
rm -f "$WORK/api-key-header"
for _ in 1 2; do
  for upgrade in 001-revoke-action.sql 002-request-counts.sql; do
    PGPASSWORD="$DB_PASSWORD" psql -X -q -v ON_ERROR_STOP=1 -U "$APP_PGUSER" -f "$ROOT/database/upgrades/$upgrade"
  done
done
echo "Rotated $SAMPLE_KEY_ID into $REPLACEMENT_ID and revoked the replacement"

log "Database check"
# Expected after the browser test, the sample app and the rotation: three ML-KEM-1024 key pairs and four ML-DSA-65 key
# pairs for the demo team (the browser rotates one of its own and revokes the old one), each private key stored only encrypted (format version byte 1, and the PKCS#8 algorithm
# identifier of either algorithm nowhere in the stored bytes), one successful "generate" audit entry per key pair, one
# successful "encapsulate" and one "decapsulate" entry for the sample app's ML-KEM key pair, one successful "sign" and
# two successful "verify" entries for its ML-DSA key pair (a "no" answer is still a successful check), the rotated key
# pair pointing at its revoked replacement, one successful and one refused "rotate" entry plus one "revoke" entry, and
# the audit log API and the key pair list API having returned every row exactly once, newest first.
RESULT="$(PGPASSWORD="$DB_PASSWORD" psql -X -tA -U "$APP_PGUSER" -v ON_ERROR_STOP=1 -v sample="$SAMPLE_KEY_ID" \
  -v signing="$SIGNING_KEY_ID" -v replacement="$REPLACEMENT_ID" -v audit_ids="$AUDIT_IDS" -v key_ids="$KEY_IDS" <<'SQL'
SELECT
  (SELECT count(*) FROM key_pairs),
  (SELECT string_agg(algorithm, ',' ORDER BY algorithm) FROM key_pairs),
  (SELECT count(*) FROM key_pairs
     WHERE get_byte(private_key_ciphertext, 0) = 1
       AND position('\x0609608648016503040403'::bytea IN private_key_ciphertext) = 0
       AND position('\x0609608648016503040312'::bytea IN private_key_ciphertext) = 0),
  (SELECT count(*) FROM audit_logs a JOIN key_pairs k ON k.key_pair_id = a.key_pair_id
     WHERE a.action = 'generate' AND a.status = 'success'),
  (SELECT count(*) FROM audit_logs
     WHERE key_pair_id = :'sample'::uuid AND action = 'encapsulate' AND status = 'success'),
  (SELECT count(*) FROM audit_logs
     WHERE key_pair_id = :'sample'::uuid AND action = 'decapsulate' AND status = 'success'),
  (SELECT count(*) FROM audit_logs
     WHERE key_pair_id = :'signing'::uuid AND action = 'sign' AND status = 'success'),
  (SELECT count(*) FROM audit_logs
     WHERE key_pair_id = :'signing'::uuid AND action = 'verify' AND status = 'success'),
  (SELECT status || ',' || (replaced_by = :'replacement'::uuid) || ',' || (grace_period_ends_at - rotated_at)
     FROM key_pairs WHERE key_pair_id = :'sample'::uuid),
  (SELECT status FROM key_pairs WHERE key_pair_id = :'replacement'::uuid),
  (SELECT string_agg(action || ':' || status, ',' ORDER BY action, status) FROM audit_logs
     WHERE key_pair_id IN (:'sample'::uuid, :'replacement'::uuid) AND action IN ('rotate', 'revoke')),
  (SELECT string_agg(log_id::text, ',' ORDER BY created_at DESC, log_id DESC) FROM audit_logs) = :'audit_ids',
  (SELECT string_agg(key_pair_id::text, ',' ORDER BY created_at DESC, key_pair_id DESC) FROM key_pairs) = :'key_ids'
SQL
)"
EXPECTED="7|ML-DSA-65,ML-DSA-65,ML-DSA-65,ML-DSA-65,ML-KEM-1024,ML-KEM-1024,ML-KEM-1024|7|7|1|1|1|2|rotated,true,1 day|revoked|revoke:success,rotate:failure,rotate:success|t|t"
echo "key pairs | algorithms | stored encrypted | generate audit rows | sample encapsulate | sample decapsulate | sample sign | sample verify | rotated | replacement | rotate and revoke audit rows | audit log API matches | key list API matches"
echo "$RESULT"
if [ "$RESULT" != "$EXPECTED" ]; then
  echo "Database check failed. Expected $EXPECTED" >&2
  exit 1
fi

log "End-to-end test passed$([ "$TLS" = true ] && echo ' (TLS)' || true)"
