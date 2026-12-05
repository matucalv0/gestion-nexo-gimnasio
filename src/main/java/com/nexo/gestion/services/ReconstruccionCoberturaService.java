package com.nexo.gestion.services;

import com.nexo.gestion.domain.CoberturaTemporal;
import com.nexo.gestion.domain.CoberturaTemporal.Periodo;
import com.nexo.gestion.dto.ImpactoCoberturaDTO;
import com.nexo.gestion.dto.ModalidadInicio;
import com.nexo.gestion.entity.SocioMembresia;
import com.nexo.gestion.exceptions.ConfirmacionCoberturaException;
import com.nexo.gestion.repository.SocioMembresiaRepository;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
class ReconstruccionCoberturaService {
    private final SocioMembresiaRepository contratos;

    ReconstruccionCoberturaService(SocioMembresiaRepository contratos) {
        this.contratos = contratos;
    }

    record Movimiento(SocioMembresia contrato, LocalDate inicio, LocalDate fin) {
        Periodo destino() { return new Periodo(inicio, fin); }

        ImpactoCoberturaDTO.Cambio impacto() {
            return new ImpactoCoberturaDTO.Cambio(contrato.getIdSm(), "RECONSTRUCCION",
                    contrato.getFechaInicio(), contrato.getFechaHasta(), inicio, fin, true, 0);
        }
    }

    List<Movimiento> preparar(SocioMembresia eliminado, int pago, LocalDate hoy) {
        if (eliminado.getFechaHasta() == null || eliminado.getFechaHasta().isBefore(eliminado.getFechaInicio())) {
            throw rechazar(eliminado, "La cobertura a revertir no tiene un rango efectivo comprobable", List.of());
        }
        var historial = contratos.findBySocioDniOrderByFechaInicioAsc(eliminado.getSocio().getDni());
        var porId = historial.stream().collect(Collectors.toMap(SocioMembresia::getIdSm, Function.identity()));
        var movimientos = new LinkedHashMap<Integer, Movimiento>();
        for (var previo : contratos.movimientosDelPago(pago)) {
            var contrato = porId.get(previo.getIdContrato());
            if (contrato == null) {
                throw rechazar(eliminado, "El historial contractual no coincide con el socio", List.of());
            }
            var movimiento = new Movimiento(contrato, previo.getInicioAnterior(), previo.getFinAnterior());
            if (!previo.getUltimo() || contrato.isActivo() != previo.getActivoNuevo()
                    || !Objects.equals(contrato.getFechaInicio(), previo.getInicioNuevo())
                    || !Objects.equals(contrato.getFechaHasta(), previo.getFinNuevo())) {
                throw rechazar(eliminado, "El contrato tiene operaciones posteriores que deben conservarse", List.of(movimiento));
            }
            if (!previo.getInicioAnterior().isAfter(hoy) || !contrato.getFechaInicio().isAfter(hoy)) {
                throw rechazar(eliminado, "La reconstrucción modificaría un contrato ya iniciado", List.of(movimiento));
            }
            movimientos.put(contrato.getIdSm(), movimiento);
        }
        if (!eliminado.isActivo() && !movimientos.isEmpty()) {
            throw rechazar(eliminado, "La cobertura fue sustituida por una operación posterior", movimientos.values());
        }
        var restantes = historial.stream().filter(p -> !p.getIdSm().equals(eliminado.getIdSm()))
                .filter(SocioMembresia::isActivo)
                .sorted(Comparator.comparing(SocioMembresia::getFechaInicio).thenComparing(SocioMembresia::getIdSm))
                .toList();
        if (eliminado.isActivo()) {
            desplazarCadena(eliminado, hoy, restantes, movimientos);
        }
        validarOrden(eliminado, restantes, movimientos);
        return List.copyOf(movimientos.values());
    }

    private void desplazarCadena(SocioMembresia eliminado, LocalDate hoy, List<SocioMembresia> restantes,
                                 Map<Integer, Movimiento> movimientos) {
        LocalDate antes = eliminado.getFechaHasta().plusDays(1);
        LocalDate despues = eliminado.getFechaInicio().isBefore(hoy) ? hoy : eliminado.getFechaInicio();
        for (var contrato : restantes) {
            LocalDate inicio = contrato.getFechaInicio();
            if (inicio.isBefore(antes)) {
                // Un contrato alternativo vigente puede cubrir parte del hueco.
                LocalDate fin = contrato.getFechaHasta();
                if (!despues.isBefore(inicio) && (fin == null || !fin.isBefore(despues))) {
                    despues = fin == null ? antes : fin.plusDays(1);
                }
                continue;
            }
            if (inicio.isAfter(antes)) break; // Brecha anterior a esta reversión.
            if (contrato.getFechaHasta() == null || contrato.getFechaHasta().isBefore(inicio)) {
                throw rechazar(eliminado, "El siguiente contrato no tiene una duración verificable", List.of());
            }
            var restaurado = movimientos.get(contrato.getIdSm());
            if (restaurado != null) {
                despues = restaurado.fin().plusDays(1);
            } else if (despues.isBefore(inicio) || !inicio.isAfter(hoy)) {
                int dias = Math.toIntExact(ChronoUnit.DAYS.between(inicio, contrato.getFechaHasta()) + 1);
                LocalDate inicioPropuesto = inicio.isAfter(hoy) ? despues : eliminado.getFechaInicio();
                var ajuste = new Movimiento(contrato, inicioPropuesto, CoberturaTemporal.fin(inicioPropuesto, dias));
                if (!inicio.isAfter(hoy) || contrato.getModalidadInicio() == ModalidadInicio.PERSONALIZADA) {
                    throw rechazar(eliminado, "El siguiente contrato ya inició o tiene fecha expresamente acordada", List.of(ajuste));
                }
                movimientos.put(contrato.getIdSm(), ajuste);
                despues = ajuste.fin().plusDays(1);
            } else {
                despues = contrato.getFechaHasta().plusDays(1);
            }
            antes = contrato.getFechaHasta().plusDays(1);
        }
    }

    private void validarOrden(SocioMembresia eliminado, List<SocioMembresia> restantes, Map<Integer, Movimiento> movimientos) {
        if (movimientos.isEmpty()) return;
        for (int i = 0; i < restantes.size(); i++) {
            var primero = restantes.get(i);
            for (int j = i + 1; j < restantes.size(); j++) {
                var segundo = restantes.get(j);
                var cambioPrimero = movimientos.get(primero.getIdSm());
                var cambioSegundo = movimientos.get(segundo.getIdSm());
                if (cambioPrimero == null && cambioSegundo == null) continue;
                var finPrimero = cambioPrimero == null ? primero.getFechaHasta() : cambioPrimero.fin();
                var inicioSegundo = cambioSegundo == null ? segundo.getFechaInicio() : cambioSegundo.inicio();
                if (finPrimero == null || !finPrimero.isBefore(inicioSegundo)) {
                    throw rechazar(eliminado, "La reconstrucción se superpone o altera el orden de contratos legítimos",
                            movimientos.values());
                }
            }
        }
    }

    void aplicar(int pago, List<Movimiento> movimientos) {
        for (var movimiento : movimientos) {
            var periodo = movimiento.contrato();
            contratos.registrarCambio(periodo.getIdSm(), pago, "RECONSTRUCCION", periodo.getFechaInicio(),
                    periodo.getFechaHasta(), movimiento.inicio(), movimiento.fin(), true);
            periodo.setFechaInicio(movimiento.inicio());
            periodo.setFechaHasta(movimiento.fin());
        }
    }

    private ConfirmacionCoberturaException rechazar(SocioMembresia eliminado, String motivo,
                                                      Collection<Movimiento> movimientos) {
        return new ConfirmacionCoberturaException(motivo + "; se requiere resolución administrativa",
                new ImpactoCoberturaDTO(eliminado.getFechaInicio(), eliminado.getFechaHasta(),
                        movimientos.stream().map(Movimiento::impacto).toList(), null));
    }
}
