# Nexo · frontend en integración

La interfaz está aislada del frontend anterior. Esta vista previa es **solo para una instancia sintética protegida**; no configurarla con producción ni con una instancia de procedencia desconocida. No hay escrituras comerciales ni registro de asistencia desde este frontend.

## Iniciar la instancia sintética propia

Desde la raíz del worktree, con Docker Desktop y la imagen PostgreSQL requerida por la guardia:

```powershell
$run = [guid]::NewGuid().ToString('N')
.\scripts\iniciar-vista-h3.ps1 -Port 0 -RunId $run
```

Conservar esa terminal abierta. `NEXO_PREVIEW_READY` muestra el RunId, PID y puerto. Comprobar que el RunId es el elegido y que el PID es dueño del listener local:

```powershell
Get-NetTCPConnection -LocalAddress 127.0.0.1 -LocalPort <puerto> -State Listen
```

No conectar si PID o RunId no coinciden. Ver `docs/VISTA-PREVIA-H3.md` para las salvaguardas y detención por RunId. La imagen, el contenedor, la identidad de base y el entorno son verificados por `PostgresSandbox`.

## Iniciar React

En otra terminal, sustituir `<puerto>` por el puerto efectivo verificado de esa ejecución:

```powershell
cd C:\Users\matuc\Dev\worktrees\nexo-shadcn\frontend
npm ci
$env:NEXO_SYNTHETIC_PORT = '<puerto>'
npm run dev -- --host 127.0.0.1 --port 5173
```

Abrir la URL indicada por Vite. Si otra instancia Vite está activa, cerrarla antes de iniciar esta; no ejecutar `npm ci` mientras Vite está usando `node_modules` en Windows. El proxy local solo se habilita con un puerto explícito y permite GET y POST de login/logout. No es un control de seguridad de producción.

Usuarios sintéticos: `nexo-demo-admin` y `nexo-demo-empleado`; contraseña `Demo-Nexo-H3-2026!`. El login usa la cookie HttpOnly del backend, nunca guarda JWT ni contraseña en almacenamiento del navegador. Al recargar, `GET /auth/me` recupera la identidad y autoridades del contexto de seguridad. El servidor sigue siendo la autoridad de sesión y permisos.

**Cookies:** los puertos no aíslan cookies de un mismo host. Usar un perfil de navegador separado para esta vista previa y no mezclarla con otras sesiones locales.

## Alcance y validación

Las métricas, asistencia reciente, socios, fichas, membresías y pagos proceden del backend. La búsqueda y filtro de socios se ejecutan en el servidor. El historial de asistencia pagina la búsqueda del servidor por DNI desde 1900; como el contrato busca por coincidencia parcial, se muestran solo filas del DNI exacto y el total de páginas corresponde a la búsqueda. No se calculan importes, disponibilidad ni cobertura en el cliente.

```powershell
npm run build
npm run lint
```

`npm run build` incluye compilación TypeScript y genera `dist/`. El frontend anterior no se ha sustituido. Antes de cualquier convivencia productiva deben acordarse rutas, autenticación compartida, alcance de cookies, CSRF/SameSite, cabeceras, caché, rollback y empaquetado estático de Spring Boot. No se necesita Node en producción para servir un build estático, pero esa integración todavía no está implementada.
