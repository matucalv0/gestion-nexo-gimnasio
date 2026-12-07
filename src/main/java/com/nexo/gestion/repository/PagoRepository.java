package com.nexo.gestion.repository;

import com.nexo.gestion.dto.PagoPorFechaDTO;
import com.nexo.gestion.dto.PlanMasVendidoMesDTO;
import com.nexo.gestion.dto.ProductoMasVendidoMesDTO;
import com.nexo.gestion.entity.Pago;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface PagoRepository extends JpaRepository<Pago, Integer> {
    String HOY_COMERCIAL = "CAST(CURRENT_TIMESTAMP AT TIME ZONE 'America/Argentina/Buenos_Aires' AS date)";
    @Query(value = "SELECT s.identidad_cobertura FROM pago p JOIN socio s ON s.dni=p.dni_socio WHERE p.id_pago=:id",
            nativeQuery = true)
    Optional<Long> identidadSocioDelPago(int id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Pago p WHERE p.idPago=:id")
    Optional<Pago> bloquearPago(int id);

    @Query(value = """
            SELECT EXISTS (
                SELECT 1 FROM detalle_pago d JOIN pago p ON p.id_pago = d.id_pago
                WHERE d.id_sm = :idContrato AND p.id_pago <> :idPago
                  AND p.estado IS DISTINCT FROM 'ANULADO' AND p.estado IS DISTINCT FROM 'ELIMINADO'
            )
            """, nativeQuery = true)
    boolean existeOtroPagoNoTerminal(int idContrato, int idPago);

    @Query(value = """
            SELECT DISTINCT p.id_pago FROM detalle_pago d JOIN pago p ON p.id_pago = d.id_pago
            WHERE d.id_sm = :idContrato
              AND p.estado IS DISTINCT FROM 'ANULADO' AND p.estado IS DISTINCT FROM 'ELIMINADO'
            ORDER BY p.id_pago
            """, nativeQuery = true)
    List<Integer> pagosNoTerminalesDelContrato(int idContrato);

    @Query(value = "SELECT DISTINCT id_producto FROM detalle_pago WHERE id_pago=:id AND id_producto IS NOT NULL",
            nativeQuery = true)
    List<Integer> productosDelPago(int id);
    @Query(value = "SELECT SUM(D.SUBTOTAL) FROM DETALLE_PAGO D WHERE D.ID_PAGO = :idPago",  nativeQuery = true)
    BigDecimal sumarSubtotales(@Param("idPago") Integer id_pago);
    @Query(value = "SELECT * FROM PAGO P WHERE P.DNI_SOCIO = :dni ORDER BY P.FECHA DESC NULLS LAST, P.ID_PAGO DESC", nativeQuery = true)
    List<Pago> buscarPagosPorSocio(@Param("dni") String dni);
    @Query("SELECT new com.nexo.gestion.dto.PagoPorFechaDTO(p.fecha, SUM(p.monto)) " +
            "FROM Pago p " +
            "WHERE p.estado = com.nexo.gestion.entity.EstadoPago.PAGADO " +
            "GROUP BY p.fecha " +
            "ORDER BY p.fecha ASC")
    List<PagoPorFechaDTO> totalPagosPorFecha();

    @Query(value = "SELECT p.fecha, SUM(p.monto) FROM pago p WHERE p.fecha >= " + HOY_COMERCIAL
            + " - INTERVAL '7' DAY AND p.estado = 'PAGADO' GROUP BY p.fecha ORDER BY p.fecha ASC", nativeQuery = true)
    List<Object[]> totalPagosUltimaSemana();

    @Query(value = """
        SELECT EXTRACT(YEAR FROM p.fecha) AS anio,
               EXTRACT(MONTH FROM p.fecha) AS mes,
               SUM(p.monto) AS total
        FROM pago p
        WHERE p.estado = 'PAGADO'
        GROUP BY EXTRACT(YEAR FROM p.fecha), EXTRACT(MONTH FROM p.fecha)
        ORDER BY anio ASC, mes ASC
        """, nativeQuery = true)
    List<Object[]> totalPagosPorMes();

    @Query(value = "SELECT SUM(p.monto) FROM pago p WHERE p.fecha = " + HOY_COMERCIAL
            + " AND p.estado = 'PAGADO'", nativeQuery = true)

    BigDecimal totalRecaudadoHoy();

    @Query(value = """
            SELECT SUM(p.monto)
            FROM pago p
            WHERE p.fecha >= date_trunc('week', CURRENT_TIMESTAMP AT TIME ZONE 'America/Argentina/Buenos_Aires')::date
             AND p.fecha <  (date_trunc('week', CURRENT_TIMESTAMP AT TIME ZONE 'America/Argentina/Buenos_Aires') + INTERVAL '1 week')::date
             AND p.estado = 'PAGADO'
            """, nativeQuery = true)

    BigDecimal totalRecaudadoSemana();

    @Query(value = """
            SELECT SUM(p.monto)
            FROM pago p
            WHERE p.fecha >= date_trunc('month', CURRENT_TIMESTAMP AT TIME ZONE 'America/Argentina/Buenos_Aires')::date
              AND p.fecha <  (date_trunc('month', CURRENT_TIMESTAMP AT TIME ZONE 'America/Argentina/Buenos_Aires') + INTERVAL '1 month')::date
              AND p.estado = 'PAGADO'
            """, nativeQuery = true)

    BigDecimal totalRecaudadoMes();

    @Query(value = """
            SELECT SUM(d.cantidad * d.precio_unitario)
            FROM detalle_pago d
            JOIN pago p ON p.id_pago = d.id_pago
            WHERE d.id_producto IS NOT NULL
              AND p.fecha >= date_trunc('month', CURRENT_DATE)
              AND p.fecha <  date_trunc('month', CURRENT_DATE) + INTERVAL '1 month'
              AND p.estado = 'PAGADO'
            """, nativeQuery = true)

    BigDecimal totalRecaudadoMesProductos();

    @Query(value = """
            SELECT SUM(d.cantidad * d.precio_unitario)
            FROM detalle_pago d
            JOIN pago p ON p.id_pago = d.id_pago
            WHERE d.id_sm IS NOT NULL
              AND p.fecha >= date_trunc('month', CURRENT_DATE)
              AND p.fecha <  date_trunc('month', CURRENT_DATE) + INTERVAL '1 month'
              AND p.estado = 'PAGADO'
            """, nativeQuery = true)
    BigDecimal totalRecaudadoMesPlanes();


    @EntityGraph(attributePaths = {"detalles", "socio", "empleado", "medioPago", "descuento", "detalles.producto", "detalles.socioMembresia"})
    List<Pago> findByEstadoNotInOrderByFechaDesc(List<com.nexo.gestion.entity.EstadoPago> estados);

    @EntityGraph(attributePaths = {"detalles", "socio", "empleado", "medioPago", "descuento", "detalles.producto", "detalles.socioMembresia"})
    List<Pago> findAllByOrderByFechaDesc();

    @EntityGraph(attributePaths = {"detalles", "socio", "empleado", "medioPago", "descuento", "detalles.producto", "detalles.socioMembresia"})
    Optional<Pago> findByIdempotencyKey(String idempotencyKey);

    
    @EntityGraph(attributePaths = {"detalles", "socio", "empleado", "medioPago", "descuento", "detalles.producto", "detalles.socioMembresia"})
    @Query("SELECT p FROM Pago p WHERE p.fecha >= :desde AND p.fecha <= :hasta AND p.estado NOT IN (com.nexo.gestion.entity.EstadoPago.ELIMINADO, com.nexo.gestion.entity.EstadoPago.ANULADO) ORDER BY p.fecha DESC")
    org.springframework.data.domain.Page<Pago> findByFechaBetweenOrderByFechaDesc(
            @Param("desde") LocalDate desde,
            @Param("hasta") LocalDate hasta,
            org.springframework.data.domain.Pageable pageable
    );

    @Query(value = """
            SELECT
              PR.nombre,
              COALESCE(SUM(DP.cantidad), 0) AS total_vendidos
            FROM pago P
            JOIN detalle_pago DP ON P.id_pago = DP.id_pago
            JOIN producto PR ON DP.id_producto = PR.id_producto
            WHERE DP.id_sm IS NULL
              AND P.fecha >= date_trunc('month', CURRENT_DATE)
              AND P.fecha <  date_trunc('month', CURRENT_DATE) + INTERVAL '1 month'
              AND P.estado = 'PAGADO'
            GROUP BY PR.nombre
            ORDER BY total_vendidos DESC
            LIMIT 1;
            """, nativeQuery = true)
    List<Object[]> productoMasVendidoEnELMes();

    @Query(value = """
            SELECT
              m.nombre,
              COUNT(*) AS total_vendidos
            FROM pago P
            JOIN detalle_pago DP ON P.id_pago = DP.id_pago
            JOIN socio_membresia sm ON DP.id_sm = sm.id_sm
            JOIN membresia m ON sm.id_membresia = m.id_membresia
            WHERE DP.id_producto IS NULL
              AND P.fecha >= date_trunc('month', CURRENT_DATE)
              AND P.fecha <  date_trunc('month', CURRENT_DATE) + INTERVAL '1 month'
              AND P.estado = 'PAGADO'
            GROUP BY m.nombre
            ORDER BY total_vendidos DESC
            LIMIT 1;
            """, nativeQuery = true)

    List<Object[]> planMasVendidoMensual();

    @Query(value = """
            SELECT COALESCE(COUNT(*), 0)
                        FROM pago p
                        WHERE p.fecha >= date_trunc('month', CURRENT_DATE)
                        AND p.fecha <  date_trunc('month', CURRENT_DATE) + INTERVAL '1 month'
                        AND p.estado = 'PAGADO'
            """, nativeQuery = true)
    Integer cantidadPagosMesActual();




}
