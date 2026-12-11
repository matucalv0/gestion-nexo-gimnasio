package com.nexo.gestion.entity;

import jakarta.persistence.Embeddable;

import java.io.Serializable;
import java.time.Instant;
import java.util.Objects;

@Embeddable
public class AsistenciaSocioId implements Serializable {
    private String dniSocio;
    /**
     * Instante real de la asistencia. La columna es timestamptz: guardar un
     * {@link Instant} evita que la JVM o la sesión de PostgreSQL desplacen el valor.
     */
    private Instant fechaHora;

    public AsistenciaSocioId(){}

    public AsistenciaSocioId(String dni, Instant fechaHora){
        this.dniSocio = dni;
        this.fechaHora = fechaHora;
    }

    public String getDniSocio() {
        return dniSocio;
    }

    public void setDniSocio(String dniSocio) {
        this.dniSocio = dniSocio;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof AsistenciaSocioId that)) return false;
        return Objects.equals(dniSocio, that.dniSocio) &&
                Objects.equals(fechaHora, that.fechaHora);
    }

    @Override
    public int hashCode() {
        return Objects.hash(dniSocio, fechaHora);
    }

    public Instant getFechaHora() {
        return fechaHora;
    }

    public void setFechaHora(Instant fechaHora) {
        this.fechaHora = fechaHora;
    }

    @Override
    public String toString() {
        return "AsistenciaSocioId{" +
                "dniSocio='" + dniSocio + '\'' +
                ", fechaHora=" + fechaHora +
                '}';
    }
}
