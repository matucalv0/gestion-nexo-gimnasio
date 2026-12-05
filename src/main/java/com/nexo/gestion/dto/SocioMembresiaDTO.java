package com.nexo.gestion.dto;


import java.math.BigDecimal;
import java.time.LocalDate;
import com.nexo.gestion.entity.TipoMembresia;

public record SocioMembresiaDTO(
        Integer idSm,
        LocalDate fechaInicio,
        LocalDate fechaHasta,
        BigDecimal precio,
        Integer idMembresia,
        String nombreMembresia,
        Boolean activo,
        LocalDate inicioContratado,
        LocalDate finContratado,
        Integer duracionContratada,
        TipoMembresia tipoContratado,
        Integer cupoSemanalContratado,
        ModalidadInicio modalidadInicio,
        EstadoCobertura estadoCobertura
) {
    public enum EstadoCobertura { VIGENTE, FUTURA, VENCIDA, DESACTIVADA }

    public SocioMembresiaDTO(Integer idSm, LocalDate fechaInicio, LocalDate fechaHasta, BigDecimal precio,
                             Integer idMembresia, String nombreMembresia, Boolean activo) {
        this(idSm, fechaInicio, fechaHasta, precio, idMembresia, nombreMembresia, activo,
                null, null, null, null, null, null, null);
    }

    public SocioMembresiaDTO(Integer idSm, LocalDate fechaInicio, LocalDate fechaHasta, BigDecimal precio) {
        this(idSm, fechaInicio, fechaHasta, precio, null, null, null);
    }
}
