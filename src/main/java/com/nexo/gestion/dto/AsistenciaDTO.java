package com.nexo.gestion.dto;

import java.time.LocalDateTime;
import com.nexo.gestion.entity.EstadoAsistencia;

public record AsistenciaDTO(
        String nombre,
        String dni,
        LocalDateTime fechaHora,
        EstadoAsistencia estado
) {
    public AsistenciaDTO(String nombre, String dni, LocalDateTime fechaHora) {
        this(nombre, dni, fechaHora, null);
    }
}
