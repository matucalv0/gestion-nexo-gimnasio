package com.nexo.gestion.domain;

import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Fuente temporal centralizada de Nexo.
 *
 * <p>Distingue tres conceptos que no deben mezclarse:</p>
 * <ul>
 *   <li>{@link #instante()}: instante real del acontecimiento (UTC).</li>
 *   <li>{@link #ahora()}: hora de pared comercial en America/Argentina/Buenos_Aires.</li>
 *   <li>{@link #hoy()}: fecha comercial argentina usada por consultas y reglas de negocio.</li>
 * </ul>
 *
 * <p>El desplazamiento sólo lo utiliza el panel de simulación local habilitado por
 * configuración; la aplicación normal siempre trabaja con el reloj real.</p>
 */
@Component
public class RelojComercial {

    private final Clock relojBase;
    private final AtomicReference<Duration> desplazamiento = new AtomicReference<>(Duration.ZERO);

    public RelojComercial(Clock reloj) {
        this.relojBase = Objects.requireNonNull(reloj, "reloj").withZone(CoberturaTemporal.ZONA_COMERCIAL);
    }

    public Instant instante() {
        return relojBase.instant().plus(desplazamiento.get());
    }

    public LocalDate hoy() {
        return CoberturaTemporal.fechaComercial(instante());
    }

    public LocalDateTime ahora() {
        return CoberturaTemporal.horaComercial(instante());
    }

    public Instant inicioDia(LocalDate fecha) {
        return CoberturaTemporal.inicioDia(fecha);
    }

    public Instant finDiaExclusivo(LocalDate fecha) {
        return CoberturaTemporal.finDiaExclusivo(fecha);
    }

    /**
     * Fija la hora simulada sin tocar el reloj del sistema operativo. Uso exclusivo
     * del panel local de validación y de pruebas deterministas.
     */
    public void simularInstante(Instant objetivo) {
        Objects.requireNonNull(objetivo, "objetivo");
        desplazamiento.set(Duration.between(relojBase.instant(), objetivo));
    }

    public void reiniciarSimulacion() {
        desplazamiento.set(Duration.ZERO);
    }

    public boolean simulado() {
        return !desplazamiento.get().isZero();
    }

    public Instant instanteBase() {
        return relojBase.instant();
    }

    public Duration desplazamiento() {
        return desplazamiento.get();
    }
}
