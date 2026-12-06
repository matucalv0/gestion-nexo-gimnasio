-- No leer vistas, relaciones heredadas, RLS ni columnas de tipo distinto.
WITH historia AS (
    SELECT c.oid, c.relkind = 'r' AND NOT c.relrowsecurity AND NOT c.relispartition
        AND NOT EXISTS (SELECT 1 FROM pg_inherits WHERE inhparent = c.oid OR inhrelid = c.oid)
         AND has_schema_privilege(n.oid, 'USAGE')
         AND :'n3_sin_escritura_catalogo'::boolean
         AND has_table_privilege(c.oid, 'SELECT') AS legible
    FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
    WHERE n.nspname = 'public' AND c.relname = 'flyway_schema_history'
)
SELECT EXISTS (SELECT 1 FROM historia) AS historia_existe,
    EXISTS (SELECT 1 FROM historia h WHERE h.legible AND 5 = (
        SELECT count(*) FROM pg_attribute a
        WHERE a.attrelid = h.oid AND a.attnum > 0 AND NOT a.attisdropped
          AND (a.attname, a.atttypid) IN (('version', 'varchar'::regtype), ('type', 'varchar'::regtype),
                                       ('checksum', 'integer'::regtype), ('success', 'boolean'::regtype),
                                       ('installed_rank', 'integer'::regtype))
    )) AS historia_legible
\gset n3_

SELECT 'checksum_esperado', 'V' || r.version, 'crc32_flyway', r.checksum
FROM jsonb_to_recordset(:'n3_referencia'::jsonb) AS r(version integer, checksum integer)
ORDER BY r.version;

\set n3_historia_confiable false
\if :n3_historia_legible
    WITH versiones AS (
        SELECT version FROM jsonb_to_recordset(:'n3_referencia'::jsonb) AS r(version integer)
        UNION ALL SELECT 0
    ), orden AS (
        SELECT h.installed_rank, h.success, h."type" COLLATE "C" AS tipo, v.version,
            row_number() OVER instalacion AS posicion,
            lag(v.version) OVER instalacion AS version_anterior
        FROM public.flyway_schema_history h
        LEFT JOIN versiones v ON h.version COLLATE "C" = v.version::text
        WINDOW instalacion AS (ORDER BY h.installed_rank)
    ), resumen AS (
        SELECT count(*) FILTER (WHERE success IS DISTINCT FROM true) AS fallidas,
            count(*) FILTER (WHERE tipo = 'BASELINE') AS baselines,
            max(version) FILTER (WHERE tipo = 'BASELINE') AS base,
            count(*) FILTER (WHERE ((tipo = 'BASELINE' AND version >= 0)
                OR (tipo = 'SQL' AND version > 0)) IS NOT TRUE) AS ajenas,
            count(*) FILTER (WHERE (tipo = 'BASELINE' AND posicion <> 1) OR version <= version_anterior
                OR installed_rank IS NULL OR installed_rank <= 0) AS orden_invalido,
            count(installed_rank) - count(DISTINCT installed_rank) AS ranks_repetidos,
            count(*) FILTER (WHERE installed_rank IS DISTINCT FROM posicion) AS discontinuidades
        FROM orden
    )
    SELECT fallidas, baselines, coalesce(base, 0) AS base, ajenas, discontinuidades,
        orden_invalido + ranks_repetidos AS orden_invalido
    FROM resumen
    \gset n3_

    SELECT 'flyway', 'migraciones_fallidas', 'encontrado', :n3_fallidas
    UNION ALL SELECT 'flyway', 'filas_fuera_de_referencia', 'encontrado', :n3_ajenas
    UNION ALL SELECT 'flyway', 'orden_o_rank_invalido', 'encontrado', :n3_orden_invalido
    UNION ALL SELECT 'flyway', 'ranks_discontinuos', 'encontrado', :n3_discontinuidades
    UNION ALL SELECT 'flyway', 'lineas_base', 'encontrado', :n3_baselines
    UNION ALL SELECT 'flyway', 'version_linea_base', 'version', :n3_base WHERE :n3_baselines > 0;

    WITH esperadas AS (
        SELECT * FROM jsonb_to_recordset(:'n3_referencia'::jsonb) AS r(version integer, checksum integer)
    ), comparacion AS (
        SELECT e.version, e.checksum, count(h.version) AS filas,
            count(h.version) FILTER (WHERE h.success IS TRUE AND h.checksum = e.checksum) AS correctas,
            count(h.version) FILTER (WHERE h.success IS DISTINCT FROM true) AS fallidas
        FROM esperadas e LEFT JOIN public.flyway_schema_history h
          ON h.version COLLATE "C" = e.version::text AND h."type" COLLATE "C" = 'SQL'
        GROUP BY e.version, e.checksum
    )
    SELECT CASE
        WHEN :n3_fallidas > 0 THEN 'fallido'
        WHEN :n3_ajenas > 0 OR :n3_orden_invalido > 0 OR :n3_baselines > 1
            OR :n3_fisica = 0 OR :n3_base > :n3_fisica
            OR bool_or(filas > 1 OR correctas <> filas
                OR (filas > 0 AND (version <= :n3_base OR version > :n3_fisica))) THEN 'incompatible'
        WHEN :n3_discontinuidades > 0
            OR bool_or(version > :n3_base AND version <= :n3_fisica AND filas = 0) THEN 'incompleto'
        ELSE 'coincide'
        END AS historia_estado,
        jsonb_agg(to_jsonb(comparacion) ORDER BY version) AS comparacion
    FROM comparacion
    \gset n3_

    SELECT :'n3_historia_estado' = 'coincide' AS n3_historia_confiable
    \gset

    SELECT 'flyway', 'historial_vs_catalogo', :'n3_historia_estado', NULL
    UNION ALL
    SELECT 'flyway', 'V' || r.version,
        CASE WHEN r.fallidas > 0 THEN 'fallida'
             WHEN r.filas > 1 THEN 'repetida'
             WHEN r.correctas = 1 AND :'n3_historia_confiable'::boolean THEN 'aplicada_checksum_ok'
             WHEN r.correctas = 1 THEN 'registrada_checksum_ok_historial_no_conciliado'
             WHEN r.filas = 1 THEN 'checksum_distinto_o_ausente'
             WHEN r.version <= :n3_base AND :'n3_historia_confiable'::boolean THEN 'cubierta_por_baseline_sin_verificar'
             WHEN :'n3_historia_confiable'::boolean THEN 'pendiente'
             ELSE 'ausente_estado_no_confirmado' END, r.filas
    FROM jsonb_to_recordset(:'n3_comparacion'::jsonb)
        AS r(version integer, filas bigint, correctas bigint, fallidas bigint)
    UNION ALL
    SELECT 'checksum_registrado', 'V' || r.version,
        CASE WHEN h.success IS TRUE THEN 'exitoso' ELSE 'no_exitoso' END, h.checksum
    FROM jsonb_to_recordset(:'n3_referencia'::jsonb) AS r(version integer)
    JOIN public.flyway_schema_history h
      ON h.version COLLATE "C" = r.version::text AND h."type" COLLATE "C" = 'SQL';
\else
    SELECT 'flyway', 'historial',
        CASE WHEN :'n3_historia_existe'::boolean THEN 'no_legible_o_incompatible' ELSE 'ausente' END, NULL::bigint;
\endif
