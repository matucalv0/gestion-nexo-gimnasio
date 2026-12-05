package com.nexo.gestion.services;

import com.nexo.gestion.domain.CoberturaTemporal;
import com.nexo.gestion.dto.ImpactoCoberturaDTO;
import com.nexo.gestion.dto.ModalidadInicio;
import com.nexo.gestion.dto.PagoCreateDTO;
import com.nexo.gestion.entity.Membresia;
import com.nexo.gestion.entity.Socio;
import com.nexo.gestion.entity.SocioMembresia;
import com.nexo.gestion.exceptions.ConfirmacionCoberturaException;
import com.nexo.gestion.repository.SocioMembresiaRepository;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

@Service
class ContratacionService {
    private final SocioMembresiaRepository contratos;

    ContratacionService(SocioMembresiaRepository contratos) {
        this.contratos = contratos;
    }

    record Propuesta(Membresia plan, ModalidadInicio modalidad, ImpactoCoberturaDTO impacto,
                     List<SocioMembresia> existentes) {}

    Propuesta preparar(PagoCreateDTO comando, long identidad, Membresia plan, LocalDate hoy) {
        LocalDate solicitada = comando.getFechaInicioMembresia();
        ModalidadInicio modalidad = comando.getModalidadInicio();
        if (modalidad == null) modalidad = solicitada == null ? ModalidadInicio.CONTINUAR : ModalidadInicio.PERSONALIZADA;
        if ((modalidad == ModalidadInicio.PERSONALIZADA) != (solicitada != null)) {
            throw new IllegalStateException("La fecha solo corresponde a la modalidad PERSONALIZADA y es obligatoria en ella");
        }
        if (solicitada != null && solicitada.isBefore(hoy)) {
            throw new IllegalStateException("No se admiten contrataciones retroactivas");
        }
        if (plan.getDuracionDias() == null || plan.getDuracionDias() <= 0) {
            throw new IllegalStateException("El plan no tiene una duración válida");
        }
        var historial = contratos.findBySocioDniOrderByFechaInicioAsc(comando.getDniSocio()).stream()
                .sorted(Comparator.comparing(SocioMembresia::getIdSm)).toList();
        var periodos = historial.stream()
                .filter(SocioMembresia::isActivo)
                .filter(p -> p.getFechaHasta() == null || !p.getFechaHasta().isBefore(hoy))
                .toList();
        for (var periodo : periodos) {
            if (periodo.getFechaInicio() == null || periodo.getFechaHasta() == null
                    || periodo.getFechaHasta().isBefore(periodo.getFechaInicio())) {
                throw new IllegalStateException("Existe una cobertura sin fechas efectivas verificables");
            }
        }
        periodos = periodos.stream().sorted(Comparator.comparing(SocioMembresia::getFechaInicio)
                .thenComparing(SocioMembresia::getIdSm)).toList();
        for (int i = 1; i < periodos.size(); i++) {
            if (!periodos.get(i).getFechaInicio().isAfter(periodos.get(i - 1).getFechaHasta())) {
                throw new IllegalStateException("Existen coberturas superpuestas que requieren revisión");
            }
        }
        var resumen = CoberturaTemporal.resumir(hoy, periodos.stream()
                .map(p -> new CoberturaTemporal.Periodo(p.getFechaInicio(), p.getFechaHasta())).toList());
        LocalDate inicio = switch (modalidad) {
            case HOY -> hoy;
            case PERSONALIZADA -> solicitada;
            case CONTINUAR -> resumen.finContinuo() == null ? hoy : resumen.finContinuo().plusDays(1);
        };
        LocalDate fin = CoberturaTemporal.fin(inicio, plan.getDuracionDias());
        var cambios = calcularCambios(hoy, inicio, fin, periodos);
        var huella = new ArrayList<>(java.util.Arrays.asList(identidad, FinancialCommandIdentity.payment(comando),
                modalidad, hoy, inicio, fin, plan.getNombre(), plan.getPrecioSugerido(),
                plan.getTipoMembresia(), plan.getAsistenciasPorSemana()));
        for (var periodo : historial) {
            huella.addAll(java.util.Arrays.asList(periodo.getIdSm(), periodo.getFechaInicio(),
                    periodo.getFechaHasta(), periodo.isActivo(), periodo.getModalidadInicio(), periodo.getVersion()));
        }
        String token = FinancialCommandIdentity.impacto(huella.toArray());
        return new Propuesta(plan, modalidad, new ImpactoCoberturaDTO(inicio, fin, cambios, token), periodos);
    }

    private List<ImpactoCoberturaDTO.Cambio> calcularCambios(LocalDate hoy, LocalDate inicio,
            LocalDate fin, List<SocioMembresia> periodos) {
        var cambios = new ArrayList<ImpactoCoberturaDTO.Cambio>();
        LocalDate siguiente = fin.plusDays(1);
        for (var periodo : periodos) {
            LocalDate anteriorInicio = periodo.getFechaInicio();
            LocalDate anteriorFin = periodo.getFechaHasta();
            if (anteriorFin.isBefore(inicio) || !anteriorInicio.isBefore(siguiente)) continue;
            if (!anteriorInicio.isAfter(hoy)) {
                boolean quedaCobertura = anteriorInicio.isBefore(inicio);
                cambios.add(new ImpactoCoberturaDTO.Cambio(periodo.getIdSm(), "REEMPLAZO",
                        anteriorInicio, anteriorFin, anteriorInicio,
                        quedaCobertura ? inicio.minusDays(1) : anteriorFin, quedaCobertura,
                        ChronoUnit.DAYS.between(inicio, anteriorFin) + 1));
            } else {
                if (periodo.getModalidadInicio() == ModalidadInicio.PERSONALIZADA) {
                    throw new IllegalStateException("La operación desplazaría un período con fecha expresamente acordada");
                }
                int dias = Math.toIntExact(ChronoUnit.DAYS.between(anteriorInicio, anteriorFin) + 1);
                LocalDate nuevoFin = CoberturaTemporal.fin(siguiente, dias);
                cambios.add(new ImpactoCoberturaDTO.Cambio(periodo.getIdSm(), "REPROGRAMACION",
                        anteriorInicio, anteriorFin, siguiente, nuevoFin, true, 0));
                siguiente = nuevoFin.plusDays(1);
            }
        }
        return List.copyOf(cambios);
    }

    List<CoberturaTemporal.Periodo> rangosAfectados(Propuesta propuesta) {
        var impacto = propuesta.impacto();
        var rangos = new ArrayList<CoberturaTemporal.Periodo>();
        rangos.add(new CoberturaTemporal.Periodo(impacto.inicio(), impacto.fin()));
        for (var cambio : impacto.cambios()) {
            if ("REEMPLAZO".equals(cambio.operacion())) {
                LocalDate corte = cambio.activo() ? cambio.nuevoFin().plusDays(1) : cambio.inicioAnterior();
                rangos.add(new CoberturaTemporal.Periodo(corte, cambio.finAnterior()));
            } else {
                rangos.add(new CoberturaTemporal.Periodo(cambio.inicioAnterior(), cambio.finAnterior()));
                rangos.add(new CoberturaTemporal.Periodo(cambio.nuevoInicio(), cambio.nuevoFin()));
            }
        }
        return rangos;
    }

    void confirmar(Propuesta propuesta, String token) {
        var impacto = propuesta.impacto();
        if (token == null && impacto.cambios().isEmpty()) return;
        if (!Objects.equals(token, impacto.token())) {
            throw new ConfirmacionCoberturaException(token == null ? "Confirme el impacto sobre la cobertura"
                    : "La vista previa quedó obsoleta; revise el nuevo impacto", impacto);
        }
    }

    SocioMembresia aplicar(Propuesta propuesta, Socio socio, Integer pago) {
        for (var cambio : propuesta.impacto().cambios()) {
            var periodo = propuesta.existentes().stream().filter(p -> p.getIdSm().equals(cambio.idContrato()))
                    .findFirst().orElseThrow();
            contratos.registrarCambio(cambio.idContrato(), pago, cambio.operacion(), cambio.inicioAnterior(),
                    cambio.finAnterior(), cambio.nuevoInicio(), cambio.nuevoFin(), cambio.activo());
            periodo.setFechaInicio(cambio.nuevoInicio());
            periodo.setFechaHasta(cambio.nuevoFin());
            periodo.setActivo(cambio.activo());
        }
        return contratos.save(new SocioMembresia(socio, propuesta.plan(), propuesta.impacto().inicio(),
                propuesta.impacto().fin(), propuesta.modalidad()));
    }
}
