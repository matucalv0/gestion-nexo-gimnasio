package com.nexo.gestion.dto;

import java.math.BigDecimal;

public record DetallePagoDTO(
        String tipo,
        String nombre,
        Integer cantidad,
        BigDecimal precioUnitario,
        Integer idProducto,
        Integer idMembresia,
        Integer idSm
) {
    public DetallePagoDTO(String tipo, String nombre, Integer cantidad, BigDecimal precioUnitario,
                          Integer idProducto, Integer idMembresia) {
        this(tipo, nombre, cantidad, precioUnitario, idProducto, idMembresia, null);
    }
}
