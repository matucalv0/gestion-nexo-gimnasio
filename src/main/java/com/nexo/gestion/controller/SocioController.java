package com.nexo.gestion.controller;

import com.nexo.gestion.dto.*;
import com.nexo.gestion.services.SocioService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/socios")
public class SocioController {
    private final SocioService socioService;

    public SocioController(SocioService socioService) {
        this.socioService = socioService;
    }

    @PreAuthorize("hasRole('ADMIN')")
    @PostMapping
    public ResponseEntity<SocioDTO> altaSocio(@Valid @RequestBody SocioCreateDTO socioCreateDTO) {
        SocioDTO socio = socioService.registrarSocio(socioCreateDTO);
        return ResponseEntity.status(HttpStatus.CREATED).body(socio);
    }

    @PreAuthorize("hasAnyRole('ADMIN','EMPLEADO')")
    @GetMapping("/{dni}")
    public ResponseEntity<SocioDTO> buscarPorDni(@PathVariable String dni) {
        SocioDTO socio = socioService.buscarSocioPorDni(dni);
        return ResponseEntity.ok(socio);
    }

    @PreAuthorize("hasAnyRole('ADMIN','EMPLEADO')")
    @GetMapping("/{dni}/pagos")
    public ResponseEntity<List<PagoDTO>> buscarPagosPorDni(@PathVariable String dni) {
        List<PagoDTO> pagos = socioService.buscarPagosPorDni(dni);
        return ResponseEntity.ok(pagos);
    }

    @PreAuthorize("hasAnyRole('ADMIN','EMPLEADO')")
    @GetMapping
    public ResponseEntity<SociosCategorizadosDTO> mostrarSocios(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String activo) {
        return ResponseEntity.ok(socioService.buscarSociosCategorizados(page, size, q, activo));
    }

    @PreAuthorize("hasAnyRole('ADMIN','EMPLEADO')")
    @GetMapping("/activos")
    public ResponseEntity<PageResponseDTO<SocioDTO>> mostrarSociosActivos(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String q) {
        return ResponseEntity.ok(socioService.buscarSociosActivos(q, page, size));
    }

    @PreAuthorize("hasAnyRole('ADMIN','EMPLEADO')")
    @GetMapping("/vencidos")
    public ResponseEntity<PageResponseDTO<SocioDTO>> mostrarSociosVencidos(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String q) {
        return ResponseEntity.ok(socioService.buscarSociosVencidos(q, page, size));
    }

    @PreAuthorize("hasAnyRole('ADMIN','EMPLEADO')")
    @GetMapping("/sin-membresia")
    public ResponseEntity<PageResponseDTO<SocioDTO>> mostrarSociosSinMembresia(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String q) {
        return ResponseEntity.ok(socioService.buscarSociosSinMembresia(q, page, size));
    }

    @PreAuthorize("hasAnyRole('ADMIN','EMPLEADO')")
    @GetMapping("/estadisticas")
    public ResponseEntity<SociosEstadisticasDTO> mostrarEstadisticasSocios() {
        return ResponseEntity.ok(socioService.buscarSociosEstadisticas());
    }

    @PreAuthorize("hasAnyRole('ADMIN','EMPLEADO')")
    @GetMapping("/search")
    public ResponseEntity<List<SocioDTO>> buscarSocios(@RequestParam String q) {
        return ResponseEntity.ok(socioService.buscarSocios(q));
    }

    @PreAuthorize("hasRole('ADMIN')")
    @PatchMapping("/{dni}/baja")
    public ResponseEntity<SocioDTO> darDeBajaSocio(@PathVariable String dni) {
        SocioDTO socio = socioService.bajaSocio(dni);
        return ResponseEntity.ok(socio);
    }

    @PreAuthorize("hasAnyRole('ADMIN','EMPLEADO')")
    @PatchMapping("/{dni}")
    public ResponseEntity<SocioDTO> actualizar(@PathVariable String dni,
            @Valid @RequestBody SocioPatchDTO socioPatchDTO) {
        SocioDTO socio = socioService.patchSocio(dni, socioPatchDTO);
        return ResponseEntity.ok(socio);
    }

    @PreAuthorize("hasAnyRole('ADMIN','EMPLEADO')")
    @GetMapping("/{dni}/membresias")
    public ResponseEntity<List<SocioMembresiaDTO>> buscarMembresiasPorSocio(@PathVariable String dni) {
        List<SocioMembresiaDTO> membresias = socioService.buscarMembresiasPorSocio(dni);
        return ResponseEntity.ok(membresias);
    }


    @PreAuthorize("hasAnyRole('ADMIN','EMPLEADO')")
    @PostMapping("/{dni}/asistencias")
    public ResponseEntity<AsistenciaSocioIdDTO> asistenciaSocio(@PathVariable String dni) {
        AsistenciaSocioIdDTO asistencia = socioService.registrarAsistencia(dni);
        return ResponseEntity.ok(asistencia);
    }

    @PreAuthorize("hasAnyRole('ADMIN','EMPLEADO')")
    @GetMapping("/{dni}/asistencias-disponibles")
    public ResponseEntity<AsistenciasDisponiblesDTO> asistenciasDisponibles(@PathVariable String dni) {
        return ResponseEntity.ok(new AsistenciasDisponiblesDTO(
                socioService.asistenciasDisponibles(dni)));
    }

    @PreAuthorize("hasAnyRole('ADMIN','EMPLEADO')")
    @GetMapping("/{dni}/membresia-vigente")
    public ResponseEntity<MembresiaVigenteDTO> membresiaVigente(@PathVariable String dni) {
        MembresiaVigenteDTO membresia = socioService.membresiaVigenteSocio(dni);
        return ResponseEntity.ok(membresia);
    }

    // Ruta canónica REST
    @PreAuthorize("hasAnyRole('ADMIN','EMPLEADO')")
    @GetMapping("/{dni}/dias-vencimiento")
    public ResponseEntity<Integer> diasVencimientoMembresiaVigente(@PathVariable String dni) {
        return ResponseEntity.ok(socioService.diasParaVencimientoMembresiaVigente(dni));
    }


    // Ruta canónica REST
    @PreAuthorize("hasAnyRole('ADMIN','EMPLEADO')")
    @GetMapping("/{dni}/activo-mes")
    public ResponseEntity<Boolean> socioActivoMes(@PathVariable String dni) {
        return ResponseEntity.ok(socioService.socioActivoMes(dni));
    }


    @PreAuthorize("hasAnyRole('ADMIN','EMPLEADO')")
    @PostMapping("/activo-mes-listado")
    public ResponseEntity<Map<String, Boolean>> sociosActivosEnElMes(@RequestBody List<String> dnis) {
        return ResponseEntity.ok(socioService.listadoSociosActivosEnELMes(dnis));
    }

    @PreAuthorize("hasAnyRole('ADMIN','EMPLEADO')")
    @GetMapping("/inactivos")
    public ResponseEntity<List<SocioInactivoDTO>> sociosInactivos(
            @RequestParam(value = "dias", defaultValue = "7") Integer dias) {
        return ResponseEntity.ok(socioService.obtenerSociosInactivos(dias));
    }

    @PreAuthorize("hasAnyRole('ADMIN','EMPLEADO')")
    @GetMapping("/{dni}/rutina-activa")
    public ResponseEntity<RutinaDTO> obtenerRutinaActivaDeSocio(@PathVariable String dni) {
        RutinaDTO rutina = socioService.obtenerRutinaActivaDeSocio(dni);
        if (rutina == null) {
            return ResponseEntity.noContent().build();
        }
        return ResponseEntity.ok(rutina);
    }

    @PreAuthorize("hasAnyRole('ADMIN','EMPLEADO')")
    @GetMapping("/listado-extendido")
    public ResponseEntity<PageResponseDTO<SocioListadoDTO>> mostrarSociosExtendido(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String activo) {
        return ResponseEntity.ok(socioService.buscarSociosExtendidos(page, size, q, activo));
    }

    @PreAuthorize("hasAnyRole('ADMIN','EMPLEADO')")
    @GetMapping("/{dni}/ultimo-vencimiento")
    public ResponseEntity<UltimoVencimientoDTO> ultimoVencimiento(@PathVariable String dni) {
        UltimoVencimientoDTO resultado = socioService.obtenerUltimoVencimiento(dni);
        return ResponseEntity.ok(resultado);
    }
}
