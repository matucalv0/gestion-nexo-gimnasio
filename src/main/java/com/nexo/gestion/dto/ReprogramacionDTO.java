package com.nexo.gestion.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public record ReprogramacionDTO(List<Periodo> contratos, BigDecimal cobroAdicional, String token) {
    public record Periodo(int idSm, LocalDate inicioAnterior, LocalDate finAnterior,
                          LocalDate inicioNuevo, LocalDate finNuevo, long duracionDias, Cupo cupo) {}

    public record Cupo(int semanal, boolean ilimitado, boolean deCatalogo) {}

    public record Confirmacion(@NotBlank @Size(max = 128) String token) {}
}
