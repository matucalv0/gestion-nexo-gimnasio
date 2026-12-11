package com.nexo.gestion.services;

import com.nexo.gestion.controller.NotificacionController;
import com.nexo.gestion.entity.Socio;
import com.nexo.gestion.entity.SocioMembresia;
import com.nexo.gestion.exceptions.GlobalExceptionHandler;
import com.nexo.gestion.repository.SocioMembresiaRepository;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class MembresiaNotificacionConcurrenciaTest {
    private final SocioMembresiaRepository repo = mock(SocioMembresiaRepository.class);
    private final EmailService correo = mock(EmailService.class);
    private final MembresiaNotificacionJob job = new MembresiaNotificacionJob(repo, correo,
            new com.nexo.gestion.domain.RelojComercial(java.time.Clock.systemUTC()));

    @Test
    void manualRechazadoDuranteSegundaFaseNoConsultaNiEnvia() throws Exception {
        var enConsultaDeVencidas = new CountDownLatch(1);
        var terminarConsulta = new CountDownLatch(1);
        var candidato = contrato();
        when(repo.findMembresiasPorVencerEnFecha(any())).thenReturn(List.of(), List.of(candidato));
        when(repo.findMembresiasVencidasEnFecha(any(), any())).thenAnswer(invocacion -> {
            enConsultaDeVencidas.countDown();
            assertTrue(terminarConsulta.await(10, TimeUnit.SECONDS));
            return List.of();
        });
        when(correo.enviarMailHtml(anyString(), anyString(), isNull())).thenReturn(true);
        var mvc = MockMvcBuilders.standaloneSetup(new NotificacionController(correo, job,
                        new com.nexo.gestion.domain.RelojComercial(java.time.Clock.systemUTC())))
                .setControllerAdvice(new GlobalExceptionHandler()).build();

        var executor = Executors.newSingleThreadExecutor();
        try {
            var cron = executor.submit(job::ejecutarNotificacionesDiarias);
            try {
                assertTrue(enConsultaDeVencidas.await(10, TimeUnit.SECONDS));
                mvc.perform(post("/notificaciones/ejecutar-cron")).andExpect(status().isConflict());
                verify(repo, times(1)).findMembresiasPorVencerEnFecha(any());
                verifyNoInteractions(correo);
                assertThrows(IllegalStateException.class, () ->
                        job.ejecutarCorridaDiaria(() -> fail("Una corrida rechazada no debe leer la fecha")));
            } finally {
                terminarConsulta.countDown();
            }
            cron.get(10, TimeUnit.SECONDS);
            mvc.perform(post("/notificaciones/ejecutar-cron")).andExpect(status().isOk())
                    .andExpect(jsonPath("$.enviadosPorVencer3Dias").value(1));
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void corridaRezagadaNoBorraLosExitosDeLaFechaPosterior() {
        LocalDate hoy = LocalDate.of(2026, 12, 6);
        var candidato = contrato();
        when(repo.findMembresiasVencidasEnFecha(hoy.minusDays(1), hoy)).thenReturn(List.of(candidato));
        when(correo.enviarMailHtml(anyString(), anyString(), isNull())).thenReturn(true);

        assertEquals(1, job.ejecutarCorridaDiaria(() -> hoy).enviadosVencidos());
        assertEquals(0, job.ejecutarCorridaDiaria(() -> hoy.minusDays(1)).enviadosVencidos());
        assertEquals(0, job.ejecutarCorridaDiaria(() -> hoy).enviadosVencidos());
        verify(repo, never()).findMembresiasVencidasEnFecha(hoy.minusDays(2), hoy.minusDays(1));
        verify(correo, times(1)).enviarMailHtml(anyString(), anyString(), isNull());
    }

    @Test
    void liberaLaCorridaTrasExcepcionYConservaLosEnviosDeLaPrimeraFase() {
        LocalDate hoy = LocalDate.of(2026, 12, 6);
        var candidato = contrato();
        when(repo.findMembresiasPorVencerEnFecha(hoy.plusDays(3))).thenReturn(List.of(candidato));
        when(repo.findMembresiasVencidasEnFecha(hoy.minusDays(1), hoy))
                .thenThrow(new IllegalStateException("Consulta interrumpida"))
                .thenReturn(List.of(candidato));
        when(correo.enviarMailHtml(anyString(), anyString(), isNull())).thenReturn(true);

        assertThrows(IllegalStateException.class, () -> job.ejecutarCorridaDiaria(() -> hoy));
        var reintento = job.ejecutarCorridaDiaria(() -> hoy);
        assertEquals(0, reintento.enviadosPorVencer());
        assertEquals(1, reintento.enviadosVencidos());
        verify(correo, times(2)).enviarMailHtml(anyString(), anyString(), isNull());
    }

    private static SocioMembresia contrato() {
        var socio = mock(Socio.class);
        when(socio.getDni()).thenReturn("81000001");
        when(socio.getIdentidadCobertura()).thenReturn(1L);
        when(socio.getEmail()).thenReturn("socio@example.invalid");
        var contrato = mock(SocioMembresia.class);
        when(contrato.getSocio()).thenReturn(socio);
        return contrato;
    }
}
