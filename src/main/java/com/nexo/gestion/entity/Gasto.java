package com.nexo.gestion.entity;

import com.nexo.gestion.domain.CoberturaTemporal;
import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Entity
public class Gasto {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id_gasto")
    private Integer idGasto;
    @Column(name = "fecha")
    private LocalDateTime fecha;
    @Column(name = "monto", precision = 10, scale = 2)
    private BigDecimal monto;
    @Column(name = "categoria")
    @Enumerated(EnumType.STRING)
    private CategoriaGasto categoria;
    @Column(name = "proveedor")
    private String proveedor;
    private boolean activo = true;

    @Column(name = "idempotency_key", length = 64)
    private String idempotencyKey;
    @Column(name = "command_fingerprint", length = 67)
    private String commandFingerprint;
    @Column(name = "command_actor")
    private String commandActor;

    public String getCommandFingerprint() { return commandFingerprint; }
    public void setCommandFingerprint(String value) { commandFingerprint = value; }
    public String getCommandActor() { return commandActor; }
    public void setCommandActor(String value) { commandActor = value; }

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "id_mediopago")
    private MedioPago medioPago;

    public Gasto(){}

    public Gasto(BigDecimal monto, CategoriaGasto categoria, String proveedor, MedioPago medioPago) {
        this(monto, categoria, proveedor, medioPago, null);
    }

    public Gasto(BigDecimal monto, CategoriaGasto categoria, String proveedor, MedioPago medioPago, String idempotencyKey) {
        this.monto = monto;
        this.categoria = categoria;
        this.proveedor = proveedor;
        this.medioPago = medioPago;
        this.idempotencyKey = idempotencyKey;
        this.fecha = CoberturaTemporal.horaComercial(java.time.Instant.now());
        this.activo = true;
    }

    public Integer getIdGasto() {
        return idGasto;
    }

    public void setIdGasto(Integer idGasto) {
        this.idGasto = idGasto;
    }

    public LocalDateTime getFecha() {
        return fecha;
    }

    public void setFecha(LocalDateTime fecha) {
        this.fecha = fecha;
    }

    public BigDecimal getMonto() {
        return monto;
    }

    public void setMonto(BigDecimal monto) {
        this.monto = monto;
    }

    public CategoriaGasto getCategoria() {
        return categoria;
    }

    public void setCategoria(CategoriaGasto categoria) {
        this.categoria = categoria;
    }

    public String getProveedor() {
        return proveedor;
    }

    public void setProveedor(String proveedor) {
        this.proveedor = proveedor;
    }

    public MedioPago getMedioPago() {
        return medioPago;
    }

    public void setMedioPago(MedioPago medioPago) {
        this.medioPago = medioPago;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public void setIdempotencyKey(String idempotencyKey) {
        this.idempotencyKey = idempotencyKey;
    }

    public boolean isActivo() {
        return activo;
    }

    public void setActivo(boolean activo) {
        this.activo = activo;
    }
}
