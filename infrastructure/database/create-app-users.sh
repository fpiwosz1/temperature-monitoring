#!/bin/sh
# Runs only when the postgres container initialises an empty data volume, after init.sql.
# The passwords come from the --env-file passed to docker compose, never from the repository.
: "${AUTH_DB_PASSWORD:?AUTH_DB_PASSWORD must be set}"
: "${TEMP_DB_PASSWORD:?TEMP_DB_PASSWORD must be set}"

psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" \
    -v auth_password="$AUTH_DB_PASSWORD" \
    -v temp_password="$TEMP_DB_PASSWORD" <<'EOSQL'
CREATE USER authuser WITH PASSWORD :'auth_password';
CREATE USER tempuser WITH PASSWORD :'temp_password';

GRANT CONNECT ON DATABASE temperature_monitoring TO authuser;
GRANT CONNECT ON DATABASE temperature_monitoring TO tempuser;

GRANT USAGE ON SCHEMA public TO authuser;
GRANT USAGE ON SCHEMA public TO tempuser;

GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE users TO authuser;

GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE series TO tempuser;
GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE measurements TO tempuser;

GRANT USAGE, SELECT ON SEQUENCE users_id_seq TO authuser;
GRANT USAGE, SELECT ON SEQUENCE series_id_seq TO tempuser;
GRANT USAGE, SELECT ON SEQUENCE measurements_id_seq TO tempuser;
EOSQL
