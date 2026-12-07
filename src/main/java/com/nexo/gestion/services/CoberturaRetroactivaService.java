package com.nexo.gestion.services;

import com.nexo.gestion.domain.CoberturaTemporal.Periodo;
import com.nexo.gestion.entity.Asistencia;
import com.nexo.gestion.entity.EstadoAsistencia;
import com.nexo.gestion.entity.SocioMembresia;
import com.nexo.gestion.repository.AsistenciaRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

@Service
class CoberturaRetroactivaService {
    private final AsistenciaRepository asistencias;

    CoberturaRetroactivaService(AsistenciaRepository asistencias) {
        this.asistencias = asistencias;
    }

    void verificarHueco(List<SocioMembresia> historial, SocioMembresia objetivo, Periodo nuevo) {
        for (var otro : historial) {
            if (!otro.isActivo() || otro == objetivo) continue;
            var inicio = otro.getFechaInicio();
            var fin = otro.getFechaHasta();
            if (inicio == null || fin != null && fin.isBefore(inicio)) {
                throw conflicto("No se puede verificar el hueco: hay una membresía con fechas inconsistentes");
            }
            if (!inicio.isAfter(nuevo.fin()) && (fin == null || !fin.isBefore(nuevo.inicio()))) {
                throw conflicto("El período se superpone con otra membresía. No se moverá ni se recortará otra cobertura");
            }
            if (objetivo != null && inicio.isBefore(objetivo.getFechaInicio()) != inicio.isBefore(nuevo.inicio())) {
                throw conflicto("La corrección cambiaría el orden de las membresías abonadas");
            }
        }
    }

    record Atribuciones(List<Asistencia> pendientes, List<Asistencia> conservadas, String huella) {
        void aplicar(SocioMembresia contrato) {
            conservadas.forEach(Asistencia::reservarPorCorreccion);
            pendientes.forEach(asistencia -> asistencia.atribuir(contrato));
        }
    }

    // El período ya es un hueco: D6 tiene un solo destino posible. Se reserva el cupo de
    // las asistencias válidas del propio contrato y se consideran pendientes en orden temporal.
    Atribuciones prepararAsistencias(String dni, SocioMembresia objetivo, Periodo nuevo, long cupo) {
        var candidatas = new ArrayList<Asistencia>();
        var huella = new ArrayList<>();
        var conservadas = new ArrayList<Asistencia>();
        for (Object[] fila : asistencias.asistenciasConFechaComercial(dni)) {
            var asistencia = (Asistencia) fila[0];
            boolean dentro = nuevo.cubre((LocalDate) fila[1]);
            boolean propia = objetivo != null && objetivo.equals(asistencia.getContrato());
            if (!dentro && !propia) continue;
            huella.add(asistencia.getIdAsistencia().getFechaHora());
            huella.add(asistencia.getEstadoAsistencia());
            huella.add(asistencia.getContrato() == null ? null : asistencia.getContrato().getIdSm());
            if (asistencia.getEstadoAsistencia() == EstadoAsistencia.VALIDA) {
                if (!propia || !dentro) {
                    throw conflicto("La operación afectaría una asistencia válida que debe conservarse");
                }
                conservadas.add(asistencia);
            } else if (dentro && asistencia.getEstadoAsistencia() == EstadoAsistencia.PENDIENTE) {
                candidatas.add(asistencia);
            }
        }
        if (conservadas.size() > cupo) throw conflicto("Las asistencias ya utilizadas superan el cupo verificable");
        var pendientes = candidatas.stream().limit(cupo - conservadas.size()).toList();
        return new Atribuciones(pendientes, conservadas, FinancialCommandIdentity.impacto(huella.toArray()));
    }

    private ResponseStatusException conflicto(String motivo) {
        return new ResponseStatusException(HttpStatus.CONFLICT, motivo);
    }
}
