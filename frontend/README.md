# Nexo · frontend en integración

La interfaz está aislada del frontend anterior. Esta vista previa es **solo para una instancia sintética protegida**; no configurarla con producción ni con una instancia de procedencia desconocida. El registro de asistencia está habilitado; las demás escrituras comerciales no lo están.

## Iniciar la instancia sintética propia

Con Docker Desktop activo y las dependencias de `frontend/` instaladas, abrir PowerShell en la raíz del worktree:

```powershell
cd C:\Users\matuc\Dev\worktrees\nexo-shadcn
.\scripts\iniciar-react-sintetico.ps1
```

El script genera un RunId, inicia H3 con puerto dinámico, verifica el PID, el puerto y el árbol de procesos antes de conectar Vite, y muestra la URL `http://127.0.0.1:5177/`. Si el puerto está ocupado, usar `-FrontendPort 5178` u otro puerto libre. Los procesos quedan bajo el control del usuario, no de la herramienta de OpenCode. Conservar el RunId impreso.

```powershell
.\scripts\detener-react-sintetico.ps1 -RunId <RunId-impreso>
```

El script de detención verifica PID, hora de creación y listener antes de afectar únicamente esa ejecución. Los archivos de estado y registros se guardan en `target/`. Si falla la verificación, no fuerza la detención. Ver `docs/VISTA-PREVIA-H3.md` para el funcionamiento de H3; `PostgresSandbox` verifica la imagen, contenedor, identidad de base y entorno.

`-R11` agrega socios ficticios con vencimientos variados, cobertura futura, renovaciones y discontinuidades, exclusivamente dentro del contenedor descartable. La semilla H3 también incluye pagos y asistencias.

## Instalación de dependencias

Solo antes del primer arranque o al cambiar el lockfile, y con Vite detenido:

```powershell
cd C:\Users\matuc\Dev\worktrees\nexo-shadcn\frontend
npm ci
```

No ejecutar `npm ci` mientras Vite está usando `node_modules` en Windows. El proxy local solo se habilita con un puerto explícito y permite GET, POST de login/logout y POST de asistencia por DNI. No es un control de seguridad de producción.

Usuarios sintéticos: `nexo-demo-admin` y `nexo-demo-empleado`; contraseña `Demo-Nexo-H3-2026!`. El login usa la cookie HttpOnly del backend, nunca guarda JWT ni contraseña en almacenamiento del navegador. Al recargar, `GET /auth/me` recupera la identidad y autoridades del contexto de seguridad. El servidor sigue siendo la autoridad de sesión y permisos.

**Cookies:** los puertos no aíslan cookies de un mismo host. Usar un perfil de navegador separado para esta vista previa y no mezclarla con otras sesiones locales.

## Alcance y validación

Las métricas, asistencia reciente, socios, fichas, membresías y pagos proceden del backend. La búsqueda y filtro de socios se ejecutan en el servidor. El historial de asistencia usa `dniExacto` antes de paginar; la búsqueda `q` anterior mantiene su comportamiento parcial. No se calculan importes, disponibilidad ni cobertura en el cliente.

El registro rápido usa `POST /socios/{dni}/asistencias`, permitido para ADMIN y EMPLEADO. El servidor aplica la regla de una asistencia diaria y decide su atribución; la respuesta de creación no comunica si es válida o pendiente. Ante pérdida de respuesta o error de servidor, el resultado es incierto: consultar el historial antes de repetir. La restricción de duplicado diario no equivale a una clave de idempotencia ni garantiza reconciliar una respuesta perdida.

El listado usa `GET /socios`: activos se ordenan por vencimiento ascendente, vencidos por vencimiento descendente y programados por próximo inicio ascendente, antes de paginar; el DNI es el desempate final. Todos y sin membresía conservan su orden por nombre y DNI.

Acciones diferidas: registrar cobro o renovación (ADMIN y EMPLEADO), editar socio (ADMIN y EMPLEADO), exportar socios y anular o eliminar pagos (ADMIN), reprogramación y corrección de cobertura (según permisos y condiciones del contrato). No se ofrecen controles aparentando que funcionan. Los pagos exponen el identificador del medio, su nombre actual y el identificador de descuento registrado; no existe una instantánea histórica del importe o porcentaje del descuento, y no se infiere.

### R1.2: historial y próximas coberturas a vencer

El historial de membresías se pagina localmente de a 10 porque el contrato actual devuelve todos los períodos; no se limita la consulta al servidor. La card del Panel utiliza `listaPorVencer` del mismo `GET /dashboard` que produce el contador: el fin de la cobertura continua dentro de los próximos siete días, no necesariamente el vencimiento del período vigente. El Sheet pagina localmente esa lista completa.

### Requisito obligatorio R4: anular pago

La ficha anterior permite a ADMIN **Anular pago** mediante `PATCH /pagos/{id}/anular`, con confirmación que muestra importe y efectos; la operación no está habilitada en este frontend. En R4 debe ubicarse en un `DropdownMenu` por pago y confirmarse mediante `AlertDialog`; no ofrecerla para pagos anulados o eliminados. Se debe deshabilitar el envío durante la solicitud, presentar los conflictos del servidor y, tras éxito, actualizar pagos y cobertura. Ante un error de conexión no afirmar éxito ni repetir ciegamente: indicar que se consulte el historial.

La operación marca el pago como ANULADO, repone stock de productos y, cuando corresponda, desactiva la contratación vinculada, reconstruye cobertura dependiente, reevalúa atribuciones y estado del socio. Es transaccional; rechaza pagos ya terminales, vínculos ambiguos y otros pagos no terminales vinculados a la contratación, además de conflictos de reconstrucción. Los informes financieros deben respetar el estado real; no presentar la anulación como simple borrado visual ni prometer una devolución de dinero.

```powershell
npm run build
npm run lint
```

`npm run build` incluye compilación TypeScript y genera `dist/`. El frontend anterior no se ha sustituido. Antes de cualquier convivencia productiva deben acordarse rutas, autenticación compartida, alcance de cookies, CSRF/SameSite, cabeceras, caché, rollback y empaquetado estático de Spring Boot. No se necesita Node en producción para servir un build estático, pero esa integración todavía no está implementada.
