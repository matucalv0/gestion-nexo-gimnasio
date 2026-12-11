package com.nexo.gestion.services;

import com.nexo.gestion.dto.DashboardDTO;
import com.nexo.gestion.domain.RelojComercial;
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
    private final RelojComercial reloj;

    public DashboardService(
            PagoRepository pagoRepository,
            SocioMembresiaRepository socioMembresiaRepository,
            AsistenciaRepository asistenciaRepository, SocioService socioService, RelojComercial reloj) {
        this.pagoRepository = pagoRepository;
        this.socioMembresiaRepository = socioMembresiaRepository;
        this.asistenciaRepository = asistenciaRepository;
        this.socioService = socioService;
        this.reloj = reloj;
    }

    public DashboardDTO obtenerDashboard() {
        LocalDate hoy = reloj.hoy();

        // Recaudación de hoy
        BigDecimal recaudacionHoy = pagoRepository.totalRecaudadoHoy(hoy);
        if (recaudacionHoy == null) recaudacionHoy = BigDecimal.ZERO;

        // Socios activos (con membresía vigente)
        Integer sociosActivos = socioMembresiaRepository.contarSociosActivosEnFecha(hoy);
        if (sociosActivos == null) sociosActivos = 0;

        // Socios por vencer en 7 días
        var listaPorVencer = socioService.sociosPorVencer(hoy, hoy.plusDays(7));

        // Asistencias del día comercial completo (00:00:00 a 23:59:59 ART)
        Integer asistenciasHoy = asistenciaRepository.contarAsistenciasEnRango(
                reloj.inicioDia(hoy), reloj.finDiaExclusivo(hoy));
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

