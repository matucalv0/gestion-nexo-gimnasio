package com.nexo.gestion.dto;

import java.time.LocalDate;

public record UltimoVencimientoDTO(
        LocalDate ultimoVencimiento,
        boolean vigente,
        int asistenciasPendientes,
        String primeraAsistenciaPendiente
) {}
