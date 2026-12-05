package com.nexo.gestion;

import com.nexo.gestion.dto.GastoDTO;
import com.nexo.gestion.entity.CategoriaGasto;
import com.nexo.gestion.exceptions.ObjetoNoEncontradoException;
import com.nexo.gestion.services.GastoService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.Rollback;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
public class GastoServiceTest {

    @Autowired
    private GastoService gastoService;

    @Autowired
    private com.nexo.gestion.services.MedioPagoService medioPagoService;

    @Test
    @Transactional
    @Rollback
    public void registrarGasto_conDatosValidos_guardaCorrectamente() {
        var medioPago = medioPagoService.registrarMedioPago(
                new com.nexo.gestion.dto.MedioPagoDTO("Efectivo Test Gasto"));

        GastoDTO dto = new GastoDTO(null, new BigDecimal("15000"),
                CategoriaGasto.SERVICIOS, "Proveedor Test", medioPago.idMedioPago());

        GastoDTO guardado = gastoService.registrarGasto(dto);

        assertNotNull(guardado.fecha());
        assertEquals(new BigDecimal("15000"), guardado.monto());
        assertEquals(CategoriaGasto.SERVICIOS, guardado.categoria());
        assertEquals("Proveedor Test", guardado.proveedor());
    }

    @Test
    @Transactional
    @Rollback
    public void registrarGasto_sinMedioPago_lanzaExcepcion() {
        GastoDTO dto = new GastoDTO(null, new BigDecimal("15000"),
                CategoriaGasto.SERVICIOS, "Proveedor", null);

        assertThrows(ObjetoNoEncontradoException.class, () ->
                gastoService.registrarGasto(dto));
    }

    @Test
    @Transactional
    @Rollback
    public void registrarGasto_conMedioPagoInexistente_lanzaExcepcion() {
        GastoDTO dto = new GastoDTO(null, new BigDecimal("15000"),
                CategoriaGasto.SERVICIOS, "Proveedor", 99999);

        assertThrows(ObjetoNoEncontradoException.class, () ->
                gastoService.registrarGasto(dto));
    }

    @Test
    @Transactional
    @Rollback
    public void eliminarGasto_inexistente_lanzaExcepcion() {
        assertThrows(ObjetoNoEncontradoException.class, () ->
                gastoService.eliminarGasto(99999));
    }

    @Test
    @Transactional
    @Rollback
    public void buscarGastos_retornaListaVaciaOConDatos() {
        var gastos = gastoService.buscarGastos();
        assertNotNull(gastos);
    }

    @Test
    @Transactional
    @Rollback
    public void registrarGasto_conIdempotencyKey_retornaGastoExistenteYNoDuplica() {
        var medioPago = medioPagoService.registrarMedioPago(
                new com.nexo.gestion.dto.MedioPagoDTO("Efectivo Test Idempotencia Gasto"));

        String key = "test-gasto-key-" + java.util.UUID.randomUUID();
        GastoDTO primerIntento = new GastoDTO(
                null,
                null,
                new BigDecimal("25000"),
                CategoriaGasto.INSUMOS,
                "Proveedor Concurrente",
                medioPago.idMedioPago(),
                key
        );

        GastoDTO primero = gastoService.registrarGasto(primerIntento);
        assertNotNull(primero.idGasto());
        assertEquals(key, primero.idempotencyKey());

        // Segundo intento con la misma clave (simulando doble click del frontend)
        GastoDTO segundoIntento = new GastoDTO(
                null,
                null,
                new BigDecimal("99999"), // distinto monto en el body, pero misma key
                CategoriaGasto.ALQUILER,
                "Otro Proveedor",
                medioPago.idMedioPago(),
                key
        );

        GastoDTO segundo = gastoService.registrarGasto(segundoIntento);

        // Debe retornar el gasto original sin mutarlo ni duplicarlo
        assertEquals(primero.idGasto(), segundo.idGasto());
        assertEquals(new BigDecimal("25000"), segundo.monto());
        assertEquals(CategoriaGasto.INSUMOS, segundo.categoria());
    }

    @Test
    @Transactional
    @Rollback
    public void registrarGasto_conFechaRetroactiva_respetaFecha() {
        var medioPago = medioPagoService.registrarMedioPago(
                new com.nexo.gestion.dto.MedioPagoDTO("Transferencia Test Fecha"));

        java.time.LocalDateTime fechaPasada = java.time.LocalDateTime.of(2025, 5, 10, 14, 30);
        GastoDTO dto = new GastoDTO(
                null,
                fechaPasada,
                new BigDecimal("8500"),
                CategoriaGasto.SERVICIOS,
                "Luz Retroactiva",
                medioPago.idMedioPago(),
                null
        );

        GastoDTO guardado = gastoService.registrarGasto(dto);
        assertEquals(fechaPasada, guardado.fecha());
    }

    @Test
    @Transactional
    @Rollback
    public void eliminarGasto_existente_marcaComoInactivo() {
        var medioPago = medioPagoService.registrarMedioPago(
                new com.nexo.gestion.dto.MedioPagoDTO("Efectivo Test Delete"));

        GastoDTO guardado = gastoService.registrarGasto(new GastoDTO(
                null, new BigDecimal("5000"), CategoriaGasto.INSUMOS, "Baja Test", medioPago.idMedioPago()));

        assertNotNull(guardado.idGasto());

        gastoService.eliminarGasto(guardado.idGasto());

        boolean sigueActivo = gastoService.buscarGastos().stream()
                .anyMatch(g -> guardado.idGasto().equals(g.idGasto()));
        assertFalse(sigueActivo);
    }
}
