package com.nexo.gestion.testguard;

import com.nexo.gestion.entity.Rol;
import com.nexo.gestion.entity.Usuario;
import com.nexo.gestion.repository.UsuarioRepository;
import com.nexo.gestion.security.JwtService;
import jakarta.servlet.http.Cookie;
import java.util.Map;
import java.util.Date;
import java.nio.charset.StandardCharsets;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.security.Keys;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.core.env.MapPropertySource;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.context.support.GenericWebApplicationContext;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

class AuthMeTest {
    @Test
    void identityRequiresValidSessionAndReturnsCurrentAuthorities() throws Exception {
        try (var sandbox = PostgresSandbox.start()) {
            sandbox.initializeMarker();
            assertEquals(14, Flyway.configure().dataSource(sandbox.dataSource()).baselineOnMigrate(true)
                    .baselineVersion("0").load().migrate().migrationsExecuted);
            sandbox.activate();
            var app = new ExperimentalSpring(FullExperimentalContext.class);
            app.setWebApplicationType(WebApplicationType.SERVLET);
            app.setApplicationContextFactory(type -> new GenericWebApplicationContext());
            app.addInitializers(context -> {
                ((GenericWebApplicationContext) context).setServletContext(new MockServletContext());
                context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("auth-me-test", Map.of(
                        "spring.jpa.hibernate.ddl-auto", "validate",
                        "spring.devtools.restart.enabled", false, "cron.membresia.notificacion", "-")));
            });
            try (var context = app.run()) {
                FixturesRetroactivos.usuarios(context);
                var socio = new Usuario("socio-sintetico");
                socio.setPassword("not-used");
                socio.setRol(Rol.SOCIO);
                socio.setActivo(true);
                context.getBean(UsuarioRepository.class).save(socio);
                var mvc = webAppContextSetup((WebApplicationContext) context).apply(springSecurity()).build();
                var details = context.getBean(UserDetailsService.class);
                var jwt = context.getBean(JwtService.class);
                mvc.perform(get("/auth/me")).andExpect(status().isUnauthorized());
                mvc.perform(get("/auth/me").cookie(new Cookie("jwt", "expired.invalid.token")))
                        .andExpect(status().isUnauthorized());
                var key = Keys.hmacShaKeyFor(context.getEnvironment().getRequiredProperty("jwt.secret")
                        .getBytes(StandardCharsets.UTF_8));
                var expired = Jwts.builder().setSubject(FixturesRetroactivos.ADMIN)
                        .setExpiration(new Date(System.currentTimeMillis() - 60_000))
                        .signWith(key, SignatureAlgorithm.HS256).compact();
                mvc.perform(get("/auth/me").cookie(new Cookie("jwt", expired)))
                        .andExpect(status().isUnauthorized());
                for (var role : new Rol[] { Rol.ADMIN, Rol.EMPLEADO }) {
                    String username = role == Rol.ADMIN ? FixturesRetroactivos.ADMIN : FixturesRetroactivos.EMPLEADO;
                    String token = jwt.generarToken(details.loadUserByUsername(username));
                    var cookie = new Cookie("jwt", token);
                    mvc.perform(get("/auth/me").cookie(cookie))
                            .andExpect(status().isOk())
                            .andExpect(header().string("Cache-Control", "no-store"))
                            .andExpect(jsonPath("$.username").value(username))
                            .andExpect(jsonPath("$.roles", contains("ROLE_" + role.name())))
                            .andExpect(jsonPath("$.*", hasSize(2)));
                    mvc.perform(post("/auth/logout").cookie(cookie)).andExpect(status().isOk());
                    mvc.perform(get("/auth/me").cookie(cookie)).andExpect(status().isUnauthorized());
                }
                String socioToken = jwt.generarToken(details.loadUserByUsername("socio-sintetico"));
                mvc.perform(get("/auth/me").cookie(new Cookie("jwt", socioToken)))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.roles", contains("ROLE_SOCIO")));
                mvc.perform(get("/dashboard").cookie(new Cookie("jwt", socioToken)))
                        .andExpect(status().isForbidden());
                assertEquals(3, context.getBean(UsuarioRepository.class).count());
            }
        }
    }
}
