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

    record Movimiento(SocioMembresia contrato, LocalDate inicio, LocalDate fin,
                      boolean cambiarPredecesor, SocioMembresia nuevoPredecesor, boolean nuevaConocida) {
        Movimiento(SocioMembresia contrato, LocalDate inicio, LocalDate fin) {
            this(contrato, inicio, fin, false, null, false);
        }
        Movimiento(SocioMembresia contrato, LocalDate inicio, LocalDate fin,
                   boolean cambiarPredecesor, SocioMembresia nuevoPredecesor) {
            this(contrato, inicio, fin, cambiarPredecesor, nuevoPredecesor, true);
        }
        Periodo destino() { return new Periodo(inicio, fin); }

        ImpactoCoberturaDTO.Cambio impacto() {
            return new ImpactoCoberturaDTO.Cambio(contrato.getIdSm(), "RECONSTRUCCION",
                    contrato.getFechaInicio(), contrato.getFechaHasta(), inicio, fin, true, 0);
        }
    }

    List<Movimiento> preparar(SocioMembresia eliminado, int pago, LocalDate hoy, boolean altaEnHueco) {
        if (eliminado.getFechaHasta() == null || eliminado.getFechaHasta().isBefore(eliminado.getFechaInicio())) {
            throw rechazar(eliminado, "La cobertura a revertir no tiene un rango efectivo comprobable", List.of());
        }
        var historial = contratos.findBySocioDniOrderByFechaInicioAsc(eliminado.getSocio().getDni());
        var porId = historial.stream().collect(Collectors.toMap(SocioMembresia::getIdSm, Function.identity()));
        var movimientos = new LinkedHashMap<Integer, Movimiento>();
        for (var previo : contratos.movimientosDelPago(pago)) {
            // Una reprogramación administrativa cita el pago del propio contrato.
            // La compra original solo puede mover contratos de otros pagos.
            if (eliminado.getIdSm().equals(previo.getIdContrato())
                    && ("REPROGRAMACION".equals(previo.getOperacion()) || "CORRECCION_RETRO".equals(previo.getOperacion()))) {
                continue;
            }
            var contrato = porId.get(previo.getIdContrato());
            if (contrato == null) {
                throw rechazar(eliminado, "El historial contractual no coincide con el socio", List.of());
            }
            var movimiento = new Movimiento(contrato, previo.getInicioAnterior(), previo.getFinAnterior());
            if (previo.getDependenciaActualizada()) {
                if (previo.getDependenciaAnteriorConocida() == null) {
                    throw rechazar(eliminado, "El linaje anterior no está registrado íntegramente", List.of());
                }
                var anterior = previo.getPredecesorAnterior() == null ? null : porId.get(previo.getPredecesorAnterior());
                if (previo.getPredecesorAnterior() != null && (anterior == null || !anterior.isActivo())) {
                    throw rechazar(eliminado, "El predecesor anterior no está disponible", List.of());
                }
                movimiento = new Movimiento(contrato, previo.getInicioAnterior(), previo.getFinAnterior(),
                        true, anterior, previo.getDependenciaAnteriorConocida());
            }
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
            desplazarCadena(eliminado, hoy, restantes, movimientos, altaEnHueco && movimientos.isEmpty());
        }
        for (var contrato : restantes) {
            var padre = contrato.getPredecesor();
            if (padre == null) continue;
            if (padre.getIdSm().equals(eliminado.getIdSm())) {
                var cambio = movimientos.get(contrato.getIdSm());
                if (cambio == null || !cambio.cambiarPredecesor()) {
                    throw rechazar(eliminado, "La renovación dependiente no puede reconstruirse con seguridad", movimientos.values());
                }
            } else if (movimientos.containsKey(padre.getIdSm()) && !movimientos.containsKey(contrato.getIdSm())) {
                throw rechazar(eliminado, "La reconstrucción dejaría una renovación dependiente sin trasladar", movimientos.values());
            }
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
        SocioMembresia previo = null;
        for (var contrato : futuros) {
            if (!contrato.getFechaInicio().equals(siguienteOriginal)) break;
            if (contrato != objetivo && contrato.getModalidadInicio() == ModalidadInicio.PERSONALIZADA) {
                throw rechazar(objetivo, "La cadena incluye una fecha posterior expresamente acordada", List.of());
            }
            if (contrato != objetivo && contrato.isDependenciaConocida()
                    && (contrato.getPredecesor() == null || !contrato.getPredecesor().getIdSm().equals(previo.getIdSm()))) {
                break;
            }
            var movimiento = trasladar(contrato, siguienteNuevo);
            if (contrato == objetivo && (!contrato.isDependenciaConocida() || contrato.getPredecesor() != null)) {
                movimiento = new Movimiento(contrato, movimiento.inicio(), movimiento.fin(), true, null);
            } else if (contrato != objetivo && !contrato.isDependenciaConocida()) {
                // El adelanto explícito determina la nueva relación; no se completa el pasado.
                movimiento = new Movimiento(contrato, movimiento.inicio(), movimiento.fin(), true, previo);
            }
            movimientos.put(contrato.getIdSm(), movimiento);
            siguienteOriginal = contrato.getFechaHasta().plusDays(1);
            siguienteNuevo = movimiento.fin().plusDays(1);
            previo = contrato;
        }
        for (var contrato : futuros) {
            var padre = contrato.getPredecesor();
            if (padre != null && movimientos.containsKey(padre.getIdSm())
                    && !movimientos.containsKey(contrato.getIdSm())) {
                throw rechazar(objetivo, "El adelanto dejaría una renovación dependiente sin trasladar", movimientos.values());
            }
        }
        validarOrden(objetivo, futuros, movimientos);
        return List.copyOf(movimientos.values());
    }

    private Movimiento trasladar(SocioMembresia contrato, LocalDate inicio) {
        int dias = Math.toIntExact(ChronoUnit.DAYS.between(contrato.getFechaInicio(), contrato.getFechaHasta()) + 1);
        return new Movimiento(contrato, inicio, CoberturaTemporal.fin(inicio, dias));
    }

    private void desplazarCadena(SocioMembresia eliminado, LocalDate hoy, List<SocioMembresia> restantes,
                                 Map<Integer, Movimiento> movimientos, boolean soloDependenciaExplicita) {
        LocalDate antes = eliminado.getFechaHasta().plusDays(1);
        LocalDate despues = eliminado.getFechaInicio().isBefore(hoy) ? hoy : eliminado.getFechaInicio();
        Integer predecesorEsperado = eliminado.getIdSm();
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
            var padre = contrato.getPredecesor();
            if (contrato.isDependenciaConocida()) {
                if (padre == null || !predecesorEsperado.equals(padre.getIdSm())) break;
            } else if (soloDependenciaExplicita) {
                break; // No atribuir causalidad a un contrato histórico desconocido.
            }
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
                if (padre != null && padre.getIdSm().equals(eliminado.getIdSm())) {
                    var anterior = eliminado.getPredecesor();
                    if (anterior != null && anterior.isActivo() && anterior.getFechaHasta() != null
                            && anterior.getFechaHasta().plusDays(1).equals(inicioPropuesto)) {
                        ajuste = new Movimiento(contrato, ajuste.inicio(), ajuste.fin(), true, anterior);
                    } else if (!inicioPropuesto.isAfter(hoy) || inicioPropuesto.equals(eliminado.getFechaInicio())
                            && eliminado.isDependenciaConocida() && anterior == null) {
                        ajuste = new Movimiento(contrato, ajuste.inicio(), ajuste.fin(), true, null);
                    } else {
                        throw rechazar(eliminado, "No se puede determinar el nuevo predecesor contractual", List.of(ajuste));
                    }
                }
                movimientos.put(contrato.getIdSm(), ajuste);
                despues = ajuste.fin().plusDays(1);
            } else {
                if (padre != null && padre.getIdSm().equals(eliminado.getIdSm())) {
                    throw rechazar(eliminado, "No se puede conservar un vínculo hacia una cobertura anulada", List.of());
                }
                despues = contrato.getFechaHasta().plusDays(1);
            }
            antes = contrato.getFechaHasta().plusDays(1);
            predecesorEsperado = contrato.getIdSm();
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
        if (movimiento.cambiarPredecesor()) {
            var anterior = periodo.getPredecesor();
            contratos.registrarDependencia(periodo.getIdSm(), pago, periodo.isDependenciaConocida(),
                    anterior == null ? null : anterior.getIdSm(),
                    movimiento.nuevaConocida(),
                    movimiento.nuevoPredecesor() == null ? null : movimiento.nuevoPredecesor().getIdSm());
            if (movimiento.nuevaConocida()) periodo.establecerPredecesor(movimiento.nuevoPredecesor());
            else periodo.restaurarDependenciaDesconocida();
        }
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
