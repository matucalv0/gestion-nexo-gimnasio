package com.nexo.gestion.testguard;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class DiagnosticoHistoricoPostgresTest {
    private static final String LECTOR = "n3_lector";
    private static final String DIRECTORIO = "/tmp/diagnostico-n3";

    @Test
    @org.junit.jupiter.api.condition.EnabledIfSystemProperty(named = "nexo.test.postgres", matches = "14\\.24")
    void aceptaSoloFirmaRestauradaV9EnPostgres1424() throws Exception {
        try (var sandbox = PostgresSandbox.start()) {
            assertEquals(140024, sandbox.versionNumber(), "Esta regresión requiere PostgreSQL 14.24");
            var ds = preparar(sandbox);
            migrar(ds, 9, 9);
            assertFila(diagnosticar(sandbox, ds), "catalogo,esquema_v1_v13,coincide,9");
            reproducirChecksRestaurados(ds);
            assertEquals("1a877d776861a679c59abc8dac1722de", huellaRestricciones(ds));
            var restaurado = diagnosticar(sandbox, ds);
            assertFila(restaurado, "catalogo,esquema_v1_v13,coincide,9");
            assertFila(restaurado, "flyway,historial_vs_catalogo,coincide,");
            assertFila(restaurado, "control,fin_rollback,completo,");

            sql(ds, "UPDATE flyway_schema_history SET checksum=0 WHERE version='9'");
            var historiaDanada = diagnosticar(sandbox, ds);
            assertFila(historiaDanada, "catalogo,esquema_v1_v13,coincide,9");
            assertFila(historiaDanada, "flyway,historial_vs_catalogo,incompatible,");
            sql(ds, "UPDATE flyway_schema_history SET checksum=-980902149 WHERE version='9'");

            sql(ds, "ALTER TABLE producto DROP CONSTRAINT chk_producto_stock_no_negativo");
            assertOmitido(diagnosticar(sandbox, ds));
            sql(ds, "ALTER TABLE producto ADD CONSTRAINT chk_producto_stock_no_negativo CHECK (stock >= 0)");
            sql(ds, "ALTER TABLE producto ADD CONSTRAINT n3_extra CHECK (stock >= 0)");
            assertOmitido(diagnosticar(sandbox, ds));
            sql(ds, "ALTER TABLE producto DROP CONSTRAINT n3_extra");
            sql(ds, """
                    ALTER TABLE gasto DROP CONSTRAINT gasto_categoria_check;
                    ALTER TABLE gasto ADD CONSTRAINT gasto_categoria_check CHECK (categoria::text = 'INSUMOS');
                    """);
            assertOmitido(diagnosticar(sandbox, ds));
            reproducirChecksRestaurados(ds);
            assertFila(diagnosticar(sandbox, ds), "catalogo,esquema_v1_v13,coincide,9");
            migrar(ds, 10, 1);
            assertOmitido(diagnosticar(sandbox, ds));
        }
    }

    @Test
    @org.junit.jupiter.api.condition.EnabledIfSystemProperty(named = "nexo.test.postgres", matches = "16\\.15")
    void rechazaLaFirmaRestauradaV9EnPostgres16() throws Exception {
        try (var sandbox = PostgresSandbox.start()) {
            var ds = preparar(sandbox);
            migrar(ds, 9, 9);
            reproducirChecksRestaurados(ds);
            assertEquals("1a877d776861a679c59abc8dac1722de", huellaRestricciones(ds));
            assertOmitido(diagnosticar(sandbox, ds));
        }
    }

    private void reproducirChecksRestaurados(DataSource ds) throws SQLException {
        sql(ds, """
                    ALTER TABLE gasto DROP CONSTRAINT gasto_categoria_check;
                    ALTER TABLE gasto ADD CONSTRAINT gasto_categoria_check CHECK
                      (categoria::text = ANY (ARRAY[('ALQUILER'::varchar)::text, ('SERVICIOS'::varchar)::text,
                       ('SUELDOS'::varchar)::text, ('INSUMOS'::varchar)::text]));
                    ALTER TABLE membresia DROP CONSTRAINT membresia_tipo_membresia_check;
                    ALTER TABLE membresia ADD CONSTRAINT membresia_tipo_membresia_check CHECK
                      (tipo_membresia::text = ANY (ARRAY[('MUSCULACION'::varchar)::text,
                       ('FUNCIONAL'::varchar)::text, ('MIXTA'::varchar)::text]));
                    ALTER TABLE usuario DROP CONSTRAINT usuario_rol_check;
                    ALTER TABLE usuario ADD CONSTRAINT usuario_rol_check CHECK
                      (rol::text = ANY (ARRAY[('ADMIN'::varchar)::text, ('SOCIO'::varchar)::text,
                       ('EMPLEADO'::varchar)::text]));
                    """);
    }

    private String huellaRestricciones(DataSource ds) throws SQLException {
        try (var c = ds.getConnection(); var s = c.createStatement()) {
            s.execute("SET search_path = pg_catalog");
            try (var r = s.executeQuery("""
                    WITH tablas AS (
                      SELECT c.* FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
                      WHERE n.nspname='public' AND c.relname IN (
                        'asistencia','grupo_muscular','ejercicio','puesto','empleado','socio','usuario',
                        'medio_pago','gasto','membresia','socio_membresia','pago','producto','detalle_pago',
                        'rutina','rutina_detalle','rutina_detalle_cargas','descuento','cambio_cobertura')
                    ), objetos AS (
                      SELECT jsonb_build_array(t.relname,c.conname,c.convalidated,pg_get_constraintdef(c.oid))::text AS firma
                      FROM tablas t JOIN pg_constraint c ON c.conrelid=t.oid
                    )
                    SELECT md5(string_agg(firma, E'\\n' ORDER BY firma COLLATE "C")) FROM objetos
                    """)) {
                assertTrue(r.next());
                return r.getString(1);
            }
        }
    }

    @Test
    void ejecutaPsqlEnV1AV13YContrastaLosBorradosDeV6YV7() throws Exception {
        try (var sandbox = PostgresSandbox.start()) {
            var ds = preparar(sandbox);
            for (int version = 1; version <= 13; version++) {
                migrar(ds, version, 1);
                if (version == 5) cargarCasosHistoricos(ds);
                if (version == 10) cargarActores(ds);
                if (version == 12) cargarAtribucion(ds);
                var salida = diagnosticar(sandbox, ds);
                assertFila(salida, "catalogo,esquema_v1_v13,coincide," + version);
                assertFila(salida, "flyway,historial_vs_catalogo,coincide,");
                assertFila(salida, "flyway,V" + version + ",aplicada_checksum_ok,1");
                if (version < 13) assertFila(salida, "flyway,V" + (version + 1) + ",pendiente,0");
                assertFila(salida, "control,fin_rollback,completo,");
                assertFila(salida, "control,transaccion,repeatable_read_read_only,");
                assertFila(salida, "control,postgresql,version_num," + sandbox.versionNumber());
                assertFila(salida, "destino,n3_lab,verificado,public");
                assertFalse(salida.contains("synthetic"), salida);
                assertFalse(salida.contains("@example.invalid"), salida);
                if (version < 11) {
                    assertFila(salida, "datos,controles_snapshot_y_cambios_cobertura,no_aplica_pre_v11,");
                }
                if (version < 12) assertFila(salida, "datos,controles_atribucion,no_aplica_pre_v12,");
                switch (version) {
                    case 5 -> verificarV5(salida, ds);
                    case 6 -> {
                        assertEquals(4, entero(ds, "SELECT count(*) FROM asistencia"));
                        assertFila(salida, "impacto,V6_asistencias_a_eliminar,no_aplica_catalogo_v6_o_posterior,");
                        assertFila(salida, "impacto,V7_asistencias_a_eliminar_despues_de_v6,pendiente,1");
                    }
                    case 7 -> {
                        assertEquals(3, entero(ds, "SELECT count(*) FROM asistencia"));
                        assertEquals(1, entero(ds, """
                                SELECT count(*) FROM asistencia
                                WHERE dni = 'synthetic-1' AND fecha_hora = '2024-03-02 02:59+00'
                                """));
                        assertFila(salida, "datos,asistencias_duplicadas_excedentes_utc_menos_3,conciliar,0");
                    }
                    case 10 -> {
                        for (String tipo : List.of("pagos", "gastos")) {
                            assertFila(salida, "datos," + tipo + "_con_actor_formato_username,replay_incompatible,1");
                            assertFila(salida, "datos," + tipo + "_con_uid_no_emitible,replay_incompatible,3");
                            assertFila(salida, "datos," + tipo + "_con_clave_sin_identidad_completa,contexto,2");
                        }
                        assertFalse(salida.contains("9223372036854775808"), salida);
                    }
                    case 11 -> assertFila(salida, "datos,contratos_sin_snapshot,contexto,5");
                    case 12, 13 -> {
                        assertFila(salida, "datos,contratos_sin_snapshot,contexto,5");
                        assertFila(salida, "datos,atribuciones_sin_periodo_activo_finito,conciliar,0");
                        assertFila(salida, "datos,asistencias_validas_sin_atribucion,contexto,1");
                    }
                    default -> { }
                }
            }
            System.out.println("N3: V1–V13 reconocidas; V6 6→4, V7 4→3, sin cambios por el diagnóstico.");
        }
    }

    @Test
    void distingueDerivaAusenciaDeHistorialFallosYRolNoAutorizado() throws Exception {
        try (var sandbox = PostgresSandbox.start()) {
            var ds = preparar(sandbox);
            var vacio = diagnosticar(sandbox, ds);
            assertOmitido(vacio);
            assertFila(vacio, "flyway,historial,ausente,");

            migrar(ds, 5, 5);
            sql(ds, "ALTER TABLE flyway_schema_history RENAME TO historia_sintetica");
            var sinHistorial = diagnosticar(sandbox, ds);
            assertFila(sinHistorial, "catalogo,esquema_v1_v13,coincide,5");
            assertFila(sinHistorial, "flyway,historial,ausente,");
            assertFila(sinHistorial, "impacto,V6_asistencias_a_eliminar,hipotetico_historial_no_conciliado,0");
            sql(ds, "ALTER TABLE historia_sintetica RENAME TO flyway_schema_history");
            verificarOrdenYVersionExacta(sandbox, ds);
            sql(ds, "UPDATE flyway_schema_history SET success = false WHERE version = '5'");
            sql(ds, "UPDATE flyway_schema_history SET checksum = 0 WHERE version = '4'");
            var historiaDanada = diagnosticar(sandbox, ds);
            assertFila(historiaDanada, "flyway,V5,fallida,1");
            assertFila(historiaDanada, "flyway,V4,checksum_distinto_o_ausente,1");
            assertFila(historiaDanada, "checksum_registrado,V4,exitoso,0");
            assertFila(historiaDanada, "flyway,V6,ausente_estado_no_confirmado,0");
            assertFila(historiaDanada, "flyway,historial_vs_catalogo,fallido,");

            sql(ds, "GRANT UPDATE (stock) ON producto TO " + LECTOR);
            var rolEscritor = diagnosticar(sandbox, ds);
            assertOmitido(rolEscritor);
            assertFila(rolEscritor, "catalogo,permisos_automatizados,escritura_o_admin_detectado_o_sin_usage,");
            sql(ds, "REVOKE UPDATE (stock) ON producto FROM " + LECTOR);
            sql(ds, "GRANT CREATE ON SCHEMA public TO PUBLIC");
            assertOmitido(diagnosticar(sandbox, ds));
            sql(ds, "REVOKE CREATE ON SCHEMA public FROM PUBLIC");
            sql(ds, """
                    ALTER ROLE n3_lector NOINHERIT;
                    CREATE ROLE n3_grupo NOINHERIT;
                    CREATE ROLE n3_escritor;
                    GRANT UPDATE (stock) ON producto TO n3_escritor;
                    GRANT n3_escritor TO n3_grupo;
                    GRANT n3_grupo TO n3_lector;
                    """);
            assertEquals(0, entero(ds, """
                    SELECT has_column_privilege('n3_lector', 'producto', 'stock', 'UPDATE')::integer
                    """));
            assertOmitido(diagnosticar(sandbox, ds));
            sql(ds, "REVOKE n3_grupo FROM " + LECTOR);
            sql(ds, "ALTER TABLE producto OWNER TO " + LECTOR);
            assertOmitido(diagnosticar(sandbox, ds));
            sql(ds, "ALTER TABLE producto OWNER TO " + sandbox.user());
            sql(ds, "GRANT SELECT ON producto TO " + LECTOR);

            sql(ds, "ALTER TABLE producto DROP CONSTRAINT chk_producto_stock_no_negativo");
            sql(ds, "INSERT INTO producto (nombre, precio_sugerido, stock) VALUES ('synthetic', 1, -1)");
            var deriva = diagnosticar(sandbox, ds);
            assertOmitido(deriva);
            assertFila(deriva, "catalogo,esquema_v1_v13,incompatible,");
            assertFila(deriva, "existencia_restriccion,chk_producto_stock_no_negativo,ausente,");
            assertTrue(deriva.lines().anyMatch(line -> line.startsWith(
                    "diferencia_catalogo,restricciones,diverge_de_referencia,")), deriva);
            assertEquals(-1, entero(ds, "SELECT stock FROM producto"));
            System.out.println("N3: ausencia de historial, fallo, checksum, rol escritor y deriva verificados.");
        }
    }

    private void verificarOrdenYVersionExacta(PostgresSandbox sandbox, DataSource ds) throws Exception {
        sql(ds, "UPDATE flyway_schema_history SET installed_rank = 7 WHERE version = '5'");
        assertFila(diagnosticar(sandbox, ds), "flyway,historial_vs_catalogo,incompleto,");
        sql(ds, "UPDATE flyway_schema_history SET installed_rank = 6 WHERE version = '5'");
        sql(ds, """
                UPDATE flyway_schema_history SET installed_rank = -installed_rank WHERE version IN ('1','5');
                UPDATE flyway_schema_history SET installed_rank = CASE WHEN version = '1' THEN 6 ELSE 2 END
                WHERE version IN ('1','5');
                """);
        var invertido = diagnosticar(sandbox, ds);
        assertFila(invertido, "flyway,historial_vs_catalogo,incompatible,");
        assertFila(invertido, "flyway,V6,ausente_estado_no_confirmado,0");
        sql(ds, """
                UPDATE flyway_schema_history SET installed_rank = -installed_rank WHERE version IN ('0','1','5');
                UPDATE flyway_schema_history SET installed_rank = CASE version WHEN '0' THEN 2 WHEN '1' THEN 1 ELSE 6 END
                WHERE version IN ('0','1','5');
                """);
        assertFila(diagnosticar(sandbox, ds), "flyway,historial_vs_catalogo,incompatible,");
        sql(ds, """
                UPDATE flyway_schema_history SET installed_rank = -installed_rank WHERE version IN ('0','1');
                UPDATE flyway_schema_history SET installed_rank = CASE version WHEN '0' THEN 1 ELSE 2 END
                    WHERE version IN ('0','1');
                CREATE COLLATION public.n3_ignorable (provider = icu, locale = 'und-u-ks-level1', deterministic = false);
                ALTER TABLE flyway_schema_history ALTER COLUMN version TYPE varchar(50) COLLATE public.n3_ignorable;
                UPDATE flyway_schema_history SET version = U&'0\\00AD' WHERE "type" = 'BASELINE';
                """);
        assertEquals(1, entero(ds, "SELECT count(*) FROM flyway_schema_history WHERE version = '0'"));
        var icu = diagnosticar(sandbox, ds);
        assertFila(icu, "flyway,filas_fuera_de_referencia,encontrado,1");
        assertFila(icu, "flyway,historial_vs_catalogo,incompatible,");
        assertFila(icu, "control,fin_rollback,completo,");
        assertFalse(icu.contains("\u00ad"), icu);
        sql(ds, "UPDATE flyway_schema_history SET version = '0' WHERE \"type\" = 'BASELINE'");
    }

    @Test
    void elBeforeDeleteInvalidaLaProyeccionPeroNoElConteoDelPredicado() throws Exception {
        try (var sandbox = PostgresSandbox.start()) {
            var ds = preparar(sandbox);
            migrar(ds, 5, 5);
            cargarCasosHistoricos(ds);
            sql(ds, """
                    CREATE FUNCTION public.n3_impedir_borrado() RETURNS trigger
                    LANGUAGE plpgsql AS $$ BEGIN RETURN NULL; END $$;
                    CREATE TRIGGER n3_impedir_borrado BEFORE DELETE ON asistencia
                    FOR EACH ROW EXECUTE FUNCTION public.n3_impedir_borrado();
                    """);
            var salida = diagnosticar(sandbox, ds);
            assertFila(salida, "impacto_precondicion,triggers_no_esperados_v6_v7,encontrado,1");
            assertFila(salida, "impacto_precondicion,equivalencia_v6_v7,no_verificable,");
            assertFila(salida, "impacto,V6_asistencias_candidatas,predicado_en_snapshot,2");
            assertFila(salida, "impacto,V6_asistencias_a_eliminar,no_verificable,");
            assertFila(salida, "impacto,V7_asistencias_candidatas_despues_de_v6,predicado_en_snapshot,1");
            assertFila(salida, "impacto,V7_asistencias_a_eliminar_despues_de_v6,no_verificable,");
            try (var c = ds.getConnection(); var s = c.createStatement()) {
                c.setAutoCommit(false);
                assertEquals(0, s.executeUpdate("DELETE FROM asistencia WHERE dni NOT IN (SELECT dni FROM socio)"));
                c.rollback();
            }
            assertEquals(6, entero(ds, "SELECT count(*) FROM asistencia"));
        }
    }

    private DataSource preparar(PostgresSandbox sandbox) throws Exception {
        sandbox.initializeMarker();
        var ds = sandbox.dataSource();
        sql(ds, "CREATE ROLE " + LECTOR + " LOGIN PASSWORD 'synthetic_n3_password'");
        // PG14 concede CREATE en public a PUBLIC por defecto. El lector no debe poder escribir.
        sql(ds, "REVOKE CREATE ON SCHEMA public FROM PUBLIC");
        docker("cp", Path.of("scripts/diagnostico-n3").toAbsolutePath().toString(),
                sandbox.id() + ":" + DIRECTORIO);
        if (sandbox.versionNumber() == 140024) {
            instalarClientePsql16(sandbox);
        }
        return ds;
    }

    private void instalarClientePsql16(PostgresSandbox sandbox) throws Exception {
        // \getenv requiere psql 15+. Las dos imágenes fijadas comparten Debian y libpq.
        var cliente = Files.createTempFile(Path.of("target"), "n3-psql16-", ".bin");
        try {
            var proceso = new ProcessBuilder("docker", "--host", "npipe:////./pipe/docker_engine",
                    "run", "--rm", "--pull=never", "--network", "none", "--entrypoint", "cat",
                    PostgresSandbox.PG16_IMAGE_ID, "/usr/lib/postgresql/16/bin/psql")
                    .redirectOutput(cliente.toFile()).redirectError(ProcessBuilder.Redirect.INHERIT).start();
            try {
                assertTrue(proceso.waitFor(90, TimeUnit.SECONDS), "Tiempo agotado al extraer psql");
                assertEquals(0, proceso.exitValue());
            } finally {
                if (proceso.isAlive()) proceso.destroyForcibly();
            }
            var destino = "/usr/local/bin/psql";
            docker("cp", cliente.toAbsolutePath().toString(), sandbox.id() + ":" + destino);
            docker("exec", sandbox.id(), "chmod", "0755", destino);
            assertTrue(docker("exec", sandbox.id(), "psql", "--version").contains("16.15"));
        } finally {
            Files.deleteIfExists(cliente);
        }
    }

    @Test
    void elLanzadorSaneaErroresYRechazaDestinoYSalidaIncompleta() throws Exception {
        try (var sandbox = PostgresSandbox.start()) {
            var ds = preparar(sandbox);
            migrar(ds, 1, 1);
            docker("exec", sandbox.id(), "sh", "-c", """
                    printf '[n3_lab]\\nhost=127.0.0.1\\nport=5432\\ndbname=%s\\nuser=n3_lector\\npassword=synthetic_n3_password\\n' \
                      "$POSTGRES_DB" > /tmp/n3-servicios
                    printf '[n3_fallo]\\nhost=127.0.0.1\\nport=5432\\ndbname=%s\\nuser=synthetic_rol_inexistente\\n' \
                      "$POSTGRES_DB" >> /tmp/n3-servicios
                    """);
            copiarSql(sandbox, "/tmp/n3-error.sql",
                    "SELECT 'synthetic_partial'; SELECT 'synthetic_sql_secret'::integer;\n");
            copiarSql(sandbox, "/tmp/n3-incompleto.sql",
                    "SELECT 'destino','n3_lab','verificado','public';\n");
            var antes = estado(ds);
            var entrada = DIRECTORIO + "/diagnostico.sql";
            var ok = lanzar(sandbox, "n3_lab", sandbox.database(), entrada, 0);
            assertFila(ok, "control,fin_rollback,completo,");
            var discrepancia = lanzar(sandbox, "n3_lab", "synthetic_base_esperada", entrada, 4);
            assertTrue(discrepancia.contains("destino n3_lab, esquema public: no verificado."), discrepancia);
            assertFalse(discrepancia.contains("catalogo"), discrepancia);
            var conexion = lanzar(sandbox, "n3_fallo", sandbox.database(), entrada, 1);
            assertTrue(conexion.contains("falló la conexión"), conexion);
            var sql = lanzar(sandbox, "n3_lab", sandbox.database(), "/tmp/n3-error.sql", 1);
            assertTrue(sql.contains("falló psql o una consulta SQL"), sql);
            var incompleto = lanzar(sandbox, "n3_lab", sandbox.database(), "/tmp/n3-incompleto.sql", 1);
            assertTrue(incompleto.contains("resultado incompleto"), incompleto);
            assertEquals(antes, estado(ds));
        }
    }

    private void copiarSql(PostgresSandbox sandbox, String destino, String sql) throws Exception {
        var archivo = Files.createTempFile(Path.of("target"), "n3-fixture-", ".sql");
        try {
            Files.writeString(archivo, sql);
            docker("cp", archivo.toAbsolutePath().toString(), sandbox.id() + ":" + destino);
        } finally {
            Files.deleteIfExists(archivo);
        }
    }

    private String lanzar(PostgresSandbox sandbox, String alias, String base, String archivoSql, int codigo) throws Exception {
        var directorio = Files.createTempDirectory(Path.of("target"), "n3-lanzador-");
        var informe = directorio.resolve("informe.csv");
        var log = directorio.resolve("lanzador.log");
        var adapter = """
                import sys
                sys.path.insert(0, 'scripts/diagnostico-n3')
                from ejecutar import ejecutar
                destino, alias, contenedor, script = sys.argv[1:]
                # Usar el psql real del sandbox. Sustituir únicamente la ruta local del SQL.
                prefijo = ['docker', '--host', 'npipe:////./pipe/docker_engine', 'exec',
                           '-e', 'PGSERVICEFILE=/tmp/n3-servicios',
                           '-e', 'NEXO_N3_DB', '-e', 'NEXO_N3_ROL', '-e', 'NEXO_N3_IP',
                           '-e', 'NEXO_N3_PUERTO', '-e', 'NEXO_N3_ESQUEMA', '-e', 'NEXO_N3_ALIAS',
                           contenedor, 'sh', '-c',
                            'entrada=$1; shift; test "$1" = --file || exit 1; '
                           'shift 2; exec psql --file "$entrada" "$@"', 'sh', script]
                sys.exit(ejecutar(alias, destino, prefijo))
                """;
        var comando = new ProcessBuilder("python", "-B", "-X", "utf8", "-c", adapter,
                informe.toString(), alias, sandbox.id(), archivoSql);
        var env = comando.environment();
        env.put("NEXO_N3_DB", base);
        env.put("NEXO_N3_ROL", LECTOR);
        env.put("NEXO_N3_IP", "127.0.0.1");
        env.put("NEXO_N3_PUERTO", "5432");
        env.put("NEXO_N3_ESQUEMA", "public");
        var proceso = comando.redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try {
            assertTrue(proceso.waitFor(90, TimeUnit.SECONDS));
            var mensaje = Files.readString(log);
            assertEquals(codigo, proceso.exitValue(), mensaje);
            assertFalse(mensaje.contains("synthetic_"), mensaje);
            assertFalse(mensaje.contains(sandbox.database()), mensaje);
            assertEquals(codigo == 0, Files.exists(informe));
            return codigo == 0 ? Files.readString(informe) : mensaje;
        } finally {
            if (proceso.isAlive()) proceso.destroyForcibly();
            Files.deleteIfExists(informe);
            Files.deleteIfExists(log);
            Files.deleteIfExists(directorio);
        }
    }

    private void migrar(DataSource ds, int version, int esperadas) throws SQLException {
        var flyway = Flyway.configure().dataSource(ds).locations("classpath:db/migration")
                .baselineOnMigrate(true).baselineVersion("0").target(Integer.toString(version)).load();
        assertEquals(esperadas, flyway.migrate().migrationsExecuted);
        sql(ds, "GRANT SELECT ON ALL TABLES IN SCHEMA public TO " + LECTOR);
    }

    private String diagnosticar(PostgresSandbox sandbox, DataSource ds) throws Exception {
        var antes = estado(ds);
        var salida = docker("exec", sandbox.id(), "sh", "-c",
                """
                export NEXO_N3_DB="$POSTGRES_DB" NEXO_N3_ROL=n3_lector NEXO_N3_IP=127.0.0.1
                export NEXO_N3_PUERTO=5432 NEXO_N3_ESQUEMA=public NEXO_N3_ALIAS=n3_lab
                export PGPASSWORD=synthetic_n3_password
                exec psql -X -qAt --csv -w -h 127.0.0.1 -U n3_lector -d "$POSTGRES_DB" -f \
                """ + DIRECTORIO + "/diagnostico.sql");
        assertEquals(antes, estado(ds), "Cambió el contenido de tablas o secuencias");
        return salida;
    }

    private String docker(String... argumentos) throws Exception {
        List<String> comando = new ArrayList<>(List.of("docker", "--host", "npipe:////./pipe/docker_engine"));
        comando.addAll(List.of(argumentos));
        var salida = Files.createTempFile(Path.of("target"), "n3-psql-", ".log");
        var proceso = new ProcessBuilder(comando).redirectErrorStream(true).redirectOutput(salida.toFile()).start();
        try {
            assertTrue(proceso.waitFor(90, TimeUnit.SECONDS), "Tiempo agotado en el proceso local");
            var texto = Files.readString(salida);
            assertEquals(0, proceso.exitValue(), texto);
            return texto;
        } finally {
            if (proceso.isAlive()) proceso.destroyForcibly();
            Files.deleteIfExists(salida);
        }
    }

    private List<String> estado(DataSource ds) throws SQLException {
        var huellas = new ArrayList<String>();
        try (var c = ds.getConnection(); var s = c.createStatement(); var lectura = c.createStatement();
             var objetos = s.executeQuery("""
                     SELECT format('%I.%I', schemaname, tablename), 'r' FROM pg_tables WHERE schemaname = 'public'
                     UNION ALL
                     SELECT format('%I.%I', schemaname, sequencename), 'S' FROM pg_sequences WHERE schemaname = 'public'
                     ORDER BY 1
                     """)) {
            while (objetos.next()) {
                String nombre = objetos.getString(1);
                String consulta = objetos.getString(2).equals("S")
                        ? "SELECT last_value || ':' || is_called FROM " + nombre
                        : "SELECT md5(string_agg(fila, ',' ORDER BY fila)) FROM "
                            + "(SELECT md5(to_jsonb(t)::text) AS fila FROM " + nombre + " t) filas";
                try (var filas = lectura.executeQuery(consulta)) {
                    assertTrue(filas.next());
                    huellas.add(nombre + ":" + filas.getString(1));
                }
            }
        }
        return huellas;
    }

    private void verificarV5(String salida, DataSource ds) throws SQLException {
        assertEquals(6, entero(ds, "SELECT count(*) FROM asistencia"));
        assertFila(salida, "impacto,V6_asistencias_a_eliminar,pendiente,2");
        assertFila(salida, "impacto,V7_asistencias_a_eliminar_despues_de_v6,pendiente,1");
        assertFila(salida, "datos,asistencias_duplicadas_excedentes_utc_menos_3,conciliar,2");
        assertFila(salida, "datos,asistencias_validas_sin_periodo_activo_finito,conciliar,2");
        assertFila(salida, "datos,asistencias_pendientes,contexto,2");
        assertFila(salida, "datos,contratos_compartidos_pagos_no_terminales,bloquea_operacion,1");
        assertFila(salida, "datos,contratos_activos_superpuestos,conciliar,1");
        assertFila(salida, "datos,brechas_entre_contratos_activos,contexto,1");
        assertFila(salida, "datos,fechas_contrato_invalidas,conciliar,1");
        assertFila(salida, "datos,detalles_cantidad_invalida,conciliar,3");
        assertFila(salida, "datos,detalles_membresia_varias_unidades,conciliar,1");
        assertFila(salida, "datos,detalles_producto_no_reponibles_en_pago_no_terminal,bloquea_operacion,3");
        assertFila(salida, "datos,contratos_sin_pago_vinculado,contexto,4");
        assertFila(salida, "datos,contratos_activos_solo_pagos_terminales,conciliar,0");
        assertFila(salida, "datos,producto_stock_negativo,bloquea_operacion,0");
        assertFila(salida, "datos,producto_version_null,bloquea_operacion,1");
        assertFila(salida, "datos,reposiciones_que_desbordan_stock,bloquea_operacion,1");
        assertFila(salida, "datos,socio_activo_null,contexto,1");
        assertFila(salida, "datos,socio_activo_false_con_cobertura_hoy,contexto,1");
    }

    private void assertOmitido(String salida) {
        assertFila(salida, "control,datos_e_impacto,omitido_precondicion,");
        assertFila(salida, "control,fin_rollback,omitido,");
        assertFalse(salida.lines().anyMatch(line -> line.startsWith("datos,") || line.startsWith("impacto,")), salida);
    }

    private void assertFila(String salida, String fila) {
        assertTrue(salida.lines().anyMatch(fila::equals), () -> "Falta " + fila + ":\n" + salida);
    }

    private int entero(DataSource ds, String consulta) throws SQLException {
        try (var c = ds.getConnection(); var s = c.createStatement(); var filas = s.executeQuery(consulta)) {
            assertTrue(filas.next());
            return filas.getInt(1);
        }
    }

    private void sql(DataSource ds, String sentencia) throws SQLException {
        try (var c = ds.getConnection(); var s = c.createStatement()) {
            s.execute(sentencia);
        }
    }

    private void cargarCasosHistoricos(DataSource ds) throws SQLException {
        sql(ds, """
                INSERT INTO socio VALUES
                    ('synthetic-1','synthetic','synthetic-1','1@example.invalid','2000-01-01',NULL),
                    ('synthetic-2','synthetic','synthetic-2','2@example.invalid','2000-01-01',false);
                INSERT INTO puesto VALUES (901,'synthetic');
                INSERT INTO empleado (dni,nombre,telefono,email,fecha_nacimiento,id_puesto)
                    VALUES ('staff-synthetic','synthetic','staff-synthetic','staff@example.invalid','2000-01-01',901);
                INSERT INTO membresia (id_membresia,nombre,duracion_dias,precio_sugerido)
                    VALUES (901,'synthetic',30,1);
                INSERT INTO medio_pago VALUES (901,'synthetic');
                INSERT INTO socio_membresia (id_sm,dni_socio,id_membresia,fecha_inicio,fecha_hasta) VALUES
                    (901,'synthetic-1',901,'2024-03-01','2024-03-31'),
                    (902,'synthetic-1',901,'2024-03-02','2024-03-03'),
                    (903,'synthetic-1',901,'2024-04-02','2024-04-30'),
                    (904,'synthetic-1',901,'2024-07-10','2024-07-01'),
                    (905,'synthetic-2',901,(now() AT TIME ZONE 'America/Argentina/Buenos_Aires')::date,NULL);
                INSERT INTO pago (id_pago,id_mediopago,dni_empleado,dni_socio,estado,monto) VALUES
                    (901,901,'staff-synthetic','synthetic-1','PAGADO',10),
                    (902,901,'staff-synthetic','synthetic-1','PENDIENTE',10),
                    (903,901,'staff-synthetic','synthetic-1','ANULADO',10);
                INSERT INTO producto (id_producto,nombre,precio_sugerido,stock,version)
                    VALUES (901,'synthetic',1,2147483647,NULL);
                INSERT INTO detalle_pago (id_pago,numero,id_producto,id_sm,cantidad,precio_unitario) VALUES
                    (901,1,NULL,901,2,1),(902,1,NULL,901,1,1),(903,1,NULL,901,1,1),
                    (901,2,901,NULL,0,1),(901,3,901,NULL,-1,1),(901,4,901,NULL,NULL,1),
                    (902,2,901,NULL,1,1);
                INSERT INTO asistencia (dni,fecha_hora,estado_asistencia) VALUES
                    ('synthetic-1','2024-03-01 23:50+00','VALIDA'),
                    ('synthetic-1','2024-03-02 02:59+00','VALIDA'),
                    ('synthetic-1','2024-03-02 03:00+00','PENDIENTE'),
                    ('synthetic-1','2024-05-01 03:00+00','PENDIENTE'),
                    ('synthetic-orphan','2024-03-01 03:00+00','VALIDA'),
                    ('synthetic-orphan','2024-03-01 04:00+00','VALIDA');
                """);
    }

    private void cargarAtribucion(DataSource ds) throws SQLException {
        sql(ds, """
                INSERT INTO socio_membresia (
                    id_sm,dni_socio,id_membresia,fecha_inicio,fecha_hasta,
                    inicio_contratado,fin_contratado,duracion_contratada,modalidad_inicio
                ) VALUES (906,'synthetic-2',901,'2024-05-01','2024-05-01','2024-05-01','2024-05-01',1,'HOY');
                INSERT INTO asistencia (dni,fecha_hora,estado_asistencia,id_sm)
                    VALUES ('synthetic-2','2024-05-01 03:00+00','VALIDA',906);
                """);
    }

    private void cargarActores(DataSource ds) throws SQLException {
        sql(ds, """
                CREATE TEMP TABLE n3_actores (numero integer, actor text, fingerprint text);
                INSERT INTO n3_actores VALUES
                    (1,'synthetic_username','v1:synthetic'), (2,'uid:+1','v1:synthetic'),
                    (3,'uid:9223372036854775808','v1:synthetic'), (4,'uid:0001','v1:synthetic'),
                    (5,'uid:-9223372036854775808','v1:synthetic'), (6,'uid:1','v1:synthetic'),
                    (7,NULL,'v1:synthetic'), (8,'synthetic_incompleto',NULL);
                INSERT INTO pago (id_pago,id_mediopago,dni_empleado,estado,monto,idempotency_key,command_actor,command_fingerprint)
                SELECT 1000+numero,901,'staff-synthetic','PAGADO',10,'synthetic-p-'||numero,actor,fingerprint FROM n3_actores;
                INSERT INTO gasto (id_mediopago,monto,categoria,proveedor,idempotency_key,command_actor,command_fingerprint)
                SELECT 901,10,'INSUMOS','synthetic','synthetic-g-'||numero,actor,fingerprint FROM n3_actores;
                """);
    }
}
