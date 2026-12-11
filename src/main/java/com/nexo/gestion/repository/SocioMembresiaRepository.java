package com.nexo.gestion.repository;

import com.nexo.gestion.entity.SocioMembresia;
import jakarta.validation.constraints.NotBlank;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface SocioMembresiaRepository extends JpaRepository<SocioMembresia, Integer> {
    @Query("""
SELECT MAX(sm.fechaHasta)
FROM SocioMembresia sm
WHERE sm.socio.dni = :dni
AND sm.activo = true
AND sm.fechaHasta >= :hoy
""")
    LocalDate findUltimoVencimientoVigente(@Param("dni") String dni, @Param("hoy") LocalDate hoy);

    @Query(value = """
    SELECT *
    FROM socio_membresia sm
    WHERE sm.dni_socio = :dni
      AND sm.activo = true
      AND sm.fecha_inicio <= :hoy
      AND (sm.fecha_hasta IS NULL OR sm.fecha_hasta >= :hoy)
    ORDER BY sm.fecha_hasta DESC NULLS FIRST, sm.fecha_inicio DESC
    LIMIT 1
""", nativeQuery = true)
    Optional<SocioMembresia> findActivaBySocio(@Param("dni") String dni, @Param("hoy") LocalDate hoy);


    @Query("""
SELECT MAX(sm.fechaHasta)
FROM SocioMembresia sm
WHERE sm.socio.dni = :dni
AND sm.activo = true
AND sm.fechaHasta >= :hoy
""")
    LocalDate findUltimoVencimiento(@Param("dni") String dni, @Param("hoy") LocalDate hoy);

    @Query("""
    SELECT MAX(sm.fechaHasta)
    FROM SocioMembresia sm
    WHERE sm.socio.dni = :dni AND sm.activo = true
    """)
    LocalDate findUltimoVencimientoGeneral(@Param("dni") String dni);

    @EntityGraph(attributePaths = {"membresia"})
    List<SocioMembresia> findBySocioDniOrderByFechaInicioAsc(@NotBlank String dni);

    // Para reprogramar: cargar los planes heredados solo después de bloquear el catálogo.
    List<SocioMembresia> findBySocioDniOrderByFechaInicioAscIdSmAsc(String dni);

    @EntityGraph(attributePaths = {"membresia", "socio"})
    List<SocioMembresia> findBySocioDniInAndActivoTrueOrderByFechaInicioAscIdSmAsc(List<String> dnis);

    @Modifying
    @Query(value = """
            INSERT INTO cambio_cobertura(id_sm, id_pago, operacion, inicio_anterior, fin_anterior,
                                         inicio_nuevo, fin_nuevo, activo_nuevo)
            VALUES (:contrato, :pago, :operacion, :inicio, :fin, :nuevoInicio, :nuevoFin, :activo)
            """, nativeQuery = true)
    void registrarCambio(int contrato, int pago, String operacion, LocalDate inicio, LocalDate fin,
                         LocalDate nuevoInicio, LocalDate nuevoFin, boolean activo);

    @Modifying
    @Query(value = """
            UPDATE cambio_cobertura SET dependencia_actualizada=true,
                dependencia_anterior_conocida=:conocida, dependencia_nueva_conocida=:nuevaConocida,
                predecesor_anterior=:anterior, predecesor_nuevo=:nuevo
            WHERE id=(SELECT max(id) FROM cambio_cobertura WHERE id_sm=:contrato AND id_pago=:pago)
            """, nativeQuery = true)
    void registrarDependencia(int contrato, int pago, boolean conocida, Integer anterior, boolean nuevaConocida, Integer nuevo);

    @Modifying
    @Query(value = """
            INSERT INTO cambio_cobertura(id_sm, id_pago, operacion, inicio_anterior, fin_anterior,
                inicio_nuevo, fin_nuevo, activo_nuevo, actor_admin, motivo, token_confirmado, registrado_en)
            VALUES (:contrato, :pago, 'CORRECCION_RETRO', :inicio, :fin, :nuevoInicio, :nuevoFin, true,
                :actor, :motivo, :token, clock_timestamp())
            """, nativeQuery = true)
    void registrarCorreccion(int contrato, int pago, LocalDate inicio, LocalDate fin, LocalDate nuevoInicio,
                             LocalDate nuevoFin, String actor, String motivo, String token);

    @Query(value = """
            SELECT EXISTS (SELECT 1 FROM cambio_cobertura
            WHERE token_confirmado=:token AND id_sm=:contrato AND actor_admin=:actor
              AND inicio_nuevo=:inicio AND motivo=:motivo)
            """, nativeQuery = true)
    boolean correccionConfirmada(int contrato, String actor, LocalDate inicio, String motivo, String token);

    interface MovimientoPrevio {
        Integer getIdContrato();
        String getOperacion();
        LocalDate getInicioAnterior();
        LocalDate getFinAnterior();
        LocalDate getInicioNuevo();
        LocalDate getFinNuevo();
        boolean getActivoNuevo();
        boolean getUltimo();
        boolean getDependenciaActualizada();
        Boolean getDependenciaAnteriorConocida();
        Integer getPredecesorAnterior();
    }

    @Query(value = """
            SELECT c.id_sm AS "idContrato", c.operacion, c.inicio_anterior AS "inicioAnterior",
                   c.fin_anterior AS "finAnterior", c.inicio_nuevo AS "inicioNuevo",
                   c.fin_nuevo AS "finNuevo", c.activo_nuevo AS "activoNuevo",
                   c.dependencia_actualizada AS "dependenciaActualizada",
                   c.dependencia_anterior_conocida AS "dependenciaAnteriorConocida",
                   c.predecesor_anterior AS "predecesorAnterior",
                   NOT EXISTS (SELECT 1 FROM cambio_cobertura posterior
                       WHERE posterior.id_sm=c.id_sm AND posterior.id>c.id) AS ultimo
            FROM cambio_cobertura c WHERE c.id_pago=:pago ORDER BY c.id
            """, nativeQuery = true)
    List<MovimientoPrevio> movimientosDelPago(int pago);


    @Query(value = """
            SELECT SM.FECHA_HASTA - CAST(:hoy AS date) FROM SOCIO_MEMBRESIA SM
            WHERE SM.ID_SM = :id_sm  AND SM.DNI_SOCIO = :dni
            """, nativeQuery = true)

    Integer cantidadDiasParaVencimiento(@Param("dni") String dni, @Param("id_sm") Integer idMembresiaVigente,
                                        @Param("hoy") LocalDate hoy);

    @Query(value = """
        SELECT COUNT(DISTINCT sm.dni_socio)
        FROM socio_membresia sm
        WHERE sm.activo = true
          AND sm.fecha_inicio <  date_trunc('month', CAST(:hoy AS date))
          AND (sm.fecha_hasta IS NULL 
               OR sm.fecha_hasta >= date_trunc('month', CAST(:hoy AS date) - INTERVAL '1 month'));
        
        """, nativeQuery = true)
    Integer sociosActivosMesAnterior(@Param("hoy") LocalDate hoy);

    @Query(value = """
        SELECT COUNT(DISTINCT sm.dni_socio)
        FROM socio_membresia sm
        WHERE sm.activo = true
          AND sm.fecha_inicio <  CAST(:hoy AS date) + INTERVAL '1 day'
          AND (sm.fecha_hasta IS NULL\s
               OR sm.fecha_hasta >= date_trunc('month', CAST(:hoy AS date)));
        
        """, nativeQuery = true)

    Integer sociosActivosEnElMesActual(@Param("hoy") LocalDate hoy);

    @Query(value = """
        SELECT EXISTS (
            SELECT 1
            FROM socio_membresia sm
            WHERE sm.dni_socio = :dni
              AND sm.activo = true
              AND sm.fecha_inicio < CAST(:hoy AS date) + INTERVAL '1 day'
              AND (sm.fecha_hasta IS NULL
                   OR sm.fecha_hasta >= date_trunc('month', CAST(:hoy AS date)))
        )
        """, nativeQuery = true)
    Boolean estaActivoEnElMesActual(@Param("dni") String dni, @Param("hoy") LocalDate hoy);

    @Query(value = """
            SELECT EXISTS (
                SELECT 1
                FROM socio_membresia sm
                WHERE sm.dni_socio = :dni
                  AND sm.activo = true
                  AND sm.fecha_inicio <= :hoy
                  AND (
                      sm.fecha_hasta IS NULL
                      OR sm.fecha_hasta >= :hoy
                  )
            )
            
            """, nativeQuery = true)
    Boolean estaActivoHoy(@Param("dni") String dni, @Param("hoy") LocalDate hoy);

    @Query(value = """
            SELECT EXISTS (SELECT 1 FROM socio_membresia WHERE dni_socio = :dni AND activo
                AND fecha_inicio <= :fecha AND (fecha_hasta IS NULL OR fecha_hasta >= :fecha))
            """, nativeQuery = true)
    boolean estaActivoEnFecha(String dni, LocalDate fecha);

    // Verificar si está activo considerando período de gracia
    @Query(value = """
            SELECT EXISTS (
                SELECT 1
                FROM socio_membresia sm
                WHERE sm.dni_socio = :dni
                  AND sm.activo = true
                  AND sm.fecha_inicio <= :hoy
                  AND (
                      sm.fecha_hasta IS NULL
                      OR sm.fecha_hasta >= CAST(:hoy AS date) - :diasGracia
                  )
            )
            """, nativeQuery = true)
    Boolean estaActivoConGracia(@Param("dni") String dni, @Param("diasGracia") int diasGracia,
                                @Param("hoy") LocalDate hoy);

    // Verificar si la membresía está en período de gracia (vencida pero dentro del período)
    @Query(value = """
            SELECT EXISTS (
                SELECT 1
                FROM socio_membresia sm
                WHERE sm.dni_socio = :dni
                  AND sm.activo = true
                  AND sm.fecha_hasta < :hoy
                  AND sm.fecha_hasta >= CAST(:hoy AS date) - :diasGracia
            )
            """, nativeQuery = true)
    Boolean estaEnPeriodoGracia(@Param("dni") String dni, @Param("diasGracia") int diasGracia,
                                @Param("hoy") LocalDate hoy);

    // Socios con membresía activa pero sin asistencias recientes
    @Query(value = """
        SELECT 
            s.dni,
            s.nombre,
            s.telefono,
            COALESCE(CAST(:hoy AS date) - MAX(fecha_arg(a.fecha_hora)), 999) as dias_sin_asistir,
            MAX(fecha_arg(a.fecha_hora)) as ultima_asistencia
        FROM socio s
        INNER JOIN socio_membresia sm ON s.dni = sm.dni_socio
        LEFT JOIN asistencia a ON s.dni = a.dni
        WHERE sm.activo = true
          AND sm.fecha_inicio <= :hoy
          AND (sm.fecha_hasta IS NULL OR sm.fecha_hasta >= :hoy)
        GROUP BY s.dni, s.nombre, s.telefono
        HAVING COALESCE(CAST(:hoy AS date) - MAX(fecha_arg(a.fecha_hora)), 999) >= :dias
        ORDER BY dias_sin_asistir DESC
        """, nativeQuery = true)
    List<Object[]> sociosActivosSinAsistencia(@Param("dias") Integer dias, @Param("hoy") LocalDate hoy);

    // Un fin continuo cercano necesita, como mínimo, un período vigente que venza en el rango.
    @Query(value = """
        SELECT DISTINCT dni_socio FROM socio_membresia
        WHERE activo AND fecha_inicio <= :hoy AND fecha_hasta BETWEEN :hoy AND :limite
        """, nativeQuery = true)
    List<String> candidatosPorVencer(LocalDate hoy, LocalDate limite);

    // Conteo de socios activos HOY (con membresía vigente)
    @Query(value = """
        SELECT COUNT(DISTINCT sm.dni_socio)
        FROM socio_membresia sm
        WHERE sm.activo = true
          AND sm.fecha_inicio <= :hoy
          AND (sm.fecha_hasta IS NULL OR sm.fecha_hasta >= :hoy)
        """, nativeQuery = true)
    Integer contarSociosActivosEnFecha(LocalDate hoy);

    // Batch query: obtener todos los DNIs activos de una lista (evita N+1)
    @Query(value = """
        SELECT DISTINCT sm.dni_socio
        FROM socio_membresia sm
        WHERE sm.dni_socio IN :dnis
          AND sm.activo = true
          AND sm.fecha_inicio < CAST(:hoy AS date) + INTERVAL '1 day'
          AND (sm.fecha_hasta IS NULL
               OR sm.fecha_hasta >= date_trunc('month', CAST(:hoy AS date)))
        """, nativeQuery = true)
    List<String> findDnisActivosEnElMes(@Param("dnis") List<String> dnis, @Param("hoy") LocalDate hoy);

    @Query(value = """
        SELECT DISTINCT sm.dni_socio
        FROM socio_membresia sm
        WHERE sm.dni_socio IN :dnis
          AND sm.activo = true
          AND sm.fecha_inicio <= :hoy
          AND (sm.fecha_hasta IS NULL OR sm.fecha_hasta >= :hoy)
        """, nativeQuery = true)
    List<String> findDnisActivosHoy(@Param("dnis") List<String> dnis, @Param("hoy") LocalDate hoy);

    // Membresías que vencen en una fecha exacta y el socio no renovó (sin membresías con fecha posterior)
    @Query("""
        SELECT sm FROM SocioMembresia sm
        JOIN FETCH sm.socio s
        JOIN FETCH sm.membresia m
        WHERE sm.activo = true
          AND sm.fechaHasta = :fechaVencimiento
          AND s.email IS NOT NULL
          AND TRIM(s.email) <> ''
          AND NOT EXISTS (
              SELECT 1 FROM SocioMembresia sm2
              WHERE sm2.socio = s
                AND sm2.activo = true
                AND sm2.idSm <> sm.idSm
                AND (sm2.fechaHasta > sm.fechaHasta OR sm2.fechaInicio > sm.fechaHasta)
          )
    """)
    List<SocioMembresia> findMembresiasPorVencerEnFecha(@Param("fechaVencimiento") LocalDate fechaVencimiento);

    // Membresías que vencieron en una fecha exacta y el socio no tiene membresía vigente hoy ni futura
    @Query("""
        SELECT sm FROM SocioMembresia sm
        JOIN FETCH sm.socio s
        JOIN FETCH sm.membresia m
        WHERE sm.activo = true
          AND sm.fechaHasta = :fechaVencimiento
          AND s.email IS NOT NULL
          AND TRIM(s.email) <> ''
          AND NOT EXISTS (
              SELECT 1 FROM SocioMembresia sm2
              WHERE sm2.socio = s
                AND sm2.activo = true
                AND (sm2.fechaHasta >= :hoy OR (sm2.fechaHasta IS NULL AND sm2.fechaInicio <= :hoy))
          )
    """)
    List<SocioMembresia> findMembresiasVencidasEnFecha(
            @Param("fechaVencimiento") LocalDate fechaVencimiento,
            @Param("hoy") LocalDate hoy
    );

}


