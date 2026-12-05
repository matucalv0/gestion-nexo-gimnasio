package com.nexo.gestion.dto;

public record SociosEstadisticasDTO(
        Long totalActivos,
        Long totalVencidos,
        Long totalSinMembresia,
        Long totalTodos,
        Long totalFuturos
) {}
