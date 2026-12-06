package com.nexo.gestion.services;

import com.nexo.gestion.domain.CoberturaTemporal;
import com.nexo.gestion.dto.ReprogramacionDTO;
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
    private final SecretKeySpec clave;

    public ReprogramacionService(SocioRepository socios, SocioMembresiaRepository contratos, PagoRepository pagos,
                                  MembresiaRepository planes,
                                  ReconstruccionCoberturaService reconstruccion, AtribucionAsistenciaService atribucion,
                                  @Value("${jwt.secret}") String secreto) {
        this.socios = socios;
        this.contratos = contratos;
        this.pagos = pagos;
        this.planes = planes;
        this.reconstruccion = reconstruccion;
        this.atribucion = atribucion;
        this.clave = new SecretKeySpec(secreto.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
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

    private record Cambio(ReconstruccionCoberturaService.Movimiento movimiento, int pago) {}
    private record Propuesta(List<Cambio> cambios, ReprogramacionDTO vista) {}

    private Propuesta preparar(String dni, int idSm) {
        String actor = FinancialCommandIdentity.actor();
        long identidad = socios.bloquearIdentidadCobertura(dni)
                .orElseThrow(() -> new ObjetoNoEncontradoException("socio"));
        var hoy = CoberturaTemporal.hoy();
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
