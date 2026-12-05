package com.nexo.gestion.dto;

import java.util.List;

/**
 * Página de socios y contadores de cobertura para toda la búsqueda,
 * independientemente de la categoría seleccionada.
 */
public record SociosCategorizadosDTO(
    // Contadores globales (de TODOS los socios, no solo de la página)
    long totalActivos,
    long totalVencidos,
    long totalSinMembresia,
    
    // Página ordenada de la categoría seleccionada
    List<SocioDTO> socios,
    int pageNumber,
    int pageSize,
    long totalElements,
    int totalPages,
    long totalTodos,
    long totalFuturos
) {
    public SociosCategorizadosDTO(long totalActivos, long totalVencidos, long totalSinMembresia,
            List<SocioDTO> socios, int pageNumber, int pageSize, long totalElements, int totalPages) {
        this(totalActivos, totalVencidos, totalSinMembresia, socios, pageNumber, pageSize,
                totalElements, totalPages, totalElements, 0);
    }
}
