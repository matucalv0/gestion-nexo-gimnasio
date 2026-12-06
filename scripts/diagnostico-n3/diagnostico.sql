\set ON_ERROR_STOP on
\pset pager off

BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY;
SET LOCAL search_path = pg_catalog;
SET LOCAL statement_timeout = '20s';
SET LOCAL lock_timeout = '1s';
SET LOCAL idle_in_transaction_session_timeout = '15s';
SET LOCAL row_security = off;

\set n3_fin omitido
\ir destino.sql

\if :n3_destino
    SELECT 'control', 'postgresql', 'version_num', current_setting('server_version_num')::integer;
    SELECT 'control', 'transaccion', CASE WHEN current_setting('transaction_read_only') = 'on'
         AND current_setting('transaction_isolation') = 'repeatable read' THEN 'repeatable_read_read_only'
         ELSE 'incompatible' END, NULL::bigint;
    SELECT version_num = 140024 OR version_num BETWEEN 150000 AND 169999 AS n3_servidor
    FROM (SELECT current_setting('server_version_num')::integer AS version_num) AS servidor
    \gset

    \if :n3_servidor
        \ir referencia.sql
        \ir catalogo.sql
        \ir permisos.sql
        \ir tecnico.sql
        \ir historial.sql
        \ir efectos-v6-v7.sql

        \if :n3_datos
            \ir datos.sql
            \ir impacto.sql
            \set n3_fin completo
        \else
            SELECT 'control', 'datos_e_impacto', 'omitido_precondicion', NULL::bigint;
        \endif
    \else
        SELECT 'control', 'catalogo_historial_datos_e_impacto', 'postgresql_no_admitido', NULL::bigint;
    \endif
\endif

ROLLBACK;
SELECT 'control', 'fin_rollback', :'n3_fin', NULL::bigint;
