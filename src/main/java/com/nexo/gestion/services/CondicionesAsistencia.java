package com.nexo.gestion.services;

import com.nexo.gestion.entity.SocioMembresia;
import com.nexo.gestion.entity.Membresia;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

record CondicionesAsistencia(int cupoSemanal, long diasBase, boolean deCatalogo) {
    static Optional<CondicionesAsistencia> delPlanNuevo(Membresia plan) {
        return resolver(plan.getAsistenciasPorSemana(), plan.getDuracionDias(), false);
    }
    static Optional<CondicionesAsistencia> resolver(SocioMembresia contrato) {
        if (contrato.getDuracionContratada() != null) {
            return resolver(contrato.getCupoSemanalContratado(), contrato.getDuracionContratada(), false);
        }
        var plan = contrato.getMembresia();
        var inicio = contrato.getFechaInicio();
        var fin = contrato.getFechaHasta();
        if (plan == null || inicio == null || fin == null || fin.isBefore(inicio)
                || inicio.equals(LocalDate.MIN) || fin.equals(LocalDate.MAX)) {
            return Optional.empty();
        }
        return resolver(plan.getAsistenciasPorSemana(), ChronoUnit.DAYS.between(inicio, fin) + 1, true);
    }

    private static Optional<CondicionesAsistencia> resolver(Integer semanal, long dias, boolean deCatalogo) {
        // En un plan existente (o snapshot) null y 0 significan ilimitado.
        int cupo = semanal == null ? 0 : semanal;
        if (cupo < 0 || dias <= 0) return Optional.empty();
        return Optional.of(new CondicionesAsistencia(cupo, dias, deCatalogo));
    }

    long cupoTotal() {
        if (ilimitado()) return Long.MAX_VALUE;
        return (cupoSemanal * diasBase + 6) / 7;
    }

    boolean ilimitado() {
        return cupoSemanal == 0;
    }
}
