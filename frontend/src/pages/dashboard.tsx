import { ArrowRight, CalendarDays, CreditCard, Search, Users, UserRoundCheck } from "lucide-react"
import { useState } from "react"
import { Button } from "@/components/ui/button"
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card"
import { Input } from "@/components/ui/input"
import { MemberIdentity, Status } from "@/components/member-ui"
import { members } from "@/features/demo"

export function Dashboard() {
  const [query, setQuery] = useState("")
  const results = query.trim() ? members.filter(m => `${m.name} ${m.dni}`.toLowerCase().includes(query.toLowerCase())) : []
  return <div className="flex flex-col gap-7">
    <div><p className="mb-1 text-sm text-muted-foreground">Lunes, 7 de diciembre de 2026 · Ejemplo</p><h1 className="text-3xl font-semibold tracking-tight">Buen día 👋</h1><p className="mt-1 text-muted-foreground">Un vistazo a lo que pasa hoy en tu gimnasio.</p></div>
    <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
      {[{ label: "Socios activos", value: "248", detail: "Con cobertura vigente", icon: Users }, { label: "Asistencias de hoy", value: "36", detail: "Ingresos registrados", icon: UserRoundCheck }, { label: "Por vencer", value: "12", detail: "Coberturas próximas a vencer", icon: CalendarDays }, { label: "Recaudación de hoy", value: "$ 185.000", detail: "Pagos registrados", icon: CreditCard }].map(item => <Card key={item.label}><CardHeader className="flex flex-row items-center justify-between"><CardDescription>{item.label}</CardDescription><item.icon className="size-4 text-muted-foreground" /></CardHeader><CardContent><p className="text-3xl font-semibold tracking-tight">{item.value}</p><p className="mt-2 text-xs text-muted-foreground">{item.detail}</p></CardContent></Card>)}
    </div>
    <div className="grid items-start gap-5 lg:grid-cols-3">
      <Card className="lg:col-span-2"><CardHeader><CardTitle>Registro rápido de asistencia</CardTitle><CardDescription>Buscá un socio para consultar su ficha. El registro no está habilitado en el piloto.</CardDescription></CardHeader><CardContent className="flex flex-col gap-4"><div className="relative"><Search className="absolute top-2.5 left-3 size-4 text-muted-foreground" /><Input className="pl-9" aria-label="Buscar socio para asistencia" placeholder="Buscar por nombre o DNI..." value={query} onChange={e => setQuery(e.target.value)} /></div>{query && (results.length ? <div className="flex flex-col gap-3">{results.map(m => <a key={m.dni} href={`#/socios/${m.dni}`} className="flex items-center justify-between gap-2 rounded-md border p-3 hover:bg-muted"><MemberIdentity member={m} /><Status status={m.status} /></a>)}</div> : <p className="text-sm text-muted-foreground">No se encontraron socios de ejemplo.</p>)}<div className="rounded-md border border-dashed p-5 text-center"><p className="text-sm font-medium">Buscá para comenzar</p><p className="mt-1 text-xs text-muted-foreground">La asistencia real requiere integración y validación en el servidor.</p></div></CardContent></Card>
      <Card><CardHeader><CardTitle>Accesos frecuentes</CardTitle><CardDescription>Lo que necesitás, a mano.</CardDescription></CardHeader><CardContent><Button variant="outline" className="w-full justify-between" asChild><a href="#/socios"><span className="flex items-center gap-2"><Users /> Ver socios</span><ArrowRight /></a></Button><p className="mt-4 text-xs text-muted-foreground">Más acciones estarán disponibles en futuras etapas.</p></CardContent></Card>
    </div>
    <Card><CardHeader><CardTitle>Actividad reciente</CardTitle><CardDescription>Últimos movimientos de ejemplo.</CardDescription></CardHeader><CardContent className="flex flex-col">{members.slice(0, 4).map(m => <div key={m.dni} className="flex items-center justify-between gap-3 border-t py-4 first:border-0"><MemberIdentity member={m} /><div className="text-right"><p className="text-sm">Asistencia registrada</p><p className="text-xs text-muted-foreground">{m.lastVisit}</p></div></div>)}</CardContent></Card>
  </div>
}
