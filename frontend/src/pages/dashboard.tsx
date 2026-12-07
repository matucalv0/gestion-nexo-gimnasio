import { ArrowRight, CalendarDays, CreditCard, Users, UserRoundCheck } from "lucide-react"
import { Button } from "@/components/ui/button"
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card"
import { QueryState } from "@/components/query-state"
import { useQuery } from "@/hooks/use-query"
import type { Attendance, DashboardData, Page } from "@/lib/api"

export function Dashboard({ onExpired }: { onExpired: () => void }) {
  const dashboard = useQuery<DashboardData>("/dashboard")
  const activity = useQuery<Page<Attendance>>("/asistencias?page=0&size=5")
  return <div className="flex flex-col gap-7"><div><h1 className="text-3xl font-semibold tracking-tight">Panel</h1><p className="mt-1 text-muted-foreground">Un vistazo a lo que pasa hoy en tu gimnasio.</p></div>
    <QueryState loading={dashboard.loading} error={dashboard.error} onExpired={onExpired} />
    {dashboard.data && <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-4">{[
      { label: "Socios activos", value: dashboard.data.sociosActivos, icon: Users },
      { label: "Asistencias de hoy", value: dashboard.data.asistenciasHoy, icon: UserRoundCheck },
      { label: "Por vencer", value: dashboard.data.sociosPorVencer, icon: CalendarDays },
      { label: "Recaudación de hoy", value: dashboard.data.recaudacionHoy?.toLocaleString("es-AR", { style: "currency", currency: "ARS" }), icon: CreditCard },
    ].map(item => <Card key={item.label}><CardHeader className="flex flex-row items-center justify-between"><CardDescription>{item.label}</CardDescription><item.icon className="size-4 text-muted-foreground" /></CardHeader><CardContent><p className="text-3xl font-semibold tracking-tight">{item.value ?? "—"}</p></CardContent></Card>)}</div>}
    <div className="grid items-start gap-5 lg:grid-cols-3"><Card className="lg:col-span-2"><CardHeader><CardTitle>Asistencia</CardTitle><CardDescription>El registro de asistencia todavía no está habilitado en este frontend.</CardDescription></CardHeader><CardContent><Button variant="outline" asChild><a href="#/socios">Buscar socio <ArrowRight /></a></Button></CardContent></Card><Card><CardHeader><CardTitle>Accesos frecuentes</CardTitle><CardDescription>Lo que necesitás, a mano.</CardDescription></CardHeader><CardContent><Button variant="outline" className="w-full justify-between" asChild><a href="#/socios">Ver socios <ArrowRight /></a></Button></CardContent></Card></div>
    <Card><CardHeader><CardTitle>Actividad reciente</CardTitle><CardDescription>Últimas asistencias registradas.</CardDescription></CardHeader><CardContent><QueryState loading={activity.loading} error={activity.error} onExpired={onExpired} />{activity.data?.content.length === 0 && <p className="text-sm text-muted-foreground">No hay asistencias registradas.</p>}{activity.data?.content.map((a, i) => <div key={`${a.dni}-${a.fechaHora}-${i}`} className="flex flex-wrap items-center justify-between gap-3 border-t py-4 first:border-0"><div><p className="text-sm font-medium">{a.nombre}</p><p className="text-xs text-muted-foreground">DNI {a.dni}</p></div><div className="text-right"><p className="text-sm">{a.estado ?? "Asistencia"}</p><p className="text-xs text-muted-foreground">{a.fechaHora?.replace("T", " ")}</p></div></div>)}</CardContent></Card>
  </div>
}
