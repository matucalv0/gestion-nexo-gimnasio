package com.nexo.gestion.exceptions;

public class SuperposicionCoberturaException extends RuntimeException {
    public SuperposicionCoberturaException() {
        super("El período se superpone con otra membresía. No se moverá ni se recortará otra cobertura");
    }
}
