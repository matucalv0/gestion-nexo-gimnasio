package com.nexo.gestion.exceptions;

public class EdicionDesactualizadaException extends IllegalStateException {
    public static final String MENSAJE = "Los datos pudieron cambiar desde que abriste la edición. Volvé a cargar y revisá tus cambios.";

    public EdicionDesactualizadaException() {
        super(MENSAJE);
    }

    public static void verificar(Integer versionEnviada, Integer versionActual) {
        if (versionEnviada == null || !versionEnviada.equals(versionActual)) {
            throw new EdicionDesactualizadaException();
        }
    }
}
