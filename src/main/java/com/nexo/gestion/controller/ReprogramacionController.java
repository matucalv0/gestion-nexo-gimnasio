package com.nexo.gestion.controller;

import com.nexo.gestion.dto.ReprogramacionDTO;
import com.nexo.gestion.services.ReprogramacionService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/socios/{dni}/membresias/{idSm}/reprogramacion")
@PreAuthorize("hasRole('ADMIN')")
public class ReprogramacionController {
    private final ReprogramacionService reprogramacion;

    public ReprogramacionController(ReprogramacionService reprogramacion) {
        this.reprogramacion = reprogramacion;
    }

    @GetMapping("/vista-previa")
    public ReprogramacionDTO vistaPrevia(@PathVariable String dni, @PathVariable int idSm) {
        return reprogramacion.vistaPrevia(dni, idSm);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void confirmar(@PathVariable String dni, @PathVariable int idSm,
                          @Valid @RequestBody ReprogramacionDTO.Confirmacion confirmacion) {
        reprogramacion.confirmar(dni, idSm, confirmacion.token());
    }
}
