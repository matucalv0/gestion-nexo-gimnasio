package com.nexo.gestion.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;

public record CorreccionCoberturaDTO(int idPago, String plan, LocalDate inicioAnterior, LocalDate finAnterior,
                                    LocalDate inicioNuevo, LocalDate finNuevo, int duracionDias,
                                    ReprogramacionDTO.Cupo cupo, int pendientesAtribuibles,
                                    BigDecimal cobroAdicional, String token) {
    public record Solicitud(@NotNull LocalDate inicio, @NotBlank @Size(max = 500) String motivo,
                           @Pattern(regexp = "[a-f0-9]{64}") String token) {
        public Solicitud {
            if (motivo != null) motivo = motivo.strip();
        }
    }
}
