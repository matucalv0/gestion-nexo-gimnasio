-- Las FK internas ordinarias están cubiertas por la referencia de catálogo.
-- Una FK entrante ajena a las migraciones puede impedir, ampliar o cambiar un DELETE.
WITH relaciones AS (
    SELECT c.oid, c.relname FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
    WHERE n.nspname = 'public' AND c.relname IN ('asistencia', 'socio')
), diferencias AS (
    SELECT
        (SELECT count(*) FROM pg_trigger t JOIN relaciones r ON r.oid = t.tgrelid
         WHERE NOT t.tgisinternal OR t.tgenabled <> 'O') AS triggers,
        (SELECT count(*) FROM pg_rewrite w JOIN relaciones r ON r.oid = w.ev_class) AS reglas,
        (SELECT count(*) FROM pg_event_trigger WHERE evtenabled <> 'D') AS eventos,
        (SELECT count(*) FROM pg_constraint c JOIN relaciones r ON r.oid = c.confrelid
         WHERE c.contype = 'f' AND r.relname = 'asistencia') AS fk_entrantes
)
SELECT triggers, reglas, eventos, fk_entrantes,
    :n3_fisica BETWEEN 1 AND 6 AND triggers + reglas + eventos + fk_entrantes = 0 AS efectos_verificables
FROM diferencias
\gset n3_

SELECT 'impacto_precondicion', control, 'encontrado', cantidad
FROM (VALUES ('triggers_no_esperados_v6_v7', :n3_triggers), ('reglas_v6_v7', :n3_reglas),
    ('triggers_de_evento_habilitados', :n3_eventos), ('fk_entrantes_asistencia', :n3_fk_entrantes)
) r(control, cantidad)
WHERE :n3_fisica < 7;

SELECT 'impacto_precondicion', 'equivalencia_v6_v7',
    CASE WHEN :n3_fisica >= 7 THEN 'no_aplica_catalogo_v7_o_posterior'
         WHEN :'n3_efectos_verificables'::boolean THEN 'verificable_en_snapshot'
         ELSE 'no_verificable'
    END, NULL::bigint;
