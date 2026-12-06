-- MEMBER incluye roles alcanzables indirectamente, incluso si no se heredan.
-- Consultar los privilegios de cada uno cubre también ACL de PUBLIC y por columna.
WITH roles AS MATERIALIZED (
    SELECT * FROM pg_roles WHERE pg_has_role(session_user, oid, 'MEMBER')
), esquema AS (
    SELECT oid, nspowner FROM pg_namespace WHERE nspname = 'public'
), base AS (
    SELECT oid, datdba FROM pg_database WHERE datname = current_database()
), objetos AS (
    SELECT c.oid, c.relowner, c.relkind, c.relname FROM pg_class c JOIN esquema n ON n.oid = c.relnamespace
    WHERE c.relkind IN ('r', 'p', 'v', 'm', 'f', 'S')
)
SELECT EXISTS (SELECT 1 FROM esquema WHERE has_schema_privilege(oid, 'USAGE'))
    AND NOT EXISTS (
        SELECT 1 FROM roles r CROSS JOIN base b CROSS JOIN esquema n
        WHERE r.rolsuper OR r.rolcreaterole OR r.rolcreatedb OR r.rolreplication OR r.rolbypassrls
           OR r.oid IN (b.datdba, n.nspowner)
           OR has_database_privilege(r.oid, b.oid, 'CREATE')
           OR has_schema_privilege(r.oid, n.oid, 'CREATE')
           OR EXISTS (
               SELECT 1 FROM objetos o WHERE o.relowner = r.oid OR
                   CASE WHEN o.relkind = 'S' THEN has_sequence_privilege(r.oid, o.oid, 'USAGE, UPDATE')
                        ELSE has_table_privilege(r.oid, o.oid, 'INSERT, UPDATE, DELETE, TRUNCATE, TRIGGER')
                          OR has_any_column_privilege(r.oid, o.oid, 'INSERT, UPDATE')
                   END
           )
    ) AS sin_escritura_catalogo,
    NOT EXISTS (
        SELECT 1 FROM objetos WHERE relname IN (
            'asistencia','socio','socio_membresia','pago','detalle_pago','producto','gasto','membresia',
            'descuento','cambio_cobertura'
        ) AND NOT has_table_privilege(oid, 'SELECT')
    ) AS lectura_datos
\gset n3_
