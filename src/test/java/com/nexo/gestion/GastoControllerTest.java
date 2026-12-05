package com.nexo.gestion;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexo.gestion.dto.GastoDTO;
import com.nexo.gestion.entity.CategoriaGasto;
import com.nexo.gestion.services.GastoService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
public class GastoControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private GastoService gastoService;

    // ==================== SEGURIDAD ====================

    @Test
    public void altaGasto_sinAuth_retorna401() throws Exception {
        mockMvc.perform(post("/gastos")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}")
                        .with(csrf()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    public void mostrarGastos_sinAuth_retorna401() throws Exception {
        mockMvc.perform(get("/gastos"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    public void eliminarGasto_sinAuth_retorna401() throws Exception {
        mockMvc.perform(delete("/gastos/1")
                        .with(csrf()))
                .andExpect(status().isUnauthorized());
    }

    // ==================== POST /gastos ====================

    @Test
    @WithMockUser(roles = "ADMIN")
    public void altaGasto_conAdmin_datosValidos_retorna201YGastoDTO() throws Exception {
        GastoDTO requestDto = new GastoDTO(
                null,
                null,
                new BigDecimal("12000"),
                CategoriaGasto.INSUMOS,
                "Proveedor Limpieza",
                1,
                "key-uuid-123"
        );

        GastoDTO responseDto = new GastoDTO(
                100,
                LocalDateTime.now(),
                new BigDecimal("12000"),
                CategoriaGasto.INSUMOS,
                "Proveedor Limpieza",
                1,
                "key-uuid-123"
        );

        when(gastoService.registrarGasto(any(GastoDTO.class))).thenReturn(responseDto);

        mockMvc.perform(post("/gastos")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(requestDto))
                        .with(csrf()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.idGasto").value(100))
                .andExpect(jsonPath("$.monto").value(12000))
                .andExpect(jsonPath("$.categoria").value("INSUMOS"))
                .andExpect(jsonPath("$.proveedor").value("Proveedor Limpieza"))
                .andExpect(jsonPath("$.idempotencyKey").value("key-uuid-123"));
    }

    @Test
    @WithMockUser(roles = "EMPLEADO")
    public void altaGasto_conEmpleado_datosValidos_retorna201() throws Exception {
        GastoDTO requestDto = new GastoDTO(
                null,
                null,
                new BigDecimal("5000"),
                CategoriaGasto.SERVICIOS,
                "Proveedor Electricidad",
                2,
                null
        );

        GastoDTO responseDto = new GastoDTO(
                101,
                LocalDateTime.now(),
                new BigDecimal("5000"),
                CategoriaGasto.SERVICIOS,
                "Proveedor Electricidad",
                2,
                null
        );

        when(gastoService.registrarGasto(any(GastoDTO.class))).thenReturn(responseDto);

        mockMvc.perform(post("/gastos")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(requestDto))
                        .with(csrf()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.idGasto").value(101));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    public void altaGasto_montoCero_retorna400() throws Exception {
        GastoDTO dto = new GastoDTO(
                null,
                null,
                BigDecimal.ZERO,
                CategoriaGasto.INSUMOS,
                "Proveedor",
                1,
                null
        );

        mockMvc.perform(post("/gastos")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(dto))
                        .with(csrf()))
                .andExpect(status().isBadRequest());
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    public void altaGasto_montoNegativo_retorna400() throws Exception {
        GastoDTO dto = new GastoDTO(
                null,
                null,
                new BigDecimal("-500"),
                CategoriaGasto.INSUMOS,
                "Proveedor",
                1,
                null
        );

        mockMvc.perform(post("/gastos")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(dto))
                        .with(csrf()))
                .andExpect(status().isBadRequest());
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    public void altaGasto_sinCategoria_retorna400() throws Exception {
        String json = """
            {
                "monto": 1000,
                "categoria": null,
                "proveedor": "Proveedor Test",
                "idMedioPago": 1
            }
        """;

        mockMvc.perform(post("/gastos")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json)
                        .with(csrf()))
                .andExpect(status().isBadRequest());
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    public void altaGasto_proveedorVacio_retorna400() throws Exception {
        String json = """
            {
                "monto": 1000,
                "categoria": "SERVICIOS",
                "proveedor": "  ",
                "idMedioPago": 1
            }
        """;

        mockMvc.perform(post("/gastos")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json)
                        .with(csrf()))
                .andExpect(status().isBadRequest());
    }

    // ==================== GET /gastos ====================

    @Test
    @WithMockUser(roles = "ADMIN")
    public void mostrarGastos_conAdmin_retorna200YLista() throws Exception {
        GastoDTO g1 = new GastoDTO(1, LocalDateTime.now(), new BigDecimal("1000"), CategoriaGasto.ALQUILER, "Inmobiliaria", 1, null);
        GastoDTO g2 = new GastoDTO(2, LocalDateTime.now(), new BigDecimal("2000"), CategoriaGasto.SUELDOS, "Profesor", 1, null);

        when(gastoService.buscarGastos()).thenReturn(List.of(g1, g2));

        mockMvc.perform(get("/gastos"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].idGasto").value(1))
                .andExpect(jsonPath("$[0].monto").value(1000))
                .andExpect(jsonPath("$[1].idGasto").value(2));
    }

    // ==================== DELETE /gastos/{id} ====================

    @Test
    @WithMockUser(roles = "ADMIN")
    public void eliminarGasto_conAdmin_retorna204NoContent() throws Exception {
        doNothing().when(gastoService).eliminarGasto(10);

        mockMvc.perform(delete("/gastos/10")
                        .with(csrf()))
                .andExpect(status().isNoContent());
    }

    @Test
    @WithMockUser(roles = "EMPLEADO")
    public void eliminarGasto_conEmpleado_retorna204NoContent() throws Exception {
        doNothing().when(gastoService).eliminarGasto(10);

        mockMvc.perform(delete("/gastos/10")
                        .with(csrf()))
                .andExpect(status().isNoContent());
    }
}
