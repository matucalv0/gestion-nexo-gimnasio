package com.nexo.gestion.exceptions;

import com.nexo.gestion.dto.ImpactoCoberturaDTO;

public class ConfirmacionCoberturaException extends RuntimeException {
    private final ImpactoCoberturaDTO impacto;

    public ConfirmacionCoberturaException(String mensaje, ImpactoCoberturaDTO impacto) {
        super(mensaje);
        this.impacto = impacto;
    }

    public ImpactoCoberturaDTO impacto() {
        return impacto;
    }
}
