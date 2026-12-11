package com.nexo.gestion.entity;

import jakarta.persistence.*;
import com.nexo.gestion.domain.CoberturaTemporal;
import com.nexo.gestion.dto.ModalidadInicio;

import java.math.BigDecimal;
import java.time.LocalDate;

@Entity
public class SocioMembresia {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id_sm")
    private Integer idSm;
    @Column(name = "fecha_inicio")
    private LocalDate fechaInicio;
    @Column(name = "fecha_hasta")
    private LocalDate fechaHasta;
    private boolean activo;
    @Column(precision = 10, scale = 2)
    private BigDecimal precio;
    @Version
    private Long version;
    @Column(updatable = false)
    private LocalDate inicioContratado;
    @Column(updatable = false)
    private LocalDate finContratado;
    @Column(updatable = false)
    private Integer duracionContratada;
    @Column(updatable = false)
    private String nombrePlanContratado;
    @Enumerated(EnumType.STRING)
    @Column(updatable = false)
    private TipoMembresia tipoContratado;
    @Column(updatable = false)
    private Integer cupoSemanalContratado;
    @Enumerated(EnumType.STRING)
    @Column(length = 20, updatable = false)
    private ModalidadInicio modalidadInicio;
    @Column(name = "dependencia_conocida", nullable = false)
    private boolean dependenciaConocida;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "id_predecesor")
    private SocioMembresia predecesor;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "dni_socio")
    private Socio socio;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "id_membresia")
    private Membresia membresia;

    public SocioMembresia(){}

    public SocioMembresia(BigDecimal precio, Socio socio, Membresia membresia){
        this.precio = precio;
        this.socio = socio;
        this.membresia = membresia;
        this.activo = true;
    }


    public SocioMembresia(Socio socio, Membresia membresia, LocalDate inicio, LocalDate vencimiento) {
        this.precio = membresia.getPrecioSugerido();
        this.socio = socio;
        this.membresia = membresia;
        this.fechaInicio = inicio;
        this.fechaHasta = vencimiento;
        this.activo = true;
    }

    public SocioMembresia(Socio socio, Membresia plan, LocalDate inicio, LocalDate fin, ModalidadInicio modalidad) {
        this(socio, plan, inicio, fin);
        inicioContratado = inicio;
        finContratado = fin;
        duracionContratada = plan.getDuracionDias();
        nombrePlanContratado = plan.getNombre();
        tipoContratado = plan.getTipoMembresia();
        cupoSemanalContratado = plan.getAsistenciasPorSemana();
        modalidadInicio = modalidad;
    }

    public LocalDate getInicioContratado() { return inicioContratado; }
    public LocalDate getFinContratado() { return finContratado; }
    public Integer getDuracionContratada() { return duracionContratada; }
    public String getNombrePlanContratado() { return nombrePlanContratado; }
    public TipoMembresia getTipoContratado() { return tipoContratado; }
    public Integer getCupoSemanalContratado() { return cupoSemanalContratado; }
    public ModalidadInicio getModalidadInicio() { return modalidadInicio; }
    public Long getVersion() { return version; }
    public boolean isDependenciaConocida() { return dependenciaConocida; }
    public SocioMembresia getPredecesor() { return predecesor; }

    public void establecerPredecesor(SocioMembresia anterior) {
        if (anterior != null && (socio == null || anterior.getSocio() == null
                || !java.util.Objects.equals(socio.getDni(), anterior.getSocio().getDni()))) {
            throw new IllegalArgumentException("La dependencia debe pertenecer al mismo socio");
        }
        var visitados = new java.util.HashSet<Integer>();
        for (var actual = anterior; actual != null; actual = actual.getPredecesor()) {
            if (actual == this || idSm != null && idSm.equals(actual.getIdSm())
                    || actual.getIdSm() != null && !visitados.add(actual.getIdSm())) {
                throw new IllegalArgumentException("La dependencia contractual no puede formar ciclos");
            }
        }
        predecesor = anterior;
        dependenciaConocida = true;
    }

    public void restaurarDependenciaDesconocida() {
        predecesor = null;
        dependenciaConocida = false;
    }

    public String nombrePlan() {
        return duracionContratada != null ? nombrePlanContratado : membresia == null ? null : membresia.getNombre();
    }

    public SocioMembresia(Socio socio, Membresia membresia){
        this.precio = membresia.getPrecioSugerido();
        this.socio = socio;
        this.membresia = membresia;
        this.fechaInicio = CoberturaTemporal.hoy();
        this.fechaHasta = fechaInicio.plusDays(membresia.getDuracionDias());
        this.activo = true;
    }

    public boolean isActivo() {
        return activo;
    }

    public void setActivo(boolean activo) {
        this.activo = activo;
    }


    public boolean cubre(LocalDate fecha) {
        if (fecha == null || fechaInicio == null || fechaHasta == null) {
            return false;
        }

        return (fecha.isEqual(fechaInicio) || fecha.isAfter(fechaInicio)) && (fecha.isEqual(fechaHasta) || fecha.isBefore(fechaHasta));
    }


    public Integer getIdSm() {
        return idSm;
    }

    public void setIdSm(Integer idSm) {
        this.idSm = idSm;
    }

    public LocalDate getFechaInicio() {
        return fechaInicio;
    }

    @Override
    public String toString() {
        return "SocioMembresia{" +
                "idSm=" + idSm +
                ", fechaInicio=" + fechaInicio +
                ", fechaHasta=" + fechaHasta +
                ", precio=" + precio +
                ", socio=" + socio +
                ", membresia=" + membresia +
                '}';
    }

    public void setFechaInicio(LocalDate fechaInicio) {
        this.fechaInicio = fechaInicio;
    }

    public LocalDate getFechaHasta() {
        return fechaHasta;
    }

    public void setFechaHasta(LocalDate fechaHasta) {
        this.fechaHasta = fechaHasta;
    }

    public BigDecimal getPrecio() {
        return precio;
    }

    public void setPrecio(BigDecimal precio) {
        this.precio = precio;
    }

    public Socio getSocio() {
        return socio;
    }

    public void setSocio(Socio socio) {
        this.socio = socio;
    }

    public Membresia getMembresia() {
        return membresia;
    }

    public void setMembresia(Membresia membresia) {
        this.membresia = membresia;
    }
}
