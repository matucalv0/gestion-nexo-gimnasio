package com.nexo.gestion.services;

import com.nexo.gestion.dto.DetallePagoCreateDTO;
import com.nexo.gestion.dto.PagoCreateDTO;
import com.nexo.gestion.entity.*;
import com.nexo.gestion.repository.*;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PagoDuracionTest {
    @Test
    void primeraContratacionDeUnDiaFinalizaElMismoDia() {
        var pagos = mock(PagoRepository.class);
        var socios = mock(SocioRepository.class);
        var empleados = mock(EmpleadoRepository.class);
        var medios = mock(MedioPagoRepository.class);
        var planes = mock(MembresiaRepository.class);
        var contratos = mock(SocioMembresiaRepository.class);
        var socio = new Socio("90000001", "sintetico");
        var plan = new Membresia("Un día", 1, BigDecimal.TEN);
        plan.setIdMembresia(1);
        when(socios.findById(anyString())).thenReturn(Optional.of(socio));
        when(empleados.findById(anyString())).thenReturn(Optional.of(new Empleado()));
        when(medios.findById(anyInt())).thenReturn(Optional.of(new MedioPago()));
        when(planes.findById(anyInt())).thenReturn(Optional.of(plan));
        when(pagos.save(any())).thenAnswer(i -> {
            Pago pago = i.getArgument(0);
            pago.setIdPago(1);
            return pago;
        });
        when(contratos.save(any())).thenAnswer(i -> i.getArgument(0));
        when(socios.bloquearIdentidadCobertura(anyString())).thenReturn(Optional.of(1L));
        var servicio = new PagoService(planes, pagos, mock(DetallePagoRepository.class), socios,
                empleados, medios, mock(ProductoRepository.class), contratos,
                new ContratacionService(contratos, mock(CoberturaRetroactivaService.class)),
                mock(ReconstruccionCoberturaService.class), mock(AtribucionAsistenciaService.class),
                mock(DescuentoRepository.class),
                new com.nexo.gestion.domain.RelojComercial(java.time.Clock.systemUTC()));
        var solicitud = new PagoCreateDTO(EstadoPago.PAGADO, socio.getDni(), 1, "90000002",
                List.of(new DetallePagoCreateDTO(1, null, null, null, 1)));
        LocalDate inicio = LocalDate.of(2028, 2, 29);
        solicitud.setFechaInicioMembresia(inicio);

        servicio.crearPago(solicitud);

        var contrato = org.mockito.ArgumentCaptor.forClass(SocioMembresia.class);
        verify(contratos).save(contrato.capture());
        assertEquals(inicio, contrato.getValue().getFechaInicio());
        assertEquals(inicio, contrato.getValue().getFechaHasta());
    }
}
