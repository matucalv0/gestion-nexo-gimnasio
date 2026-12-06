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

    static long cupo(SocioMembresia contrato) {
        return CondicionesAsistencia.resolver(contrato).map(CondicionesAsistencia::cupoTotal).orElse(0L);
    }

    // Se ejecuta dentro de la transacción que retiene la fila estable del socio.
    void reevaluar(String dni, List<Periodo> afectados) {
        calcular(dni, afectados, true);
    }

    Map<Integer, Long> consumoEfectivo(String dni, LocalDate fecha) {
        return calcular(dni, List.of(new Periodo(fecha, fecha)), false);
    }

    private Map<Integer, Long> calcular(String dni, List<Periodo> afectados, boolean aplicar) {
        if (afectados.isEmpty()) return Map.of();
        var candidatos = contratos.findBySocioDniOrderByFechaInicioAsc(dni).stream()
                .filter(SocioMembresia::isActivo)
                .filter(p -> p.getFechaHasta() != null && p.getFechaInicio() != null)
                .filter(p -> !p.getFechaHasta().isBefore(p.getFechaInicio()) && cupo(p) > 0)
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
            if (aplicar) asistencia.atribuir(asignado);
            if (asignado != null) usados.merge(asignado.getIdSm(), 1L, Long::sum);
        }
        return usados;
    }
}
