package com.nexo.gestion.testguard;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.boot.context.event.ApplicationPreparedEvent;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;

/**
 * Only the dedicated minimal experimental context may start, and only while
 * its owning sandbox is active on the current thread.
 */
public final class BlockIntegrationEnvironment implements EnvironmentPostProcessor, Ordered {
    public static final String MESSAGE =
            "Nexo integration tests are blocked: no verified experimental bootstrap exists";

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        var sandbox = PostgresSandbox.current();
        Class<?> authorized = application.getAllSources().equals(java.util.Set.of(FullExperimentalContext.class))
                ? FullExperimentalContext.class : MinimalExperimentalContext.class;
        if (sandbox == null || !(application instanceof ExperimentalSpring)
                || !application.getAllSources().equals(java.util.Set.of(authorized))) {
            throw new IllegalStateException(MESSAGE);
        }
        for (String property : java.util.List.of("context.initializer.classes", "context.listener.classes")) {
            if (environment.containsProperty(property)) {
                throw new IllegalStateException("External Spring extension is prohibited: " + property);
            }
        }
        application.setInitializers(application.getInitializers().stream()
                .filter(initializer -> !(initializer instanceof org.springframework.boot.context.config.DelegatingApplicationContextInitializer))
                .toList());
        application.setListeners(application.getListeners().stream()
                .filter(listener -> !(listener instanceof org.springframework.boot.context.config.DelegatingApplicationListener))
                .toList());
        sandbox.verifyEnvironment(environment);
        application.addInitializers(new org.springframework.context.ApplicationContextInitializer<org.springframework.context.ConfigurableApplicationContext>() {
            @Override
            public void initialize(org.springframework.context.ConfigurableApplicationContext context) {
                if (!application.getAllSources().equals(java.util.Set.of(authorized))) {
                    throw new IllegalStateException("Experimental Spring sources changed");
                }
            }
        });
        application.addListeners((org.springframework.context.ApplicationListener<ApplicationPreparedEvent>) event -> {
            if (!event.getSpringApplication().getAllSources().equals(
                    java.util.Set.of(authorized))) {
                throw new IllegalStateException("Experimental Spring sources changed");
            }
            var permitted = java.util.Map.of(
                    authorized == FullExperimentalContext.class ? "fullExperimentalContext" : "minimalExperimentalContext",
                    authorized.getName(),
                    "org.springframework.context.annotation.internalConfigurationAnnotationProcessor",
                    "org.springframework.context.annotation.ConfigurationClassPostProcessor",
                    "org.springframework.context.annotation.internalAutowiredAnnotationProcessor",
                    "org.springframework.beans.factory.annotation.AutowiredAnnotationBeanPostProcessor",
                    "org.springframework.context.annotation.internalCommonAnnotationProcessor",
                    "org.springframework.context.annotation.CommonAnnotationBeanPostProcessor",
                    "org.springframework.context.annotation.internalPersistenceAnnotationProcessor",
                    "org.springframework.orm.jpa.support.PersistenceAnnotationBeanPostProcessor",
                    "org.springframework.context.event.internalEventListenerProcessor",
                    "org.springframework.context.event.EventListenerMethodProcessor",
                    "org.springframework.context.event.internalEventListenerFactory",
                    "org.springframework.context.event.DefaultEventListenerFactory");
            for (String name : event.getApplicationContext().getBeanDefinitionNames()) {
                var definition = event.getApplicationContext().getBeanFactory().getBeanDefinition(name);
                String beanClass = definition.getBeanClassName();
                if (!java.util.Objects.equals(permitted.get(name), beanClass) || !permitted.containsKey(name)) {
                    throw new IllegalStateException("Unauthorized experimental bean definition: " + name + " (" + beanClass + ")");
                }
            }
        });
    }

    @Override
    public int getOrder() {
        return org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor.ORDER + 1;
    }
}
