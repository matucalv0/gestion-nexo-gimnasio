package com.nexo.gestion.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;

import java.time.LocalDate;
import java.util.List;

public record SocioDTO(
                @NotBlank String dni,
                @NotBlank String nombre,
                String telefono,
                @Email String email,
                LocalDate fechaNacimiento,
                boolean activo,
                Integer diasRestantes,
                Integer diasVencidos,
                LocalDate fechaVencimientoMembresia,
                LocalDate ultimaMembresiaVencimiento,
                boolean tieneMembresiaVigente,
                String nombreMembresia,
                RutinaDTO rutinaActiva,
                Integer diasCoberturaContinua,
                LocalDate finCoberturaContinua,
                List<SocioMembresiaDTO> contratacionesFuturas,
                Integer version,
                String identidadCobertura,
                Integer idMembresiaVigente,
                List<Integer> idsExtensionesCoberturaContinua,
                List<Integer> idsFuturasIndependientes) {
    public SocioDTO(String dni, String nombre, String telefono, String email, LocalDate fechaNacimiento,
                    boolean activo, Integer diasRestantes, Integer diasVencidos, LocalDate fechaVencimientoMembresia,
                    LocalDate ultimaMembresiaVencimiento, boolean tieneMembresiaVigente, String nombreMembresia,
                    RutinaDTO rutinaActiva, Integer diasCoberturaContinua, LocalDate finCoberturaContinua,
                    List<SocioMembresiaDTO> contratacionesFuturas, Integer version, String identidadCobertura) {
        this(dni, nombre, telefono, email, fechaNacimiento, activo, diasRestantes, diasVencidos,
                fechaVencimientoMembresia, ultimaMembresiaVencimiento, tieneMembresiaVigente, nombreMembresia,
                rutinaActiva, diasCoberturaContinua, finCoberturaContinua, contratacionesFuturas, version,
                identidadCobertura, null, List.of(), List.of());
    }
    public SocioDTO(String dni, String nombre, String telefono, String email, LocalDate fechaNacimiento,
                    boolean activo, Integer diasRestantes, Integer diasVencidos, LocalDate fechaVencimientoMembresia,
                    LocalDate ultimaMembresiaVencimiento, boolean tieneMembresiaVigente,
                    String nombreMembresia, RutinaDTO rutinaActiva) {
        this(dni, nombre, telefono, email, fechaNacimiento, activo, diasRestantes, diasVencidos,
                fechaVencimientoMembresia, ultimaMembresiaVencimiento, tieneMembresiaVigente, nombreMembresia,
                rutinaActiva, null, null, List.of(), null, null);
    }
}
