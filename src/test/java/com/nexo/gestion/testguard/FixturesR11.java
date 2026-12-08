package com.nexo.gestion.testguard;

import java.time.LocalDate;
import javax.sql.DataSource;

/** Datos adicionales exclusivamente sintéticos para revisar orden global entre páginas. */
final class FixturesR11 {
    private FixturesR11() {}

    static void sembrar(DataSource ds, LocalDate hoy) throws Exception {
        FixturesRetroactivos.sql(ds, """
                INSERT INTO socio(dni,nombre,telefono,email,fecha_nacimiento,activo)
                SELECT lpad((98000000 + n)::text, 8, '0'), 'Socio sintético ' || lpad(n::text, 2, '0'),
                       '98' || lpad(n::text, 8, '0'), 'r11-' || n || '@example.invalid', DATE '2000-01-01', true
                FROM generate_series(1, 56) n;
                INSERT INTO socio_membresia(dni_socio,id_membresia,fecha_inicio,fecha_hasta,precio,activo)
                SELECT lpad((98000000 + n)::text, 8, '0'), 9701, DATE '%1$s' - 3,
                       DATE '%1$s' + n, 18000, true FROM generate_series(1, 25) n;
                INSERT INTO socio_membresia(dni_socio,id_membresia,fecha_inicio,fecha_hasta,precio,activo)
                SELECT lpad((98000000 + n)::text, 8, '0'), 9701, DATE '%1$s' - (n + 5),
                       DATE '%1$s' - (n - 25), 18000, true FROM generate_series(26, 50) n;
                INSERT INTO socio_membresia(dni_socio,id_membresia,fecha_inicio,fecha_hasta,precio,activo)
                SELECT '98000051', 9701, DATE '%1$s' + 10, DATE '%1$s' + 39, 18000, true;
                INSERT INTO socio_membresia(dni_socio,id_membresia,fecha_inicio,fecha_hasta,precio,activo)
                VALUES ('98000052', 9701, DATE '%1$s' - 10, DATE '%1$s' + 19, 18000, true),
                       ('98000052', 9701, DATE '%1$s' + 20, DATE '%1$s' + 49, 18000, true),
                       ('98000053', 9701, DATE '%1$s' - 10, DATE '%1$s' + 19, 18000, true),
                       ('98000053', 9701, DATE '%1$s' + 25, DATE '%1$s' + 54, 18000, true),
                       ('98000054', 9701, DATE '%1$s' - 210, DATE '%1$s' - 180, 18000, true),
                        ('98000055', 9701, DATE '%1$s' + 45, DATE '%1$s' + 74, 18000, true);
                INSERT INTO socio_membresia(dni_socio,id_membresia,fecha_inicio,fecha_hasta,precio,activo)
                SELECT '98000054', 9701, DATE '%1$s' - (400 + n * 35),
                       DATE '%1$s' - (371 + n * 35), 18000, false FROM generate_series(1, 23) n;
                INSERT INTO asistencia(dni,fecha_hora,estado_asistencia)
                VALUES ('98000001', (DATE '%1$s' - 1 + TIME '09:00') AT TIME ZONE 'America/Argentina/Buenos_Aires', 'VALIDA'),
                       ('98000002', (DATE '%1$s' - 1 + TIME '10:00') AT TIME ZONE 'America/Argentina/Buenos_Aires', 'PENDIENTE');
                """.formatted(hoy));
    }
}
