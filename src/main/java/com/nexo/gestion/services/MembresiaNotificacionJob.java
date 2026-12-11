package com.nexo.gestion.services;

import com.nexo.gestion.domain.RelojComercial;
import com.nexo.gestion.entity.Membresia;
import com.nexo.gestion.entity.Socio;
import com.nexo.gestion.entity.SocioMembresia;
import com.nexo.gestion.repository.SocioMembresiaRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

@Service
public class MembresiaNotificacionJob {

    private static final Logger log = LoggerFactory.getLogger(MembresiaNotificacionJob.class);

    private final SocioMembresiaRepository socioMembresiaRepository;
    private final EmailService emailService;
    private final RelojComercial reloj;
    private final AtomicBoolean enCurso = new AtomicBoolean();
    private final Set<String> avisosPorVencer = new HashSet<>();
    private final Set<String> avisosVencidos = new HashSet<>();
    private LocalDate ultimaFecha;

    public MembresiaNotificacionJob(SocioMembresiaRepository socioMembresiaRepository, EmailService emailService,
                                    RelojComercial reloj) {
        this.socioMembresiaRepository = socioMembresiaRepository;
        this.emailService = emailService;
        this.reloj = reloj;
    }

    /**
     * Cron programado para ejecutarse todos los días a las 09:00 AM.
     * Revisa membresías por vencer en 3 días y membresías que vencieron ayer.
     */
    @Scheduled(cron = "${cron.membresia.notificacion:0 0 9 * * *}", zone = "America/Argentina/Buenos_Aires")
    @Transactional(readOnly = true)
    public void ejecutarNotificacionesDiarias() {
        log.info("=== [CRON] Iniciando proceso diario de notificaciones de membresías ===");
        var resultado = ejecutarCorridaDiaria();

        log.info("=== [CRON] Finalizado proceso de notificaciones. Enviados por vencer (3 días): {}, Enviados vencidas: {} ===",
                resultado.enviadosPorVencer(), resultado.enviadosVencidos());
    }

    public record ResultadoCorrida(LocalDate fecha, int enviadosPorVencer, int enviadosVencidos) {}

    public ResultadoCorrida ejecutarCorridaDiaria() {
        return ejecutarCorridaDiaria(reloj::hoy);
    }

    ResultadoCorrida ejecutarCorridaDiaria(Supplier<LocalDate> fechaComercial) {
        if (!enCurso.compareAndSet(false, true)) {
            throw new IllegalStateException("Ya se están procesando las notificaciones. Revisá el resultado antes de volver a ejecutar.");
        }
        try {
            LocalDate hoy = fechaComercial.get();
            if (ultimaFecha != null && hoy.isBefore(ultimaFecha)) {
                return new ResultadoCorrida(hoy, 0, 0);
            }
            if (!hoy.equals(ultimaFecha)) {
                avisosPorVencer.clear();
                avisosVencidos.clear();
                ultimaFecha = hoy;
            }
            return new ResultadoCorrida(hoy, enviarAvisosPorVencer(hoy), enviarAvisosVencidos(hoy));
        } finally {
            enCurso.set(false);
        }
    }

    private int enviarAvisosPorVencer(LocalDate hoy) {
        LocalDate fechaObjetivo = hoy.plusDays(3);
        List<SocioMembresia> porVencer = socioMembresiaRepository.findMembresiasPorVencerEnFecha(fechaObjetivo);

        log.info("Se encontraron {} membresía(s) que vencen el {} (en 3 días)", porVencer.size(), fechaObjetivo);

        int enviados = 0;

        for (SocioMembresia sm : porVencer) {
            Socio socio = sm.getSocio();
            if (socio == null || socio.getDni() == null) {
                continue;
            }

            // Evitar enviar múltiples correos al mismo socio si tuviera duplicados
            String identidad = identidad(socio);
            if (avisosPorVencer.contains(identidad)) {
                continue;
            }

            String email = socio.getEmail();
            Membresia membresia = sm.getMembresia();
            String nombreMembresia = (membresia != null) ? membresia.getNombre() : "Plan de Entrenamiento";

            try {
                String asunto = "¡Tu membresía en NEXO vence pronto! (en 3 días)";
                String html = emailService.construirPlantillaPorVencer(socio.getNombre(), nombreMembresia, sm.getFechaHasta());

                boolean ok = emailService.enviarMailHtml(email, asunto, html);
                if (ok) {
                    enviados++;
                    avisosPorVencer.add(identidad);
                }
            } catch (Exception e) {
                log.error("Error al procesar notificación de vencimiento próximo para socio DNI {}: {}", 
                        socio.getDni(), e.getMessage());
            }
        }

        return enviados;
    }

    private int enviarAvisosVencidos(LocalDate hoy) {
        LocalDate fechaVencida = hoy.minusDays(1);
        List<SocioMembresia> vencidas = socioMembresiaRepository.findMembresiasVencidasEnFecha(fechaVencida, hoy);

        log.info("Se encontraron {} membresía(s) vencidas el {}", vencidas.size(), fechaVencida);

        int enviados = 0;

        for (SocioMembresia sm : vencidas) {
            Socio socio = sm.getSocio();
            if (socio == null || socio.getDni() == null) {
                continue;
            }

            // Evitar enviar múltiples correos al mismo socio
            String identidad = identidad(socio);
            if (avisosVencidos.contains(identidad)) {
                continue;
            }

            String email = socio.getEmail();
            Membresia membresia = sm.getMembresia();
            String nombreMembresia = (membresia != null) ? membresia.getNombre() : "Plan de Entrenamiento";

            try {
                String asunto = "Tu membresía en NEXO ha finalizado";
                String html = emailService.construirPlantillaVencida(socio.getNombre(), nombreMembresia, sm.getFechaHasta());

                boolean ok = emailService.enviarMailHtml(email, asunto, html);
                if (ok) {
                    enviados++;
                    avisosVencidos.add(identidad);
                }
            } catch (Exception e) {
                log.error("Error al procesar notificación de membresía vencida para socio DNI {}: {}", 
                        socio.getDni(), e.getMessage());
            }
        }

        return enviados;
    }

    private static String identidad(Socio socio) {
        return socio.getIdentidadCobertura() == null ? "dni:" + socio.getDni() : "id:" + socio.getIdentidadCobertura();
    }

}
