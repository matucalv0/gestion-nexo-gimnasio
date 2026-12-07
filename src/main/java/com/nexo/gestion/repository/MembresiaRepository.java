package com.nexo.gestion.repository;

import com.nexo.gestion.entity.Membresia;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;

public interface MembresiaRepository extends JpaRepository<Membresia, Integer> {
    List<Membresia> findAllByOrderByNombreAsc();

    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("select m from Membresia m where m.idMembresia = :id")
    Optional<Membresia> bloquearPlanParaCobro(int id);

    @Query(value = """
            SELECT m.id_membresia FROM membresia m
            WHERE m.id_membresia IN (SELECT sm.id_membresia FROM socio_membresia sm WHERE sm.id_sm IN (:contratos))
            ORDER BY m.id_membresia FOR SHARE OF m
            """, nativeQuery = true)
    List<Integer> bloquearPlanesDeContratos(List<Integer> contratos);
}
