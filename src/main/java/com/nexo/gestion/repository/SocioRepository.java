package com.nexo.gestion.repository;

import com.nexo.gestion.domain.CoberturaTemporal;
import com.nexo.gestion.dto.MembresiaVigenteDTO;
import com.nexo.gestion.entity.Socio;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface SocioRepository extends JpaRepository<Socio, String> {
    @Query(value = "SELECT identidad_cobertura FROM socio WHERE dni = :dni FOR UPDATE", nativeQuery = true)
    Optional<Long> bloquearIdentidadCobertura(@Param("dni") String dni);

    @Query(value = "SELECT dni FROM socio WHERE identidad_cobertura=:identidad FOR UPDATE", nativeQuery = true)
    Optional<String> bloquearSocioPorIdentidad(long identidad);

    @Query(value = "SELECT identidad_cobertura FROM socio WHERE dni = :dni", nativeQuery = true)
    Optional<Long> identidadCobertura(@Param("dni") String dni);
    @Query("SELECT s FROM Socio s WHERE (LOWER(s.nombre) LIKE :query OR s.dni LIKE :query)")
    List<Socio> buscarPorNombreODni(@Param("query") String query);

    // Búsqueda de socios ACTIVOS (membresía vigente), ordenados por días restantes (ascendente)
    @Query(value = """
            WITH membresias_activas AS (
                SELECT DISTINCT ON (sm2.dni_socio)
                    sm2.dni_socio,
                    sm2.id_sm,
                    sm2.fecha_hasta,
                    sm2.fecha_inicio
                FROM socio_membresia sm2
                WHERE sm2.activo = true
                  AND sm2.fecha_inicio <= :hoy
                  AND (sm2.fecha_hasta IS NULL OR sm2.fecha_hasta >= :hoy)
                ORDER BY sm2.dni_socio, sm2.fecha_hasta DESC NULLS FIRST, sm2.fecha_inicio DESC
            )
            SELECT s.*
            FROM socio s
            INNER JOIN membresias_activas ma ON ma.dni_socio = s.dni
            WHERE :q IS NULL OR LOWER(s.nombre) LIKE :q OR s.dni LIKE :q
            ORDER BY ma.fecha_hasta ASC NULLS LAST, s.nombre ASC
            LIMIT :limit OFFSET :offset
            """, nativeQuery = true)
    java.util.List<Socio> buscarSociosActivos(
            @Param("q") String q,
            @Param("limit") int limit,
            @Param("offset") int offset,
            LocalDate hoy
    );

    // Búsqueda de socios VENCIDOS (membresía vencida), ordenados por días vencidos (ascendente)
    @Query(value = """
            WITH membresias_activas AS (
                SELECT DISTINCT ON (sm2.dni_socio)
                    sm2.dni_socio,
                    sm2.id_sm
                FROM socio_membresia sm2
                WHERE sm2.activo = true
                  AND sm2.fecha_inicio <= :hoy
                  AND (sm2.fecha_hasta IS NULL OR sm2.fecha_hasta >= :hoy)
                ORDER BY sm2.dni_socio, sm2.fecha_hasta DESC NULLS FIRST, sm2.fecha_inicio DESC
            ),
            ultimas_membresias AS (
                SELECT DISTINCT ON (sm2.dni_socio)
                    sm2.dni_socio,
                    sm2.fecha_hasta
                FROM socio_membresia sm2
                WHERE sm2.activo = true
                ORDER BY sm2.dni_socio, (sm2.fecha_inicio > :hoy) DESC, sm2.fecha_hasta DESC NULLS FIRST
            )
            SELECT s.*
            FROM socio s
            LEFT JOIN membresias_activas ma ON ma.dni_socio = s.dni
            INNER JOIN ultimas_membresias um ON um.dni_socio = s.dni
            WHERE ma.id_sm IS NULL
              AND :hoy > um.fecha_hasta
              AND (:q IS NULL OR LOWER(s.nombre) LIKE :q OR s.dni LIKE :q)
            ORDER BY um.fecha_hasta DESC, s.nombre ASC
            LIMIT :limit OFFSET :offset
            """, nativeQuery = true)
    java.util.List<Socio> buscarSociosVencidos(
            @Param("q") String q,
            @Param("limit") int limit,
            @Param("offset") int offset,
            LocalDate hoy
    );

    // Búsqueda de socios SIN MEMBRESÍA, ordenados por nombre
    @Query(value = """
            SELECT s.*
            FROM socio s
            WHERE NOT EXISTS (
                SELECT 1 FROM socio_membresia sm
                WHERE sm.dni_socio = s.dni AND sm.activo = true
            )
              AND (:q IS NULL OR LOWER(s.nombre) LIKE :q OR s.dni LIKE :q)
            ORDER BY s.nombre ASC
            LIMIT :limit OFFSET :offset
            """, nativeQuery = true)
    java.util.List<Socio> buscarSociosSinMembresia(
            @Param("q") String q,
            @Param("limit") int limit,
            @Param("offset") int offset
    );

    // Contadores de estadísticas
    @Query(value = """
            SELECT COUNT(DISTINCT sm.dni_socio)
            FROM socio_membresia sm
            WHERE sm.activo = true
              AND sm.fecha_inicio <= :hoy
              AND (sm.fecha_hasta IS NULL OR sm.fecha_hasta >= :hoy)
            """, nativeQuery = true)
    Long contarSociosActivos(LocalDate hoy);

    @Query(value = """
            SELECT COUNT(DISTINCT s.dni)
            FROM socio s
            WHERE EXISTS (
                SELECT 1 FROM socio_membresia sm
                WHERE sm.dni_socio = s.dni
                  AND sm.activo = true
                  AND :hoy > sm.fecha_hasta
            )
            AND NOT EXISTS (
                SELECT 1 FROM socio_membresia sm WHERE sm.dni_socio = s.dni AND sm.activo = true
                  AND (sm.fecha_hasta IS NULL OR sm.fecha_hasta >= :hoy)
            )
            """, nativeQuery = true)
    Long contarSociosVencidos(LocalDate hoy);

     @Query(value = """
            SELECT COUNT(DISTINCT s.dni)
            FROM socio s
            WHERE NOT EXISTS (
                SELECT 1 FROM socio_membresia sm
                WHERE sm.dni_socio = s.dni AND sm.activo = true
            )
            """, nativeQuery = true)
    Long contarSociosSinMembresia();

    // Contadores con filtro de búsqueda
    @Query(value = """
            WITH membresias_activas AS (
                SELECT DISTINCT ON (sm2.dni_socio)
                    sm2.dni_socio,
                    sm2.id_sm,
                    sm2.fecha_hasta,
                    sm2.fecha_inicio
                FROM socio_membresia sm2
                WHERE sm2.activo = true
                  AND sm2.fecha_inicio <= :hoy
                  AND (sm2.fecha_hasta IS NULL OR sm2.fecha_hasta >= :hoy)
                ORDER BY sm2.dni_socio, sm2.fecha_hasta DESC NULLS FIRST, sm2.fecha_inicio DESC
            )
            SELECT COUNT(DISTINCT s.dni)
            FROM socio s
            INNER JOIN membresias_activas ma ON ma.dni_socio = s.dni
            WHERE :q IS NULL OR LOWER(s.nombre) LIKE :q OR s.dni LIKE :q
            """, nativeQuery = true)
    Long contarSociosActivosFiltrado(@Param("q") String q, LocalDate hoy);

    @Query(value = """
            WITH membresias_activas AS (
                SELECT DISTINCT ON (sm2.dni_socio)
                    sm2.dni_socio,
                    sm2.id_sm
                FROM socio_membresia sm2
                WHERE sm2.activo = true
                  AND sm2.fecha_inicio <= :hoy
                  AND (sm2.fecha_hasta IS NULL OR sm2.fecha_hasta >= :hoy)
                ORDER BY sm2.dni_socio, sm2.fecha_hasta DESC NULLS FIRST, sm2.fecha_inicio DESC
            ),
            ultimas_membresias AS (
                SELECT DISTINCT ON (sm2.dni_socio)
                    sm2.dni_socio,
                    sm2.fecha_hasta
                FROM socio_membresia sm2
                WHERE sm2.activo = true
                ORDER BY sm2.dni_socio, (sm2.fecha_inicio > :hoy) DESC, sm2.fecha_hasta DESC NULLS FIRST
            )
            SELECT COUNT(DISTINCT s.dni)
            FROM socio s
            LEFT JOIN membresias_activas ma ON ma.dni_socio = s.dni
            INNER JOIN ultimas_membresias um ON um.dni_socio = s.dni
            WHERE ma.id_sm IS NULL
              AND :hoy > um.fecha_hasta
              AND (:q IS NULL OR LOWER(s.nombre) LIKE :q OR s.dni LIKE :q)
            """, nativeQuery = true)
    Long contarSociosVencidosFiltrado(@Param("q") String q, LocalDate hoy);

    @Query(value = """
            SELECT COUNT(DISTINCT s.dni)
            FROM socio s
            WHERE NOT EXISTS (
                SELECT 1 FROM socio_membresia sm
                WHERE sm.dni_socio = s.dni AND sm.activo = true
            )
              AND (:q IS NULL OR LOWER(s.nombre) LIKE :q OR s.dni LIKE :q)
            """, nativeQuery = true)
    Long contarSociosSinMembresiafiltrado(@Param("q") String q);

    @Query("""
            SELECT s FROM Socio s
            WHERE (:q IS NULL OR LOWER(s.nombre) LIKE :q OR s.dni LIKE :q)
            AND (
                :activo IS NULL OR :activo = 'TODOS' OR
                (:activo = 'ACTIVOS' AND EXISTS (SELECT sm FROM SocioMembresia sm WHERE sm.socio = s AND sm.activo = true AND sm.fechaInicio <= :hoy AND (sm.fechaHasta IS NULL OR sm.fechaHasta >= :hoy))) OR
                (:activo = 'VENCIDOS' AND NOT EXISTS (SELECT sm FROM SocioMembresia sm WHERE sm.socio = s AND sm.activo = true AND (sm.fechaHasta IS NULL OR sm.fechaHasta >= :hoy)) AND EXISTS (SELECT sm FROM SocioMembresia sm WHERE sm.socio = s AND sm.activo = true AND sm.fechaHasta < :hoy)) OR
                (:activo = 'FUTUROS' AND EXISTS (SELECT sm FROM SocioMembresia sm WHERE sm.socio = s AND sm.activo = true AND sm.fechaInicio > :hoy) AND NOT EXISTS (SELECT sm FROM SocioMembresia sm WHERE sm.socio = s AND sm.activo = true AND sm.fechaInicio <= :hoy AND (sm.fechaHasta IS NULL OR sm.fechaHasta >= :hoy))) OR
                (:activo = 'SIN_MEMBRESIA' AND NOT EXISTS (SELECT sm FROM SocioMembresia sm WHERE sm.socio = s AND sm.activo = true))
            )
            ORDER BY s.nombre ASC
            """)
    org.springframework.data.domain.Page<Socio> buscarSociosPaginados(
            @Param("q") String q,
            @Param("activo") String activo,
            org.springframework.data.domain.Pageable pageable,
            LocalDate hoy
    );

    default org.springframework.data.domain.Page<Socio> buscarSociosPaginados(
            String q, String activo, org.springframework.data.domain.Pageable pageable) {
        return buscarSociosPaginados(q, activo, pageable, CoberturaTemporal.hoy());
    }

    @Query(value = """
            SELECT count(*) 
            FROM asistencia a 
            JOIN socio_membresia sc ON sc.dni_socio = a.dni 
            WHERE sc.id_sm = :idSm 
              AND a.dni = :dni 
              AND fecha_arg(a.fecha_hora) >= sc.fecha_inicio
              AND (sc.fecha_hasta IS NULL OR fecha_arg(a.fecha_hora) <= sc.fecha_hasta)
              AND a.estado_asistencia = 'VALIDA'
            """, nativeQuery = true)
    Long diasAsistidos(@Param("idSm") Integer id_sm, @Param("dni") String dni);

    @Query("""
               SELECT new com.nexo.gestion.dto.MembresiaVigenteDTO(
                   m.nombre,
                   m.tipoMembresia,
                   sm.fechaHasta
               )
               FROM SocioMembresia sm
               JOIN sm.membresia m
               WHERE sm.socio.dni = :dni
               AND sm.activo = true
               AND sm.fechaInicio <= :hoy
               AND (sm.fechaHasta IS NULL OR sm.fechaHasta >= :hoy)
               ORDER BY sm.fechaHasta DESC
            """)
    List<MembresiaVigenteDTO> findMembresiasVigentes(@Param("dni") String dni, LocalDate hoy);

    @Query("""
               SELECT CASE WHEN COUNT(sm) > 0 THEN true ELSE false END
               FROM SocioMembresia sm
               WHERE sm.socio.dni = :dni
               AND sm.activo = true
               AND sm.fechaInicio <= :hoy
               AND (sm.fechaHasta IS NULL OR sm.fechaHasta >= :hoy)
            """)
    boolean existsMembresiaActiva(@Param("dni") String dni, LocalDate hoy);

    @Query(
            value = """
                    SELECT COUNT(*)
                    FROM asistencia a
                    WHERE a.fecha_hora >= CURRENT_DATE
                      AND a.fecha_hora < CURRENT_DATE + INTERVAL '1 day'
                      AND a.dni = :dni
                    """,
            nativeQuery = true
    )
    Long asististenciasHoy(@Param("dni") String dni);


    boolean existsByEmail(String email);

    // Los filtros y sus contadores comparten exactamente la misma clasificación.
    String COBERTURA_LISTADO = """
        WITH membresias_activas AS (
            SELECT DISTINCT ON (sm2.dni_socio) 
                sm2.dni_socio,
                sm2.id_sm,
                sm2.fecha_hasta
            FROM socio_membresia sm2 
            WHERE sm2.activo = true
              AND sm2.fecha_inicio <= :hoy
              AND (sm2.fecha_hasta IS NULL OR sm2.fecha_hasta >= :hoy)
            ORDER BY sm2.dni_socio, sm2.fecha_hasta DESC NULLS FIRST, sm2.fecha_inicio DESC
        ),
        ultimas_membresias AS (
            SELECT DISTINCT ON (sm2.dni_socio)
                sm2.dni_socio,
                sm2.fecha_inicio,
                sm2.fecha_hasta
            FROM socio_membresia sm2
            WHERE sm2.activo = true
            ORDER BY sm2.dni_socio, (sm2.fecha_inicio > :hoy) DESC,
                     sm2.fecha_hasta DESC NULLS FIRST, sm2.fecha_inicio DESC
        )
        """;

    String FILTROS_LISTADO = """
        FROM socio s
        LEFT JOIN membresias_activas ma ON ma.dni_socio = s.dni
        LEFT JOIN ultimas_membresias um ON um.dni_socio = s.dni AND ma.id_sm IS NULL
        WHERE (:q IS NULL OR LOWER(s.nombre) LIKE :q OR s.dni LIKE :q)
          AND (
              CAST(:activo AS text) IS NULL OR CAST(:activo AS text) = 'TODOS'
              OR (CAST(:activo AS text) = 'ACTIVOS' AND ma.id_sm IS NOT NULL)
              OR (CAST(:activo AS text) = 'FUTUROS' AND um.fecha_inicio > :hoy)
              OR (CAST(:activo AS text) = 'VENCIDOS' AND um.fecha_inicio <= :hoy AND um.fecha_hasta < :hoy)
              OR (CAST(:activo AS text) = 'SIN_MEMBRESIA' AND ma.id_sm IS NULL AND um.dni_socio IS NULL)
          )
        """;

    @Query(value = COBERTURA_LISTADO + """
        SELECT
            s.dni,
            s.nombre,
            s.telefono,
            s.email,
            s.fecha_nacimiento,
            (SELECT MAX(a.fecha_hora) FROM asistencia a WHERE a.dni = s.dni) as ultima_asistencia
        """ + FILTROS_LISTADO + """
        ORDER BY 
            CASE 
                WHEN ma.fecha_hasta IS NOT NULL THEN (ma.fecha_hasta - CAST(:hoy AS date))
                WHEN um.fecha_inicio > :hoy THEN (um.fecha_inicio - CAST(:hoy AS date))
                WHEN um.fecha_hasta IS NOT NULL THEN (CAST(:hoy AS date) - um.fecha_hasta)
                ELSE 99999
            END ASC,
            s.nombre ASC
        LIMIT :limit OFFSET :offset
        """, nativeQuery = true)
    List<Object[]> buscarSociosExtendidos(
            @Param("q") String q,
            @Param("activo") String activo,
            @Param("limit") int limit,
            @Param("offset") int offset,
            @Param("hoy") LocalDate hoy
    );

    @Query(value = COBERTURA_LISTADO + "SELECT COUNT(*)\n" + FILTROS_LISTADO, nativeQuery = true)
    Long contarSociosExtendidos(
            @Param("q") String q,
            @Param("activo") String activo,
            @Param("hoy") LocalDate hoy
    );

    // Búsqueda de todos los socios ordenados alfabéticamente
    @Query(value = """
            SELECT s.*
            FROM socio s
            WHERE :q IS NULL OR LOWER(s.nombre) LIKE :q OR s.dni LIKE :q
            ORDER BY LOWER(s.nombre) ASC, s.dni ASC
            LIMIT :limit OFFSET :offset
            """, nativeQuery = true)
    java.util.List<Socio> buscarSociosTodos(
            @Param("q") String q,
            @Param("limit") int limit,
            @Param("offset") int offset
    );

    // Búsqueda de socios ACTIVOS ordenados por días restantes por vencer ascendente (los más próximos a vencer primero)
    @Query(value = """
            WITH membresias_activas AS (
                SELECT DISTINCT ON (sm2.dni_socio)
                    sm2.dni_socio,
                    sm2.id_sm,
                    sm2.fecha_hasta,
                    sm2.fecha_inicio
                FROM socio_membresia sm2
                WHERE sm2.activo = true
                  AND sm2.fecha_inicio <= :hoy
                  AND (sm2.fecha_hasta IS NULL OR sm2.fecha_hasta >= :hoy)
                ORDER BY sm2.dni_socio, sm2.fecha_hasta DESC NULLS FIRST, sm2.fecha_inicio DESC
            )
            SELECT s.*
            FROM socio s
            INNER JOIN membresias_activas ma ON ma.dni_socio = s.dni
            WHERE :q IS NULL OR LOWER(s.nombre) LIKE :q OR s.dni LIKE :q
            ORDER BY ma.fecha_hasta ASC NULLS LAST, s.dni ASC
            LIMIT :limit OFFSET :offset
            """, nativeQuery = true)
    java.util.List<Socio> buscarSociosActivosNative(
            @Param("q") String q,
            @Param("limit") int limit,
            @Param("offset") int offset,
            LocalDate hoy
    );

    // Búsqueda de socios VENCIDOS ordenados por hace cuántos días venció ascendente (los vencidos más recientemente primero)
    @Query(value = """
            WITH membresias_activas AS (
                SELECT DISTINCT ON (sm2.dni_socio)
                    sm2.dni_socio,
                    sm2.id_sm
                FROM socio_membresia sm2
                WHERE sm2.activo = true
                  AND sm2.fecha_inicio <= :hoy
                  AND (sm2.fecha_hasta IS NULL OR sm2.fecha_hasta >= :hoy)
                ORDER BY sm2.dni_socio, sm2.fecha_hasta DESC NULLS FIRST, sm2.fecha_inicio DESC
            ),
            ultimas_membresias AS (
                SELECT DISTINCT ON (sm2.dni_socio)
                    sm2.dni_socio,
                    sm2.fecha_hasta
                FROM socio_membresia sm2
                WHERE sm2.activo = true
                ORDER BY sm2.dni_socio, (sm2.fecha_inicio > :hoy) DESC, sm2.fecha_hasta DESC NULLS FIRST
            )
            SELECT s.*
            FROM socio s
            LEFT JOIN membresias_activas ma ON ma.dni_socio = s.dni
            INNER JOIN ultimas_membresias um ON um.dni_socio = s.dni
            WHERE ma.id_sm IS NULL
              AND :hoy > um.fecha_hasta
              AND (:q IS NULL OR LOWER(s.nombre) LIKE :q OR s.dni LIKE :q)
            ORDER BY um.fecha_hasta DESC, s.dni ASC
            LIMIT :limit OFFSET :offset
            """, nativeQuery = true)
    java.util.List<Socio> buscarSociosVencidosNative(
            @Param("q") String q,
            @Param("limit") int limit,
            @Param("offset") int offset,
            LocalDate hoy
    );

    @Query(value = """
            SELECT s.* FROM socio s
            WHERE (:q IS NULL OR LOWER(s.nombre) LIKE :q OR s.dni LIKE :q)
              AND EXISTS (SELECT 1 FROM socio_membresia sm WHERE sm.dni_socio = s.dni
                          AND sm.activo = true AND sm.fecha_inicio > :hoy)
              AND NOT EXISTS (SELECT 1 FROM socio_membresia sm WHERE sm.dni_socio = s.dni
                              AND sm.activo = true AND sm.fecha_inicio <= :hoy
                              AND (sm.fecha_hasta IS NULL OR sm.fecha_hasta >= :hoy))
            ORDER BY (SELECT MIN(sm.fecha_inicio) FROM socio_membresia sm
                      WHERE sm.dni_socio = s.dni AND sm.activo = true AND sm.fecha_inicio > :hoy),
                     s.dni ASC
            LIMIT :limit OFFSET :offset
            """, nativeQuery = true)
    java.util.List<Socio> buscarSociosFuturosNative(@Param("q") String q, @Param("limit") int limit,
            @Param("offset") int offset, @Param("hoy") LocalDate hoy);

    // Búsqueda de socios SIN MEMBRESÍA ordenados alfabéticamente
    @Query(value = """
            SELECT s.*
            FROM socio s
            WHERE NOT EXISTS (
                SELECT 1 FROM socio_membresia sm WHERE sm.dni_socio = s.dni AND sm.activo = true
            )
            AND (:q IS NULL OR LOWER(s.nombre) LIKE :q OR s.dni LIKE :q)
            ORDER BY LOWER(s.nombre) ASC, s.dni ASC
            LIMIT :limit OFFSET :offset
            """, nativeQuery = true)
    java.util.List<Socio> buscarSociosSinMembresiaNative(
            @Param("q") String q,
            @Param("limit") int limit,
            @Param("offset") int offset
    );

    // Contador para buscarSociosTodos
    @Query(value = """
            SELECT COUNT(DISTINCT s.dni)
            FROM socio s
            WHERE :q IS NULL OR LOWER(s.nombre) LIKE :q OR s.dni LIKE :q
            """, nativeQuery = true)
    Long contarSociosTodosFiltrado(@Param("q") String q);

    @org.springframework.data.jpa.repository.Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = "UPDATE socio SET dni = :nuevoDni, version = version + 1 WHERE dni = :dniViejo", nativeQuery = true)
    void actualizarDni(@Param("dniViejo") String dniViejo, @Param("nuevoDni") String nuevoDni);
}
