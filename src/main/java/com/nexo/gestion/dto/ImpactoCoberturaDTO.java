package com.nexo.gestion.dto;

import java.time.LocalDate;
import java.util.List;

public record ImpactoCoberturaDTO(LocalDate inicio, LocalDate fin, List<Cambio> cambios, String token) {
    public record Cambio(Integer idContrato, String operacion, LocalDate inicioAnterior,
                         LocalDate finAnterior, LocalDate nuevoInicio, LocalDate nuevoFin,
                         boolean activo, long diasPerdidos) {}
}
