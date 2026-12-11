package com.nexo.gestion.services;

import com.nexo.gestion.domain.CoberturaTemporal;
import com.nexo.gestion.domain.RelojComercial;
import com.nexo.gestion.dto.ReprogramacionDTO;
import com.nexo.gestion.dto.CorreccionCoberturaDTO;
import com.nexo.gestion.entity.EstadoPago;
import com.nexo.gestion.entity.SocioMembresia;
import com.nexo.gestion.exceptions.ObjetoNoEncontradoException;
import com.nexo.gestion.repository.MembresiaRepository;
import com.nexo.gestion.repository.PagoRepository;
import com.nexo.gestion.repository.SocioMembresiaRepository;
import com.nexo.gestion.repository.SocioRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.temporal.ChronoUnit;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;

@Service
public class ReprogramacionService {
    private final SocioRepository socios;
    private final SocioMembresiaRepository contratos;
    private final PagoRepository pagos;
    private final MembresiaRepository planes;
    private final ReconstruccionCoberturaService reconstruccion;
    private final AtribucionAsistenciaService atribucion;
    private final CoberturaRetroactivaService retroactiva;
    private final SecretKeySpec clave;
    private final RelojComercial reloj;

    public ReprogramacionService(SocioRepository socios, SocioMembresiaRepository contratos, PagoRepository pagos,
                                  MembresiaRepository planes,
                                  ReconstruccionCoberturaService reconstruccion, AtribucionAsistenciaService atribucion,
                                  CoberturaRetroactivaService retroactiva,
                                  @Value("${jwt.secret}") String secreto,
                                  RelojComercial reloj) {
        this.socios = socios;
        this.contratos = contratos;
        this.pagos = pagos;
        this.planes = planes;
        this.reconstruccion = reconstruccion;
        this.atribucion = atribucion;
        this.retroactiva = retroactiva;
        this.clave = new SecretKeySpec(secreto.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
        this.reloj = reloj;
    }

    @Transactional
    public ReprogramacionDTO vistaPrevia(String dni, int idSm) {
        return preparar(dni, idSm).vista();
    }

    @Transactional
    public void confirmar(String dni, int idSm, String token) {
        var propuesta = preparar(dni, idSm);
        if (!MessageDigest.isEqual(propuesta.vista().token().getBytes(StandardCharsets.UTF_8),
                token.getBytes(StandardCharsets.UTF_8))) {
            throw conflicto("La confirmación no corresponde a esta vista previa; vuelva a consultarla");
        }
        var rangos = new ArrayList<CoberturaTemporal.Periodo>();
        for (var cambio : propuesta.cambios()) {
            var movimiento = cambio.movimiento();
            var contrato = movimiento.contrato();
            rangos.add(new CoberturaTemporal.Periodo(contrato.getFechaInicio(), contrato.getFechaHasta()));
            rangos.add(movimiento.destino());
            reconstruccion.aplicar(cambio.pago(), movimiento, "REPROGRAMACION");
        }
        atribucion.reevaluar(dni, rangos);
        propuesta.cambios().get(0).movimiento().contrato().getSocio().setActivo(true);
    }

    @Transactional
    public CorreccionCoberturaDTO vistaCorreccion(String dni, int idSm, CorreccionCoberturaDTO.Solicitud solicitud) {
        var actor = FinancialCommandIdentity.administrador();
        var identidad = bloquearSocio(dni);
        return prepararCorreccion(dni, idSm, solicitud, actor, identidad, reloj.hoy()).vista();
    }

    @Transactional
    public void confirmarCorreccion(String dni, int idSm, CorreccionCoberturaDTO.Solicitud solicitud) {
        var actor = FinancialCommandIdentity.administrador();
        var identidad = bloquearSocio(dni);
        if (solicitud.token() == null) throw conflicto("Consultá el impacto antes de confirmar");
        var hoy = reloj.hoy();
        // Vincular también el DNI de la ruta al contrato antes de aceptar una repetición.
        if (contratos.findBySocioDniOrderByFechaInicioAscIdSmAsc(dni).stream().noneMatch(c -> c.getIdSm() == idSm)) {
            throw new ObjetoNoEncontradoException("membresía del socio");
        }
        if (contratos.correccionConfirmada(idSm, actor, solicitud.inicio(), solicitud.motivo(), solicitud.token())) return;
        var propuesta = prepararCorreccion(dni, idSm, solicitud, actor, identidad, hoy);
        var vista = propuesta.vista();
        if (!MessageDigest.isEqual(vista.token().getBytes(StandardCharsets.UTF_8),
                solicitud.token().getBytes(StandardCharsets.UTF_8)) || !hoy.equals(reloj.hoy())) {
            throw conflicto("La vista previa quedó obsoleta. Volvé a consultar el impacto");
        }
        var objetivo = propuesta.objetivo();
        var anterior = objetivo.getPredecesor();
        contratos.registrarCorreccion(idSm, vista.idPago(), vista.inicioAnterior(), vista.finAnterior(),
                vista.inicioNuevo(), vista.finNuevo(), actor, solicitud.motivo(), vista.token());
        if (anterior != null || !objetivo.isDependenciaConocida()) {
            contratos.registrarDependencia(idSm, vista.idPago(), objetivo.isDependenciaConocida(),
                    anterior == null ? null : anterior.getIdSm(), true, null);
            objetivo.establecerPredecesor(null);
        }
        objetivo.setFechaInicio(vista.inicioNuevo());
        objetivo.setFechaHasta(vista.finNuevo());
        propuesta.atribuciones().aplicar(objetivo);
        objetivo.getSocio().setActivo(contratos.estaActivoEnFecha(dni, hoy));
    }

    private record Correccion(SocioMembresia objetivo, CorreccionCoberturaDTO vista,
                              CoberturaRetroactivaService.Atribuciones atribuciones) {}

    private Correccion prepararCorreccion(String dni, int idSm, CorreccionCoberturaDTO.Solicitud solicitud,
                                          String actor, long identidad, LocalDate hoy) {
        var inicio = solicitud.inicio();
        if (inicio == null || !inicio.isBefore(hoy) || solicitud.motivo() == null
                || solicitud.motivo().isBlank() || solicitud.motivo().length() > 500) {
            throw conflicto("Indicá un inicio anterior a hoy y el motivo de la corrección");
        }
        var historial = contratos.findBySocioDniOrderByFechaInicioAscIdSmAsc(dni);
        var objetivo = historial.stream().filter(c -> c.getIdSm() == idSm).findFirst()
                .orElseThrow(() -> new ObjetoNoEncontradoException("membresía del socio"));
        var anterior = objetivo.getFechaInicio();
        var finAnterior = objetivo.getFechaHasta();
        if (!objetivo.isActivo() || anterior == null || finAnterior == null || finAnterior.equals(LocalDate.MAX)
                || finAnterior.isBefore(anterior) || anterior.equals(inicio)) {
            throw conflicto("Se requiere una membresía habilitada, con fechas verificables y un inicio distinto");
        }
        int duracion = Math.toIntExact(ChronoUnit.DAYS.between(anterior, finAnterior) + 1);
        var nuevo = new CoberturaTemporal.Periodo(inicio, CoberturaTemporal.fin(inicio, duracion));
        retroactiva.verificarHueco(historial, objetivo, nuevo);
        if (historial.stream().anyMatch(c -> c.isActivo() && c.getPredecesor() != null
                && c.getPredecesor().getIdSm().equals(idSm))) {
            throw conflicto("La corrección afecta una renovación dependiente; se requiere resolución administrativa");
        }
        if (objetivo.getDuracionContratada() == null) planes.bloquearPlanesDeContratos(List.of(idSm));
        var condiciones = CondicionesAsistencia.resolver(objetivo)
                .orElseThrow(() -> conflicto("La membresía no tiene un cupo verificable"));
        int pago = verificarPago(dni, objetivo);
        var atribuciones = retroactiva.prepararAsistencias(dni, objetivo, nuevo, condiciones.cupoTotal());
        var token = firmar(Arrays.asList("correccion-retro-v1", actor, identidad, hoy, idSm, pago,
                objetivo.getVersion(), anterior, finAnterior, inicio, nuevo.fin(), solicitud.motivo(),
                objetivo.nombrePlan(), objetivo.getPrecio(), condiciones.cupoSemanal(), condiciones.diasBase(),
                condiciones.deCatalogo(), atribuciones.huella()));
        var cupo = new ReprogramacionDTO.Cupo(condiciones.cupoSemanal(), condiciones.ilimitado(), condiciones.deCatalogo());
        var vista = new CorreccionCoberturaDTO(pago, objetivo.nombrePlan(), anterior, finAnterior, inicio, nuevo.fin(),
                duracion, cupo, atribuciones.pendientes().size(), BigDecimal.ZERO, token);
        return new Correccion(objetivo, vista, atribuciones);
    }

    private long bloquearSocio(String dni) {
        return socios.bloquearIdentidadCobertura(dni).orElseThrow(() -> new ObjetoNoEncontradoException("socio"));
    }

    private record Cambio(ReconstruccionCoberturaService.Movimiento movimiento, int pago) {}
    private record Propuesta(List<Cambio> cambios, ReprogramacionDTO vista) {}

    private Propuesta preparar(String dni, int idSm) {
        String actor = FinancialCommandIdentity.actor();
        long identidad = bloquearSocio(dni);
        var hoy = reloj.hoy();
        var historial = contratos.findBySocioDniOrderByFechaInicioAscIdSmAsc(dni);
        var objetivo = historial.stream().filter(p -> p.getIdSm() == idSm).findFirst()
                .orElseThrow(() -> new ObjetoNoEncontradoException("contrato del socio"));
        var cambios = new ArrayList<Cambio>();
        var periodos = new ArrayList<ReprogramacionDTO.Periodo>();
        List<Object> huella = new ArrayList<>(List.of("adelanto-membresia-v2", actor, identidad, idSm, hoy));
        historial.stream().sorted(Comparator.comparing(SocioMembresia::getIdSm)).forEach(contrato ->
                huella.addAll(Arrays.asList(contrato.getIdSm(), contrato.getVersion())));
        var movimientos = reconstruccion.prepararAdelanto(objetivo, historial, hoy);
        var historicos = movimientos.stream().map(ReconstruccionCoberturaService.Movimiento::contrato)
                .filter(contrato -> contrato.getDuracionContratada() == null).map(SocioMembresia::getIdSm).toList();
        if (!historicos.isEmpty()) planes.bloquearPlanesDeContratos(historicos);
        for (var movimiento : movimientos) {
            var contrato = movimiento.contrato();
            var condiciones = CondicionesAsistencia.resolver(contrato).orElseThrow(() ->
                    conflicto("El contrato #" + contrato.getIdSm() + " no tiene un cupo de asistencias verificable"));
            int pago = verificarPago(dni, contrato);
            var periodo = new ReprogramacionDTO.Periodo(contrato.getIdSm(), contrato.getFechaInicio(),
                    contrato.getFechaHasta(), movimiento.inicio(), movimiento.fin(),
                    ChronoUnit.DAYS.between(contrato.getFechaInicio(), contrato.getFechaHasta()) + 1,
                    new ReprogramacionDTO.Cupo(condiciones.cupoSemanal(), condiciones.ilimitado(), condiciones.deCatalogo()));
            cambios.add(new Cambio(movimiento, pago));
            periodos.add(periodo);
            huella.addAll(List.of(periodo.idSm(), periodo.inicioAnterior(), periodo.finAnterior(),
                    periodo.inicioNuevo(), periodo.finNuevo(), pago,
                    condiciones.cupoSemanal(), condiciones.diasBase(), condiciones.deCatalogo()));
        }
        return new Propuesta(cambios, new ReprogramacionDTO(periodos, BigDecimal.ZERO, firmar(huella)));
    }

    private int verificarPago(String dni, SocioMembresia contrato) {
        var ids = pagos.pagosNoTerminalesDelContrato(contrato.getIdSm());
        if (ids.size() != 1) throw conflicto("El contrato no tiene un único pago no terminal vinculado");
        var pago = pagos.bloquearPago(ids.get(0)).orElseThrow(() -> conflicto("El pago ya no existe"));
        if (pago.getEstado() != EstadoPago.PAGADO || pago.getSocio() == null || !dni.equals(pago.getSocio().getDni())) {
            throw conflicto("El contrato no está vinculado a un pago abonado por este socio");
        }
        var detalles = pago.getDetalles().stream().filter(d -> d.esMembresia()).toList();
        if (detalles.size() != 1 || !detalles.get(0).getSocioMembresia().getIdSm().equals(contrato.getIdSm())
                || detalles.get(0).esProducto()
                || detalles.get(0).getCantidad() != null && detalles.get(0).getCantidad() != 1) {
            throw conflicto("El detalle del pago tiene una vinculación contractual ambigua");
        }
        return pago.getIdPago();
    }

    private String firmar(List<Object> huella) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(clave);
            return HexFormat.of().formatHex(mac.doFinal(
                    FinancialCommandIdentity.impacto(huella.toArray()).getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("No se pudo firmar la vista previa", e);
        }
    }

    private ResponseStatusException conflicto(String mensaje) {
        return new ResponseStatusException(HttpStatus.CONFLICT, mensaje);
    }
}
