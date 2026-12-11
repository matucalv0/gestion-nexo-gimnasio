# Candidato V14.0.2 — corrección de zona horaria comercial

Base: `ba11cf0` (`v14.0.1`).

**Veredicto: APPROVED.** Validación manual confirmada por el usuario el 2026-12-10: la corrección
del día comercial funciona correctamente. Autorizado el cierre, la publicación y el despliegue
productivo como `v14.0.2`.

## 1. Síntoma

A partir de las 21:00 (hora argentina) las asistencias del día desaparecían del panel y de los
listados: el día en UTC ya había cambiado aunque en Argentina todavía fuera el mismo día.
También podían cambiar recaudación, gastos, vencimientos y coberturas antes de la medianoche real.

## 2. Causa raíz (demostrada)

Tres fuentes temporales distintas convivían en el sistema:

1. **PostgreSQL**: consultas con `CURRENT_DATE`, `CURRENT_TIMESTAMP`, `now()` y comparaciones
   `fecha_hora::date`. El contenedor de producción corre en UTC, así que `CURRENT_DATE` cambiaba a
   las 21:00 ART.
2. **JVM**: `LocalDate.now()` / `LocalDateTime.now()` usaban la zona del servidor. Si la JVM no
   estaba en ART, la fecha de negocio era otra.
3. **Navegador**: `new Date().toISOString().split("T")[0]` tomaba la fecha UTC, no la argentina, y
   el encabezado del home usaba la zona del navegador.

Además se comprobó con un sondeo JDBC sobre `postgres:16` que escribir un `LocalDateTime` en una
columna `timestamptz` depende del timezone de sesión: el mismo valor de pared `23:00` quedaba
guardado como `23:00Z` con sesión UTC y como `02:00Z` con sesión ART. Esa era la vía por la que la
corrección de lecturas sola no alcanzaba: también había que fijar cómo se escribe la asistencia.

## 3. Modelo temporal adoptado

`RelojComercial` (componente inyectable) distingue:

| Concepto | Método | Uso |
|---|---|---|
| Instante real | `instante()` | Persistencia de acontecimientos (`timestamptz`), registro tardío |
| Hora comercial | `ahora()` | Hora de pared ART para `gasto.fecha` y DTOs |
| Fecha comercial | `hoy()` | Consultas, reglas de cobertura, vencimientos, cierres |

Zona única: `America/Argentina/Buenos_Aires` (`CoberturaTemporal.ZONA_COMERCIAL`). El día comercial
va de `00:00:00` a `23:59:59.999…`, independiente de la zona del SO, de la JVM, de PostgreSQL y del
navegador.

## 4. Cambios principales

- **Nuevos**: `domain/RelojComercial.java`, `config/RelojConfig.java` (bean `Clock` en ART),
  `controller/RelojSimulacionController.java` (panel local), pruebas y scripts de validación.
- **`CoberturaTemporal`**: `hoy()`, `fechaComercial(Instant)`, `horaComercial(Instant)`,
  `instanteComercial(LocalDateTime)`, `inicioDia`, `finDiaExclusivo`.
- **`AsistenciaSocioId`**: la PK pasó de `LocalDateTime` a `Instant`, eliminando la dependencia del
  timezone de sesión al escribir `timestamptz`.
- **Repositorios**: se quitaron `CURRENT_DATE` / `CURRENT_TIMESTAMP` de `AsistenciaRepository`,
  `SocioMembresiaRepository`, `PagoRepository` y `GastoRepository`; todas las consultas reciben
  `:hoy` o rangos `Instant` calculados en Java.
- **Servicios**: `SocioService`, `AsistenciaService`, `DashboardService`, `PagoService`,
  `FinanzaService`, `RutinaService`, `ReprogramacionService`, `GastoService` y
  `MembresiaNotificacionJob` usan `RelojComercial`.
- **`MembresiaNotificacionJob`**: `@Scheduled(zone = "America/Argentina/Buenos_Aires")` y corrida
  diaria con `reloj.hoy()`.
- **Frontend**: `home.js`, `finanzas.js`, `pagos.js`, `asistencias.js` y `socios.js` usan
  `fechaComercialISO()`; el encabezado del home formatea con `Intl` y zona ART explícita.
- **`PagoService`**: la fecha del pago se fija siempre con el reloj comercial (antes, una venta
  sólo de productos conservaba el default de la entidad y no seguía la simulación).
- **`DataInitializer`**: la creación de admin y medios de pago quedó detrás de
  `nexo.inicializacion.habilitada` (por defecto `false`), para poder levantar una instancia local
  descartable sin cambiar el comportamiento actual.
- **Sin migraciones nuevas**: no hubo cambio de esquema; `fecha_hora` sigue siendo `timestamptz`.

## 5. Pruebas

Ejecutadas con variables `DB_*` limpias, `-Duser.timezone=UTC` y PostgreSQL descartable.

| Prueba | Resultado |
|---|---|
| `RelojComercialTest` (20:59:59, 21:00:00, 23:59:59, 00:00:00, mes/año, offset ART, simulación) | 8/8 |
| `CoberturaTemporalTest` | 6/6 |
| `ZonaHorariaNavegadorTest` (`node --test` con TZ UTC, ART, Kiritimati, Pago Pago, Tehran) | 1/1 |
| `ZonaHorariaComercialPostgresTest` (JVM UTC y Kiritimati, PostgreSQL UTC, histórico, imputación financiera, vencimiento/cobertura a las 21:00 y 00:00) | 2/2 |
| `PagoDuracionPostgresTest` (renovaciones/contratos) | 1/1 |
| `RetroactividadPostgresTest` | 10/10 |
| `AnulacionAsistenciaPostgresTest` | 3/3 |
| `ReprogramacionPostgresTest` | 1/1 |
| `IntegridadN2PostgresTest`, `MembresiasFrontendTest`, `NexoContextSmokeTest`, `PostgresSandboxTest`, `SpringSourcesGuardTest`, `BootInterceptionTest` | 11/11 |
| `MembresiaNotificacionJobTest` / `MembresiaNotificacionConcurrenciaTest` | 5/5 |
| `ZonaHorariaComercialPostgresTest` + `PagoDuracionPostgresTest` con `-Dnexo.test.postgres=14.24` | 3/3 |

Comprobaciones adicionales:

- `./mvnw -o -q clean compile` → OK.
- Búsqueda de control: no quedan `CURRENT_DATE`, `CURRENT_TIMESTAMP` ni `NOW()` en código de
  negocio; sólo defaults de esquema y de entidad. `LocalDate.now()`/`Instant.now()` sólo aparecen
  en `CoberturaTemporal` y en defaults de entidad.
- La suite con `@SpringBootTest` (`AsistenciaTest`, `PagoTest`, `FinanzaServiceTest`, etc.) sigue
  bloqueada por el guardián `BlockIntegrationEnvironment`, igual que antes de este cambio; no se
  debilitó ninguna guardia.

## 6. Instancia local con reloj simulado

```powershell
.\scripts\iniciar-simulacion-reloj.ps1 -Recrear
```

- PostgreSQL 16 descartable en `127.0.0.1:55432` (UTC, como producción).
- JVM en UTC a propósito (`-Duser.timezone=UTC`).
- App en `http://127.0.0.1:8080`, usuario `admin` / `admin-local-123` (sólo local).
- Panel disponible únicamente con `--nexo.reloj.simulacion-habilitada=true` y perfil distinto de
  `prod`; en producción no existe aunque la propiedad se active por error.

Endpoints (requieren ADMIN):

```
GET  /simulacion/reloj
POST /simulacion/reloj/fecha?fecha=2026-03-31&hora=21:00:00
POST /simulacion/reloj            {"instante":"2026-04-01T00:00:00Z"}
POST /simulacion/reloj/reiniciar
```

Verificado en la instancia local: simular `2026-03-31 21:00 ART` devuelve
`fechaComercial=2026-03-31`, `horaComercial=21:00`, con el instante interno
`2026-04-01T00:00:00Z`. El dashboard consulta con esa fecha comercial y el reinicio vuelve al reloj
real. `.\scripts\detener-simulacion-reloj.ps1` elimina el contenedor.

## 7. Riesgos residuales

- `gasto.fecha` es `timestamp without time zone` y guarda hora de pared ART por convención
  histórica. Si un proceso externo escribiera esa columna en UTC, quedaría desfasado. No se migró
  porque no hay evidencia de datos incorrectos.
- `Pago.fecha` y `socio_membresia.fecha_*` son `date`: correctos por definición, pero dependen de
  que todo alta pase por `RelojComercial`.
- Queda un default `CoberturaTemporal.hoy()` en `SocioRepository.buscarSociosPaginados(...)` usado
  sólo por pruebas heredadas; producción siempre pasa la fecha.
- El encabezado del home muestra la fecha real del navegador: durante una simulación manual de otro
  día, el encabezado no refleja el día simulado (los datos sí). Es esperable y no afecta reglas.
- No se incorporó el rediseño experimental ni se tocaron datos reales.

## 8. Veredicto y validación manual

- **Estado**: APPROVED.
- **Validación manual**: confirmada por el usuario el 2026-12-10. El cambio de día comercial se
  comporta correctamente con la zona `America/Argentina/Buenos_Aires`.
- **Alcance aprobado**: corrección del día comercial y sus pruebas; sin migraciones nuevas, sin
  cambios de esquema y sin el rediseño experimental.
- **Cierre**: commit atómico y tag anotado `v14.0.2`; publicación de `master` y del tag;
  despliegue productivo reutilizando el procedimiento de `v14.0.1`.
