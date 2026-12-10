package com.nexo.gestion.services;

import com.nexo.gestion.dto.DetallePagoCreateDTO;
import com.nexo.gestion.dto.GastoDTO;
import com.nexo.gestion.dto.PagoCreateDTO;
import jakarta.persistence.EntityManager;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import org.hibernate.Session;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

/** Financial fingerprints encode the submitted command, never its computed result. */
final class FinancialCommandIdentity {
    private FinancialCommandIdentity() { }

    static String actor() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Autenticación requerida para idempotencia");
        }
        if (auth.getPrincipal() instanceof com.nexo.gestion.security.NexoUserDetails user && user.userId() != null) {
            return "uid:" + user.userId();
        }
        throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Identidad estable requerida para idempotencia");
    }

    static String payment(PagoCreateDTO dto) {
        return hash(out -> {
            field(out, dto.getEstado()); field(out, dto.getDniSocio());
            field(out, dto.getDniEmpleado()); field(out, dto.getIdMedioPago());
            field(out, dto.getIdDescuento()); field(out, dto.getFechaInicioMembresia());
            if (dto.getDetalles() == null) { field(out, null); return; }
            field(out, dto.getDetalles().size());
            for (DetallePagoCreateDTO line : dto.getDetalles()) {
                if (line == null) { field(out, null); continue; }
                field(out, line.getCantidad()); field(out, line.getIdProducto()); field(out, line.getIdMembresia());
            }
        });
    }

    static String paymentV2(PagoCreateDTO dto) {
        return hash("v2", out -> {
            field(out, payment(dto));
            field(out, dto.getModalidadInicio());
            field(out, dto.getConfirmacionImpacto());
        });
    }

    static String pagoCoberturaAnterior(PagoCreateDTO dto) {
        return "v4:" + paymentV2(dto).substring(3);
    }

    static String pagoTardio(PagoCreateDTO dto, boolean incluirConfirmacion) {
        return hash("v3", out -> {
            field(out, payment(dto));
            field(out, dto.getModalidadInicio());
            field(out, dto.getFechaCobro());
            field(out, dto.getMotivoRegistroTardio());
            field(out, dto.getReferenciaCobro());
            for (var detalle : dto.getDetalles()) {
                field(out, importeCanonico(detalle.getPrecioUnitario()));
            }
            if (incluirConfirmacion) field(out, dto.getConfirmacionImpacto());
        });
    }

    static String importeCanonico(BigDecimal precio) {
        return precio == null ? null : precio.stripTrailingZeros().toString();
    }

    static String administrador() {
        var actor = actor();
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth.getAuthorities().stream().noneMatch(a -> a.getAuthority().equals("ROLE_ADMIN"))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "La operación requiere un administrador");
        }
        return actor;
    }

    static String impacto(Object... campos) {
        return hash(out -> {
            for (Object campo : campos) field(out, campo);
        });
    }

    static String expense(GastoDTO dto) {
        return hash(out -> {
            field(out, dto.fecha());
            BigDecimal amount = dto.monto();
            field(out, amount == null ? null : amount.stripTrailingZeros().toPlainString());
            field(out, dto.categoria()); field(out, dto.proveedor()); field(out, dto.idMedioPago());
        });
    }

    static void lock(EntityManager entityManager, String operation, String key) {
        byte[] bytes = digest((operation + "\0" + key).getBytes(StandardCharsets.UTF_8));
        long value = java.nio.ByteBuffer.wrap(bytes).getLong();
        entityManager.unwrap(Session.class).doWork(connection -> {
            try (var statement = connection.prepareStatement("SELECT pg_advisory_xact_lock(?)")) {
                statement.setLong(1, value);
                statement.execute();
            }
        });
    }

    static void verify(String fingerprint, String stored, String actor, String storedActor) {
        if (stored == null || storedActor == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "No se puede verificar la intención histórica");
        }
        if (actor.startsWith("uid:") && !storedActor.startsWith("uid:")) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "No se puede verificar el propietario histórico");
        }
        if (!storedActor.equals(actor)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Acceso denegado");
        }
        if (!stored.equals(fingerprint)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "La clave corresponde a otro comando");
        }
    }

    private interface Encoder { void write(DataOutputStream out) throws IOException; }

    private static String hash(Encoder encoder) {
        return hash("v1", encoder);
    }

    private static String hash(String version, Encoder encoder) {
        try {
            var bytes = new ByteArrayOutputStream();
            try (var out = new DataOutputStream(bytes)) { encoder.write(out); }
            return version + ":" + HexFormat.of().formatHex(digest(bytes.toByteArray()));
        } catch (IOException e) { throw new IllegalStateException(e); }
    }

    private static void field(DataOutputStream out, Object value) throws IOException {
        if (value == null) { out.writeInt(-1); return; }
        byte[] bytes = value.toString().getBytes(StandardCharsets.UTF_8);
        out.writeInt(bytes.length);
        out.write(bytes);
    }

    private static byte[] digest(byte[] bytes) {
        try { return MessageDigest.getInstance("SHA-256").digest(bytes); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
}
