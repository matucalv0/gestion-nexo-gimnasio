package com.nexo.gestion.services;

import com.nexo.gestion.dto.GastoDTO;
import com.nexo.gestion.domain.RelojComercial;
import com.nexo.gestion.entity.Gasto;
import com.nexo.gestion.entity.MedioPago;
import com.nexo.gestion.exceptions.ObjetoNoEncontradoException;
import com.nexo.gestion.repository.GastoRepository;
import com.nexo.gestion.repository.MedioPagoRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import java.util.List;
import java.util.Optional;

@Service
@Transactional(readOnly = true)
public class GastoService {
    private final GastoRepository gastoRepository;
    private final MedioPagoRepository medioPagoRepository;
    private final RelojComercial reloj;
    @PersistenceContext
    private EntityManager entityManager;

    public GastoService(GastoRepository gastoRepository, MedioPagoRepository medioPagoRepository,
            RelojComercial reloj) {
        this.gastoRepository = gastoRepository;
        this.medioPagoRepository = medioPagoRepository;
        this.reloj = reloj;
    }

    private GastoDTO convertirAGastoDTO(Gasto gasto) {
        return new GastoDTO(
                gasto.getIdGasto(),
                gasto.getFecha(),
                gasto.getMonto(),
                gasto.getCategoria(),
                gasto.getProveedor(),
                gasto.getMedioPago() != null ? gasto.getMedioPago().getIdMedioPago() : null,
                gasto.getIdempotencyKey(),
                gasto.isActivo());
    }

    @Transactional
    public GastoDTO registrarGasto(GastoDTO gastoDTO) {
        String fingerprint = null;
        String actor = null;
        if (gastoDTO.idempotencyKey() != null && !gastoDTO.idempotencyKey().isBlank()) {
            actor = FinancialCommandIdentity.actor();
            fingerprint = FinancialCommandIdentity.expense(gastoDTO);
            FinancialCommandIdentity.lock(entityManager, "gasto", gastoDTO.idempotencyKey().trim());
            Optional<Gasto> gastoExistente = gastoRepository.findByIdempotencyKey(gastoDTO.idempotencyKey().trim());
            if (gastoExistente.isPresent()) {
                FinancialCommandIdentity.verify(fingerprint, gastoExistente.get().getCommandFingerprint(),
                        actor, gastoExistente.get().getCommandActor());
                return convertirAGastoDTO(gastoExistente.get());
            }
        }

        if (gastoDTO.idMedioPago() == null) {
            throw new ObjetoNoEncontradoException("El medio de pago es obligatorio");
        }

        MedioPago medioPago = medioPagoRepository.findById(gastoDTO.idMedioPago())
                .orElseThrow(() -> new ObjetoNoEncontradoException(gastoDTO.idMedioPago() + " id no encontrado"));

        String cleanKey = gastoDTO.idempotencyKey() != null && !gastoDTO.idempotencyKey().isBlank()
                ? gastoDTO.idempotencyKey().trim()
                : null;

        Gasto gasto = new Gasto(
                gastoDTO.monto(),
                gastoDTO.categoria(),
                gastoDTO.proveedor(),
                medioPago,
                cleanKey);
        gasto.setCommandFingerprint(fingerprint);
        gasto.setCommandActor(actor);

        if (gastoDTO.fecha() != null) {
            gasto.setFecha(gastoDTO.fecha());
        } else {
            gasto.setFecha(reloj.ahora());
        }

        Gasto guardado = gastoRepository.save(gasto);
        return convertirAGastoDTO(guardado);
    }

    public List<GastoDTO> buscarGastos() {
        return gastoRepository.findByActivoTrueOrderByFechaDesc()
                .stream()
                .map(this::convertirAGastoDTO)
                .toList();
    }

    @Transactional
    public void eliminarGasto(Integer id) {
        Gasto gasto = gastoRepository.findById(id)
                .orElseThrow(() -> new ObjetoNoEncontradoException("Gasto con id " + id + " no encontrado"));
        gasto.setActivo(false);
        gastoRepository.save(gasto);
    }

}
