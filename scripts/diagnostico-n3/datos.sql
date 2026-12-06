-- Períodos efectivos inclusivos. max acumulado evita falsos huecos con intervalos anidados.
WITH ordenados AS (
    SELECT fecha_inicio, max(coalesce(fecha_hasta, 'infinity'::date)) OVER (
        PARTITION BY dni_socio ORDER BY fecha_inicio, id_sm ROWS BETWEEN UNBOUNDED PRECEDING AND 1 PRECEDING
    ) AS fin_previo
    FROM public.socio_membresia
    WHERE activo AND isfinite(fecha_inicio)
      AND (fecha_hasta IS NULL OR (isfinite(fecha_hasta) AND fecha_hasta >= fecha_inicio))
)
SELECT 'datos', 'contratos_activos_superpuestos', 'conciliar',
    count(*) FILTER (WHERE fecha_inicio <= fin_previo) FROM ordenados
UNION ALL
SELECT 'datos', 'brechas_entre_contratos_activos', 'contexto',
    count(*) FILTER (WHERE CASE WHEN isfinite(fin_previo) THEN fecha_inicio - fin_previo > 1 END)
    FROM ordenados;

SELECT 'datos', control, criterio, cantidad
FROM (
    SELECT count(*) FILTER (WHERE NOT isfinite(fecha_inicio)
        OR (fecha_hasta IS NOT NULL AND (NOT isfinite(fecha_hasta) OR fecha_hasta < fecha_inicio))) AS fechas,
        count(*) FILTER (WHERE activo AND fecha_hasta IS NULL) AS abiertos,
        count(*) FILTER (WHERE precio IS NULL) AS precio_desconocido
    FROM public.socio_membresia
) c
CROSS JOIN LATERAL (VALUES ('fechas_contrato_invalidas', 'conciliar', fechas),
    ('contratos_activos_fin_abierto', 'conciliar', abiertos),
    ('contratos_precio_desconocido', 'contexto', precio_desconocido)) r(control, criterio, cantidad);

WITH vinculos AS (
    SELECT d.id_sm, d.id_pago, p.estado, p.dni_socio
    FROM public.detalle_pago d JOIN public.pago p USING (id_pago)
    WHERE d.id_sm IS NOT NULL
), por_contrato AS (
    SELECT id_sm, count(DISTINCT id_pago) FILTER (WHERE estado NOT IN ('ANULADO', 'ELIMINADO')) AS no_terminales
    FROM vinculos GROUP BY id_sm
)
SELECT 'datos', 'contratos_compartidos_pagos_no_terminales', 'bloquea_operacion',
    count(*) FROM por_contrato WHERE no_terminales > 1
UNION ALL
SELECT 'datos', 'contratos_sin_pago_vinculado', 'contexto',
    count(*) FROM public.socio_membresia c LEFT JOIN por_contrato p USING (id_sm) WHERE p.id_sm IS NULL
UNION ALL
SELECT 'datos', 'contratos_activos_solo_pagos_terminales', 'conciliar',
    count(*) FROM public.socio_membresia c JOIN por_contrato p USING (id_sm)
    WHERE c.activo AND p.no_terminales = 0
UNION ALL
SELECT 'datos', 'pagos_con_contrato_de_otro_socio_o_sin_socio', 'bloquea_operacion',
    count(DISTINCT v.id_pago) FROM vinculos v JOIN public.socio_membresia c USING (id_sm)
    WHERE v.estado NOT IN ('ANULADO', 'ELIMINADO') AND v.dni_socio IS DISTINCT FROM c.dni_socio
UNION ALL
SELECT 'datos', 'pagos_no_terminales_con_varios_detalles_de_membresia', 'bloquea_operacion',
    count(*) FROM (
        SELECT id_pago FROM vinculos WHERE estado NOT IN ('ANULADO', 'ELIMINADO')
        GROUP BY id_pago HAVING count(*) > 1
    ) multiples;

SELECT 'datos', control, criterio, cantidad
FROM (
    SELECT count(*) FILTER (WHERE cantidad IS NULL OR cantidad <= 0) AS invalidas,
        count(*) FILTER (WHERE id_sm IS NOT NULL AND cantidad > 1) AS unidades,
        count(*) FILTER (WHERE id_producto IS NOT NULL AND (cantidad IS NULL OR cantidad <= 0)
            AND estado NOT IN ('ANULADO', 'ELIMINADO')) AS no_reponibles
    FROM public.detalle_pago JOIN public.pago USING (id_pago)
) d
CROSS JOIN LATERAL (VALUES ('detalles_cantidad_invalida', 'conciliar', invalidas),
    ('detalles_membresia_varias_unidades', 'conciliar', unidades),
    ('detalles_producto_no_reponibles_en_pago_no_terminal', 'bloquea_operacion', no_reponibles)
) r(control, criterio, cantidad);

SELECT 'datos', 'producto_stock_negativo', 'bloquea_operacion', count(*) FILTER (WHERE stock < 0)
FROM public.producto
UNION ALL
SELECT 'datos', 'producto_version_null', 'bloquea_operacion', count(*) FILTER (WHERE version IS NULL)
FROM public.producto
UNION ALL
SELECT 'datos', 'reposiciones_que_desbordan_stock', 'bloquea_operacion', count(*)
FROM (
    SELECT id_pago, id_producto
    FROM public.detalle_pago JOIN public.pago USING (id_pago) JOIN public.producto USING (id_producto)
    WHERE estado NOT IN ('ANULADO', 'ELIMINADO') AND cantidad > 0
    GROUP BY id_pago, id_producto, stock HAVING stock::bigint + sum(cantidad) > 2147483647
) reposiciones
UNION ALL
SELECT 'datos', 'pago_estado_no_reconocido', 'bloquea_operacion', count(*)
FROM public.pago WHERE estado NOT IN ('PAGADO', 'PENDIENTE', 'ANULADO', 'ELIMINADO')
UNION ALL
SELECT 'datos', 'asistencia_estado_no_reconocido', 'bloquea_operacion', count(*)
FROM public.asistencia WHERE estado_asistencia NOT IN ('VALIDA', 'PENDIENTE');

WITH hoy AS (
    SELECT (transaction_timestamp() AT TIME ZONE 'America/Argentina/Buenos_Aires')::date AS dia
), vigentes AS (
    SELECT DISTINCT c.dni_socio FROM public.socio_membresia c CROSS JOIN hoy
    WHERE c.activo AND isfinite(c.fecha_inicio) AND c.fecha_inicio <= hoy.dia
      AND (c.fecha_hasta IS NULL OR (isfinite(c.fecha_hasta) AND c.fecha_hasta >= hoy.dia))
)
SELECT 'datos', control, 'contexto', cantidad
FROM (
    SELECT count(*) FILTER (WHERE s.activo IS NULL) AS desconocido,
        count(*) FILTER (WHERE s.activo AND v.dni_socio IS NULL) AS sin_vigente,
        count(*) FILTER (WHERE s.activo IS FALSE AND v.dni_socio IS NOT NULL) AS con_vigente
    FROM public.socio s LEFT JOIN vigentes v ON v.dni_socio = s.dni
) e
CROSS JOIN LATERAL (VALUES ('socio_activo_null', desconocido),
    ('socio_activo_true_sin_cobertura_hoy', sin_vigente),
    ('socio_activo_false_con_cobertura_hoy', con_vigente)) r(control, cantidad);

WITH visitas AS (
    SELECT dni, estado_asistencia, fecha_hora,
           (fecha_hora AT TIME ZONE 'America/Argentina/Buenos_Aires')::date AS dia
    FROM public.asistencia
)
SELECT 'datos', 'asistencias_huerfanas', 'conciliar', count(*)
FROM visitas a LEFT JOIN public.socio s USING (dni) WHERE s.dni IS NULL
UNION ALL
SELECT 'datos', 'asistencias_duplicadas_excedentes_utc_menos_3', 'conciliar', coalesce(sum(filas - 1), 0)
FROM (
    SELECT count(*) AS filas FROM visitas GROUP BY dni, (fecha_hora AT TIME ZONE INTERVAL '-3:00')::date
) dias
UNION ALL
SELECT 'datos', 'asistencias_validas_sin_periodo_activo_finito', 'conciliar', count(*)
FROM visitas a WHERE a.estado_asistencia = 'VALIDA' AND NOT EXISTS (
    SELECT 1 FROM public.socio_membresia c
    WHERE c.dni_socio = a.dni AND c.activo AND isfinite(c.fecha_inicio) AND isfinite(c.fecha_hasta)
      AND a.dia BETWEEN c.fecha_inicio AND c.fecha_hasta
)
UNION ALL
SELECT 'datos', 'asistencias_pendientes', 'contexto', count(*)
FROM visitas WHERE estado_asistencia = 'PENDIENTE'
UNION ALL
SELECT 'datos', 'asistencias_estado_null', 'conciliar', count(*)
FROM visitas WHERE estado_asistencia IS NULL
UNION ALL
SELECT 'datos', 'asistencias_fecha_no_finita', 'conciliar', count(*)
FROM visitas WHERE NOT isfinite(fecha_hora);

\if :n3_snapshot
    SELECT 'datos', 'contratos_sin_snapshot', 'contexto', count(*) FILTER (WHERE duracion_contratada IS NULL)
    FROM public.socio_membresia
    UNION ALL
    SELECT 'datos', 'contratos_snapshot_enum_no_reconocido', 'bloquea_operacion', count(*)
    FROM public.socio_membresia
    WHERE modalidad_inicio NOT IN ('CONTINUAR', 'HOY', 'PERSONALIZADA')
       OR tipo_contratado NOT IN ('MUSCULACION', 'FUNCIONAL', 'MIXTA')
    UNION ALL
    SELECT 'datos', 'contratos_snapshot_cupo_negativo', 'conciliar', count(*)
    FROM public.socio_membresia WHERE cupo_semanal_contratado < 0
    UNION ALL
    SELECT 'datos', 'asistencias_validas_sin_periodo_con_condiciones_conocidas', 'conciliar', count(*)
    FROM public.asistencia a WHERE a.estado_asistencia = 'VALIDA' AND NOT EXISTS (
        SELECT 1 FROM public.socio_membresia c
        WHERE c.dni_socio = a.dni AND c.activo AND c.duracion_contratada IS NOT NULL
          AND coalesce(c.cupo_semanal_contratado, 0) >= 0
          AND isfinite(c.fecha_inicio) AND isfinite(c.fecha_hasta)
          AND (a.fecha_hora AT TIME ZONE 'America/Argentina/Buenos_Aires')::date
              BETWEEN c.fecha_inicio AND c.fecha_hasta
    )
    UNION ALL
    SELECT 'datos', 'cambios_cobertura_fechas_invalidas', 'conciliar', count(*)
    FROM public.cambio_cobertura
    WHERE NOT (isfinite(inicio_anterior) AND isfinite(fin_anterior)
           AND isfinite(inicio_nuevo) AND isfinite(fin_nuevo))
       OR fin_anterior < inicio_anterior OR fin_nuevo < inicio_nuevo;
\else
    SELECT 'datos', 'contratos_sin_snapshot', 'contexto_columna_ausente',
        count(*) FROM public.socio_membresia
    UNION ALL
    SELECT 'datos', 'controles_snapshot_y_cambios_cobertura', 'no_aplica_pre_v11', NULL;
\endif

\if :n3_atribucion
    SELECT 'datos', 'asistencias_validas_sin_atribucion', 'contexto', count(*)
    FROM public.asistencia WHERE estado_asistencia = 'VALIDA' AND id_sm IS NULL
    UNION ALL
    SELECT 'datos', 'atribuciones_sin_periodo_activo_finito', 'conciliar', count(*)
    FROM public.asistencia a JOIN public.socio_membresia c USING (id_sm)
    WHERE NOT (c.activo AND isfinite(c.fecha_inicio) AND coalesce(isfinite(c.fecha_hasta), false)
        AND (a.fecha_hora AT TIME ZONE 'America/Argentina/Buenos_Aires')::date
            BETWEEN c.fecha_inicio AND coalesce(c.fecha_hasta, '-infinity'::date));
\else
    SELECT 'datos', 'controles_atribucion', 'no_aplica_pre_v12', NULL::bigint;
\endif

\if :n3_comando
    SELECT 'datos', 'pagos_con_clave_sin_identidad_completa', 'contexto', count(*)
    FROM public.pago WHERE idempotency_key IS NOT NULL AND (command_fingerprint IS NULL OR command_actor IS NULL)
    UNION ALL
    SELECT 'datos', 'gastos_con_clave_sin_identidad_completa', 'contexto', count(*)
    FROM public.gasto WHERE idempotency_key IS NOT NULL AND (command_fingerprint IS NULL OR command_actor IS NULL);

    -- FinancialCommandIdentity.verify: primero identidad incompleta, luego
    -- formato anterior a uid:, luego igualdad exacta con "uid:" + Long del principal.
    WITH comandos AS (
        SELECT 'pagos' AS tipo, command_actor COLLATE "C" AS actor
        FROM public.pago WHERE idempotency_key IS NOT NULL AND command_fingerprint IS NOT NULL AND command_actor IS NOT NULL
        UNION ALL
        SELECT 'gastos', command_actor COLLATE "C"
        FROM public.gasto WHERE idempotency_key IS NOT NULL AND command_fingerprint IS NOT NULL AND command_actor IS NOT NULL
    ), actores AS (
        SELECT tipo, starts_with(actor, 'uid:') AS uid, substr(actor, 5) AS sufijo FROM comandos
    ), conteos AS (
        SELECT tipo, count(*) FILTER (WHERE NOT uid) AS formato_username,
            count(*) FILTER (WHERE uid AND NOT (
                sufijo ~ '^(0|-?[1-9][0-9]{0,18})$'
                AND (length(ltrim(sufijo, '-')) < 19 OR ltrim(sufijo, '-') COLLATE "C" <=
                    CASE WHEN left(sufijo, 1) = '-' THEN '9223372036854775808' ELSE '9223372036854775807' END)
            )) AS uid_imposible
        FROM actores GROUP BY tipo
    )
    SELECT 'datos', tipos.tipo || control, 'replay_incompatible', cantidad
    FROM (VALUES ('pagos'), ('gastos')) tipos(tipo) LEFT JOIN conteos USING (tipo)
    CROSS JOIN LATERAL (VALUES ('_con_actor_formato_username', coalesce(formato_username, 0)),
        ('_con_uid_no_emitible', coalesce(uid_imposible, 0))) r(control, cantidad);
\else
    SELECT 'datos', 'controles_identidad_comando', 'no_aplica_pre_v10', NULL::bigint;
\endif
