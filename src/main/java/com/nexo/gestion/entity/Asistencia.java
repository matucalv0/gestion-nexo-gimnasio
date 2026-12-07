package com.nexo.gestion.entity;

import jakarta.persistence.*;

import java.time.LocalDateTime;
import java.util.Objects;

@Entity
public class Asistencia {
    @EmbeddedId
    private AsistenciaSocioId idAsistencia;

    @ManyToOne(fetch = FetchType.LAZY)
    @MapsId("dniSocio")
    @JoinColumn(name = "dni")
    private Socio socio;

    @Enumerated(EnumType.STRING)
    @Column(name = "estado_asistencia")
    private EstadoAsistencia estadoAsistencia;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "id_sm")
    private SocioMembresia contrato;
    private boolean reservaCorreccion;

    public Asistencia(){}

    public Asistencia(Socio socio, boolean valida){
        this.socio = socio;
        this.idAsistencia = new AsistenciaSocioId(socio.getDni(), LocalDateTime.now());
        if (valida){
            estadoAsistencia = EstadoAsistencia.VALIDA;
        } else {
            estadoAsistencia = EstadoAsistencia.PENDIENTE;
        }
    }

    public EstadoAsistencia getEstadoAsistencia() {
        return estadoAsistencia;
    }

    public void setEstadoAsistencia(EstadoAsistencia estadoAsistencia) {
        this.estadoAsistencia = estadoAsistencia;
    }

    public SocioMembresia getContrato() {
        return contrato;
    }

    public void atribuir(SocioMembresia contrato) {
        if (contrato == null || !Objects.equals(this.contrato, contrato)) reservaCorreccion = false;
        this.contrato = contrato;
        this.estadoAsistencia = contrato == null ? EstadoAsistencia.PENDIENTE : EstadoAsistencia.VALIDA;
    }

    public boolean tieneReservaCorreccion() {
        return reservaCorreccion && estadoAsistencia == EstadoAsistencia.VALIDA && contrato != null;
    }

    public void reservarPorCorreccion() {
        if (estadoAsistencia == EstadoAsistencia.VALIDA && contrato != null) reservaCorreccion = true;
    }

    public AsistenciaSocioId getIdAsistencia() {
        return idAsistencia;
    }

    public void setIdAsistencia(AsistenciaSocioId idAsistencia) {
        this.idAsistencia = idAsistencia;
    }

    public Socio getSocio() {
        return socio;
    }

    public void setSocio(Socio socio) {
        this.socio = socio;
    }

    @Override
    public String toString() {
        return "Asistencia{" +
                "id_asistencia=" + idAsistencia +
                ", socio=" + socio +
                '}';
    }
}
