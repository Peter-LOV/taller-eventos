#!/usr/bin/env bash
# Un rol y un esquema por servicio: cada uno solo accede a SU esquema (propiedad de los datos).
# Las tablas las crea cada servicio al arrancar (DDL idempotente).
set -euo pipefail
psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" \
     -v ped_pwd="$PEDIDOS_DB_PASSWORD" -v pag_pwd="$PAGOS_DB_PASSWORD" -v inv_pwd="$INVENTARIO_DB_PASSWORD" <<'SQL'
SELECT format('CREATE ROLE pedidos_user     LOGIN PASSWORD %L', :'ped_pwd') \gexec
SELECT format('CREATE ROLE pagos_user       LOGIN PASSWORD %L', :'pag_pwd') \gexec
SELECT format('CREATE ROLE inventario_user  LOGIN PASSWORD %L', :'inv_pwd') \gexec
CREATE SCHEMA pedidos    AUTHORIZATION pedidos_user;
CREATE SCHEMA pagos      AUTHORIZATION pagos_user;
CREATE SCHEMA inventario AUTHORIZATION inventario_user;
SQL
