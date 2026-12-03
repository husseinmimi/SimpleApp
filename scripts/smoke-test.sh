#!/usr/bin/env bash
#
# Smoke test for the todo API.
#
#   scripts/smoke-test.sh [BASE_URL ...]
#
# Runs a create / read / update / delete round trip against every base URL
# (default: http://localhost:8080). When several URLs are given it also checks
# that a todo written through one service can be read through the others,
# which is only true when they all share the same database.
#
#   scripts/smoke-test.sh http://localhost:8081 http://localhost:8082 http://localhost:8083
#
# Needs only bash and curl. Exit status: 0 when every check passed, 1 otherwise.

set -u

if ! command -v curl >/dev/null 2>&1; then
  echo "smoke-test: curl is required" >&2
  exit 2
fi

[ "$#" -gt 0 ] || set -- "http://localhost:8080"

# Drop a trailing slash from every base URL, so that "$base/api/..." never contains "//".
urls=()
for base in "$@"; do
  urls+=("${base%/}")
done
set -- "${urls[@]}"

failures=0
STATUS=""
BODY=""

pass() { printf '  ok    %s\n' "$1"; }
fail() { printf '  FAIL  %s\n' "$1"; failures=$((failures + 1)); }

# request METHOD URL [JSON_BODY] -> sets STATUS (HTTP code, 000 if unreachable) and BODY
request() {
  local method=$1 url=$2 out
  if [ "$#" -ge 3 ]; then
    out=$(curl -sS -m 10 -X "$method" -H 'Content-Type: application/json' -d "$3" -w '\n%{http_code}' "$url" 2>&1)
  else
    out=$(curl -sS -m 10 -X "$method" -w '\n%{http_code}' "$url" 2>&1)
  fi
  STATUS=${out##*$'\n'}
  BODY=${out%$'\n'*}
  BODY=${BODY%$'\n'}
}

# expect CODE DESCRIPTION -> compares with STATUS of the last request
expect() {
  if [ "$STATUS" = "$1" ]; then
    pass "$2 -> $1"
  else
    fail "$2: expected HTTP $1, got $STATUS: $BODY"
  fi
}

# body_has DESCRIPTION REGEX -> the last BODY must match the extended regex
body_has() {
  if printf '%s' "$BODY" | grep -Eq "$2"; then
    pass "$1"
  else
    fail "$1: unexpected body: $BODY"
  fi
}

field() { printf '%s' "$BODY" | sed -n "s/.*\"$1\"[[:space:]]*:[[:space:]]*\"\{0,1\}\([^\",}]*\).*/\1/p"; }

crud_round_trip() {
  local base=$1 language id title
  title="smoke test $(date +%s) $$"

  request GET "$base/healthz"
  if [ "$STATUS" = "000" ]; then
    fail "cannot reach $base: $BODY"
    return
  fi
  expect 200 "GET /healthz"
  body_has "health reports the database as up" '"database"[[:space:]]*:[[:space:]]*"up"'

  request GET "$base/"
  expect 200 "GET /"
  language=$(field language)
  [ -n "$language" ] && pass "served by the $language implementation" || fail "GET / did not report a language"

  request POST "$base/api/todos" "{\"title\": \"$title\"}"
  expect 201 "POST /api/todos"
  id=$(field id)
  if [ -z "$id" ]; then
    fail "POST /api/todos returned no id, skipping the rest for $base"
    return
  fi
  body_has "new todo is not done" '"done"[[:space:]]*:[[:space:]]*false'
  body_has "new todo is marked created_by $language" "\"created_by\"[[:space:]]*:[[:space:]]*\"$language\""

  request GET "$base/api/todos/$id"
  expect 200 "GET /api/todos/$id"
  body_has "todo has the title that was sent" "\"title\"[[:space:]]*:[[:space:]]*\"$title\""

  request GET "$base/api/todos"
  expect 200 "GET /api/todos"
  body_has "list contains todo $id" "\"id\"[[:space:]]*:[[:space:]]*$id[,}]"

  request PUT "$base/api/todos/$id" "{\"title\": \"$title (updated)\", \"done\": true}"
  expect 200 "PUT /api/todos/$id"
  body_has "todo is now done" '"done"[[:space:]]*:[[:space:]]*true'

  request POST "$base/api/todos" '{"title": "   "}'
  expect 400 "POST /api/todos with a blank title"

  request POST "$base/api/todos" 'this is not json'
  expect 400 "POST /api/todos with a malformed body"

  request DELETE "$base/api/todos/$id"
  expect 204 "DELETE /api/todos/$id"

  request GET "$base/api/todos/$id"
  expect 404 "GET /api/todos/$id after the delete"
}

shared_database_check() {
  local first=$1 id other last
  shift
  request POST "$first/api/todos" '{"title": "shared database check"}'
  expect 201 "create through $first"
  id=$(field id)
  if [ -z "$id" ]; then
    fail "no id returned, skipping the shared database check"
    return
  fi
  last=$first
  for other in "$@"; do
    request GET "$other/api/todos/$id"
    expect 200 "read todo $id through $other"
    last=$other
  done
  request DELETE "$last/api/todos/$id"
  expect 204 "delete todo $id through $last"
  request GET "$first/api/todos/$id"
  expect 404 "todo $id is gone when asked through $first"
  [ "$STATUS" = "404" ] || request DELETE "$first/api/todos/$id"   # do not leave the test row behind
}

for base in "$@"; do
  printf '\n== %s\n' "$base"
  crud_round_trip "$base"
done

if [ "$#" -gt 1 ]; then
  printf '\n== shared database\n'
  shared_database_check "$@"
fi

printf '\n'
if [ "$failures" -eq 0 ]; then
  echo "All checks passed."
else
  echo "$failures check(s) failed."
  exit 1
fi
