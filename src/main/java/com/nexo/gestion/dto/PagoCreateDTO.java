package com.nexo.gestion.dto;


import com.nexo.gestion.entity.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;


import java.util.ArrayList;
import java.util.List;

public class PagoCreateDTO {
    @NotNull
    private EstadoPago estado;
    @Pattern(
            regexp = "\\d{7,8}",
            message = "El DNI debe tener 7 u 8 dígitos numéricos"
    )
    private String dniSocio; // opcional
    @NotNull
    private Integer idMedioPago;
    @NotBlank
    private String dniEmpleado;
    private Integer idDescuento;
    private LocalDate fechaInicioMembresia; // opcional: si se indica, se usa como inicio de la nueva membresía
    private ModalidadInicio modalidadInicio;
    private String confirmacionImpacto;
    private String idempotencyKey; // opcional: token único generado por el cliente para evitar doble cobro
    private LocalDate fechaCobro;
    @Size(max = 500)
    private String motivoRegistroTardio;
    @Size(max = 120)
    private String referenciaCobro;
    @NotNull
    @Valid
    private List<DetallePagoCreateDTO> detalles = new ArrayList<>();

    public EstadoPago getEstado() {
        return estado;
    }

    public PagoCreateDTO(EstadoPago estado,String dniSocio, Integer idMedioPago, String dniEmpleado, List<DetallePagoCreateDTO> detalles) {
        this.detalles = detalles;
        this.dniEmpleado = dniEmpleado;
        this.idMedioPago = idMedioPago;
        this.dniSocio = dniSocio;
        this.estado = estado;
    }

    public void setEstado(EstadoPago estado) {
        this.estado = estado;
    }

    public String getDniEmpleado() {
        return dniEmpleado;
    }

    public void setDniEmpleado(String dniEmpleado) {
        this.dniEmpleado = dniEmpleado;
    }

    public String getDniSocio() {
        return dniSocio;
    }

    public void setDniSocio(String dniSocio) {
        this.dniSocio = dniSocio;
    }

    public Integer getIdMedioPago() {
        return idMedioPago;
    }

    public void setIdMedioPago(Integer idMedioPago) {
        this.idMedioPago = idMedioPago;
    }

    public List<DetallePagoCreateDTO> getDetalles() {
        return detalles;
    }

    public void setDetalles(List<DetallePagoCreateDTO> detalles) {
        this.detalles = detalles;
    }

    public Integer getIdDescuento() {
        return idDescuento;
    }

    public void setIdDescuento(Integer idDescuento) {
        this.idDescuento = idDescuento;
    }

    public LocalDate getFechaInicioMembresia() {
        return fechaInicioMembresia;
    }

    public void setFechaInicioMembresia(LocalDate fechaInicioMembresia) {
        this.fechaInicioMembresia = fechaInicioMembresia;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public ModalidadInicio getModalidadInicio() { return modalidadInicio; }
    public void setModalidadInicio(ModalidadInicio modalidadInicio) { this.modalidadInicio = modalidadInicio; }
    public String getConfirmacionImpacto() { return confirmacionImpacto; }
    public void setConfirmacionImpacto(String confirmacionImpacto) { this.confirmacionImpacto = confirmacionImpacto; }

    public void setIdempotencyKey(String idempotencyKey) {
        this.idempotencyKey = idempotencyKey;
    }

    public LocalDate getFechaCobro() { return fechaCobro; }
    public void setFechaCobro(LocalDate fechaCobro) { this.fechaCobro = fechaCobro; }
    public String getMotivoRegistroTardio() { return motivoRegistroTardio; }
    public void setMotivoRegistroTardio(String motivo) { this.motivoRegistroTardio = motivo == null ? null : motivo.strip(); }
    public String getReferenciaCobro() { return referenciaCobro; }
    public void setReferenciaCobro(String referencia) {
        this.referenciaCobro = referencia == null || referencia.isBlank() ? null : referencia.strip();
    }
}

