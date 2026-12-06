SELECT 'catalogo', objeto, 'encontrado', cantidad
FROM (VALUES ('tablas', :n3_tablas), ('columnas', :n3_columnas),
    ('restricciones', :n3_restricciones), ('indices', :n3_indices)) AS o(objeto, cantidad);

-- Inventario acotado a nombres del repositorio, incluso si no hay perfil compatible.
WITH tablas_publicas AS (
    SELECT c.oid, c.relname FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
    WHERE n.nspname = 'public' AND c.relkind = 'r'
), controles AS (
    SELECT 'tabla' AS clase, nombre, EXISTS (
        SELECT 1 FROM tablas_publicas t WHERE t.relname = nombre
    ) AS presente
    FROM (VALUES ('asistencia'), ('socio'), ('socio_membresia'), ('pago'), ('detalle_pago'),
        ('producto'), ('membresia'), ('gasto'), ('descuento'), ('cambio_cobertura')) AS r(nombre)
    UNION ALL
    SELECT 'columna', tabla || '.' || columna, EXISTS (
        SELECT 1 FROM tablas_publicas t JOIN pg_attribute a ON a.attrelid = t.oid
        WHERE t.relname = tabla AND a.attname = columna AND a.attnum > 0 AND NOT a.attisdropped
    )
    FROM (VALUES ('asistencia','id_sm'), ('socio','activo'), ('socio','identidad_cobertura'),
        ('socio','version'), ('producto','stock'), ('producto','version'), ('detalle_pago','cantidad'),
        ('pago','idempotency_key'), ('pago','command_fingerprint'), ('pago','command_actor'),
        ('gasto','idempotency_key'), ('gasto','command_fingerprint'), ('gasto','command_actor'),
        ('socio_membresia','version'), ('socio_membresia','duracion_contratada'),
        ('membresia','version'), ('descuento','version')) AS r(tabla, columna)
    UNION ALL
    SELECT 'restriccion', nombre, EXISTS (
        SELECT 1 FROM tablas_publicas t JOIN pg_constraint c ON c.conrelid = t.oid
        WHERE t.relname = tabla AND c.conname = nombre
    )
    FROM (VALUES ('asistencia','fk_asistencia_socio'), ('asistencia','fk_asistencia_contrato_socio'),
        ('asistencia','ck_asistencia_atribuida_valida'), ('socio_membresia','uq_contrato_socio'),
        ('socio_membresia','ck_socio_membresia_contrato'), ('producto','chk_producto_stock_no_negativo'),
        ('pago','fk_pago_socio'), ('pago','fk_pago_empleado'),
        ('cambio_cobertura','cambio_cobertura_operacion_check')) AS r(tabla, nombre)
    UNION ALL
    SELECT 'indice', nombre, EXISTS (
        SELECT 1 FROM tablas_publicas t JOIN pg_index i ON i.indrelid = t.oid
        JOIN pg_class c ON c.oid = i.indexrelid AND c.relname = nombre
        WHERE t.relname = tabla AND i.indisvalid AND i.indisready AND i.indislive
    )
    FROM (VALUES ('asistencia','uq_asistencia_dni_fecha'), ('asistencia','ix_asistencia_contrato'),
        ('pago','idx_pago_idempotency_key'), ('gasto','idx_gasto_idempotency_key'),
        ('cambio_cobertura','ix_cambio_cobertura_socio_membresia'),
        ('cambio_cobertura','ix_cambio_cobertura_pago')) AS r(tabla, nombre)
)
SELECT 'existencia_' || clase, nombre, CASE WHEN presente THEN 'presente' ELSE 'ausente' END, NULL::bigint
FROM controles ORDER BY clase, nombre;

SELECT coalesce(max(r.version) FILTER (WHERE r.firmas = :'n3_firmas'::jsonb
    OR (r.version = 9 AND current_setting('server_version_num')::integer = 140024
        AND :'n3_firmas'::jsonb = jsonb_set(r.firmas, '{restricciones}',
            to_jsonb('1a877d776861a679c59abc8dac1722de'::text)))), 0) AS fisica
FROM jsonb_to_recordset(:'n3_referencia'::jsonb) AS r(version integer, firmas jsonb)
\gset n3_

SELECT :n3_fisica > 0 AND :'n3_sin_escritura_catalogo'::boolean AND :'n3_lectura_datos'::boolean AS datos,
       :n3_fisica >= 11 AS snapshot,
       :n3_fisica >= 12 AS atribucion,
       :n3_fisica >= 10 AS comando,
       :n3_fisica >= 13 AS edicion
\gset n3_

SELECT 'catalogo', 'esquema_v1_v13',
    CASE WHEN :n3_fisica = 0 THEN 'incompatible' ELSE 'coincide' END,
    nullif(:n3_fisica, 0)
UNION ALL
SELECT 'catalogo', 'permisos_automatizados',
    CASE WHEN NOT :'n3_sin_escritura_catalogo'::boolean THEN 'escritura_o_admin_detectado_o_sin_usage'
         WHEN NOT :'n3_lectura_datos'::boolean THEN 'lectura_insuficiente'
         ELSE 'sin_escritura_detectada_en_alcance' END, NULL;

\if :n3_datos
\else
    -- Mostrar las categorías divergentes respecto de la referencia más cercana.
    WITH diferencias AS (
        SELECT r.version, array_agg(c.grupo ORDER BY c.grupo) FILTER (
            WHERE r.firmas -> c.grupo IS DISTINCT FROM :'n3_firmas'::jsonb -> c.grupo
        ) AS grupos
        FROM jsonb_to_recordset(:'n3_referencia'::jsonb) AS r(version integer, firmas jsonb)
        CROSS JOIN (VALUES ('tablas'), ('columnas'), ('restricciones'), ('indices'),
                           ('secuencias'), ('fecha_arg')) AS c(grupo)
        GROUP BY r.version
    ), cercana AS (
        SELECT version, grupos FROM diferencias ORDER BY cardinality(grupos) NULLS FIRST, version DESC LIMIT 1
    )
    SELECT 'diferencia_catalogo', grupo, 'diverge_de_referencia', version
    FROM cercana CROSS JOIN LATERAL unnest(grupos) AS grupo;
\endif
