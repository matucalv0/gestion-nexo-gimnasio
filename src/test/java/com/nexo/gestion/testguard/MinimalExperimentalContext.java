package com.nexo.gestion.testguard;

import javax.sql.DataSource;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.context.annotation.Bean;

/** No component scan, auto-configuration, Flyway, scheduling or mail. */
@SpringBootConfiguration
class MinimalExperimentalContext {
    @Bean
    DataSource dataSource() {
        PostgresSandbox sandbox = PostgresSandbox.current();
        if (sandbox == null) {
            throw new IllegalStateException("Missing experimental sandbox");
        }
        return sandbox.dataSource();
    }
}
