package com.nexo.gestion.testguard;

import com.nexo.gestion.entity.Rol;
import com.nexo.gestion.entity.Usuario;
import com.nexo.gestion.repository.UsuarioRepository;
import org.springframework.context.ApplicationContext;
import org.springframework.security.crypto.password.PasswordEncoder;

import javax.sql.DataSource;
import java.time.LocalDate;

final class FixturesRetroactivos {
    static final String TARDIO = "97000001";
    static final String COMBINADO = "97000002";
    static final String CORRECCION = "97000003";
    static final String HISTORIAL = "97000004";
    static final String AMBIGUO = "97000005";
    static final String TRANSACCION = "97000006";
    static final String ADMIN = "nexo-demo-admin";
    static final String EMPLEADO = "nexo-demo-empleado";
    static final String CLAVE = "Demo-Nexo-H3-2026!";

    private FixturesRetroactivos() {}

    static void sembrar(DataSource ds, LocalDate hoy) throws Exception {
        sql(ds, """
                INSERT INTO puesto(id_puesto,nombre) VALUES (9701,'Recepción ficticia');
                INSERT INTO empleado(dni,nombre,telefono,email,fecha_nacimiento,id_puesto,activo)
                    VALUES ('97999999','Recepción Demo','0000000000','recepcion@example.invalid','2000-01-01',9701,true);
                INSERT INTO medio_pago(id_mediopago,nombre) VALUES (9701,'Efectivo demo');
                INSERT INTO producto(id_producto,nombre,precio_sugerido,stock,version)
                    VALUES (9701,'Botella demo',1000,9,0);
                INSERT INTO membresia(id_membresia,nombre,duracion_dias,precio_sugerido,activo,tipo_membresia,asistencias_por_semana)
                    VALUES (9701,'Funcional demo',30,18000,true,'FUNCIONAL',2);
                INSERT INTO socio(dni,nombre,telefono,email,fecha_nacimiento,activo)
                    SELECT '9700000' || n, nombre, '9700000' || n, 'demo' || n || '@example.invalid', '2000-01-01', n = 4
                    FROM (VALUES (1,'Ana Demo · Cobro faltante'), (2,'Bruno Demo · Cobro y cobertura'),
                          (3,'Carla Demo · Corrección'), (4,'Diego Demo · Historial'),
                          (5,'Elena Demo · Vínculo ambiguo'), (6,'Fabio Demo · Pruebas')) AS socios(n,nombre);
                """);
        sql(ds, """
                INSERT INTO socio_membresia(id_sm,dni_socio,id_membresia,fecha_inicio,fecha_hasta,precio,activo)
                    SELECT id, dni, 9701, DATE '%1$s' + inicio, DATE '%1$s' + inicio + 29, 18000, true
                    FROM (VALUES (9703,'97000003',5), (9707,'97000003',45), (9708,'97000003',90),
                                 (9704,'97000004',-5), (9714,'97000004',25), (9705,'97000005',5)) AS p(id,dni,inicio);
                INSERT INTO socio_membresia(dni_socio,id_membresia,fecha_inicio,fecha_hasta,precio,activo)
                    SELECT '97000004', 9701, DATE '%1$s' - 40*n, DATE '%1$s' - 40*n + 29, 18000, true
                    FROM generate_series(1, 12) n;
                INSERT INTO pago(id_pago,dni_socio,dni_empleado,id_mediopago,estado,fecha,monto)
                    SELECT id,dni,'97999999',9701,'PAGADO', DATE '%1$s' - 2, 18000
                    FROM (VALUES (9703,'97000003'),(9707,'97000003'),(9708,'97000003'),(9705,'97000005'),(9715,'97000005')) p(id,dni);
                INSERT INTO detalle_pago(id_pago,numero,id_sm,cantidad,precio_unitario)
                    VALUES (9703,1,9703,1,18000),(9707,1,9707,1,18000),(9708,1,9708,1,18000),
                           (9705,1,9705,1,18000),(9715,1,9705,1,18000);
                INSERT INTO asistencia(dni,fecha_hora,estado_asistencia)
                    SELECT dni, (DATE '%1$s' - 1 + TIME '23:50') AT TIME ZONE 'America/Argentina/Buenos_Aires', 'PENDIENTE'
                    FROM (VALUES ('97000002'),('97000003'),('97000006')) as a(dni);
                """.formatted(hoy));
    }

    static void usuarios(ApplicationContext context) {
        var usuarios = context.getBean(UsuarioRepository.class);
        var clave = context.getBean(PasswordEncoder.class).encode(CLAVE);
        for (var rol : new Rol[] { Rol.ADMIN, Rol.EMPLEADO }) {
            var usuario = new Usuario(rol == Rol.ADMIN ? ADMIN : EMPLEADO);
            usuario.setRol(rol);
            usuario.setPassword(clave);
            usuario.setActivo(true);
            usuarios.save(usuario);
        }
    }

    static void sql(DataSource ds, String sql) throws Exception {
        try (var c = ds.getConnection(); var s = c.createStatement()) {
            s.execute(sql);
        }
    }
}
