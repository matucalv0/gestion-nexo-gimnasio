package com.nexo.gestion.services;

import com.nexo.gestion.domain.CoberturaTemporal;
import com.nexo.gestion.dto.*;
import com.nexo.gestion.entity.*;
import com.nexo.gestion.exceptions.*;
import com.nexo.gestion.repository.*;
import com.nexo.gestion.repository.AsistenciaRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.Set;
import java.util.HashSet;
import java.util.stream.Collectors;
import java.sql.SQLException;

@Service
@Transactional(readOnly = true)
public class SocioService {
    private static final Logger log = LoggerFactory.getLogger(SocioService.class);
    private final SocioRepository socioRepository;
    private final MembresiaRepository membresiaRepository;
    private final SocioMembresiaRepository socioMembresiaRepository;
    private final PagoRepository pagoRepository;
    private final AsistenciaRepository asistenciaRepository;
    private final RutinaRepository rutinaRepository;
    private final ContratacionService contrataciones;
    private final AtribucionAsistenciaService atribucion;

    public SocioService(AsistenciaRepository asistenciaRepository, PagoRepository pagoRepository,
            SocioRepository socioRepository, MembresiaRepository membresiaRepository,
            SocioMembresiaRepository socioMembresiaRepository, RutinaRepository rutinaRepository,
            ContratacionService contrataciones, AtribucionAsistenciaService atribucion) {
        this.socioRepository = socioRepository;
        this.membresiaRepository = membresiaRepository;
        this.socioMembresiaRepository = socioMembresiaRepository;
        this.pagoRepository = pagoRepository;
        this.asistenciaRepository = asistenciaRepository;
        this.rutinaRepository = rutinaRepository;
        this.contrataciones = contrataciones;
        this.atribucion = atribucion;
    }

    private AsistenciaSocioIdDTO convertirAAsistenciaSocioIdDTO(AsistenciaSocioId a) {
        return new AsistenciaSocioIdDTO(
                a.getDniSocio(),
                a.getFechaHora());
    }

    private record Vigencia(SocioMembresia actual, Integer dias, Integer diasContinuos, LocalDate finContinuo,
                            LocalDate ultimoFinVencido, List<SocioMembresia> futuras, List<Integer> extensiones,
                            List<Integer> independientes) {}

    private Vigencia vigencia(List<SocioMembresia> periodos, LocalDate hoy) {
        var actuales = periodos.stream().filter(p -> p.getFechaInicio() != null && !p.getFechaInicio().isAfter(hoy))
                .filter(p -> p.getFechaHasta() == null || !p.getFechaHasta().isBefore(hoy)).toList();
        var actual = actuales.stream().max(Comparator.comparing(SocioMembresia::getFechaHasta,
                Comparator.nullsLast(Comparator.naturalOrder())).thenComparing(SocioMembresia::getFechaInicio)).orElse(null);
        var futuras = periodos.stream().filter(p -> p.getFechaInicio() != null && p.getFechaInicio().isAfter(hoy)).toList();
        var ultimoFinVencido = periodos.stream().map(SocioMembresia::getFechaHasta)
                .filter(fin -> fin != null && fin.isBefore(hoy)).max(LocalDate::compareTo).orElse(null);
        var resumen = CoberturaTemporal.resumir(hoy, periodos.stream()
                .filter(p -> p.getFechaInicio() != null && p.getFechaHasta() != null
                        && !p.getFechaHasta().isBefore(p.getFechaInicio()))
                .map(p -> new CoberturaTemporal.Periodo(p.getFechaInicio(), p.getFechaHasta())).toList());
        boolean sinFin = actual != null && actual.getFechaHasta() == null;
        boolean continuidadSinFin = sinFin || resumen.finContinuo() != null && futuras.stream()
                .anyMatch(p -> p.getFechaHasta() == null && !p.getFechaInicio().isAfter(resumen.finContinuo().plusDays(1)));
        var inicioSinFin = resumen.finContinuo() == null ? null : futuras.stream()
                .filter(p -> p.getFechaHasta() == null && !p.getFechaInicio().isAfter(resumen.finContinuo().plusDays(1)))
                .map(SocioMembresia::getFechaInicio).min(LocalDate::compareTo).orElse(null);
        var extensiones = sinFin ? List.<Integer>of() : futuras.stream()
                .filter(p -> (p.getFechaHasta() != null && !p.getFechaHasta().isBefore(p.getFechaInicio())
                        && (inicioSinFin == null || p.getFechaInicio().isBefore(inicioSinFin))
                        && resumen.extensiones().contains(new CoberturaTemporal.Periodo(p.getFechaInicio(), p.getFechaHasta()))
                        || p.getFechaHasta() == null && resumen.finContinuo() != null
                        && p.getFechaInicio().equals(inicioSinFin)))
                .map(SocioMembresia::getIdSm).toList();
        var independientes = continuidadSinFin ? List.<Integer>of() : futuras.stream()
                .filter(p -> resumen.finContinuo() == null || p.getFechaInicio().isAfter(resumen.finContinuo().plusDays(1)))
                .map(SocioMembresia::getIdSm).toList();
        return new Vigencia(actual, sinFin ? null : Math.toIntExact(resumen.diasPeriodoActual()),
                continuidadSinFin ? null : Math.toIntExact(resumen.diasContinuos()),
                continuidadSinFin ? null : resumen.finContinuo(), ultimoFinVencido, futuras, extensiones, independientes);
    }

    private Vigencia vigencia(String dni, LocalDate hoy) {
        return vigencia(socioMembresiaRepository.findBySocioDniInAndActivoTrueOrderByFechaInicioAscIdSmAsc(List.of(dni)), hoy);
    }

    public List<SocioPorVencerDTO> sociosPorVencer(LocalDate hoy, LocalDate limite) {
        var dnis = socioMembresiaRepository.candidatosPorVencer(hoy, limite);
        if (dnis.isEmpty()) return List.of();
        var porSocio = socioMembresiaRepository.findBySocioDniInAndActivoTrueOrderByFechaInicioAscIdSmAsc(dnis)
                .stream().collect(Collectors.groupingBy(SocioMembresia::getSocio));
        var resultado = new ArrayList<SocioPorVencerDTO>();
        porSocio.forEach((socio, periodos) -> {
            var cobertura = vigencia(periodos, hoy);
            if (cobertura.finContinuo() != null && !cobertura.finContinuo().isAfter(limite)) {
                var actual = cobertura.actual();
                resultado.add(new SocioPorVencerDTO(socio.getDni(), socio.getNombre(), socio.getTelefono(),
                        actual.nombrePlan(), actual.getFechaHasta(), cobertura.dias(),
                        cobertura.diasContinuos(), cobertura.finContinuo()));
            }
        });
        resultado.sort(Comparator.comparing(SocioPorVencerDTO::finCoberturaContinua).thenComparing(SocioPorVencerDTO::dni));
        return resultado;
    }

    private SocioDTO convertirASocioDTO(Socio socio, Rutina rutina, Vigencia vigencia, LocalDate hoy) {
        RutinaDTO rutinaActiva = null;
        if (rutina != null) {
            rutinaActiva = new RutinaDTO(
                    rutina.getIdRutina(),
                    rutina.getNombre(),
                    rutina.getDescripcion(),
                    rutina.getEmpleado().getDni(),
                    rutina.getEmpleado().getNombre(),
                    rutina.getSocio() != null ? rutina.getSocio().getDni() : null,
                    rutina.getSocio() != null ? rutina.getSocio().getNombre() : null,
                    rutina.getFecha(),
                    rutina.getPersonalizada() != null ? rutina.getPersonalizada() : false,
                    null);
        }

        SocioMembresia actual = vigencia.actual();
        LocalDate ultimoFinVencido = actual == null ? vigencia.ultimoFinVencido() : null;
        Integer diasVencidos = ultimoFinVencido == null || !vigencia.futuras().isEmpty() ? null
                : Math.toIntExact(java.time.temporal.ChronoUnit.DAYS.between(ultimoFinVencido, hoy));

        return new SocioDTO(
                socio.getDni(),
                socio.getNombre(),
                socio.getTelefono(),
                socio.getEmail(),
                socio.getFechaNacimiento(),
                actual != null,
                vigencia.dias(),
                diasVencidos,
                actual == null ? null : actual.getFechaHasta(),
                ultimoFinVencido,
                actual != null,
                actual == null ? null : actual.nombrePlan(),
                rutinaActiva, vigencia.diasContinuos(), vigencia.finContinuo(),
                vigencia.futuras().stream().map(p -> convertirASocioMembresiaDTO(p, hoy)).toList(),
                socio.getVersion(), Objects.toString(socio.getIdentidadCobertura(), null),
                actual == null ? null : actual.getIdSm(), vigencia.extensiones(), vigencia.independientes());
    }

    private SocioDTO convertirASocioDTO(Socio socio) {
        Rutina rutina = rutinaRepository.findFirstBySocioDniOrderByIdRutinaDesc(socio.getDni()).orElse(null);
        LocalDate hoy = CoberturaTemporal.hoy();
        return convertirASocioDTO(socio, rutina, vigencia(socio.getDni(), hoy), hoy);
    }

    private SocioMembresiaDTO convertirASocioMembresiaDTO(SocioMembresia socioMembresia, LocalDate hoy) {
        Integer idMembresia = socioMembresia.getMembresia() != null ? socioMembresia.getMembresia().getIdMembresia() : null;
        var estado = SocioMembresiaDTO.EstadoCobertura.VIGENTE;
        if (!socioMembresia.isActivo()) estado = SocioMembresiaDTO.EstadoCobertura.DESACTIVADA;
        else if (socioMembresia.getFechaInicio().isAfter(hoy)) estado = SocioMembresiaDTO.EstadoCobertura.FUTURA;
        else if (socioMembresia.getFechaHasta() != null && socioMembresia.getFechaHasta().isBefore(hoy)) {
            estado = SocioMembresiaDTO.EstadoCobertura.VENCIDA;
        }
        return new SocioMembresiaDTO(
                socioMembresia.getIdSm(),
                socioMembresia.getFechaInicio(),
                socioMembresia.getFechaHasta(),
                socioMembresia.getPrecio(),
                idMembresia,
                socioMembresia.nombrePlan(),
                socioMembresia.isActivo(),
                socioMembresia.getInicioContratado(), socioMembresia.getFinContratado(),
                socioMembresia.getDuracionContratada(), socioMembresia.getTipoContratado(),
                socioMembresia.getCupoSemanalContratado(), socioMembresia.getModalidadInicio(), estado);
    }

    private MembresiaDTO convertirAMembresiaDTO(Membresia membresia) {
        return new MembresiaDTO(
                membresia.getIdMembresia(),
                membresia.getDuracionDias(),
                membresia.getPrecioSugerido(),
                membresia.getNombre(),
                membresia.getTipoMembresia(),
                membresia.getAsistenciasPorSemana(),
                membresia.isActivo(), membresia.getVersion());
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
                idMembresia,
                detallePago.getSocioMembresia() == null ? null : detallePago.getSocioMembresia().getIdSm());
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
                pago.getRegistradoEn(),
                pago.getMedioPago() == null ? null : pago.getMedioPago().getIdMedioPago(),
                pago.getMedioPago() == null ? null : pago.getMedioPago().getNombre(),
                pago.getDescuento() == null ? null : pago.getDescuento().getIdDescuento(),
                pago.getReferenciaCobro());
    }

    @Transactional
    public SocioDTO registrarSocio(SocioCreateDTO socioDTO) {
        if (socioRepository.existsById(socioDTO.getDni())) {
            throw new ObjetoDuplicadoException("El dni " + socioDTO.getDni() + " ");
        }

        if (socioRepository.existsByEmail(socioDTO.getEmail())) {
            throw new ObjetoDuplicadoException("El email " + socioDTO.getEmail() + " ");
        }

        Socio socio = new Socio(socioDTO.getDni(), socioDTO.getNombre(), socioDTO.getTelefono(), socioDTO.getEmail(),
                socioDTO.getFechaNacimiento());
        Socio guardado = socioRepository.save(socio);
        LocalDate hoy = CoberturaTemporal.hoy();
        return convertirASocioDTO(guardado, null, vigencia(List.of(), hoy), hoy);
    }

    @Transactional
    public SocioDTO bajaSocio(String dni) {
        Socio socio = bloquearSocio(dni);
        socio.setActivo(false);
        LocalDate hoy = CoberturaTemporal.hoy();
        var afectados = new ArrayList<CoberturaTemporal.Periodo>();
        List<SocioMembresia> membresias = socioMembresiaRepository.findBySocioDniOrderByFechaInicioAsc(dni);
        for (SocioMembresia sm : membresias) {
            if (sm.isActivo() && (sm.getFechaHasta() == null || !sm.getFechaHasta().isBefore(hoy))) {
                sm.setActivo(false);
                afectados.add(new CoberturaTemporal.Periodo(sm.getFechaInicio(),
                        sm.getFechaHasta() == null ? LocalDate.MAX : sm.getFechaHasta()));
            }
        }
        atribucion.reevaluar(dni, afectados);
        socioRepository.flush();
        return convertirASocioDTO(socio);
    }

    @Transactional
    public SocioDTO patchSocio(String dni, SocioPatchDTO socioPatch) {
        long identidad = bloquearIdentidadSocio(dni);
        if (!Long.toString(identidad).equals(socioPatch.getIdentidadCobertura())) {
            throw new EdicionDesactualizadaException();
        }
        Socio socio = socioRepository.findById(dni).orElseThrow(() -> new ObjetoNoEncontradoException(dni));
        EdicionDesactualizadaException.verificar(socioPatch.getVersion(), socio.getVersion());

        String dniNuevo = socioPatch.getNuevoDni();
        if (dniNuevo != null && !dniNuevo.isBlank() && !dniNuevo.equals(dni)) {
            if (socioRepository.existsById(dniNuevo)) {
                throw new ObjetoDuplicadoException("El DNI " + dniNuevo + " ya pertenece a otro socio");
            }
            // Actualizar en DB directo para que salten los CASCADE
            socioRepository.actualizarDni(dni, dniNuevo);
            socio = socioRepository.findById(dniNuevo).orElseThrow(() -> new ObjetoNoEncontradoException("socio con DNI " + dniNuevo));
        }

        if (socioPatch.getNombre() != null) {
            socio.setNombre(socioPatch.getNombre());
        }

        if (socioPatch.getEmail() != null) {
            if (!socio.getEmail().equals(socioPatch.getEmail()) && socioRepository.existsByEmail(socioPatch.getEmail())) {
                throw new ObjetoDuplicadoException("El email " + socioPatch.getEmail() + " ya existe");
            }
            socio.setEmail(socioPatch.getEmail());
        }
        if (socioPatch.getTelefono() != null) {
            socio.setTelefono(socioPatch.getTelefono());
        }
        if (socioPatch.getActivo() != null) {
            socio.setActivo(socioPatch.getActivo());
        }
        if (socioPatch.getFechaNacimiento() != null) {
            socio.setFechaNacimiento(socioPatch.getFechaNacimiento());
        }

        socioRepository.flush();
        return convertirASocioDTO(socio);
    }

    public SocioDTO buscarSocioPorDni(String dni) {
        Socio socio = socioRepository.findById(dni).orElseThrow(() -> new ObjetoNoEncontradoException("dni"));
        return convertirASocioDTO(socio);
    }

    public List<SocioDTO> buscarSocios() {
        List<Socio> socios = socioRepository.findAll();
        return mapearSociosADTOConRutinas(socios, CoberturaTemporal.hoy());
    }

    private List<SocioDTO> mapearSociosADTOConRutinas(List<Socio> socios, LocalDate hoy) {
        if (socios.isEmpty()) return new ArrayList<>();

        List<String> dnis = socios.stream().map(Socio::getDni).toList();
        Map<String, Rutina> rutinasMap = rutinaRepository.findLatestBySocioDnis(dnis).stream()
                .collect(Collectors.toMap(r -> r.getSocio().getDni(), r -> r));

        var periodos = socioMembresiaRepository.findBySocioDniInAndActivoTrueOrderByFechaInicioAscIdSmAsc(dnis)
                .stream().collect(Collectors.groupingBy(p -> p.getSocio().getDni()));

        return socios.stream()
                .map(s -> convertirASocioDTO(s, rutinasMap.get(s.getDni()),
                        vigencia(periodos.getOrDefault(s.getDni(), List.of()), hoy), hoy))
                .collect(Collectors.toList());
    }

    @Transactional
    public SocioMembresiaDTO asignarMembresia(String dni, Integer idMembresia) {
        long identidad = socioRepository.bloquearIdentidadCobertura(dni)
                .orElseThrow(() -> new ObjetoNoEncontradoException(dni));
        Socio socio = socioRepository.findById(dni).orElseThrow(() -> new ObjetoNoEncontradoException(dni));

        Membresia membresia = membresiaRepository.findById(idMembresia)
                .orElseThrow(() -> new ObjetoNoEncontradoException(String.valueOf(idMembresia)));

        var hoy = CoberturaTemporal.hoy();
        var comando = new PagoCreateDTO(EstadoPago.PAGADO, dni, null, null,
                List.of(new DetallePagoCreateDTO(1, null, null, null, idMembresia)));
        var propuesta = contrataciones.preparar(comando, identidad, membresia, hoy);
        // La asignación directa no dispone de confirmación ni de pago para auditar cambios de terceros.
        contrataciones.confirmar(propuesta.impacto(), null);
        var guardada = contrataciones.aplicar(propuesta, socio, null);
        atribucion.reevaluar(dni, contrataciones.rangosAfectados(propuesta));
        socio.setActivo(socioMembresiaRepository.estaActivoEnFecha(dni, hoy));
        return convertirASocioMembresiaDTO(guardada, hoy);
    }

    public List<SocioMembresiaDTO> buscarMembresiasPorSocio(String dni) {
        if (!socioRepository.existsById(dni)) {
            throw new ObjetoNoEncontradoException(dni);
        }
        LocalDate hoy = CoberturaTemporal.hoy();
        return socioMembresiaRepository.findBySocioDniOrderByFechaInicioAsc(dni)
                .stream()
                .map(p -> convertirASocioMembresiaDTO(p, hoy))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<PagoDTO> buscarPagosPorDni(String dni) {
        if (!socioRepository.existsById(dni)) {
            throw new ObjetoNoEncontradoException(dni);
        }

        List<PagoDTO> pagos = new ArrayList<>();

        for (Pago pago : pagoRepository.buscarPagosPorSocio(dni)) {
            PagoDTO pagoConvertido = convertirAPagoDTO(pago);
            pagos.add(pagoConvertido);
        }

        return pagos;
    }

    @Transactional
    public AsistenciaSocioIdDTO registrarAsistencia(String dni) {
        Socio socio = bloquearSocio(dni);
        var instante = java.time.Instant.now();
        var hoy = CoberturaTemporal.fechaComercial(instante);
        if (asistenciaRepository.existeEnFecha(dni, hoy)) throw new AsistenciaDiariaException();
        var asistencia = new Asistencia(socio, false);
        asistencia.getIdAsistencia().setFechaHora(LocalDateTime.ofInstant(instante, java.time.ZoneId.systemDefault())
                .truncatedTo(java.time.temporal.ChronoUnit.MICROS));
        var guardada = guardarAsistencia(asistencia);
        atribucion.reevaluar(dni, List.of(new CoberturaTemporal.Periodo(hoy, hoy)));
        return guardada;
    }

    private Socio bloquearSocio(String dni) {
        bloquearIdentidadSocio(dni);
        return socioRepository.findById(dni).orElseThrow(() -> new ObjetoNoEncontradoException(dni));
    }

    private long bloquearIdentidadSocio(String dni) {
        return socioRepository.bloquearIdentidadCobertura(dni).orElseThrow(() -> new ObjetoNoEncontradoException(dni));
    }

    /**
     * Guarda una asistencia y atrapa la violación de constraint único (dni + fecha)
     * que puede ocurrir por concurrencia o problemas de red.
     */
    private AsistenciaSocioIdDTO guardarAsistencia(Asistencia asistencia) {
        try {
            Asistencia guardada = asistenciaRepository.saveAndFlush(asistencia);
            return convertirAAsistenciaSocioIdDTO(guardada.getIdAsistencia());
        } catch (org.springframework.dao.DataIntegrityViolationException e) {
            Throwable rootCause = e.getMostSpecificCause();
            boolean isUniqueConstraintViolation = false;

            if (rootCause instanceof SQLException) {
                String sqlState = ((SQLException) rootCause).getSQLState();
                if ("23505".equals(sqlState)) {
                    isUniqueConstraintViolation = true;
                }
            }

            if (!isUniqueConstraintViolation && rootCause != null && rootCause.getMessage() != null) {
                // Fallback por nombre de constraint/índice en el mensaje de error
                if (rootCause.getMessage().contains("uq_asistencia_dni_fecha")) {
                    isUniqueConstraintViolation = true;
                }
            }

            if (isUniqueConstraintViolation) {
                throw new AsistenciaDiariaException();
            }

            // Para otras violaciones de integridad, re-lanzamos la excepción original
            throw e;
        }
    }

    public List<SocioDTO> buscarSocios(String dniOrNombre) {
        String q = "%" + dniOrNombre.trim().toLowerCase() + "%";
        List<Socio> socios = socioRepository.buscarPorNombreODni(q);
        return mapearSociosADTOConRutinas(socios, CoberturaTemporal.hoy());
    }

    public int asistenciasDisponibles(String dni) {
        return resumenAsistenciasDisponibles(dni).disponibles();
    }

    public AsistenciasDisponiblesDTO resumenAsistenciasDisponibles(String dni) {
        if (!socioRepository.existsById(dni)) throw new ObjetoNoEncontradoException(dni);
        LocalDate hoy = CoberturaTemporal.hoy();
        var actuales = socioMembresiaRepository.findBySocioDniInAndActivoTrueOrderByFechaInicioAscIdSmAsc(List.of(dni))
                .stream().filter(p -> p.cubre(hoy)).toList();
        if (actuales.isEmpty()) throw new MembresiaVencidaException();
        var consumo = atribucion.consumoEfectivo(dni, hoy);
        long disponibles = 0;
        long utilizadas = 0;
        for (var contrato : actuales) {
            long cupo = AtribucionAsistenciaService.cupo(contrato);
            long consumidas = consumo.getOrDefault(contrato.getIdSm(), 0L);
            utilizadas += consumidas;
            if (cupo == Long.MAX_VALUE) {
                disponibles = Integer.MAX_VALUE;
            } else if (cupo > 0) {
                disponibles = Math.min(Integer.MAX_VALUE, disponibles + Math.max(cupo - consumidas, 0));
            }
        }
        return new AsistenciasDisponiblesDTO((int) disponibles, utilizadas);
    }

    public MembresiaVigenteDTO membresiaVigenteSocio(String dni) {
        Socio socio = socioRepository.findById(dni)
                .orElseThrow(() -> new ObjetoNoEncontradoException("No existe ningun socio con el dni " + dni));

        Vigencia cobertura = vigencia(socio.getDni(), CoberturaTemporal.hoy());
        SocioMembresia actual = Optional.ofNullable(cobertura.actual()).orElseThrow(MembresiaVencidaException::new);
        TipoMembresia tipo = actual.getDuracionContratada() != null ? actual.getTipoContratado()
                : actual.getMembresia() == null ? null : actual.getMembresia().getTipoMembresia();
        return new MembresiaVigenteDTO(actual.nombrePlan(), tipo, actual.getFechaHasta(),
                cobertura.dias(), cobertura.diasContinuos(), cobertura.finContinuo());

    }

    private boolean socioAsistioHoy(String dni) {
        return socioRepository.asististenciasHoy(dni) > 0;
    }

    public Integer diasParaVencimientoMembresiaVigente(String dni) {
        Socio socio = socioRepository.findById(dni)
                .orElseThrow(() -> new ObjetoNoEncontradoException("No existe ningun socio con el dni " + dni));

        Integer dias = vigencia(socio.getDni(), CoberturaTemporal.hoy()).dias();
        return dias == null ? 9999 : dias;
    }

    public Boolean socioActivoMes(String dni) {
        return socioMembresiaRepository.estaActivoEnElMesActual(dni);
    }

    public Map<String, Boolean> listadoSociosActivosEnELMes(List<String> dnis) {
        Map<String, Boolean> resultado = new HashMap<>();
        // Batch query: una sola consulta en vez de N queries individuales
        List<String> dnisActivos = socioMembresiaRepository.findDnisActivosEnElMes(dnis);
        Set<String> activosSet = new HashSet<>(dnisActivos);
        for (String dni : dnis) {
            resultado.put(dni, activosSet.contains(dni));
        }
        return resultado;
    }

    public List<SocioInactivoDTO> obtenerSociosInactivos(Integer dias) {
        List<Object[]> rows = socioMembresiaRepository.sociosActivosSinAsistencia(dias);
        List<SocioInactivoDTO> inactivos = new ArrayList<>();

        for (Object[] row : rows) {
            String dni = (String) row[0];
            String nombre = (String) row[1];
            String telefono = (String) row[2];
            Integer diasSinAsistir = ((Number) row[3]).intValue();
            LocalDate ultimaAsistencia = row[4] != null ? ((java.sql.Date) row[4]).toLocalDate() : null;

            inactivos.add(new SocioInactivoDTO(dni, nombre, telefono, diasSinAsistir, ultimaAsistencia));
        }

        return inactivos;
    }

    public PageResponseDTO<SocioDTO> buscarSociosPaginados(int page, int size, String q, String activo) {
        if (q != null && !q.trim().isEmpty()) {
            q = "%" + q.trim().toLowerCase() + "%";
        } else {
            q = null;
        }

        LocalDate hoy = CoberturaTemporal.hoy();
        org.springframework.data.domain.Page<Socio> pageResult = socioRepository.buscarSociosPaginados(q, activo,
                org.springframework.data.domain.PageRequest.of(page, size), hoy);

        List<SocioDTO> dtos = mapearSociosADTOConRutinas(pageResult.getContent(), hoy);

        return new PageResponseDTO<>(
                dtos,
                pageResult.getNumber(),
                pageResult.getSize(),
                pageResult.getTotalElements(),
                pageResult.getTotalPages());
    }

    public RutinaDTO obtenerRutinaActivaDeSocio(String dni) {
        var rutinaOpt = rutinaRepository.findFirstBySocioDniOrderByIdRutinaDesc(dni);
        if (rutinaOpt.isEmpty()) {
            return null;
        }
        Rutina rutina = rutinaOpt.get();
        return new RutinaDTO(
                rutina.getIdRutina(),
                rutina.getNombre(),
                rutina.getDescripcion(),
                rutina.getEmpleado().getDni(),
                rutina.getEmpleado().getNombre(),
                rutina.getSocio() != null ? rutina.getSocio().getDni() : null,
                rutina.getSocio() != null ? rutina.getSocio().getNombre() : null,
                rutina.getFecha(),
                rutina.getPersonalizada() != null ? rutina.getPersonalizada() : false,
                null);
    }

    public PageResponseDTO<SocioListadoDTO> buscarSociosExtendidos(int page, int size, String q, String activo) {
        if (q != null && !q.trim().isEmpty()) {
            q = "%" + q.trim().toLowerCase() + "%";
        } else {
            q = null;
        }

        int offset = page * size;
        LocalDate hoy = CoberturaTemporal.hoy();
        List<Object[]> rows = socioRepository.buscarSociosExtendidos(q, activo, size, offset, hoy);
        Long total = socioRepository.contarSociosExtendidos(q, activo, hoy);
        if (total == null) total = 0L;

        List<SocioListadoDTO> content = new ArrayList<>();
        Map<String, List<SocioMembresia>> periodos = rows.isEmpty() ? Map.of()
                : socioMembresiaRepository.findBySocioDniInAndActivoTrueOrderByFechaInicioAscIdSmAsc(
                        rows.stream().map(row -> (String) row[0]).toList())
                        .stream().collect(Collectors.groupingBy(p -> p.getSocio().getDni()));
        for (Object[] row : rows) {
            try {
                String dni = (String) row[0];
                String nombre = (String) row[1];
                String telefono = (String) row[2];
                String email = (String) row[3];

                LocalDate fechaNacimiento = null;
                if (row[4] != null) {
                    if (row[4] instanceof java.sql.Date) {
                        fechaNacimiento = ((java.sql.Date) row[4]).toLocalDate();
                    } else if (row[4] instanceof java.time.LocalDate) {
                        fechaNacimiento = (java.time.LocalDate) row[4];
                    }
                }

                Vigencia cobertura = vigencia(periodos.getOrDefault(dni, List.of()), hoy);
                SocioMembresia actual = cobertura.actual();
                Integer diasVencidos = actual == null && cobertura.futuras().isEmpty() && cobertura.ultimoFinVencido() != null
                        ? Math.toIntExact(java.time.temporal.ChronoUnit.DAYS.between(cobertura.ultimoFinVencido(), hoy))
                        : null;

                LocalDateTime ultimaAsistencia = null;
                if (row[5] != null) {
                    if (row[5] instanceof java.sql.Timestamp) {
                        ultimaAsistencia = ((java.sql.Timestamp) row[5]).toLocalDateTime();
                    } else if (row[5] instanceof java.time.LocalDateTime) {
                        ultimaAsistencia = (java.time.LocalDateTime) row[5];
                    }
                }

                Integer diasSinAsistir = null;
                if (ultimaAsistencia != null) {
                    diasSinAsistir = (int) java.time.temporal.ChronoUnit.DAYS.between(ultimaAsistencia.toLocalDate(), hoy);
                }

                content.add(new SocioListadoDTO(
                        dni,
                        nombre,
                        telefono,
                        email,
                        fechaNacimiento,
                        actual != null,
                        actual == null ? null : actual.nombrePlan(),
                        actual == null ? null : actual.getFechaHasta(),
                        cobertura.dias(),
                        ultimaAsistencia,
                        diasSinAsistir, cobertura.diasContinuos(), cobertura.finContinuo(),
                        cobertura.futuras().stream().map(p -> convertirASocioMembresiaDTO(p, hoy)).toList(),
                        diasVencidos
                ));
            } catch (Exception e) {
                System.err.println("Error mapping row: " + java.util.Arrays.toString(row));
                e.printStackTrace();
            }
        }

        int totalPages = (int) Math.ceil((double) total / size);

        return new PageResponseDTO<>(
                content,
                page,
                size,
                total,
                totalPages);
    }

    public SociosCategorizadosDTO buscarSociosCategorizados(int page, int size, String q, String activo) {
        if (q != null && !q.trim().isEmpty()) {
            q = "%" + q.trim().toLowerCase() + "%";
        } else {
            q = null;
        }
        LocalDate hoy = CoberturaTemporal.hoy();
        long totalActivos = socioRepository.contarSociosActivosFiltrado(q, hoy);
        long totalVencidos = socioRepository.contarSociosVencidosFiltrado(q, hoy);
        long totalSinMembresia = socioRepository.contarSociosSinMembresiafiltrado(q);
        long totalFuturos = socioRepository.contarSociosExtendidos(q, "FUTUROS", hoy);
        long totalTodos = socioRepository.contarSociosTodosFiltrado(q);

        List<Socio> socios;
        long totalElements;

        if (activo == null || activo.isBlank() || "TODOS".equalsIgnoreCase(activo) || "ALL".equalsIgnoreCase(activo)) {
            socios = socioRepository.buscarSociosTodos(q, size, page * size);
            totalElements = totalTodos;
        } else if ("ACTIVOS".equalsIgnoreCase(activo) || "ACTIVO".equalsIgnoreCase(activo) || "TRUE".equalsIgnoreCase(activo)) {
            socios = socioRepository.buscarSociosActivosNative(q, size, page * size, hoy);
            totalElements = totalActivos;
        } else if ("VENCIDOS".equalsIgnoreCase(activo) || "VENCIDO".equalsIgnoreCase(activo) || "INACTIVOS".equalsIgnoreCase(activo) || "INACTIVO".equalsIgnoreCase(activo) || "FALSE".equalsIgnoreCase(activo)) {
            socios = socioRepository.buscarSociosVencidosNative(q, size, page * size, hoy);
            totalElements = totalVencidos;
        } else if ("FUTUROS".equalsIgnoreCase(activo)) {
            socios = socioRepository.buscarSociosFuturosNative(q, size, page * size, hoy);
            totalElements = totalFuturos;
        } else if ("SIN_MEMBRESIA".equalsIgnoreCase(activo) || "SIN_MEMBRESIAS".equalsIgnoreCase(activo) || "SIN-MEMBRESIA".equalsIgnoreCase(activo) || "SINMEMBRESIA".equalsIgnoreCase(activo)) {
            socios = socioRepository.buscarSociosSinMembresiaNative(q, size, page * size);
            totalElements = totalSinMembresia;
        } else {
            socios = socioRepository.buscarSociosTodos(q, size, page * size);
            totalElements = totalTodos;
        }

        List<SocioDTO> dtos = mapearSociosADTOConRutinas(socios, hoy);
        
        int totalPages = (int) Math.ceil((double) totalElements / size);
        return new SociosCategorizadosDTO(totalActivos, totalVencidos, totalSinMembresia,
                dtos, page, size, totalElements, totalPages, totalTodos, totalFuturos);
    }

    public PageResponseDTO<SocioDTO> buscarSociosActivos(String q, int page, int size) {
        if (q != null && !q.trim().isEmpty()) {
            q = "%" + q.trim().toLowerCase() + "%";
        } else {
            q = null;
        }
        LocalDate hoy = CoberturaTemporal.hoy();
        List<Socio> socios = socioRepository.buscarSociosActivosNative(q, size, page * size, hoy);
        long total = socioRepository.contarSociosActivosFiltrado(q, hoy);
        List<SocioDTO> dtos = mapearSociosADTOConRutinas(socios, hoy);
        int totalPages = (int) Math.ceil((double) total / size);
        return new PageResponseDTO<>(dtos, page, size, total, totalPages);
    }

    public PageResponseDTO<SocioDTO> buscarSociosVencidos(String q, int page, int size) {
        if (q != null && !q.trim().isEmpty()) {
            q = "%" + q.trim().toLowerCase() + "%";
        } else {
            q = null;
        }
        LocalDate hoy = CoberturaTemporal.hoy();
        List<Socio> socios = socioRepository.buscarSociosVencidosNative(q, size, page * size, hoy);
        long total = socioRepository.contarSociosVencidosFiltrado(q, hoy);
        List<SocioDTO> dtos = mapearSociosADTOConRutinas(socios, hoy);
        int totalPages = (int) Math.ceil((double) total / size);
        return new PageResponseDTO<>(dtos, page, size, total, totalPages);
    }

    public PageResponseDTO<SocioDTO> buscarSociosSinMembresia(String q, int page, int size) {
        if (q != null && !q.trim().isEmpty()) {
            q = "%" + q.trim().toLowerCase() + "%";
        } else {
            q = null;
        }
        List<Socio> socios = socioRepository.buscarSociosSinMembresiaNative(q, size, page * size);
        long total = socioRepository.contarSociosSinMembresiafiltrado(q);
        List<SocioDTO> dtos = mapearSociosADTOConRutinas(socios, CoberturaTemporal.hoy());
        int totalPages = (int) Math.ceil((double) total / size);
        return new PageResponseDTO<>(dtos, page, size, total, totalPages);
    }

    public SociosEstadisticasDTO buscarSociosEstadisticas() {
        LocalDate hoy = CoberturaTemporal.hoy();
        return new SociosEstadisticasDTO(
                socioRepository.contarSociosExtendidos(null, "ACTIVOS", hoy),
                socioRepository.contarSociosExtendidos(null, "VENCIDOS", hoy),
                socioRepository.contarSociosExtendidos(null, "SIN_MEMBRESIA", hoy),
                socioRepository.count(),
                socioRepository.contarSociosExtendidos(null, "FUTUROS", hoy)
        );
    }

    public UltimoVencimientoDTO obtenerUltimoVencimiento(String dni) {
        if (!socioRepository.existsById(dni)) {
            throw new ObjetoNoEncontradoException("socio con DNI " + dni);
        }

        LocalDate ultimoVencimientoGeneral = socioMembresiaRepository.findUltimoVencimientoGeneral(dni);
        LocalDate hoy = CoberturaTemporal.hoy();
        Vigencia cobertura = vigencia(dni, hoy);

        // Asistencias pendientes del último mes (30 días)
        Integer pendientesCount = asistenciaRepository.asistenciasPendientesUltimoMes(dni);
        java.time.Instant primeraAsistenciaPendiente = null;
        if (pendientesCount != null && pendientesCount > 0) {
            primeraAsistenciaPendiente = asistenciaRepository.fechaPrimeraAsistenciaPendienteUltimoMes(dni);
        }

        String fechaPrimeraPendienteStr = primeraAsistenciaPendiente != null
                ? CoberturaTemporal.fechaComercial(primeraAsistenciaPendiente).toString()
                : null;

        return new UltimoVencimientoDTO(
                ultimoVencimientoGeneral,
                cobertura.actual() != null,
                pendientesCount != null ? pendientesCount : 0,
                fechaPrimeraPendienteStr, cobertura.dias(), cobertura.diasContinuos(), cobertura.finContinuo(),
                cobertura.futuras().stream().map(p -> convertirASocioMembresiaDTO(p, hoy)).toList()
        );
    }
}
