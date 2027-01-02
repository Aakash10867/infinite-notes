#!/bin/bash
# The rules of the shared notes on a database of our own, and Supabase's own live server beside it, so that no test ever touches the real one.
set -e
cd "$(dirname "$0")"; KEY=only-for-the-tests-own-server-0000000
sql() { docker exec -i db psql -q -U postgres -p 5433 -h 127.0.0.1 -v ON_ERROR_STOP=1 "$@"; }
docker run -d --name db --network host -e POSTGRES_PASSWORD=test postgres:17 -p 5433 -c wal_level=logical -c max_connections=300 >/dev/null
for n in $(seq 1 40); do sql -c "select 1" >/dev/null 2>&1 && break; sleep 1; done
for f in before.sql ../../supabase/shared/00[123]*.sql; do sql < $f; done
python3 - $KEY > /tmp/anon <<'PY'
import base64, hashlib, hmac, json, sys
b = lambda x: base64.urlsafe_b64encode(x).decode().rstrip("=")
t = b(json.dumps({"alg": "HS256", "typ": "JWT"}).encode()) + "." + b(json.dumps({"role": "anon", "iss": "supabase", "exp": 4102444800}).encode())
print(t + "." + b(hmac.new(sys.argv[1].encode(), t.encode(), hashlib.sha256).digest()))
PY
docker run -d --name api --network host -e PGRST_DB_URI=postgres://authenticator:test@127.0.0.1:5433/postgres -e PGRST_DB_SCHEMAS=public -e PGRST_DB_ANON_ROLE=anon -e PGRST_JWT_SECRET=$KEY -e PGRST_SERVER_PORT=3000 postgrest/postgrest:v12.2.3 >/dev/null
docker run -d --name live --network host -e PORT=4000 -e DB_HOST=127.0.0.1 -e DB_PORT=5433 -e DB_USER=supabase_admin -e DB_PASSWORD=test -e DB_NAME=postgres -e "DB_AFTER_CONNECT_QUERY=SET search_path TO _realtime" -e DB_ENC_KEY=supabaserealtime \
  -e API_JWT_SECRET=$KEY -e METRICS_JWT_SECRET=$KEY -e SECRET_KEY_BASE=$KEY$KEY -e "ERL_AFLAGS=-proto_dist inet_tcp" -e "DNS_NODES=''" -e RLIMIT_NOFILE=10000 -e APP_NAME=realtime -e SEED_SELF_HOST=true -e RUN_JANITOR=false ${LIVE:-supabase/realtime:v2.34.47} >/dev/null
nohup python3 front.py > /tmp/front.log 2>&1 &
for n in $(seq 1 20); do curl -s -o /dev/null http://127.0.0.1:3000/ && break; sleep 1; done
for n in $(seq 1 60); do curl -s -o /dev/null http://127.0.0.1:4000/ && break; sleep 1; done
# The live server makes its own table when somebody knocks for the first time; then our rules go on it.
pip -q install websockets 2>/dev/null || pip -q install --break-system-packages websockets
python3 knock.py first || true
for n in $(seq 1 30); do [ "$(sql -Atc "select to_regclass('realtime.messages') is not null and to_regprocedure('realtime.topic()') is not null")" = t ] && break; sleep 1; done
sql < ../../supabase/shared/004_live.sql
python3 knock.py
echo "server is up"
