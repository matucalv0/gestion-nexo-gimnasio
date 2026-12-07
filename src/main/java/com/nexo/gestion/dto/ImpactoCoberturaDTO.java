package com.nexo.gestion.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public record ImpactoCoberturaDTO(LocalDate inicio, LocalDate fin, List<Cambio> cambios, String token,
                                 String plan, BigDecimal monto, Integer pendientesAtribuibles,
                                 BigDecimal precioCatalogoMembresia, List<BigDecimal> preciosCotizados) {
    public ImpactoCoberturaDTO(LocalDate inicio, LocalDate fin, List<Cambio> cambios, String token,
                              String plan, BigDecimal monto, Integer pendientesAtribuibles, BigDecimal precioCatalogoMembresia) {
        this(inicio, fin, cambios, token, plan, monto, pendientesAtribuibles, precioCatalogoMembresia, null);
    }
    public ImpactoCoberturaDTO(LocalDate inicio, LocalDate fin, List<Cambio> cambios, String token,
                              String plan, BigDecimal monto, Integer pendientesAtribuibles) {
        this(inicio, fin, cambios, token, plan, monto, pendientesAtribuibles, null);
    }
    public ImpactoCoberturaDTO(LocalDate inicio, LocalDate fin, List<Cambio> cambios, String token,
                              String plan, BigDecimal monto) {
        this(inicio, fin, cambios, token, plan, monto, null);
    }
    public ImpactoCoberturaDTO(LocalDate inicio, LocalDate fin, List<Cambio> cambios, String token) {
        this(inicio, fin, cambios, token, null, null);
    }

    public record Cambio(Integer idContrato, String operacion, LocalDate inicioAnterior,
                         LocalDate finAnterior, LocalDate nuevoInicio, LocalDate nuevoFin,
                         boolean activo, long diasPerdidos, String plan) {
        public Cambio(Integer idContrato, String operacion, LocalDate inicioAnterior,
                      LocalDate finAnterior, LocalDate nuevoInicio, LocalDate nuevoFin,
                      boolean activo, long diasPerdidos) {
            this(idContrato, operacion, inicioAnterior, finAnterior, nuevoInicio, nuevoFin, activo, diasPerdidos, null);
        }
    }
}
