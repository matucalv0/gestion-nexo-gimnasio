package com.nexo.gestion.domain;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CoberturaTemporalTest {
    @Test
    void elDiaComercialCambiaALaMedianocheArgentina() {
        assertEquals(LocalDate.of(2024, 12, 31), CoberturaTemporal.fechaComercial(Instant.parse("2025-01-01T02:59:59Z")));
        assertEquals(LocalDate.of(2025, 1, 1), CoberturaTemporal.fechaComercial(Instant.parse("2025-01-01T03:00:00Z")));
    }

    @Test
    void duracionEsInclusivaInclusoEnBisiesto() {
        assertEquals(LocalDate.of(2024, 2, 29), CoberturaTemporal.fin(LocalDate.of(2024, 2, 29), 1));
        assertEquals(LocalDate.of(2025, 1, 28), CoberturaTemporal.fin(LocalDate.of(2024, 12, 30), 30));
        assertThrows(IllegalArgumentException.class, () -> CoberturaTemporal.fin(LocalDate.now(), 0));
    }

    @Test
    void ultimoDiaCuentaYContinuidadSeDetieneEnPrimeraBrecha() {
        var hoy = LocalDate.of(2024, 2, 29);
        var resumen = CoberturaTemporal.resumir(hoy, List.of(
                new CoberturaTemporal.Periodo(hoy.plusDays(3), hoy.plusDays(10)),
                new CoberturaTemporal.Periodo(hoy, hoy),
                new CoberturaTemporal.Periodo(hoy.plusDays(1), hoy.plusDays(1))));
        assertEquals(1, resumen.diasPeriodoActual());
        assertEquals(2, resumen.diasContinuos());
        assertEquals(hoy.plusDays(1), resumen.finContinuo());
        assertEquals(hoy.plusDays(1), resumen.proximoInicio());
    }

    @Test
    void sinCoberturaHoyNoCuentaFuturosYOrdenaLaProxima() {
        var hoy = LocalDate.of(2025, 1, 1);
        var resumen = CoberturaTemporal.resumir(hoy, List.of(
                new CoberturaTemporal.Periodo(hoy.plusDays(9), hoy.plusDays(20)),
                new CoberturaTemporal.Periodo(hoy.plusDays(2), hoy.plusDays(3))));
        assertEquals(0, resumen.diasPeriodoActual());
        assertEquals(0, resumen.diasContinuos());
        assertNull(resumen.finContinuo());
        assertNull(resumen.origenFinContinuo());
        assertTrue(resumen.extensiones().isEmpty());
        assertEquals(hoy.plusDays(2), resumen.proximoInicio());
    }

    @Test
    void conservaElPeriodoQueRealmenteExtendioLaContinuidad() {
        var hoy = LocalDate.of(2025, 1, 1);
        var vigente = new CoberturaTemporal.Periodo(hoy, hoy.plusDays(4));
        var renovacion = new CoberturaTemporal.Periodo(hoy.plusDays(5), hoy.plusDays(9));
        var separado = new CoberturaTemporal.Periodo(hoy.plusDays(12), hoy.plusDays(20));
        var resumen = CoberturaTemporal.resumir(hoy, List.of(separado, renovacion, vigente));
        assertSame(renovacion, resumen.origenFinContinuo());
        assertEquals(List.of(renovacion), resumen.extensiones());
        assertEquals(hoy.plusDays(9), resumen.finContinuo());
    }

    @Test
    void rechazaPeriodosInvalidosEnLugarDeInventarHistoria() {
        var hoy = LocalDate.of(2025, 1, 1);
        assertThrows(IllegalArgumentException.class, () -> new CoberturaTemporal.Periodo(hoy, hoy.minusDays(1)));
        assertThrows(NullPointerException.class, () -> new CoberturaTemporal.Periodo(null, hoy));
    }
}
