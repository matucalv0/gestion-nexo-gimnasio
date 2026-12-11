package com.nexo.gestion.config;

import com.nexo.gestion.domain.CoberturaTemporal;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

@Configuration
public class RelojConfig {

    /**
     * Reloj base en la zona comercial. No se usa la zona por defecto de la JVM.
     */
    @Bean
    public Clock relojNexo() {
        return Clock.system(CoberturaTemporal.ZONA_COMERCIAL);
    }
}
