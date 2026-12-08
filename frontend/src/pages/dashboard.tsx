import { ArrowRight, CalendarDays, CreditCard, Users, UserRoundCheck } from "lucide-react"
import { Button } from "@/components/ui/button"
import { useState } from "react"
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card"
import { Sheet, SheetContent, SheetDescription, SheetHeader, SheetTitle, SheetTrigger } from "@/components/ui/sheet"
import { LocalPagination } from "@/components/local-pagination"
import { AttendanceRegister } from "@/components/attendance-register"
import { QueryState } from "@/components/query-state"
import { useQuery } from "@/hooks/use-query"
import type { Attendance, DashboardData, Page } from "@/lib/api"
import { date, days } from "@/lib/presentation"

export function Dashboard({ onExpired }: { onExpired: () => void }) {
  const [revision, setRevision] = useState(0)
  const dashboard = useQuery<DashboardData>("/dashboard", revision)
  const activity = useQuery<Page<Attendance>>("/asistencias?page=0&size=5", revision)
  const [page, setPage] = useState(0)
  const due = dashboard.data?.listaPorVencer ?? []
  return <div className="flex flex-col gap-7"><div><h1 className="text-3xl font-semibold tracking-tight">Panel</h1><p className="mt-1 text-muted-foreground">Un vistazo a lo que pasa hoy en tu gimnasio.</p></div>
    <QueryState loading={dashboard.loading} error={dashboard.error} onExpired={onExpired} />
    {dashboard.data && <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-4">{[
      { label: "Socios activos", value: dashboard.data.sociosActivos, icon: Users },
      { label: "Asistencias de hoy", value: dashboard.data.asistenciasHoy, icon: UserRoundCheck },
      { label: "Por vencer", value: dashboard.data.sociosPorVencer, icon: CalendarDays },
      { label: "Recaudación de hoy", value: dashboard.data.recaudacionHoy?.toLocaleString("es-AR", { style: "currency", currency: "ARS" }), icon: CreditCard },
    ].map(item => item.label === "Por vencer" ? <Sheet key={item.label}><SheetTrigger asChild><button type="button" className="w-full rounded-xl text-left focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-ring"><Card className="h-full"><CardHeader className="flex flex-row items-center justify-between"><CardDescription>{item.label}</CardDescription><item.icon className="size-4 text-muted-foreground" /></CardHeader><CardContent><p className="text-3xl font-semibold tracking-tight">{item.value ?? "—"}</p><p className="mt-2 text-xs text-muted-foreground">Ver socios próximos a vencer</p></CardContent></Card></button></SheetTrigger><SheetContent className="w-full overflow-y-auto sm:max-w-xl"><SheetHeader><SheetTitle>Próximos vencimientos</SheetTitle><SheetDescription>Fin de cobertura continua dentro de los próximos 7 días. {due.length} socios.</SheetDescription></SheetHeader><div className="flex flex-col gap-4 px-4 pb-6">{due.length === 0 && <p className="text-sm text-muted-foreground">No hay socios próximos a vencer.</p>}{due.slice(page * 10, page * 10 + 10).map(s => <div key={s.dni} className="flex flex-wrap items-start justify-between gap-3 border-b py-3"><div className="min-w-0"><p className="font-medium">{s.nombre}</p><p className="text-sm text-muted-foreground">DNI {s.dni} · {s.nombreMembresia ?? "Membresía"}</p><p className="text-sm">Cobertura continua hasta {date(s.finCoberturaContinua)} · {days(s.diasCoberturaContinua)} restantes</p>{s.fechaVencimiento && s.fechaVencimiento !== s.finCoberturaContinua && <p className="text-xs text-muted-foreground">Período vigente hasta {date(s.fechaVencimiento)} · {days(s.diasRestantes)} restantes</p>}</div><Button size="sm" variant="outline" asChild><a href={`#/socios/${encodeURIComponent(s.dni)}`}>Ver ficha</a></Button></div>)}<LocalPagination label="Páginas de próximos vencimientos" page={page} pages={Math.ceil(due.length / 10)} onChange={setPage} /></div></SheetContent></Sheet> : <Card key={item.label}><CardHeader className="flex flex-row items-center justify-between"><CardDescription>{item.label}</CardDescription><item.icon className="size-4 text-muted-foreground" /></CardHeader><CardContent><p className="text-3xl font-semibold tracking-tight">{item.value ?? "—"}</p></CardContent></Card>)}</div>}
    <div className="grid items-start gap-5 lg:grid-cols-3"><Card className="lg:col-span-2"><CardHeader><CardTitle>Asistencia</CardTitle><CardDescription>Registrá el ingreso de un socio.</CardDescription></CardHeader><CardContent><AttendanceRegister onExpired={onExpired} onRegistered={() => setRevision(value => value + 1)} /></CardContent></Card><Card><CardHeader><CardTitle>Accesos frecuentes</CardTitle><CardDescription>Lo que necesitás, a mano.</CardDescription></CardHeader><CardContent><Button variant="outline" className="w-full justify-between" asChild><a href="#/socios">Ver socios <ArrowRight /></a></Button></CardContent></Card></div>
    <Card><CardHeader><CardTitle>Actividad reciente</CardTitle><CardDescription>Últimas asistencias registradas.</CardDescription></CardHeader><CardContent><QueryState loading={activity.loading} error={activity.error} onExpired={onExpired} />{activity.data?.content.length === 0 && <p className="text-sm text-muted-foreground">No hay asistencias registradas.</p>}{activity.data?.content.map((a, i) => <div key={`${a.dni}-${a.fechaHora}-${i}`} className="flex flex-wrap items-center justify-between gap-3 border-t py-4 first:border-0"><div><p className="text-sm font-medium">{a.nombre}</p><p className="text-xs text-muted-foreground">DNI {a.dni}</p></div><div className="text-right"><p className="text-sm">{a.estado ?? "Asistencia"}</p><p className="text-xs text-muted-foreground">{date(a.fechaHora)} {a.fechaHora?.split("T")[1] ?? ""}</p></div></div>)}</CardContent></Card>
  </div>
}
