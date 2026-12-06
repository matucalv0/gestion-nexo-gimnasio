package com.nexo.gestion.repository;

import com.nexo.gestion.entity.Membresia;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

public interface MembresiaRepository extends JpaRepository<Membresia, Integer> {
    List<Membresia> findAllByOrderByNombreAsc();

    @Query(value = """
            SELECT m.id_membresia FROM membresia m
            WHERE m.id_membresia IN (SELECT sm.id_membresia FROM socio_membresia sm WHERE sm.id_sm IN (:contratos))
            ORDER BY m.id_membresia FOR SHARE OF m
            """, nativeQuery = true)
    List<Integer> bloquearPlanesDeContratos(List<Integer> contratos);
}
