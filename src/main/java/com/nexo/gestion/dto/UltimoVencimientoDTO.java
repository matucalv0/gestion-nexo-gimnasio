package com.nexo.gestion.dto;

import java.time.LocalDate;
import java.util.List;

public record UltimoVencimientoDTO(
        LocalDate ultimoVencimiento,
        boolean vigente,
        int asistenciasPendientes,
        String primeraAsistenciaPendiente,
        Integer diasRestantes,
        Integer diasCoberturaContinua,
        LocalDate finCoberturaContinua,
        List<SocioMembresiaDTO> contratacionesFuturas
) {}
