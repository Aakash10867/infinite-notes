#!/bin/bash
# The rules of the shared books on a database of our own, so that no test ever touches the real server.
set -e
cd "$(dirname "$0")"
docker run -d --name db --network host -e POSTGRES_PASSWORD=test postgres:17 -p 5433 >/dev/null
for n in $(seq 1 40); do docker exec db psql -U postgres -p 5433 -h 127.0.0.1 -c "select 1" >/dev/null 2>&1 && break; sleep 1; done
for f in before.sql ../../supabase/shared/001_shared.sql ../../supabase/shared/002_ai_door.sql; do docker exec -i db psql -q -U postgres -p 5433 -h 127.0.0.1 -v ON_ERROR_STOP=1 < $f; done
docker run -d --name api --network host -e PGRST_DB_URI=postgres://authenticator:test@127.0.0.1:5433/postgres -e PGRST_DB_SCHEMAS=public -e PGRST_DB_ANON_ROLE=anon -e PGRST_JWT_SECRET=only-for-the-tests-own-server-0000000 -e PGRST_SERVER_PORT=3000 postgrest/postgrest:v12.2.3 >/dev/null
nohup python3 front.py > /tmp/front.log 2>&1 &
for n in $(seq 1 20); do curl -s -o /dev/null http://127.0.0.1:3000/ && break; sleep 1; done
echo "server is up"
