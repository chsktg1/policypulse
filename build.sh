#!/usr/bin/env bash
# PolicyPulse build + test: JDK only, no Maven, no external dependencies.
# 1) Compiles src + test, runs the hand-rolled unit/integration harness.
# 2) Starts the real HTTP server and smoke-tests every endpoint with curl.
set -euo pipefail
cd "$(dirname "$0")"

rm -rf out
mkdir -p out
find src test -name '*.java' > sources.txt
javac -d out @sources.txt
rm -f sources.txt

java -cp out policypulse.TestMain

echo "---- HTTP smoke (curl against the real server) ----"
PORT=18099
java -cp out policypulse.Main "$PORT" > /tmp/policypulse-server.log 2>&1 &
SERVER_PID=$!
cleanup() { kill "$SERVER_PID" 2>/dev/null || true; wait "$SERVER_PID" 2>/dev/null || true; }
trap cleanup EXIT

for i in $(seq 1 50); do
  if curl -s -m 2 "http://127.0.0.1:$PORT/health" > /dev/null 2>&1; then break; fi
  sleep 0.2
done

HTTP_PASS=0
HTTP_FAIL=0
http_check() { # name, expected_substring, actual
  if [[ "$3" == *"$2"* ]]; then echo "PASS $1"; HTTP_PASS=$((HTTP_PASS+1));
  else echo "FAIL $1 (got: $3)"; HTTP_FAIL=$((HTTP_FAIL+1)); fi
}

BASE="http://127.0.0.1:$PORT"
http_check "GET /health returns ok" '"status":"ok"' "$(curl -s -m 5 "$BASE/health")"
http_check "POST /v1/policies creates ACTIVE policy with remainder-adjusted schedule" '"status":"ACTIVE"' \
  "$(curl -s -m 5 -X POST "$BASE/v1/policies" -H 'Content-Type: application/json' \
      -d '{"id":"H1","holderName":"Ann","annualPremiumCents":100001,"mode":"MONTHLY","startDate":"2026-01-01"}')"
http_check "POST /v1/policies schedule contains final remainder installment 8338" '8338' \
  "$(curl -s -m 5 "$BASE/v1/policies/H1")"
http_check "POST /v1/payments records first installment" '"paidInstallments":1' \
  "$(curl -s -m 5 -X POST "$BASE/v1/payments" -H 'Content-Type: application/json' \
      -d '{"policyId":"H1","amountCents":8333,"paymentDate":"2026-01-01"}')"
http_check "GET /v1/lapse-risk lists policy due 2026-02-01" '2026-02-01' \
  "$(curl -s -m 5 "$BASE/v1/lapse-risk?asOf=2026-01-15&days=30")"
CODE="$(curl -s -m 5 -o /dev/null -w '%{http_code}' "$BASE/v1/policies/NOPE")"
http_check "GET unknown policy returns 404" '404' "$CODE"

echo "HTTP TOTAL: $((HTTP_PASS+HTTP_FAIL))  PASS: $HTTP_PASS  FAIL: $HTTP_FAIL"
if [[ "$HTTP_FAIL" -gt 0 ]]; then exit 1; fi
echo "BUILD OK"
