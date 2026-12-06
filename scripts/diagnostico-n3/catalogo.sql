-- Firmas por categoría. search_path debe ser pg_catalog para que el deparse
-- califique referencias a public. Los nombres y definiciones no salen al CSV.
WITH tablas AS (
    SELECT c.*
    FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
    WHERE n.nspname = 'public' AND c.relname IN (
        'asistencia', 'grupo_muscular', 'ejercicio', 'puesto', 'empleado', 'socio',
        'usuario', 'medio_pago', 'gasto', 'membresia', 'socio_membresia', 'pago',
        'producto', 'detalle_pago', 'rutina', 'rutina_detalle', 'rutina_detalle_cargas',
        'descuento', 'cambio_cobertura'
    )
), secuencias AS (
    SELECT c.relname, s.*
    FROM pg_sequence s JOIN pg_class c ON c.oid = s.seqrelid
    JOIN pg_namespace n ON n.oid = c.relnamespace
    WHERE n.nspname = 'public' AND (
        c.relname IN ('usuario_seq', 'dni_provisorio_seq') OR EXISTS (
            SELECT 1 FROM pg_depend d JOIN tablas t ON t.oid = d.refobjid
            WHERE d.classid = 'pg_class'::regclass AND d.objid = c.oid
              AND d.refclassid = 'pg_class'::regclass AND d.deptype IN ('a', 'i')
        )
    )
), objetos AS (
    SELECT 'tablas' AS grupo, jsonb_build_array(relname, relkind, relpersistence,
        relrowsecurity, relforcerowsecurity, relispartition,
        (SELECT amname FROM pg_am WHERE oid = relam),
        EXISTS (SELECT 1 FROM pg_inherits WHERE inhparent = tablas.oid OR inhrelid = tablas.oid))::text AS firma
    FROM tablas
    UNION ALL
    SELECT 'columnas', jsonb_build_array(t.relname, a.attname, format_type(a.atttypid, a.atttypmod),
        a.attnotnull, a.attidentity, a.attgenerated, a.attcollation::regcollation::text,
        pg_get_expr(d.adbin, d.adrelid))::text
    FROM tablas t JOIN pg_attribute a ON a.attrelid = t.oid
    LEFT JOIN pg_attrdef d ON d.adrelid = a.attrelid AND d.adnum = a.attnum
    WHERE a.attnum > 0 AND NOT a.attisdropped
    UNION ALL
    SELECT 'restricciones', jsonb_build_array(t.relname, c.conname, c.convalidated,
        pg_get_constraintdef(c.oid))::text
    FROM tablas t JOIN pg_constraint c ON c.conrelid = t.oid
    UNION ALL
    SELECT 'indices', jsonb_build_array(t.relname, i.indisvalid, i.indisready,
        i.indislive, pg_get_indexdef(i.indexrelid))::text
    FROM tablas t JOIN pg_index i ON i.indrelid = t.oid
    UNION ALL
    SELECT 'secuencias', jsonb_build_array(relname, format_type(seqtypid, NULL), seqstart,
        seqincrement, seqmin, seqmax, seqcache, seqcycle)::text
    FROM secuencias
    UNION ALL
    SELECT 'fecha_arg', jsonb_build_array(p.prosrc, p.provolatile, p.proparallel,
        p.prosecdef, p.proconfig, p.prorettype::regtype::text,
        p.prolang = (SELECT oid FROM pg_language WHERE lanname = 'sql'))::text
    FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace
    WHERE n.nspname = 'public' AND p.proname = 'fecha_arg'
      AND p.proargtypes = '1184'::oidvector
), firmas AS (
    SELECT grupo, md5(string_agg(firma, E'\n' ORDER BY firma COLLATE "C")) AS valor
    FROM objetos GROUP BY grupo
)
SELECT coalesce(jsonb_object_agg(grupo, valor), '{}'::jsonb) AS firmas,
    (SELECT count(*) FROM tablas) AS tablas,
    (SELECT count(*) FROM objetos WHERE grupo = 'columnas') AS columnas,
    (SELECT count(*) FROM objetos WHERE grupo = 'restricciones') AS restricciones,
    (SELECT count(*) FROM objetos WHERE grupo = 'indices') AS indices
FROM firmas
\gset n3_
