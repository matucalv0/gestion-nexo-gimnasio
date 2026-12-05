package com.nexo.gestion.services;

import com.nexo.gestion.dto.*;
import com.nexo.gestion.domain.CoberturaTemporal;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
@Transactional(readOnly = true)
public class PagoService {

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
            DescuentoRepository descuentoRepository) {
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
                nombreSocio);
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
                                                   long identidad, LocalDate hoy) {
        if (dto.getEstado() != EstadoPago.PAGADO) {
            throw new IllegalStateException("No se puede registrar un pago pendiente para una membresía.");
        }
        var plan = membresiaRepository.findById(detalle.getIdMembresia())
                .orElseThrow(() -> new ObjetoNoEncontradoException("membresía"));
        return contrataciones.preparar(dto, identidad, plan, hoy);
    }

    public ImpactoCoberturaDTO previsualizarCobertura(PagoCreateDTO dto) {
        var detalle = detalleMembresia(dto);
        if (detalle == null) throw new IllegalStateException("Se requiere un detalle de membresía");
        long identidad = socioRepository.identidadCobertura(dto.getDniSocio())
                .orElseThrow(() -> new ObjetoNoEncontradoException("socio"));
        return preparar(dto, detalle, identidad, CoberturaTemporal.hoy()).impacto();
    }

    @Transactional
    public PagoDTO crearPago(PagoCreateDTO dto) {

        String fingerprint = null;
        String actor = null;
        if (dto.getIdempotencyKey() != null && !dto.getIdempotencyKey().isBlank()) {
            actor = FinancialCommandIdentity.actor();
            FinancialCommandIdentity.lock(entityManager, "pago", dto.getIdempotencyKey().trim());
            var pagoExistente = pagoRepository.findByIdempotencyKey(dto.getIdempotencyKey().trim());
            if (pagoExistente.isPresent()) {
                var existente = pagoExistente.get();
                boolean comandoExtendido = dto.getModalidadInicio() != null || dto.getConfirmacionImpacto() != null;
                boolean versionDos = existente.getCommandFingerprint() != null && existente.getCommandFingerprint().startsWith("v2:");
                fingerprint = comandoExtendido || versionDos
                        ? FinancialCommandIdentity.paymentV2(dto) : FinancialCommandIdentity.payment(dto);
                FinancialCommandIdentity.verify(fingerprint, existente.getCommandFingerprint(), actor, existente.getCommandActor());
                return convertirAPagoDTO(pagoExistente.get());
            }
        }

        if (dto.getEstado() != EstadoPago.PAGADO && dto.getEstado() != EstadoPago.PENDIENTE) {
            throw new IllegalStateException("Estado no válido. Solo PAGADO o PENDIENTE.");
        }

        var detalleContrato = detalleMembresia(dto);
        ContratacionService.Propuesta propuesta = null;
        LocalDate hoy;
        if (detalleContrato != null) {
            // Primero advisory lock de intención (si hay clave), luego fila del socio,
            // antes de leer cobertura o tocar pagos y productos.
            long identidad = socioRepository.bloquearIdentidadCobertura(dto.getDniSocio())
                    .orElseThrow(() -> new ObjetoNoEncontradoException("Se requiere socio para membresía"));
            hoy = CoberturaTemporal.hoy();
            propuesta = preparar(dto, detalleContrato, identidad, hoy);
            contrataciones.confirmar(propuesta, dto.getConfirmacionImpacto());
        } else {
            hoy = CoberturaTemporal.hoy();
            if (dto.getModalidadInicio() != null || dto.getConfirmacionImpacto() != null) {
                throw new IllegalStateException("La modalidad y la confirmación requieren una membresía");
            }
        }
        if (actor != null) {
            fingerprint = propuesta == null ? FinancialCommandIdentity.payment(dto) : FinancialCommandIdentity.paymentV2(dto);
        }
        Socio socio = dto.getDniSocio() != null ? socioRepository.findById(dto.getDniSocio())
                .orElseThrow(() -> new ObjetoNoEncontradoException("socio")) : null;

        Empleado empleado = empleadoRepository.findById(dto.getDniEmpleado())
                .orElseThrow(() -> new ObjetoNoEncontradoException("empleado"));

        MedioPago medioPago = medioPagoRepository.findById(dto.getIdMedioPago())
                .orElseThrow(() -> new ObjetoNoEncontradoException("medio de pago"));

        Pago pago = new Pago(dto.getEstado(), socio, medioPago, empleado);
        if (propuesta != null) pago.setFecha(hoy);
        pago.setCommandFingerprint(fingerprint);
        pago.setCommandActor(actor);
        if (dto.getIdempotencyKey() != null && !dto.getIdempotencyKey().isBlank()) {
            pago.setIdempotencyKey(dto.getIdempotencyKey().trim());
        }
        pago = pagoRepository.save(pago);

        BigDecimal montoBrutoTotal = BigDecimal.ZERO;
        BigDecimal montoBaseParaDescuento = BigDecimal.ZERO;

        int numeroLinea = 1;
        var productos = bloquearProductos(dto.getDetalles().stream().map(DetallePagoCreateDTO::getIdProducto).toList());

        for (DetallePagoCreateDTO dDTO : dto.getDetalles()) {
            if (dDTO.getCantidad() <= 0)
                throw new CantidadCeroDetalle();

            DetallePago detalle = new DetallePago();
            detalle.setPago(pago);
            detalle.setCantidad(dDTO.getCantidad());
            detalle.setIdDetallePago(new DetallePagoId(pago.getIdPago(), numeroLinea++));

            BigDecimal precioRealUnitario;

            if (dDTO.getIdProducto() != null) {
                Producto p = productos.get(dDTO.getIdProducto());

                precioRealUnitario = p.getPrecioSugerido();

                detalle.setProducto(p);
                p.restarStock(dDTO.getCantidad());
            }

            else if (dDTO.getIdMembresia() != null) {
                precioRealUnitario = propuesta.plan().getPrecioSugerido();

                BigDecimal subtotalMembresia = precioRealUnitario.multiply(BigDecimal.valueOf(dDTO.getCantidad()));
                montoBaseParaDescuento = montoBaseParaDescuento.add(subtotalMembresia);

                detalle.setSocioMembresia(contrataciones.aplicar(propuesta, socio, pago.getIdPago()));
            } else {
                throw new IllegalStateException("El detalle debe tener producto o membresía");
            }

            detalle.setPrecioUnitario(precioRealUnitario);
            montoBrutoTotal = montoBrutoTotal.add(precioRealUnitario.multiply(BigDecimal.valueOf(dDTO.getCantidad())));

            pago.agregarDetalle(detalle);
        }

        BigDecimal montoFinal = montoBrutoTotal;

        if (dto.getIdDescuento() != null) {
            Descuento descuento = descuentoRepository.findById(dto.getIdDescuento())
                    .orElseThrow(() -> new ObjetoNoEncontradoException("descuento"));

            if (!descuento.getActivo())
                throw new IllegalStateException("Descuento inactivo");

            if (montoBaseParaDescuento.compareTo(BigDecimal.ZERO) > 0) {

                BigDecimal montoADescontar = montoBaseParaDescuento
                        .multiply(descuento.getPorcentaje())
                        .divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);

                montoFinal = montoFinal.subtract(montoADescontar);
                pago.setDescuento(descuento);
            }
        }

        if (pago.hayMasDeUnaMembresiaEnDetalle()) {
            throw new MasDeUnaMembresiaEnDetalleException();
        }

        pago.setMonto(montoFinal);
        pagoRepository.save(pago);

        if (propuesta != null) {
            atribucion.reevaluar(socio.getDni(), contrataciones.rangosAfectados(propuesta));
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
            hasta = LocalDate.now();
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
        LocalDate hoy = CoberturaTemporal.hoy();
        var movimientos = cobertura == null ? List.<ReconstruccionCoberturaService.Movimiento>of()
                : reconstruccion.preparar(cobertura, id, hoy);
        var productos = bloquearProductos(pagoRepository.productosDelPago(id));

        pago.setEstado(destino);
        for (DetallePago detalle : pago.getDetalles()) {
            if (detalle.getProducto() != null && detalle.getCantidad() != null) {
                Producto producto = productos.get(detalle.getProducto().getIdProducto());
                producto.setStock(producto.getStock() + detalle.getCantidad());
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
        List<Object[]> pagos = pagoRepository.totalPagosUltimaSemana();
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
        BigDecimal total = pagoRepository.totalRecaudadoHoy();
        return total != null ? total : BigDecimal.ZERO;
    }

    public BigDecimal recaudadoSemana() {
        BigDecimal total = pagoRepository.totalRecaudadoSemana();
        return total != null ? total : BigDecimal.ZERO;
    }

    public BigDecimal recaudadoMes() {
        BigDecimal total = pagoRepository.totalRecaudadoMes();
        return total != null ? total : BigDecimal.ZERO;
    }

    public RecaudacionProductosMembresiasMesDTO recaudadoMesProductosPlanes() {
        return new RecaudacionProductosMembresiasMesDTO(
                pagoRepository.totalRecaudadoMesProductos(),
                pagoRepository.totalRecaudadoMesPlanes());
    }

    public ProductoMasVendidoMesDTO productoMasVendidoEnELMes() {
        List<Object[]> result = pagoRepository.productoMasVendidoEnELMes();

        if (result.isEmpty()) {
            return new ProductoMasVendidoMesDTO("Sin ventas", 0);
        }

        Object[] row = result.get(0);

        return new ProductoMasVendidoMesDTO(
                (String) row[0],
                ((Number) row[1]).intValue());
    }

    public PlanMasVendidoMesDTO planMasVendidoEnELMes() {
        List<Object[]> result = pagoRepository.planMasVendidoMensual();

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

        LocalDate fechaActual = LocalDate.now();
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
