package com.nexo.gestion.testguard;

import com.nexo.gestion.GestionApplication;
import com.nexo.gestion.config.DataInitializer;
import javax.sql.DataSource;
import jakarta.mail.internet.MimeMessage;
import org.springframework.context.annotation.Configuration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.autoconfigure.flyway.FlywayAutoConfiguration;
import org.springframework.boot.autoconfigure.mail.MailSenderAutoConfiguration;
import org.springframework.boot.autoconfigure.sql.init.SqlInitializationAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;

@Configuration
@EnableAutoConfiguration(exclude = {FlywayAutoConfiguration.class, MailSenderAutoConfiguration.class,
        SqlInitializationAutoConfiguration.class})
@ComponentScan(basePackages = "com.nexo.gestion", excludeFilters = {
        @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE, classes = {GestionApplication.class, DataInitializer.class}),
        @ComponentScan.Filter(type = FilterType.REGEX, pattern = "com\\.nexo\\.gestion\\.testguard\\..*")})
@EntityScan("com.nexo.gestion.entity")
@EnableJpaRepositories("com.nexo.gestion.repository")
class FullExperimentalContext {
    @Bean DataSource dataSource() { return PostgresSandbox.current().dataSource(); }

    @Bean JavaMailSender javaMailSender() {
        return new JavaMailSenderImpl() {
            @Override protected void doSend(MimeMessage[] messages, Object[] originals) throws MailException {
                throw new IllegalStateException("Experimental mail delivery is disabled");
            }
        };
    }
}
