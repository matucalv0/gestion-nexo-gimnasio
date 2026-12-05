package com.nexo.gestion.services;

import com.nexo.gestion.dto.DashboardDTO;
import com.nexo.gestion.domain.CoberturaTemporal;
import com.nexo.gestion.repository.AsistenciaRepository;
import com.nexo.gestion.repository.PagoRepository;
import com.nexo.gestion.repository.SocioMembresiaRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;

@Service
@Transactional(readOnly = true)
public class DashboardService {

    private final PagoRepository pagoRepository;
    private final SocioMembresiaRepository socioMembresiaRepository;
    private final AsistenciaRepository asistenciaRepository;
    private final SocioService socioService;

    public DashboardService(
            PagoRepository pagoRepository,
            SocioMembresiaRepository socioMembresiaRepository,
            AsistenciaRepository asistenciaRepository, SocioService socioService) {
        this.pagoRepository = pagoRepository;
        this.socioMembresiaRepository = socioMembresiaRepository;
        this.asistenciaRepository = asistenciaRepository;
        this.socioService = socioService;
    }

    public DashboardDTO obtenerDashboard() {
        // Recaudación de hoy
        BigDecimal recaudacionHoy = pagoRepository.totalRecaudadoHoy();
        if (recaudacionHoy == null) recaudacionHoy = BigDecimal.ZERO;

        // Socios activos (con membresía vigente)
        LocalDate hoy = CoberturaTemporal.hoy();
        Integer sociosActivos = socioMembresiaRepository.contarSociosActivosEnFecha(hoy);
        if (sociosActivos == null) sociosActivos = 0;

        // Socios por vencer en 7 días
        var listaPorVencer = socioService.sociosPorVencer(hoy, hoy.plusDays(7));

        // Asistencias de hoy
        Integer asistenciasHoy = asistenciaRepository.contarAsistenciasHoy();
        if (asistenciasHoy == null) asistenciasHoy = 0;

        return new DashboardDTO(
                recaudacionHoy,
                sociosActivos,
                listaPorVencer.size(),
                asistenciasHoy,
                listaPorVencer
        );
    }
}

