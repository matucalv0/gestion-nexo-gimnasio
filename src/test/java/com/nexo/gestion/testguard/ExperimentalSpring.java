package com.nexo.gestion.testguard;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.config.DelegatingApplicationContextInitializer;
import org.springframework.boot.context.config.DelegatingApplicationListener;

/** Removes property-selected Spring extensions before SpringApplication.run. */
final class ExperimentalSpring extends SpringApplication {
    ExperimentalSpring(Class<?>... sources) {
        super(sources);
        setInitializers(getInitializers().stream()
                .filter(i -> !(i instanceof DelegatingApplicationContextInitializer)).toList());
        setListeners(getListeners().stream()
                .filter(l -> !(l instanceof DelegatingApplicationListener)).toList());
    }
}
