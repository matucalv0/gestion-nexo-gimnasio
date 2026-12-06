-- Son proyecciones sobre el snapshot leído, no una lista de filas para borrar.
SELECT :n3_fisica < 6 AS proyectar_v6, :n3_fisica < 7 AS proyectar_v7,
    CASE WHEN :'n3_historia_confiable'::boolean THEN 'pendiente'
         ELSE 'hipotetico_historial_no_conciliado' END AS escenario
\gset n3_

\if :n3_proyectar_v6
    -- El predicado identifica candidatas aunque un trigger impida eliminarlas.
    SELECT count(*) AS n3_candidatas_v6
    FROM public.asistencia WHERE dni NOT IN (SELECT dni FROM public.socio)
    \gset
    SELECT 'impacto', 'V6_asistencias_candidatas', 'predicado_en_snapshot', :n3_candidatas_v6;
    SELECT 'impacto', 'V6_asistencias_a_eliminar',
        CASE WHEN :'n3_efectos_verificables'::boolean THEN :'n3_escenario' ELSE 'no_verificable' END,
        CASE WHEN :'n3_efectos_verificables'::boolean THEN :n3_candidatas_v6 END;
\else
    SELECT 'impacto', 'V6_asistencias_a_eliminar', 'no_aplica_catalogo_v6_o_posterior', NULL::bigint;
\endif

\if :n3_proyectar_v7
    -- Antes de V6, la simulación excluye sus candidatas, no presume borradas.
    -- En el catálogo admitido, (dni,fecha_hora) es PK: por grupo hay un único MAX.
    -- count(*)-1 es el cardinal exacto del complemento de los MAX de V7.
    SELECT coalesce(sum(filas - 1), 0) AS n3_candidatas_v7
    FROM (
        SELECT count(*) AS filas
        FROM public.asistencia
        WHERE NOT :'n3_proyectar_v6'::boolean OR dni IN (SELECT dni FROM public.socio)
        GROUP BY dni, (fecha_hora AT TIME ZONE INTERVAL '-3:00')::date
    ) grupos
    \gset
    SELECT 'impacto', 'V7_asistencias_candidatas_despues_de_v6', 'predicado_en_snapshot', :n3_candidatas_v7;
    SELECT 'impacto', 'V7_asistencias_a_eliminar_despues_de_v6',
        CASE WHEN :'n3_efectos_verificables'::boolean THEN :'n3_escenario' ELSE 'no_verificable' END,
        CASE WHEN :'n3_efectos_verificables'::boolean THEN :n3_candidatas_v7 END;
\else
    SELECT 'impacto', 'V7_asistencias_a_eliminar_despues_de_v6', 'no_aplica_catalogo_v7_o_posterior', NULL::bigint;
\endif

\if :n3_snapshot
    SELECT 'impacto', 'V11_socios_a_asignar_identidad', 'no_aplica_catalogo_v11_o_posterior', NULL::bigint
    UNION ALL SELECT 'impacto', 'V11_contratos_a_inicializar_sin_snapshot', 'no_aplica_catalogo_v11_o_posterior', NULL;
\else
    SELECT 'impacto', 'V11_socios_a_asignar_identidad', :'n3_escenario', count(*) FROM public.socio
    UNION ALL
    SELECT 'impacto', 'V11_contratos_a_inicializar_sin_snapshot', :'n3_escenario', count(*) FROM public.socio_membresia;
\endif

\if :n3_edicion
    SELECT 'impacto', 'V13_versiones_nuevas_socio_plan_descuento', 'no_aplica_catalogo_v13', NULL::bigint;
\else
    SELECT :n3_fisica >= 3 AS n3_descuento
    \gset
    SELECT 'impacto', 'V13_socios_a_inicializar_version', :'n3_escenario', count(*) FROM public.socio
    UNION ALL
    SELECT 'impacto', 'V13_planes_a_inicializar_version', :'n3_escenario', count(*) FROM public.membresia;
    \if :n3_descuento
        SELECT 'impacto', 'V13_descuentos_a_inicializar_version', :'n3_escenario', count(*) FROM public.descuento;
    \else
        SELECT 'impacto', 'V13_descuentos_a_inicializar_version', 'tabla_a_crear_en_v3', NULL::bigint;
    \endif
\endif
