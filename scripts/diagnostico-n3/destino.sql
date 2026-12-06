-- El lanzador valida los parámetros y los pasa por entorno, no por argumentos.
\set n3_alias ''
\set n3_base_esperada ''
\set n3_rol_esperado ''
\set n3_ip_esperada ''
\set n3_puerto_esperado ''
\set n3_esquema ''
\getenv n3_alias NEXO_N3_ALIAS
\getenv n3_base_esperada NEXO_N3_DB
\getenv n3_rol_esperado NEXO_N3_ROL
\getenv n3_ip_esperada NEXO_N3_IP
\getenv n3_puerto_esperado NEXO_N3_PUERTO
\getenv n3_esquema NEXO_N3_ESQUEMA

SELECT coalesce(
    :'n3_alias' COLLATE "C" ~ '^[a-zA-Z0-9_-]{1,64}$'
    AND :'n3_esquema' COLLATE "C" = 'public'
    AND to_regnamespace('public') IS NOT NULL
    AND current_database()::text COLLATE "C" = :'n3_base_esperada'
    AND session_user::text COLLATE "C" = :'n3_rol_esperado'
    AND current_user::text COLLATE "C" = :'n3_rol_esperado'
    AND host(inet_server_addr()) COLLATE "C" = :'n3_ip_esperada'
    AND inet_server_port()::text COLLATE "C" = :'n3_puerto_esperado', false
) AS n3_destino
\gset

SELECT 'destino',
    CASE WHEN :'n3_alias' COLLATE "C" ~ '^[a-zA-Z0-9_-]{1,64}$' THEN :'n3_alias' ELSE 'sin_alias' END,
    CASE WHEN :'n3_destino'::boolean THEN 'verificado' ELSE 'no_verificado' END, 'public';
