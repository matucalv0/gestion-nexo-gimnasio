package com.nexo.gestion.controller;

import com.nexo.gestion.domain.CoberturaTemporal;
import com.nexo.gestion.domain.RelojComercial;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;

/**
 * Panel de simulación del día comercial para validación local.
 *
 * <p>Solo existe cuando la propiedad {@code nexo.reloj.simulacion-habilitada}
 * vale {@code true}. En producción queda deshabilitado por defecto. Permite
 * mover la hora que percibe la aplicación sin cambiar el reloj del sistema
 * operativo ni el de PostgreSQL.</p>
 */
@RestController
@RequestMapping("/simulacion/reloj")
@ConditionalOnProperty(name = "nexo.reloj.simulacion-habilitada", havingValue = "true")
@Profile("!prod")
public class RelojSimulacionController {

    private final RelojComercial reloj;

    public RelojSimulacionController(RelojComercial reloj) {
        this.reloj = reloj;
    }

    public record EstadoReloj(
            boolean habilitado,
            boolean simulado,
            String instanteActual,
            String instanteBase,
            long desplazamientoSegundos,
            LocalDate fechaComercial,
            String horaComercial) {
    }

    public record SolicitudInstante(String instante) {
    }

    @PreAuthorize("hasRole('ADMIN')")
    @GetMapping
    public EstadoReloj estado() {
        return estadoActual();
    }

    /** Fija un instante con desplazamiento, por ejemplo 2026-12-10T20:59:59-03:00. */
    @PreAuthorize("hasRole('ADMIN')")
    @PostMapping
    public EstadoReloj simular(@RequestBody SolicitudInstante solicitud) {
        reloj.simularInstante(parsearInstante(solicitud.instante()));
        return estadoActual();
    }

    /** Fija una fecha y hora comercial (hora argentina) sin cambiar el reloj del SO. */
    @PreAuthorize("hasRole('ADMIN')")
    @PostMapping("/fecha")
    public EstadoReloj simularFecha(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fecha,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.TIME) LocalTime hora) {
        LocalTime horaComercial = hora == null ? LocalTime.NOON : hora;
        reloj.simularInstante(CoberturaTemporal.instanteComercial(fecha.atTime(horaComercial)));
        return estadoActual();
    }

    @PreAuthorize("hasRole('ADMIN')")
    @PostMapping("/reiniciar")
    public EstadoReloj reiniciar() {
        reloj.reiniciarSimulacion();
        return estadoActual();
    }

    private EstadoReloj estadoActual() {
        return new EstadoReloj(true, reloj.simulado(), reloj.instante().toString(),
                reloj.instanteBase().toString(), reloj.desplazamiento().getSeconds(),
                reloj.hoy(), reloj.ahora().toLocalTime().toString());
    }

    private static Instant parsearInstante(String valor) {
        if (valor == null || valor.isBlank()) {
            throw new IllegalArgumentException("Indicá un instante ISO-8601");
        }
        String texto = valor.trim();
        try {
            return Instant.parse(texto);
        } catch (RuntimeException sinZona) {
            try {
                return OffsetDateTime.parse(texto).toInstant();
            } catch (RuntimeException conZona) {
                throw new IllegalArgumentException(
                        "El instante debe incluir zona u offset, por ejemplo 2026-12-10T21:00:00-03:00", conZona);
            }
        }
    }

    /** Diagnóstico de salud del panel local, sin requerir autenticación adicional. */
    @PreAuthorize("hasRole('ADMIN')")
    @GetMapping("/ping")
    public ResponseEntity<String> ping() {
        return ResponseEntity.ok("reloj-comercial");
    }
}
