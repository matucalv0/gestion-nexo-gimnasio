package com.nexo.gestion.services;

import com.nexo.gestion.domain.CoberturaTemporal.Periodo;
import com.nexo.gestion.entity.Asistencia;
import com.nexo.gestion.entity.SocioMembresia;
import com.nexo.gestion.repository.AsistenciaRepository;
import com.nexo.gestion.repository.SocioMembresiaRepository;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.*;

@Service
class AtribucionAsistenciaService {
    private final AsistenciaRepository asistencias;
    private final SocioMembresiaRepository contratos;

    AtribucionAsistenciaService(AsistenciaRepository asistencias, SocioMembresiaRepository contratos) {
        this.asistencias = asistencias;
        this.contratos = contratos;
    }

    // La bolsa existente es por período (ceil(cupo semanal * días contratados / 7)).
    // Un snapshot ausente no acredita cupo. Un cupo nulo o cero en un snapshot sí
    // conserva la semántica de plan ilimitado.
    static long cupo(SocioMembresia contrato) {
        if (contrato.getDuracionContratada() == null) return 0;
        Integer semanal = contrato.getCupoSemanalContratado();
        if (semanal == null || semanal == 0) return Long.MAX_VALUE;
        if (semanal < 0) return 0;
        return (semanal * (long) contrato.getDuracionContratada() + 6) / 7;
    }

    // Se ejecuta dentro de la transacción que retiene la fila estable del socio.
    void reevaluar(String dni, List<Periodo> afectados) {
        if (afectados.isEmpty()) return;
        var candidatos = contratos.findBySocioDniOrderByFechaInicioAsc(dni).stream()
                .filter(SocioMembresia::isActivo).filter(p -> p.getFechaHasta() != null && cupo(p) > 0)
                .filter(p -> !p.getFechaHasta().isBefore(p.getFechaInicio()))
                .sorted(Comparator.comparing(SocioMembresia::getFechaHasta)
                        .thenComparing(SocioMembresia::getFechaInicio, Comparator.reverseOrder())
                        .thenComparing(SocioMembresia::getIdSm))
                .toList();
        var ventanas = new ArrayList<>(afectados);
        var involucrados = new HashSet<Integer>();
        // Un contrato que intersecta las fechas afectadas comparte una bolsa de cupo
        // con todas sus asistencias; incluirla completa antes de asignar en orden.
        boolean expandido;
        do {
            expandido = false;
            for (var contrato : candidatos) {
                if (involucrados.contains(contrato.getIdSm())) continue;
                var ventana = new Periodo(contrato.getFechaInicio(), contrato.getFechaHasta());
                if (ventanas.stream().anyMatch(ventana::seCruza)) {
                    involucrados.add(contrato.getIdSm());
                    ventanas.add(ventana);
                    expandido = true;
                }
            }
        } while (expandido);

        var usados = new HashMap<Integer, Long>();
        for (Object[] fila : asistencias.asistenciasConFechaComercial(dni)) {
            var fecha = (LocalDate) fila[1];
            if (ventanas.stream().noneMatch(p -> p.cubre(fecha))) continue;
            var asistencia = (Asistencia) fila[0];
            var elegibles = candidatos.stream().filter(p -> p.cubre(fecha))
                    .filter(p -> usados.getOrDefault(p.getIdSm(), 0L) < cupo(p)).toList();
            var primero = elegibles.isEmpty() ? null : elegibles.get(0);
            var asignado = primero == null ? null : elegibles.stream()
                    .filter(p -> p.getFechaHasta().equals(primero.getFechaHasta()) && Objects.equals(p, asistencia.getContrato()))
                    .findFirst().orElse(primero);
            asistencia.atribuir(asignado);
            if (asignado != null) usados.merge(asignado.getIdSm(), 1L, Long::sum);
        }
    }
}
