package com.nexo.gestion.testguard;

import static org.junit.jupiter.api.Assertions.*;

import com.nexo.gestion.services.ProductoService;
import java.util.Map;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.core.env.MapPropertySource;
import org.springframework.mock.web.MockServletContext;
import org.springframework.web.context.support.GenericWebApplicationContext;

class ReadOnlyWriteCharacterizationTest {
    @Test
    void productDeactivationPersistsAfterServiceTransactionCommits() throws Exception {
        try (var sandbox = PostgresSandbox.start()) {
            sandbox.initializeMarker();
            var ds = sandbox.dataSource();
            var flyway = Flyway.configure().dataSource(ds).locations("classpath:db/migration")
                    .baselineOnMigrate(true).baselineVersion("0").load();
            flyway.migrate();
            assertTrue(flyway.validateWithResult().validationSuccessful);
            try (var c = ds.getConnection(); var s = c.createStatement()) {
                s.executeUpdate("INSERT INTO producto(id_producto,nombre,precio_sugerido,stock,activo,version) " +
                        "VALUES (9001,'synthetic H7',10,5,true,0)");
                s.executeUpdate("INSERT INTO membresia(id_membresia,nombre,duracion_dias,precio_sugerido,activo) " +
                        "VALUES (9001,'synthetic H7',30,10,true)");
                s.executeUpdate("INSERT INTO puesto(id_puesto,nombre) VALUES (9001,'synthetic H7')");
                s.executeUpdate("INSERT INTO empleado(dni,nombre,telefono,email,fecha_nacimiento,id_puesto,activo) " +
                        "VALUES ('98765432','synthetic H7','98765432','h7@example.invalid','2000-01-01',9001,true)");
            }
            sandbox.activate();
            var app = new ExperimentalSpring(FullExperimentalContext.class);
            app.setWebApplicationType(WebApplicationType.SERVLET);
            app.setApplicationContextFactory(type -> new GenericWebApplicationContext());
            app.addInitializers(context -> {
                ((GenericWebApplicationContext) context).setServletContext(new MockServletContext());
                context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("nexo-experimental",
                        Map.of("spring.jpa.hibernate.ddl-auto", "validate", "spring.flyway.enabled", "false",
                                "spring.sql.init.mode", "never", "spring.devtools.restart.enabled", "false")));
            });
            try (var context = app.run()) {
                var result = context.getBean(ProductoService.class).bajaProducto(9001);
                assertFalse(result.activo());
                try (var c = ds.getConnection(); var s = c.createStatement();
                        var r = s.executeQuery("SELECT activo FROM producto WHERE id_producto=9001")) {
                    assertTrue(r.next());
                    assertFalse(r.getBoolean(1), "independent connection must observe committed deactivation");
                }
                context.getBean(com.nexo.gestion.services.MembresiaService.class).bajaMembresia(9001);
                try (var c = ds.getConnection(); var s = c.createStatement();
                        var r = s.executeQuery("SELECT activo FROM membresia WHERE id_membresia=9001")) {
                    assertTrue(r.next());
                    assertFalse(r.getBoolean(1), "membership deactivation must persist");
                }
                var employees = context.getBean(com.nexo.gestion.services.EmpleadoService.class);
                employees.patchEmpleado("98765432", new com.nexo.gestion.dto.EmpleadoDTO(
                        "98765432", null, "12345678", null, null, null, null));
                try (var c = ds.getConnection(); var s = c.createStatement();
                        var r = s.executeQuery("SELECT telefono FROM empleado WHERE dni='98765432'")) {
                    assertTrue(r.next());
                    assertEquals("12345678", r.getString(1), "employee update must persist");
                }
                employees.bajaEmpleado("98765432");
                try (var c = ds.getConnection(); var s = c.createStatement();
                        var r = s.executeQuery("SELECT activo FROM empleado WHERE dni='98765432'")) {
                    assertTrue(r.next());
                    assertFalse(r.getBoolean(1), "employee deactivation must persist");
                }
            }
        }
    }
}
