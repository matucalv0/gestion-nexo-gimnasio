package com.nexo.gestion.dto;


import java.math.BigDecimal;
import java.time.LocalDate;

public record SocioMembresiaDTO(
        Integer idSm,
        LocalDate fechaInicio,
        LocalDate fechaHasta,
        BigDecimal precio,
        Integer idMembresia,
        String nombreMembresia,
        Boolean activo
) {
    public SocioMembresiaDTO(Integer idSm, LocalDate fechaInicio, LocalDate fechaHasta, BigDecimal precio) {
        this(idSm, fechaInicio, fechaHasta, precio, null, null, null);
    }
}
