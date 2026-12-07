package com.nexo.gestion.controller;

import com.nexo.gestion.dto.CorreccionCoberturaDTO;
import com.nexo.gestion.services.ReprogramacionService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/socios/{dni}/membresias/{idSm}/correccion-cobertura")
@PreAuthorize("hasRole('ADMIN')")
public class CorreccionCoberturaController {
    private final ReprogramacionService reprogramacion;

    public CorreccionCoberturaController(ReprogramacionService reprogramacion) {
        this.reprogramacion = reprogramacion;
    }

    @PostMapping("/vista-previa")
    public CorreccionCoberturaDTO vistaPrevia(@PathVariable String dni, @PathVariable int idSm,
                                            @Valid @RequestBody CorreccionCoberturaDTO.Solicitud solicitud) {
        return reprogramacion.vistaCorreccion(dni, idSm, solicitud);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void confirmar(@PathVariable String dni, @PathVariable int idSm,
                          @Valid @RequestBody CorreccionCoberturaDTO.Solicitud solicitud) {
        reprogramacion.confirmarCorreccion(dni, idSm, solicitud);
    }
}
