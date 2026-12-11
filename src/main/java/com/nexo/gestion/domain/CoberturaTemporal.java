package com.nexo.gestion.domain;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Cálculo temporal puro: los períodos recibidos deben ser coberturas efectivas
 * válidas. No decide cuál de varios períodos simultáneos tiene derecho a cupo.
 */
public final class CoberturaTemporal {
    private CoberturaTemporal() {}

    public static final ZoneId ZONA_COMERCIAL = ZoneId.of("America/Argentina/Buenos_Aires");

    /**
     * Fecha comercial argentina según el reloj del sistema. Se conserva como valor
     * por defecto para constructores de entidades; el código de negocio debe usar
     * {@link RelojComercial} (inyectable y controlable en pruebas).
     */
    public static LocalDate hoy() {
        return LocalDate.now(ZONA_COMERCIAL);
    }

    public static LocalDate fechaComercial(Instant instante) {
        return instante.atZone(ZONA_COMERCIAL).toLocalDate();
    }

    public static LocalDateTime horaComercial(Instant instante) {
        return LocalDateTime.ofInstant(instante, ZONA_COMERCIAL);
    }

    public static Instant instanteComercial(LocalDateTime horaComercial) {
        return horaComercial.atZone(ZONA_COMERCIAL).toInstant();
    }

    /** Primer instante del día comercial (00:00:00 en Argentina). */
    public static Instant inicioDia(LocalDate fecha) {
        return fecha.atStartOfDay(ZONA_COMERCIAL).toInstant();
    }

    /** Instante exclusivo del día siguiente (00:00:00 del día siguiente en Argentina). */
    public static Instant finDiaExclusivo(LocalDate fecha) {
        return fecha.plusDays(1).atStartOfDay(ZONA_COMERCIAL).toInstant();
    }

    public record Periodo(LocalDate inicio, LocalDate fin) {
        public Periodo {
            Objects.requireNonNull(inicio, "inicio");
            Objects.requireNonNull(fin, "fin");
            if (fin.isBefore(inicio)) {
                throw new IllegalArgumentException("El fin precede al inicio");
            }
        }

        public boolean cubre(LocalDate fecha) {
            return !fecha.isBefore(inicio) && !fecha.isAfter(fin);
        }

        public boolean seCruza(Periodo otro) {
            return !fin.isBefore(otro.inicio) && !otro.fin.isBefore(inicio);
        }
    }

    public record Resumen(long diasPeriodoActual, long diasContinuos,
                          LocalDate finContinuo, LocalDate proximoInicio, Periodo origenFinContinuo) {}

    public static LocalDate fin(LocalDate inicio, int duracionDias) {
        Objects.requireNonNull(inicio, "inicio");
        if (duracionDias <= 0) {
            throw new IllegalArgumentException("La duración debe ser positiva");
        }
        return inicio.plusDays(duracionDias - 1L);
    }

    public static Resumen resumir(LocalDate hoy, List<Periodo> periodos) {
        Objects.requireNonNull(hoy, "hoy");
        var ordenados = periodos.stream().sorted(Comparator.comparing(Periodo::inicio)
                .thenComparing(Periodo::fin)).toList();
        LocalDate proximo = ordenados.stream().map(Periodo::inicio)
                .filter(fecha -> fecha.isAfter(hoy)).findFirst().orElse(null);
        List<Periodo> actuales = ordenados.stream()
                .filter(p -> !p.inicio().isAfter(hoy) && !p.fin().isBefore(hoy)).toList();
        if (actuales.isEmpty()) {
            return new Resumen(0, 0, null, proximo, null);
        }
        // En lecturas heredadas, mostrar el período que vence más tarde.
        Periodo origen = actuales.stream().max(Comparator.comparing(Periodo::fin)).orElseThrow();
        LocalDate finActual = origen.fin();
        LocalDate finContinuo = finActual;
        for (Periodo periodo : ordenados) {
            if (periodo.fin().isBefore(hoy)) continue;
            if (periodo.inicio().isAfter(finContinuo.plusDays(1))) break;
            if (periodo.fin().isAfter(finContinuo)) {
                finContinuo = periodo.fin();
                origen = periodo;
            }
        }
        return new Resumen(ChronoUnit.DAYS.between(hoy, finActual) + 1,
                ChronoUnit.DAYS.between(hoy, finContinuo) + 1, finContinuo, proximo, origen);
    }
}
