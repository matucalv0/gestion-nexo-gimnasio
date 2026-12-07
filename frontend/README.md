# Nexo · piloto de interfaz

Este proyecto es independiente del frontend existente. Todos los nombres, documentos, importes, estados, fechas, indicadores y movimientos son **sintéticos**. No usa datos del backend ni inicia sesión; la identidad mostrada es ficticia. El registro de asistencia y las operaciones financieras no están implementados.

## Ejecutar

Con Node.js compatible con Vite 8:

```powershell
cd C:\Users\matuc\Dev\worktrees\nexo-shadcn\frontend
npm ci
npm run dev -- --host 127.0.0.1 --port 5173
```

Abrir `http://127.0.0.1:5173/`. Para verificar la compilación y TypeScript: `npm run build`. El servidor Vite es solo para desarrollo; `npm run build` produce archivos estáticos en `dist/`.

El piloto ofrece búsqueda, filtrado, paginación y navegación entre fichas sobre ejemplos locales; el selector de tema se guarda en el navegador. El registro rápido permite buscar y abrir una ficha, pero no registra asistencias. No usar para operaciones reales.

## Integración y convivencia posteriores

La integración real **no está implementada ni validada**. Los contratos inspeccionados incluyen `GET /dashboard`, `GET /socios/listado-extendido`, `GET /socios/{dni}`, `GET /socios/{dni}/membresias` y `GET /socios/{dni}/pagos`, protegidos para ADMIN/EMPLEADO. `POST /auth/login` emite `jwt` HttpOnly, SameSite Strict, path `/`; la sesión no debe replicarse en almacenamiento JS. Las autorizaciones y las reglas de cobertura, pagos y asistencias pertenecen al servidor.

Antes de integrar, preparar una instancia Spring y PostgreSQL explícitamente sintéticos y protegidos con las salvaguardas de pruebas existentes. Validar ahí sesión, roles, expiración, errores y cookies; no dirigir el servidor de desarrollo a producción. Diseñar un proxy local explícito al entorno sintético y conservar el mismo origen y las políticas existentes; nunca desactivar autenticación o seguridad para el piloto.

Para una sustitución gradual, acordar un prefijo aislado para la SPA y rutas de API sin colisiones, mantener frontend anterior y nuevo en paralelo y entregar el build estático desde Spring Boot sin Node en producción. La resolución de rutas SPA, el alcance de cookies, logout, CSRF/SameSite, cabeceras de seguridad, caché y rollback requieren pruebas de integración antes de cualquier despliegue. No se ha implementado esa convivencia.
