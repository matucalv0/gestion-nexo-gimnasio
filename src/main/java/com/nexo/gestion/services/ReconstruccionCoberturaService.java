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
            // Una reprogramación administrativa cita el pago del propio contrato.
            // La compra original solo puede mover contratos de otros pagos.
            if (eliminado.getIdSm().equals(previo.getIdContrato()) && "REPROGRAMACION".equals(previo.getOperacion())) continue;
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

    List<Movimiento> prepararAdelanto(SocioMembresia objetivo, List<SocioMembresia> historial, LocalDate hoy) {
        var futuros = historial.stream().filter(SocioMembresia::isActivo)
                .filter(p -> p.getFechaHasta() == null || !p.getFechaHasta().isBefore(hoy)
                        || p.getFechaInicio() == null || p.getFechaInicio().isAfter(p.getFechaHasta()))
                .toList();
        LocalDate finAnterior = null;
        for (var contrato : futuros) {
            var inicio = contrato.getFechaInicio();
            var fin = contrato.getFechaHasta();
            if (inicio == null || fin == null || fin.equals(LocalDate.MAX) || fin.isBefore(inicio) || !inicio.isAfter(hoy)
                    || finAnterior != null && !inicio.isAfter(finAnterior)) {
                throw rechazar(objetivo, "Hay cobertura vigente, fechas no verificables o períodos superpuestos", List.of());
            }
            finAnterior = fin;
        }
        if (futuros.isEmpty() || !futuros.get(0).equals(objetivo)) {
            throw rechazar(objetivo, "Solo se puede adelantar el primer contrato futuro activo", List.of());
        }

        var movimientos = new LinkedHashMap<Integer, Movimiento>();
        LocalDate siguienteOriginal = objetivo.getFechaInicio();
        LocalDate siguienteNuevo = hoy;
        for (var contrato : futuros) {
            if (!contrato.getFechaInicio().equals(siguienteOriginal)) break;
            if (contrato != objetivo && contrato.getModalidadInicio() == ModalidadInicio.PERSONALIZADA) {
                throw rechazar(objetivo, "La cadena incluye una fecha posterior expresamente acordada", List.of());
            }
            var movimiento = trasladar(contrato, siguienteNuevo);
            movimientos.put(contrato.getIdSm(), movimiento);
            siguienteOriginal = contrato.getFechaHasta().plusDays(1);
            siguienteNuevo = movimiento.fin().plusDays(1);
        }
        validarOrden(objetivo, futuros, movimientos);
        return List.copyOf(movimientos.values());
    }

    private Movimiento trasladar(SocioMembresia contrato, LocalDate inicio) {
        int dias = Math.toIntExact(ChronoUnit.DAYS.between(contrato.getFechaInicio(), contrato.getFechaHasta()) + 1);
        return new Movimiento(contrato, inicio, CoberturaTemporal.fin(inicio, dias));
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
                LocalDate inicioPropuesto = inicio.isAfter(hoy) ? despues : eliminado.getFechaInicio();
                var ajuste = trasladar(contrato, inicioPropuesto);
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
            aplicar(pago, movimiento, "RECONSTRUCCION");
        }
    }

    void aplicar(int pago, Movimiento movimiento, String operacion) {
        var periodo = movimiento.contrato();
        contratos.registrarCambio(periodo.getIdSm(), pago, operacion, periodo.getFechaInicio(),
                periodo.getFechaHasta(), movimiento.inicio(), movimiento.fin(), true);
        periodo.setFechaInicio(movimiento.inicio());
        periodo.setFechaHasta(movimiento.fin());
    }

    private ConfirmacionCoberturaException rechazar(SocioMembresia eliminado, String motivo,
                                                      Collection<Movimiento> movimientos) {
        return new ConfirmacionCoberturaException(motivo + "; se requiere resolución administrativa",
                new ImpactoCoberturaDTO(eliminado.getFechaInicio(), eliminado.getFechaHasta(),
                        movimientos.stream().map(Movimiento::impacto).toList(), null));
    }
}
