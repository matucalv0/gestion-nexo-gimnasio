package com.nexo.gestion.services;

import com.nexo.gestion.dto.*;
import com.nexo.gestion.domain.CoberturaTemporal;
import com.nexo.gestion.domain.RelojComercial;
import com.nexo.gestion.entity.*;
import com.nexo.gestion.exceptions.CantidadCeroDetalle;
import com.nexo.gestion.exceptions.MasDeUnaMembresiaEnDetalleException;
import com.nexo.gestion.exceptions.ObjetoNoEncontradoException;
import com.nexo.gestion.repository.*;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@Transactional(readOnly = true)
public class PagoService {

    @org.springframework.beans.factory.annotation.Value("${nexo.cobertura-retroactiva-cobro-actual:false}")
    private boolean coberturaRetroactivaCobroActual;

    public boolean coberturaRetroactivaCobroActualHabilitada() {
        return coberturaRetroactivaCobroActual;
    }

    private void verificarHabilitacion(PagoCreateDTO dto, LocalDate hoy, String actorTardio) {
        if (actorTardio == null && dto.getFechaInicioMembresia() != null
                && dto.getFechaInicioMembresia().isBefore(hoy) && !coberturaRetroactivaCobroActual) {
            throw new IllegalStateException("La contratación con cobertura anterior y cobro actual está deshabilitada");
        }
    }

    private final PagoRepository pagoRepository;
    private final SocioRepository socioRepository;
    private final EmpleadoRepository empleadoRepository;
    private final MedioPagoRepository medioPagoRepository;
    private final ProductoRepository productoRepository;
    private final SocioMembresiaRepository socioMembresiaRepository;
    private final MembresiaRepository membresiaRepository;
    private final ContratacionService contrataciones;
    private final ReconstruccionCoberturaService reconstruccion;
    private final AtribucionAsistenciaService atribucion;
    private final DescuentoRepository descuentoRepository;
    private final RelojComercial reloj;

    @PersistenceContext
    private EntityManager entityManager;

    public PagoService(
            MembresiaRepository membresiaRepository,
            PagoRepository pagoRepository,
            DetallePagoRepository detallePagoRepository,
            SocioRepository socioRepository,
            EmpleadoRepository empleadoRepository,
            MedioPagoRepository medioPagoRepository,
            ProductoRepository productoRepository,
            SocioMembresiaRepository socioMembresiaRepository,
            ContratacionService contrataciones,
            ReconstruccionCoberturaService reconstruccion,
            AtribucionAsistenciaService atribucion,
            DescuentoRepository descuentoRepository,
            RelojComercial reloj) {
        this.pagoRepository = pagoRepository;
        this.socioRepository = socioRepository;
        this.empleadoRepository = empleadoRepository;
        this.medioPagoRepository = medioPagoRepository;
        this.productoRepository = productoRepository;
        this.socioMembresiaRepository = socioMembresiaRepository;
        this.membresiaRepository = membresiaRepository;
        this.contrataciones = contrataciones;
        this.reconstruccion = reconstruccion;
        this.atribucion = atribucion;
        this.descuentoRepository = descuentoRepository;
        this.reloj = reloj;
    }

    private DetallePagoDTO convertirDetallePagoADTO(DetallePago detallePago) {

        Integer idProducto = null;
        Integer idMembresia = null;
        String tipo = null;
        String nombre = null;

        if (detallePago.getProducto() != null) {
            idProducto = detallePago.getProducto().getIdProducto();
            tipo = "Producto";
            nombre = detallePago.getProducto().getNombre();
        } else if (detallePago.getSocioMembresia() != null) {
            idMembresia = detallePago.getSocioMembresia()
                    .getMembresia()
                    .getIdMembresia();
            tipo = "Membresía";
            nombre = detallePago.getSocioMembresia().nombrePlan();
        }

        return new DetallePagoDTO(
                tipo,
                nombre,
                detallePago.getCantidad(),
                detallePago.getPrecioUnitario(),
                idProducto,
                idMembresia);
    }

    private PagoDTO convertirAPagoDTO(Pago pago) {
        List<DetallePago> detalle = pago.getDetalles();
        List<DetallePagoDTO> detalleDTO = new ArrayList<>();

        for (DetallePago d : detalle) {
            detalleDTO.add(convertirDetallePagoADTO(d));

        }

        String dniSocio = null;
        String nombreSocio = null;
        if (pago.getSocio() != null) {
            dniSocio = pago.getSocio().getDni();
            nombreSocio = pago.getSocio().getNombre();
        }

        return new PagoDTO(
                pago.getIdPago(),
                pago.getEstado(),
                pago.getFecha(),
                pago.getMonto(),
                detalleDTO,
                dniSocio,
                nombreSocio,
                pago.getRegistradoEn());
    }

    private DetallePagoCreateDTO detalleMembresia(PagoCreateDTO dto) {
        DetallePagoCreateDTO membresia = null;
        for (var detalle : dto.getDetalles()) {
            if (detalle.getIdMembresia() == null) continue;
            if (detalle.getCantidad() == null || detalle.getCantidad() <= 0) throw new CantidadCeroDetalle();
            if (detalle.getIdProducto() != null || !Integer.valueOf(1).equals(detalle.getCantidad())) {
                throw new IllegalStateException("Cada contratación requiere un detalle de una sola membresía");
            }
            if (membresia != null) throw new MasDeUnaMembresiaEnDetalleException();
            membresia = detalle;
        }
        return membresia;
    }

    private ContratacionService.Propuesta preparar(PagoCreateDTO dto, DetallePagoCreateDTO detalle,
                                                   long identidad, LocalDate hoy, String actorTardio, boolean confirmar) {
        if (dto.getEstado() != EstadoPago.PAGADO) {
            throw new IllegalStateException("No se puede registrar un pago pendiente para una membresía.");
        }
        var lectura = actorTardio != null && confirmar
                ? membresiaRepository.bloquearPlanParaCobro(detalle.getIdMembresia())
                : membresiaRepository.findById(detalle.getIdMembresia());
        var plan = lectura
                .orElseThrow(() -> new ObjetoNoEncontradoException("membresía"));
        if (actorTardio != null && !Boolean.TRUE.equals(plan.isActivo())) {
            throw new IllegalStateException("El plan debe estar activo para registrar este cobro");
        }
        return contrataciones.preparar(dto, identidad, plan, hoy, actorTardio, coberturaRetroactivaCobroActual);
    }

    private String actorRegistroTardio(PagoCreateDTO dto) {
        if (dto.getFechaCobro() == null && dto.getMotivoRegistroTardio() == null && dto.getReferenciaCobro() == null) {
            return null;
        }
        var actor = FinancialCommandIdentity.administrador();
        String motivo = dto.getMotivoRegistroTardio();
        if (dto.getFechaCobro() == null || motivo == null || motivo.isBlank() || motivo.length() > 500
                || dto.getReferenciaCobro() != null && dto.getReferenciaCobro().length() > 120) {
            throw new IllegalStateException("Indicá fecha de cobro y motivo (hasta 500 caracteres); referencia opcional de hasta 120");
        }
        return actor;
    }

    private void validarFechaCobro(PagoCreateDTO dto, LocalDate hoy) {
        if (!dto.getFechaCobro().isBefore(hoy)) {
            throw new IllegalStateException("Para un registro tardío, la fecha del cobro debe ser anterior al día comercial actual");
        }
    }

    public ImpactoCoberturaDTO previsualizarCobertura(PagoCreateDTO dto) {
        var actorTardio = actorRegistroTardio(dto);
        var hoy = reloj.hoy();
        if (actorTardio != null) validarFechaCobro(dto, hoy);
        verificarHabilitacion(dto, hoy, actorTardio);
        var detalle = detalleMembresia(dto);
        if (detalle == null) {
            if (actorTardio != null || !esVentaDeProductos(dto) || dto.getModalidadInicio() != null
                    || dto.getFechaInicioMembresia() != null) {
                throw new IllegalStateException("La cotización requiere una membresía o una venta de productos");
            }
            return cotizacionProductos(dto, cotizar(dto, null, id -> productoRepository.findById(id).orElse(null)));
        }
        long identidad = socioRepository.identidadCobertura(dto.getDniSocio())
                .orElseThrow(() -> new ObjetoNoEncontradoException("socio"));
        var propuesta = preparar(dto, detalle, identidad, hoy, actorTardio, false);
        var importe = cotizar(dto, propuesta.plan(), id -> productoRepository.findById(id).orElse(null));
        return impactoConImporte(propuesta.impacto(), importe, actorTardio == null ? null : propuesta.plan().getPrecioSugerido());
    }

    private record ImportePago(BigDecimal total, Descuento descuento, List<BigDecimal> preciosUnitarios) {}

    private ImportePago cotizar(PagoCreateDTO dto, Membresia plan, Function<Integer, Producto> buscarProducto) {
        boolean tardio = dto.getFechaCobro() != null;
        if (tardio && dto.getIdDescuento() != null) {
            throw new IllegalStateException("Ingresá el importe neto acreditado, sin aplicar un descuento adicional");
        }
        BigDecimal bruto = BigDecimal.ZERO;
        BigDecimal baseDescuento = BigDecimal.ZERO;
        var precios = new ArrayList<BigDecimal>();
        for (var detalle : dto.getDetalles()) {
            if (detalle.getCantidad() == null || detalle.getCantidad() <= 0) throw new CantidadCeroDetalle();
            BigDecimal precio;
            if (detalle.getIdProducto() != null) {
                var producto = buscarProducto.apply(detalle.getIdProducto());
                if (producto == null) throw new ObjetoNoEncontradoException("producto " + detalle.getIdProducto());
                precio = producto.getPrecioSugerido();
                if (tardio && detalle.getPrecioUnitario() != null && precio.compareTo(detalle.getPrecioUnitario()) != 0) {
                    throw new IllegalStateException("El precio de un producto del cobro mixto no coincide con su cotización");
                }
            } else if (detalle.getIdMembresia() != null && plan != null) {
                precio = tardio ? validarImporteAcreditado(detalle.getPrecioUnitario()) : plan.getPrecioSugerido();
                baseDescuento = baseDescuento.add(precio.multiply(BigDecimal.valueOf(detalle.getCantidad())));
            } else {
                throw new IllegalStateException("El detalle debe tener producto o membresía");
            }
            precios.add(precio);
            bruto = bruto.add(precio.multiply(BigDecimal.valueOf(detalle.getCantidad())));
        }
        if (tardio) validarImporteAcreditado(bruto);
        if (dto.getIdDescuento() == null) return new ImportePago(bruto, null, precios);
        var descuento = descuentoRepository.findById(dto.getIdDescuento())
                .orElseThrow(() -> new ObjetoNoEncontradoException("descuento"));
        if (!descuento.getActivo()) throw new IllegalStateException("Descuento inactivo");
        if (baseDescuento.signum() <= 0) return new ImportePago(bruto, null, precios);
        var rebaja = baseDescuento.multiply(descuento.getPorcentaje())
                .divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
        return new ImportePago(bruto.subtract(rebaja), descuento, precios);
    }

    private BigDecimal validarImporteAcreditado(BigDecimal importe) {
        if (importe == null || importe.signum() <= 0 || importe.stripTrailingZeros().scale() > 2
                || importe.compareTo(new BigDecimal("99999999.99")) > 0) {
            throw new IllegalStateException("Indicá un importe acreditado positivo y válido, con hasta dos decimales");
        }
        return importe;
    }

    private boolean esVentaDeProductos(PagoCreateDTO dto) {
        return !dto.getDetalles().isEmpty() && dto.getDetalles().stream()
                .allMatch(d -> d.getIdProducto() != null && d.getIdMembresia() == null);
    }

    private ImpactoCoberturaDTO cotizacionProductos(PagoCreateDTO dto, ImportePago importe) {
        var base = new ImpactoCoberturaDTO(null, null, List.of(),
                FinancialCommandIdentity.impacto("venta-productos", FinancialCommandIdentity.payment(dto), reloj.hoy()));
        return impactoConImporte(base, importe, null);
    }

    private ImpactoCoberturaDTO impactoConImporte(ImpactoCoberturaDTO impacto, ImportePago importe, BigDecimal referencia) {
        var token = FinancialCommandIdentity.impacto("cobertura-e-importe", impacto.token(),
                FinancialCommandIdentity.importeCanonico(importe.total()),
                importe.preciosUnitarios().stream().map(FinancialCommandIdentity::importeCanonico).toList());
        return new ImpactoCoberturaDTO(impacto.inicio(), impacto.fin(), impacto.cambios(), token,
                impacto.plan(), importe.total(), impacto.pendientesAtribuibles(), referencia,
                impacto.inicio() == null ? importe.preciosUnitarios() : null);
    }

    @Transactional
    public PagoDTO crearPago(PagoCreateDTO dto) {
        var actorTardio = actorRegistroTardio(dto);
        if (actorTardio != null && (dto.getIdempotencyKey() == null || dto.getIdempotencyKey().isBlank())) {
            throw new IllegalStateException("El registro tardío requiere una clave de idempotencia");
        }
        String fingerprint = null;
        String actor = null;
        if (dto.getIdempotencyKey() != null && !dto.getIdempotencyKey().isBlank()) {
            actor = actorTardio != null ? actorTardio : FinancialCommandIdentity.actor();
            FinancialCommandIdentity.lock(entityManager, "pago", dto.getIdempotencyKey().trim());
            var pagoExistente = pagoRepository.findByIdempotencyKey(dto.getIdempotencyKey().trim());
            if (pagoExistente.isPresent()) {
                var existente = pagoExistente.get();
                boolean comandoExtendido = dto.getModalidadInicio() != null || dto.getConfirmacionImpacto() != null;
                boolean versionDos = existente.getCommandFingerprint() != null && existente.getCommandFingerprint().startsWith("v2:");
                boolean coberturaAnterior = existente.getCommandFingerprint() != null
                        && existente.getCommandFingerprint().startsWith("v4:");
                fingerprint = actorTardio != null ? FinancialCommandIdentity.pagoTardio(dto, true)
                        : coberturaAnterior ? FinancialCommandIdentity.pagoCoberturaAnterior(dto)
                        : comandoExtendido || versionDos
                        ? FinancialCommandIdentity.paymentV2(dto) : FinancialCommandIdentity.payment(dto);
                FinancialCommandIdentity.verify(fingerprint, existente.getCommandFingerprint(), actor, existente.getCommandActor());
                return convertirAPagoDTO(pagoExistente.get());
            }
        }

        if (dto.getEstado() != EstadoPago.PAGADO && dto.getEstado() != EstadoPago.PENDIENTE) {
            throw new IllegalStateException("Estado no válido. Solo PAGADO o PENDIENTE.");
        }

        var detalleContrato = detalleMembresia(dto);
        boolean ventaProductos = detalleContrato == null && esVentaDeProductos(dto);
        if (actorTardio != null && detalleContrato == null) {
            throw new IllegalStateException("El registro tardío requiere una membresía");
        }
        ContratacionService.Propuesta propuesta = null;
        LocalDate hoy;
        if (detalleContrato != null) {
            // Primero advisory lock de intención (si hay clave), luego fila del socio,
            // antes de leer cobertura o tocar pagos y productos.
            long identidad = socioRepository.bloquearIdentidadCobertura(dto.getDniSocio())
                    .orElseThrow(() -> new ObjetoNoEncontradoException("Se requiere socio para membresía"));
            hoy = reloj.hoy();
            if (actorTardio != null) validarFechaCobro(dto, hoy);
            verificarHabilitacion(dto, hoy, actorTardio);
            try {
                propuesta = preparar(dto, detalleContrato, identidad, hoy, actorTardio, true);
            } catch (com.nexo.gestion.exceptions.SuperposicionCoberturaException ex) {
                if (actorTardio == null && (dto.getModalidadInicio() == com.nexo.gestion.dto.ModalidadInicio.CONTINUAR
                        || dto.getFechaInicioMembresia() != null && dto.getFechaInicioMembresia().isBefore(hoy))) {
                    throw new com.nexo.gestion.exceptions.RechazoDefinitivoCoberturaException(ex.getMessage());
                }
                throw ex;
            }
        } else {
            hoy = reloj.hoy();
            if (dto.getModalidadInicio() != null || (dto.getConfirmacionImpacto() != null && !ventaProductos)) {
                throw new IllegalStateException("La modalidad y la confirmación requieren una membresía");
            }
        }
        if (actor != null) {
            fingerprint = actorTardio != null ? FinancialCommandIdentity.pagoTardio(dto, true)
                    : propuesta == null && !ventaProductos ? FinancialCommandIdentity.payment(dto) : FinancialCommandIdentity.paymentV2(dto);
        }
        if (actorTardio == null && propuesta != null && propuesta.atribuciones() != null) {
            fingerprint = FinancialCommandIdentity.pagoCoberturaAnterior(dto);
        }
        Socio socio = dto.getDniSocio() != null ? socioRepository.findById(dto.getDniSocio())
                .orElseThrow(() -> new ObjetoNoEncontradoException("socio")) : null;

        Empleado empleado = empleadoRepository.findById(dto.getDniEmpleado())
                .orElseThrow(() -> new ObjetoNoEncontradoException("empleado"));

        MedioPago medioPago = medioPagoRepository.findById(dto.getIdMedioPago())
                .orElseThrow(() -> new ObjetoNoEncontradoException("medio de pago"));

        var productos = bloquearProductos(dto.getDetalles().stream().map(DetallePagoCreateDTO::getIdProducto).toList());
        var importe = cotizar(dto, propuesta == null ? null : propuesta.plan(), productos::get);
        if (propuesta != null) {
            contrataciones.confirmar(impactoConImporte(propuesta.impacto(), importe,
                            actorTardio == null ? null : propuesta.plan().getPrecioSugerido()),
                    dto.getConfirmacionImpacto(), actorTardio != null || propuesta.atribuciones() != null);
        } else if (ventaProductos) {
            contrataciones.confirmar(cotizacionProductos(dto, importe), dto.getConfirmacionImpacto(), true);
        }

        Pago pago = new Pago(dto.getEstado(), socio, medioPago, empleado);
        pago.setFecha(hoy);
        if (actorTardio != null) {
            var momento = reloj.instante();
            if (!CoberturaTemporal.fechaComercial(momento).equals(hoy)) {
                throw new IllegalStateException("Cambió el día comercial. Volvé a consultar el impacto");
            }
            pago.registrarCobroTardio(dto.getFechaCobro(), momento, dto.getMotivoRegistroTardio(), dto.getReferenciaCobro());
        }
        pago.setCommandFingerprint(fingerprint);
        pago.setCommandActor(actor);
        if (dto.getIdempotencyKey() != null && !dto.getIdempotencyKey().isBlank()) {
            pago.setIdempotencyKey(dto.getIdempotencyKey().trim());
        }
        pago = pagoRepository.save(pago);

        int numeroLinea = 1;

        for (DetallePagoCreateDTO dDTO : dto.getDetalles()) {
            DetallePago detalle = new DetallePago();
            detalle.setPago(pago);
            detalle.setCantidad(dDTO.getCantidad());
            detalle.setPrecioUnitario(importe.preciosUnitarios().get(numeroLinea - 1));
            detalle.setIdDetallePago(new DetallePagoId(pago.getIdPago(), numeroLinea++));

            if (dDTO.getIdProducto() != null) {
                Producto p = productos.get(dDTO.getIdProducto());
                detalle.setProducto(p);
                p.restarStock(dDTO.getCantidad());
            } else {
                var contrato = contrataciones.aplicar(propuesta, socio, pago.getIdPago(),
                        actorTardio != null ? detalle.getPrecioUnitario() : null);
                detalle.setSocioMembresia(contrato);
                if (propuesta.atribuciones() != null) propuesta.atribuciones().aplicar(contrato);
            }
            pago.agregarDetalle(detalle);
        }

        if (pago.hayMasDeUnaMembresiaEnDetalle()) {
            throw new MasDeUnaMembresiaEnDetalleException();
        }

        pago.setMonto(importe.total());
        pago.setDescuento(importe.descuento());
        pagoRepository.save(pago);

        if (propuesta != null) {
            if (propuesta.atribuciones() == null) {
                atribucion.reevaluar(socio.getDni(), contrataciones.rangosAfectados(propuesta));
            }
            boolean estaActivo = socioMembresiaRepository.estaActivoEnFecha(socio.getDni(), hoy);
            socio.setActivo(estaActivo);
            socioRepository.save(socio);
        }

        return convertirAPagoDTO(pago);
    }

    @Transactional(readOnly = true)
    public PagoDTO obtenerPago(Integer id) {
        Pago pago = pagoRepository.findById(id)
                .orElseThrow(() -> new ObjetoNoEncontradoException("pago indicado"));
        return convertirAPagoDTO(pago);
    }

    @Transactional(readOnly = true)
    public List<PagoDTO> buscarPagos() {
        return pagoRepository.findByEstadoNotInOrderByFechaDesc(
                List.of(EstadoPago.ELIMINADO, EstadoPago.ANULADO))
                .stream()
                .map(this::convertirAPagoDTO)
                .toList();
    }

    @Transactional(readOnly = true)
    public PageResponseDTO<PagoDTO> buscarPagosPaginados(int page, int size, LocalDate desde, LocalDate hasta) {

        if (hasta == null) {
            hasta = reloj.hoy();
        }

        if (desde == null) {
            desde = LocalDate.of(1970, 1, 1);
        }

        org.springframework.data.domain.Pageable pageable = org.springframework.data.domain.PageRequest.of(page, size);

        org.springframework.data.domain.Page<Pago> pagos = pagoRepository.findByFechaBetweenOrderByFechaDesc(desde,
                hasta, pageable);

        List<PagoDTO> content = pagos.getContent()
                .stream()
                .map(this::convertirAPagoDTO)
                .toList();

        return new PageResponseDTO<>(
                content,
                pagos.getNumber(),
                pagos.getSize(),
                pagos.getTotalElements(),
                pagos.getTotalPages());
    }

    @Transactional
    public void anularPago(Integer id) {
        revertirPago(id, EstadoPago.ANULADO);
    }

    @Transactional
    public void eliminarPago(Integer id) {
        revertirPago(id, EstadoPago.ELIMINADO);
    }

    private void revertirPago(int id, EstadoPago destino) {
        // El pago solo se lee con bloqueo después de identificar y bloquear al socio.
        var dniBloqueado = pagoRepository.identidadSocioDelPago(id).map(identidad ->
                socioRepository.bloquearSocioPorIdentidad(identidad)
                        .orElseThrow(() -> new IllegalStateException("El socio del pago ya no existe")));
        Pago pago = pagoRepository.bloquearPago(id)
                .orElseThrow(() -> new ObjetoNoEncontradoException("pago indicado"));

        if (pago.getEstado() == EstadoPago.ELIMINADO) {
            throw new IllegalStateException("El pago ya está eliminado");
        }
        if (pago.getEstado() == EstadoPago.ANULADO) {
            throw new IllegalStateException("El pago ya está anulado");
        }

        var vinculados = pago.getDetalles().stream().map(DetallePago::getSocioMembresia)
                .filter(java.util.Objects::nonNull).toList();
        if (vinculados.size() > 1 || !vinculados.isEmpty()
                && dniBloqueado.filter(vinculados.get(0).getSocio().getDni()::equals).isEmpty()) {
            throw new IllegalStateException("El pago tiene una vinculación contractual ambigua");
        }
        SocioMembresia cobertura = vinculados.isEmpty() ? null : vinculados.get(0);
        if (cobertura != null && pagoRepository.existeOtroPagoNoTerminal(cobertura.getIdSm(), id)) {
            throw new IllegalStateException("No se puede revertir el pago: otro pago no anulado ni eliminado está vinculado a la misma contratación.");
        }
        LocalDate hoy = reloj.hoy();
        var movimientos = cobertura == null ? List.<ReconstruccionCoberturaService.Movimiento>of()
                : reconstruccion.preparar(cobertura, id, hoy, fueAltaEnHueco(pago, cobertura));
        var productos = bloquearProductos(pagoRepository.productosDelPago(id));

        pago.setEstado(destino);
        for (DetallePago detalle : pago.getDetalles()) {
            if (detalle.getProducto() != null) {
                Producto producto = productos.get(detalle.getProducto().getIdProducto());
                producto.reponerStock(detalle.getCantidad());
            }
        }
        if (cobertura != null && cobertura.isActivo()) {
            var rangos = new ArrayList<CoberturaTemporal.Periodo>();
            rangos.add(new CoberturaTemporal.Periodo(cobertura.getFechaInicio(), cobertura.getFechaHasta()));
            for (var movimiento : movimientos) {
                rangos.add(new CoberturaTemporal.Periodo(movimiento.contrato().getFechaInicio(),
                        movimiento.contrato().getFechaHasta()));
                rangos.add(movimiento.destino());
            }
            cobertura.setActivo(false);
            reconstruccion.aplicar(id, movimientos);
            Socio socio = pago.getSocio();
            atribucion.reevaluar(socio.getDni(), rangos);
            boolean sigueActivo = socioMembresiaRepository.estaActivoEnFecha(socio.getDni(), hoy);
            socio.setActivo(sigueActivo);
        }
    }

    private boolean fueAltaEnHueco(Pago pago, SocioMembresia cobertura) {
        // v4 identifica el alta en hueco con cobro actual sin inferirla de pagos
        // históricos. En D9 el inicio contratado y el registro tardío la identifican.
        return (pago.getCommandFingerprint() != null && pago.getCommandFingerprint().startsWith("v4:")
                || pago.getRegistradoEn() != null && cobertura.getModalidadInicio() == ModalidadInicio.PERSONALIZADA
                && cobertura.getInicioContratado() != null
                && cobertura.getInicioContratado().isBefore(CoberturaTemporal.fechaComercial(pago.getRegistradoEn())));
    }

    private Map<Integer, Producto> bloquearProductos(List<Integer> ids) {
        var solicitados = ids.stream().filter(java.util.Objects::nonNull).distinct().toList();
        if (solicitados.isEmpty()) return Map.of();
        var productos = productoRepository.bloquearPorIdOrdenado(solicitados).stream()
                .collect(Collectors.toMap(Producto::getIdProducto, producto -> producto));
        for (Integer id : solicitados) {
            if (!productos.containsKey(id)) throw new ObjetoNoEncontradoException("producto " + id);
        }
        return productos;
    }
    public List<PagoPorFechaDTO> recaudadoPorDia() {
        return pagoRepository.totalPagosPorFecha();
    }

    public List<PagoPorFechaDTO> recaudadoUltimaSemana() {
        List<Object[]> pagos = pagoRepository.totalPagosUltimaSemana(reloj.hoy());
        return pagos.stream().map(r -> new PagoPorFechaDTO(
                ((java.sql.Date) r[0]).toLocalDate(),
                (BigDecimal) r[1]))
                .collect(Collectors.toList());
    }

    public List<PagoPorMesDTO> recaudadoMeses() {
        List<Object[]> pagos = pagoRepository.totalPagosPorMes();

        return pagos.stream()
                .map(r -> new PagoPorMesDTO(
                        ((Number) r[0]).intValue(),
                        ((Number) r[1]).intValue(),
                        ((BigDecimal) r[2])))
                .collect(Collectors.toList());
    }

    public BigDecimal recaudadoHoy() {
        BigDecimal total = pagoRepository.totalRecaudadoHoy(reloj.hoy());
        return total != null ? total : BigDecimal.ZERO;
    }

    public BigDecimal recaudadoSemana() {
        BigDecimal total = pagoRepository.totalRecaudadoSemana(reloj.hoy());
        return total != null ? total : BigDecimal.ZERO;
    }

    public BigDecimal recaudadoMes() {
        BigDecimal total = pagoRepository.totalRecaudadoMes(reloj.hoy());
        return total != null ? total : BigDecimal.ZERO;
    }

    public RecaudacionProductosMembresiasMesDTO recaudadoMesProductosPlanes() {
        LocalDate hoy = reloj.hoy();
        return new RecaudacionProductosMembresiasMesDTO(
                pagoRepository.totalRecaudadoMesProductos(hoy),
                pagoRepository.totalRecaudadoMesPlanes(hoy));
    }

    public ProductoMasVendidoMesDTO productoMasVendidoEnELMes() {
        List<Object[]> result = pagoRepository.productoMasVendidoEnELMes(reloj.hoy());

        if (result.isEmpty()) {
            return new ProductoMasVendidoMesDTO("Sin ventas", 0);
        }

        Object[] row = result.get(0);

        return new ProductoMasVendidoMesDTO(
                (String) row[0],
                ((Number) row[1]).intValue());
    }

    public PlanMasVendidoMesDTO planMasVendidoEnELMes() {
        List<Object[]> result = pagoRepository.planMasVendidoMensual(reloj.hoy());

        if (result.isEmpty()) {
            return new PlanMasVendidoMesDTO("Sin ventas", 0);
        }

        Object[] row = result.get(0);

        return new PlanMasVendidoMesDTO(
                (String) row[0],
                ((Number) row[1]).intValue());
    }

    public PagoMesStatsDTO obtenerEstadisticasMensuales() {
        BigDecimal totalMesActual = recaudadoMes();

        List<PagoPorMesDTO> historico = recaudadoMeses();

        LocalDate fechaActual = reloj.hoy();
        int mesActual = fechaActual.getMonthValue();
        int anioActual = fechaActual.getYear();

        int mesAnterior = mesActual - 1;
        int anioAnterior = anioActual;
        if (mesAnterior == 0) {
            mesAnterior = 12;
            anioAnterior--;
        }

        final int finalMesAnterior = mesAnterior;
        final int finalAnioAnterior = anioAnterior;

        BigDecimal totalMesAnterior = historico.stream()
                .filter(h -> h.mes().equals(finalMesAnterior) && h.anio().equals(finalAnioAnterior))
                .map(PagoPorMesDTO::monto)
                .findFirst()
                .orElse(BigDecimal.ZERO);

        Double variacion = null;

        if (totalMesAnterior.compareTo(BigDecimal.ZERO) > 0) {
            BigDecimal diferencia = totalMesActual.subtract(totalMesAnterior);
            BigDecimal var = diferencia.divide(totalMesAnterior, 4, java.math.RoundingMode.HALF_UP)
                    .multiply(BigDecimal.valueOf(100));
            variacion = var.doubleValue();
        } else if (totalMesActual.compareTo(BigDecimal.ZERO) > 0) {
            variacion = 100.0;
        } else {
            variacion = 0.0;
        }

        return new PagoMesStatsDTO(totalMesActual, variacion);
    }
}
