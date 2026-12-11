package com.nexo.gestion.entity;

import com.nexo.gestion.domain.CoberturaTemporal;
import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

@Entity
public class Pago {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id_pago")
    private Integer idPago;
    @Enumerated(EnumType.STRING)
    private EstadoPago estado;
    private LocalDate fecha;
    @Column(precision = 10, scale = 2)
    private BigDecimal monto;

    @Column(name = "idempotency_key", length = 64, unique = true)
    private String idempotencyKey;
    @Column(name = "command_fingerprint", length = 67)
    private String commandFingerprint;
    @Column(name = "command_actor")
    private String commandActor;
    @Column(name = "registrado_en", updatable = false)
    private Instant registradoEn;
    @Column(name = "motivo_registro_tardio", updatable = false)
    private String motivoRegistroTardio;
    @Column(name = "referencia_cobro", updatable = false)
    private String referenciaCobro;

    public void registrarCobroTardio(LocalDate fechaCobro, Instant momento, String motivo, String referencia) {
        fecha = fechaCobro;
        registradoEn = momento;
        motivoRegistroTardio = motivo;
        referenciaCobro = referencia;
    }

    public Instant getRegistradoEn() { return registradoEn; }
    public String getMotivoRegistroTardio() { return motivoRegistroTardio; }
    public String getReferenciaCobro() { return referenciaCobro; }

    public String getCommandFingerprint() { return commandFingerprint; }
    public void setCommandFingerprint(String value) { commandFingerprint = value; }
    public String getCommandActor() { return commandActor; }
    public void setCommandActor(String value) { commandActor = value; }

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "dni_empleado")
    private Empleado empleado;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "dni_socio")
    private Socio socio;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "id_mediopago")
    private MedioPago medioPago;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "id_descuento")
    private Descuento descuento;

    @OneToMany(mappedBy = "pago", cascade = CascadeType.ALL, orphanRemoval = true)
    List<DetallePago> detalles = new ArrayList<>();

    public Pago(){}

    public Pago(EstadoPago estado, BigDecimal monto, Socio socio, MedioPago medioPago, Empleado empleado){  //pago a socio
        this.estado = estado;
        this.monto = monto;
        this.socio = socio;
        this.medioPago = medioPago;
        this.empleado = empleado;
        this.fecha = CoberturaTemporal.hoy();
    }


    public List<DetallePago> getDetalles() {
        return detalles;
    }

    public void agregarDetalle(DetallePago detalle) {
        this.detalles.add(detalle);
    }

    public Pago(EstadoPago estado, Socio socio, MedioPago medioPago, Empleado empleado){  //pago a socio sin indicar monto
        this.estado = estado;
        this.socio = socio;
        this.medioPago = medioPago;
        this.empleado = empleado;
        this.fecha = CoberturaTemporal.hoy();
        this.monto = BigDecimal.ZERO;
    }

    public Pago(EstadoPago estado, BigDecimal monto, MedioPago medioPago, Empleado empleado){ //pago a consumidor final
        this.estado = estado;
        this.monto = monto;
        this.medioPago = medioPago;
        this.empleado = empleado;
        this.fecha = CoberturaTemporal.hoy();
    }

    public boolean hayMasDeUnaMembresiaEnDetalle(){
        int contador = 0;
        for (DetallePago d: detalles){
            if (d.esMembresia()){
                contador++;
            }
        }

        return contador > 1;
    }

    public Integer getIdPago() {
        return idPago;
    }

    public void setIdPago(Integer idPago) {
        this.idPago = idPago;
    }

    public EstadoPago getEstado() {
        return estado;
    }

    public void setEstado(EstadoPago estado) {
        this.estado = estado;
    }

    public LocalDate getFecha() {
        return fecha;
    }

    public void setFecha(LocalDate fecha) {
        this.fecha = fecha;
    }

    public BigDecimal getMonto() {
        return monto;
    }

    public void setMonto(BigDecimal monto) {
        this.monto = monto;
    }

    public Empleado getEmpleado() {
        return empleado;
    }

    public void setEmpleado(Empleado empleado) {
        this.empleado = empleado;
    }

    public Socio getSocio() {
        return socio;
    }

    public void setSocio(Socio socio) {
        this.socio = socio;
    }

    public MedioPago getMedioPago() {
        return medioPago;
    }

    @Override
    public String toString() {
        return "Pago{" +
                "idPago=" + idPago +
                ", estado=" + estado +
                ", fecha=" + fecha +
                ", monto=" + monto +
                '}';
    }

    public String toStringConDetalles(){
        return "Pago{" +
                "idPago=" + idPago +
                ", estado=" + estado +
                ", fecha=" + fecha +
                ", monto=" + monto +
                ", detalles=" + detalles +
                '}';
    }

    public void setMedioPago(MedioPago medioPago) {
        this.medioPago = medioPago;
    }

    public Descuento getDescuento() {
        return descuento;
    }

    public void setDescuento(Descuento descuento) {
        this.descuento = descuento;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public void setIdempotencyKey(String idempotencyKey) {
        this.idempotencyKey = idempotencyKey;
    }
}
