package com.nexo.gestion.domain;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Regresiones del día comercial: la fecha usada por consultas y reglas debe ser
 * siempre la de Argentina, incluso cuando el instante real ya pertenece al día
 * siguiente en UTC.
 */
class RelojComercialTest {

    private static final ZoneId ART = CoberturaTemporal.ZONA_COMERCIAL;

    private RelojComercial relojEn(String instanteIso) {
        return new RelojComercial(Clock.fixed(Instant.parse(instanteIso), ART));
    }

    @AfterEach
    void restaurarZona() {
        // Cada prueba fija su propio reloj; no se modifica la zona de la JVM.
        assertTrue(ART.getId().equals("America/Argentina/Buenos_Aires"));
    }

    @Test
    void aLas205959SigueSiendoElMismoDiaComercial() {
        var reloj = relojEn("2026-03-31T23:59:59Z"); // 20:59:59 ART
        assertEquals(LocalDate.of(2026, 3, 31), reloj.hoy());
        assertEquals(LocalTime.of(20, 59, 59), reloj.ahora().toLocalTime());
    }

    @Test
    void aLas2100ElDiaComercialNoAvanzaAunqueEnUtcYaSeaManana() {
        var reloj = relojEn("2026-04-01T00:00:00Z"); // 21:00:00 ART del 31/03
        assertEquals(LocalDate.of(2026, 3, 31), reloj.hoy());
        assertEquals(LocalTime.of(21, 0, 0), reloj.ahora().toLocalTime());
    }

    @Test
    void aLas235959ElDiaComercialSigueSiendoElMismo() {
        var reloj = relojEn("2026-04-01T02:59:59Z"); // 23:59:59 ART
        assertEquals(LocalDate.of(2026, 3, 31), reloj.hoy());
        assertEquals(LocalTime.of(23, 59, 59), reloj.ahora().toLocalTime());
    }

    @Test
    void aLas0000DelDiaSiguienteCambiaElDiaComercial() {
        var reloj = relojEn("2026-04-01T03:00:00Z"); // 00:00:00 ART del 01/04
        assertEquals(LocalDate.of(2026, 4, 1), reloj.hoy());
        assertEquals(LocalTime.MIDNIGHT, reloj.ahora().toLocalTime());
    }

    @Test
    void elCambioDeMesYAñoOcurreALasMedianocheComercial() {
        var ultimoInstanteDelAnio = relojEn("2027-01-01T02:59:59Z"); // 31/12/2026 23:59:59 ART
        assertEquals(LocalDate.of(2026, 12, 31), ultimoInstanteDelAnio.hoy());

        var primerInstanteDelAnio = relojEn("2027-01-01T03:00:00Z"); // 01/01/2027 00:00 ART
        assertEquals(LocalDate.of(2027, 1, 1), primerInstanteDelAnio.hoy());
    }

    @Test
    void elRangoDelDiaComercialVaDe0300ZAZ0300Z() {
        var fecha = LocalDate.of(2026, 3, 31);
        assertEquals(Instant.parse("2026-03-31T03:00:00Z"), CoberturaTemporal.inicioDia(fecha));
        assertEquals(Instant.parse("2026-04-01T03:00:00Z"), CoberturaTemporal.finDiaExclusivo(fecha));
        assertEquals(java.time.Duration.ofHours(24),
                Duration.between(CoberturaTemporal.inicioDia(fecha), CoberturaTemporal.finDiaExclusivo(fecha)));
    }

    @Test
    void laZonaComercialMantieneOffsetMenosTresTodoElAnio() {
        for (int mes = 1; mes <= 12; mes++) {
            for (int dia = 1; dia <= 28; dia += 9) {
                var instante = Instant.parse(String.format("2026-%02d-%02dT12:00:00Z", mes, dia));
                assertEquals(ZoneOffset.ofHours(-3), ART.getRules().getOffset(instante));
            }
        }
    }

    @Test
    void laSimulacionDesplazaElRelojSinTocarElSistema() {
        var base = Instant.parse("2026-03-31T12:00:00Z");
        var reloj = new RelojComercial(Clock.fixed(base, ART));

        assertFalse(reloj.simulado());
        assertEquals(LocalDate.of(2026, 3, 31), reloj.hoy());

        reloj.simularInstante(Instant.parse("2026-04-01T00:00:00Z"));
        assertTrue(reloj.simulado());
        assertEquals(LocalDate.of(2026, 3, 31), reloj.hoy());
        assertEquals(Duration.ofHours(12), reloj.desplazamiento());

        reloj.simularInstante(Instant.parse("2026-04-01T03:00:00Z"));
        assertEquals(LocalDate.of(2026, 4, 1), reloj.hoy());

        reloj.reiniciarSimulacion();
        assertFalse(reloj.simulado());
        assertEquals(base, reloj.instante());
        assertEquals(LocalDate.of(2026, 3, 31), reloj.hoy());
    }
}
