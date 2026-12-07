export type ApiErrorKind = "auth" | "forbidden" | "network" | "server"

export class ApiError extends Error {
  kind: ApiErrorKind
  status?: number
  constructor(kind: ApiErrorKind, message: string, status?: number) {
    super(message)
    this.kind = kind
    this.status = status
  }
}

async function request<T>(path: string, init?: RequestInit): Promise<T> {
  let response: Response
  try {
    response = await fetch(`/api${path}`, {
      ...init,
      credentials: "same-origin",
      headers: { Accept: "application/json", ...(init?.headers ?? {}) },
    })
  } catch {
    throw new ApiError("network", "No se pudo conectar con el servidor sintético.")
  }
  if (response.status === 401) throw new ApiError("auth", "La sesión no es válida o ha expirado.", 401)
  if (response.status === 403) throw new ApiError("forbidden", "No tenés permisos para consultar esta información.", 403)
  if (response.status === 429) throw new ApiError("server", "Demasiados intentos de ingreso. Esperá unos minutos antes de reintentar.", 429)
  if ([502, 503, 504].includes(response.status)) throw new ApiError("network", "El servidor sintético no está disponible.", response.status)
  if (!response.ok) throw new ApiError("server", `La consulta falló (HTTP ${response.status}).`, response.status)
  if (response.status === 204) return null as T
  try {
    return await response.json() as T
  } catch {
    throw new ApiError("server", "El servidor devolvió una respuesta inesperada.")
  }
}

export const api = {
  get: <T>(path: string) => request<T>(path),
  login: (username: string, password: string) => request<LoginResponse>("/auth/login", {
    method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ username, password }),
  }),
  me: () => request<Session>("/auth/me"),
  logout: () => request<{ mensaje: string }>("/auth/logout", { method: "POST" }),
}

export type LoginResponse = { username: string; rol: string; dniEmpleado?: string }
export type Session = { username: string; roles: string[] }
export type Page<T> = { content: T[]; page: number; size: number; totalElements: number; totalPages: number }
export type DashboardData = { recaudacionHoy: number; sociosActivos: number; sociosPorVencer: number; asistenciasHoy: number }
export type Attendance = { dni: string; nombre: string; fechaHora: string; estado: string | null }
export type Membership = { idSm: number; nombreMembresia: string | null; fechaInicio: string; fechaHasta: string; estadoCobertura: string | null }
export type Member = { dni: string; nombre: string; telefono: string | null; email: string | null; activo: boolean; nombreMembresia: string | null; fechaVencimiento: string | null; ultimaAsistencia: string | null; contratacionesFuturas: Membership[] | null }
export type MemberDetail = { dni: string; nombre: string; telefono: string | null; email: string | null; activo: boolean; nombreMembresia: string | null; tieneMembresiaVigente: boolean; fechaVencimientoMembresia: string | null; contratacionesFuturas: Membership[] | null }
export type Payment = { idPago: number; estado: string; fecha: string; monto: number; detalles: { tipo: string; nombre: string; cantidad: number; precioUnitario: number }[] }
