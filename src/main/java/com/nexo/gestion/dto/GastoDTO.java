package com.nexo.gestion.dto;

import com.nexo.gestion.entity.CategoriaGasto;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import jakarta.validation.constraints.Positive;

public record GastoDTO(
        Integer idGasto,
        LocalDateTime fecha,
        @NotNull
        @Positive(message = "El monto debe ser mayor a 0")
        BigDecimal monto,
        @NotNull
        CategoriaGasto categoria,
        @NotBlank
        String proveedor,
        @NotNull
        Integer idMedioPago,
        String idempotencyKey,
        Boolean activo
) {
    public GastoDTO(Integer idGasto, LocalDateTime fecha, BigDecimal monto, CategoriaGasto categoria,
                    String proveedor, Integer idMedioPago, String idempotencyKey) {
        this(idGasto, fecha, monto, categoria, proveedor, idMedioPago, idempotencyKey, null);
    }
    public GastoDTO(LocalDateTime fecha, BigDecimal monto, CategoriaGasto categoria, String proveedor, Integer idMedioPago) {
        this(null, fecha, monto, categoria, proveedor, idMedioPago, null);
    }

    public GastoDTO(LocalDateTime fecha, BigDecimal monto, CategoriaGasto categoria, String proveedor, Integer idMedioPago, String idempotencyKey) {
        this(null, fecha, monto, categoria, proveedor, idMedioPago, idempotencyKey);
    }
}
