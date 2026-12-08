package com.nexo.gestion.repository;

import com.nexo.gestion.entity.Asistencia;
import com.nexo.gestion.entity.AsistenciaSocioId;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.security.core.parameters.P;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;

public interface AsistenciaRepository extends JpaRepository<Asistencia, AsistenciaSocioId> {
    @EntityGraph(attributePaths = {"socio"})
    @Query("""
    SELECT a FROM Asistencia a
    JOIN a.socio s
    WHERE (LOWER(s.nombre) LIKE :q OR s.dni LIKE :q)
    ORDER BY a.idAsistencia.fechaHora DESC
    """)
    List<Asistencia> buscarPorNombreODni(@Param("q") String q);

    String FILTRO_REGISTRO = """
            FROM asistencia a JOIN socio s ON s.dni = a.dni
            WHERE (cast(:q as text) IS NULL OR lower(s.nombre) LIKE :q OR s.dni LIKE :q)
              AND (cast(:dniExacto as text) IS NULL OR a.dni = :dniExacto)
              AND a.fecha_hora >= (cast(:desde as timestamp) AT TIME ZONE 'America/Argentina/Buenos_Aires')
              AND a.fecha_hora < (cast(:hastaExclusivo as timestamp) AT TIME ZONE 'America/Argentina/Buenos_Aires')
            """;

    interface FilaRegistro {
        String getNombre();
        String getDni();
        String getFechaHora();
        String getEstado();
    }

    @Query(value = """
            SELECT s.nombre, a.dni, a.estado_asistencia AS estado,
              to_char(a.fecha_hora AT TIME ZONE 'America/Argentina/Buenos_Aires',
                      'YYYY-MM-DD"T"HH24:MI:SS.US') AS "fechaHora"
            """ + FILTRO_REGISTRO + " ORDER BY a.fecha_hora DESC, a.dni",
            countQuery = "SELECT COUNT(*) " + FILTRO_REGISTRO, nativeQuery = true)
    org.springframework.data.domain.Page<FilaRegistro> buscarAsistenciasPaginadas(
            @Param("q") String q,
            @Param("dniExacto") String dniExacto,
            @Param("desde") LocalDate desde,
            @Param("hastaExclusivo") LocalDate hastaExclusivo,
            org.springframework.data.domain.Pageable pageable
    );


    @EntityGraph(attributePaths = {"socio"})
    @Query(value = "SELECT * FROM ASISTENCIA ORDER BY FECHA_HORA DESC", nativeQuery = true)
    List<Asistencia> findAllOrdenadoPorFecha();


    @Query(value = """
    SELECT EXISTS (
        SELECT 1
        FROM asistencia a
        WHERE a.fecha_hora::date = CURRENT_DATE
          AND a.dni = :dni
    )
    """, nativeQuery = true)
    boolean socioVinoHoy(@Param("dni") String dni);

    @Query(value = "SELECT EXISTS (SELECT 1 FROM asistencia WHERE dni=:dni AND fecha_arg(fecha_hora)=:fecha)", nativeQuery = true)
    boolean existeEnFecha(String dni, LocalDate fecha);

    @Query("""
            SELECT a, cast(function('fecha_arg', a.idAsistencia.fechaHora) as LocalDate)
            FROM Asistencia a WHERE a.idAsistencia.dniSocio = :dni ORDER BY a.idAsistencia.fechaHora
            """)
    List<Object[]> asistenciasConFechaComercial(String dni);

    long countByContratoIdSm(Integer idSm);

    @Query(value = """
            SELECT COUNT(*) FROM ASISTENCIA A\s
            WHERE A.DNI = :dni AND
            (a.fecha_hora AT TIME ZONE 'America/Argentina/Buenos_Aires')
                >= date_trunc('week', CURRENT_TIMESTAMP AT TIME ZONE 'America/Argentina/Buenos_Aires')
            AND (a.fecha_hora AT TIME ZONE 'America/Argentina/Buenos_Aires')
                < date_trunc('week', CURRENT_TIMESTAMP AT TIME ZONE 'America/Argentina/Buenos_Aires') + INTERVAL '1 week'
            """, nativeQuery = true)

    Integer asistenciaSocioEstaSemana(@Param("dni") String dni);

    @Query(value = """
            SELECT COUNT(*) FROM ASISTENCIA A
            WHERE (a.fecha_hora AT TIME ZONE 'America/Argentina/Buenos_Aires')
                    >= date_trunc('month', CURRENT_TIMESTAMP AT TIME ZONE 'America/Argentina/Buenos_Aires')
              AND (a.fecha_hora AT TIME ZONE 'America/Argentina/Buenos_Aires')
                    < date_trunc('month', CURRENT_TIMESTAMP AT TIME ZONE 'America/Argentina/Buenos_Aires') + INTERVAL '1 month'
            """, nativeQuery = true)

    Integer asistenciasTotalMes();

    @Query(value = """
            WITH asistencias_por_socio AS (
              SELECT a.dni, COUNT(*) AS total
              FROM asistencia a
              WHERE (a.fecha_hora AT TIME ZONE 'America/Argentina/Buenos_Aires')
                      >= date_trunc('month', CURRENT_TIMESTAMP AT TIME ZONE 'America/Argentina/Buenos_Aires')
                AND (a.fecha_hora AT TIME ZONE 'America/Argentina/Buenos_Aires')::date
                      <= (CURRENT_TIMESTAMP AT TIME ZONE 'America/Argentina/Buenos_Aires')::date
              GROUP BY a.dni
            ),
            max_asistencias AS (
              SELECT MAX(total) AS max_total
              FROM asistencias_por_socio
            )
            SELECT\s
              s.*,
              m.max_total AS max_asistencias
            FROM asistencias_por_socio aps
            JOIN socio s ON s.dni = aps.dni
            JOIN max_asistencias m ON aps.total = m.max_total;
            
            """, nativeQuery = true)

    List<Object[]> sociosMasActivosMes();

    @Query(value = """
    SELECT
        d::date AS fecha,
        COUNT(a.dni) AS total
    FROM generate_series(
             date_trunc('month', CAST(:mes AS date)),
             date_trunc('month', CAST(:mes AS date)) + INTERVAL '1 month - 1 day',
             INTERVAL '1 day'
         ) d
    LEFT JOIN asistencia a
           ON (a.fecha_hora AT TIME ZONE 'America/Argentina/Buenos_Aires')::date = d::date
    GROUP BY d
    ORDER BY d
    """,
            nativeQuery = true)
    List<Object[]> cantidadAsistenciasPorDiaDelMes(@Param("mes") LocalDate mes);

    @Query(value = """
            SELECT COUNT(*) FROM asistencia A
            WHERE A.estado_asistencia = 'PENDIENTE' and A.DNI = :dni
            """, nativeQuery = true)
    Integer asistenciasPendientesSocio(@Param("dni") String dni);

    @Query(value = """
            SELECT A.FECHA_HORA FROM asistencia A
            WHERE A.estado_asistencia = 'PENDIENTE' and A.DNI = :dni
            ORDER BY A.FECHA_HORA ASC
            LIMIT 1
            """, nativeQuery = true)
    java.time.Instant fechaPrimeraAsistenciasPendiente(@Param("dni") String dni);

    @EntityGraph(attributePaths = {"socio"})
    @Query("""
    SELECT a
    FROM Asistencia a
    WHERE a.socio.dni = :dni
      AND a.estadoAsistencia = com.nexo.gestion.entity.EstadoAsistencia.PENDIENTE
      AND a.idAsistencia.fechaHora BETWEEN :inicio AND :fin
""")
    List<Asistencia> findPendientesEnRango(
            @Param("dni") String dni,
            @Param("inicio") java.time.LocalDateTime inicio,
            @Param("fin") java.time.LocalDateTime fin
    );

    // Hora pico: contar asistencias por hora del día (mes actual)
    @Query(value = """
        SELECT EXTRACT(HOUR FROM a.fecha_hora AT TIME ZONE 'America/Argentina/Buenos_Aires') AS hora,
               COUNT(*) AS total
        FROM asistencia a
        WHERE (a.fecha_hora AT TIME ZONE 'America/Argentina/Buenos_Aires')
                >= date_trunc('month', CURRENT_TIMESTAMP AT TIME ZONE 'America/Argentina/Buenos_Aires')
          AND (a.fecha_hora AT TIME ZONE 'America/Argentina/Buenos_Aires')
                < date_trunc('month', CURRENT_TIMESTAMP AT TIME ZONE 'America/Argentina/Buenos_Aires') + INTERVAL '1 month'
        GROUP BY hora
        ORDER BY total DESC, hora
        """, nativeQuery = true)
    List<Object[]> asistenciasPorHora();

    @Query(value = """
            SELECT COUNT(*) FROM asistencia a
            WHERE (a.fecha_hora AT TIME ZONE 'America/Argentina/Buenos_Aires')
                    >= date_trunc('month', CURRENT_TIMESTAMP AT TIME ZONE 'America/Argentina/Buenos_Aires') - INTERVAL '1 month'
              AND (a.fecha_hora AT TIME ZONE 'America/Argentina/Buenos_Aires')
                    < date_trunc('month', CURRENT_TIMESTAMP AT TIME ZONE 'America/Argentina/Buenos_Aires')
            """, nativeQuery = true)
    Integer asistenciasTotalMesAnterior();

    // Primera asistencia pendiente dentro de un rango de fechas
    @Query(value = """
            SELECT a.fecha_hora FROM asistencia a
            WHERE a.estado_asistencia = 'PENDIENTE' 
              AND a.dni = :dni
              AND a.fecha_hora >= CAST(:limiteInferior AS DATE)
            ORDER BY a.fecha_hora ASC
            LIMIT 1
            """, nativeQuery = true)
    java.time.Instant fechaPrimeraAsistenciaPendienteDentroDeRango(
            @Param("dni") String dni, 
            @Param("limiteInferior") LocalDate limiteInferior);

    // Contar asistencias pendientes del último mes (30 días)
    @Query(value = """
            SELECT COUNT(*) FROM asistencia a
            WHERE a.estado_asistencia = 'PENDIENTE'
              AND a.dni = :dni
              AND a.fecha_hora >= CURRENT_DATE - INTERVAL '30 days'
            """, nativeQuery = true)
    Integer asistenciasPendientesUltimoMes(@Param("dni") String dni);

    // Primera asistencia pendiente del último mes
    @Query(value = """
            SELECT a.fecha_hora FROM asistencia a
            WHERE a.estado_asistencia = 'PENDIENTE'
              AND a.dni = :dni
              AND a.fecha_hora >= CURRENT_DATE - INTERVAL '30 days'
            ORDER BY a.fecha_hora ASC
            LIMIT 1
            """, nativeQuery = true)
    java.time.Instant fechaPrimeraAsistenciaPendienteUltimoMes(@Param("dni") String dni);

    // Contar asistencias de HOY
    @Query(value = """
            SELECT COUNT(*) FROM asistencia a
            WHERE a.fecha_hora::date = CURRENT_DATE
            """, nativeQuery = true)
    Integer contarAsistenciasHoy();

}




