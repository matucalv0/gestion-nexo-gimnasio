import { useState } from "react"
import { ArrowRight, Search } from "lucide-react"
import { Button } from "@/components/ui/button"
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card"
import { Input } from "@/components/ui/input"
import { Select, SelectContent, SelectGroup, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select"
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table"
import { MemberIdentity, Status } from "@/components/member-ui"
import { members } from "@/features/demo"

export function Members() {
  const [query, setQuery] = useState("")
  const [status, setStatus] = useState("Todos")
  const [page, setPage] = useState(0)
  const filtered = members.filter(m => `${m.name} ${m.dni} ${m.email}`.toLowerCase().includes(query.toLowerCase()) && (status === "Todos" || m.status === status))
  const pages = Math.max(1, Math.ceil(filtered.length / 5))
  const displayed = filtered.slice(page * 5, page * 5 + 5)
  return <div className="flex flex-col gap-7"><div><h1 className="text-3xl font-semibold tracking-tight">Socios</h1><p className="mt-1 text-muted-foreground">Consultá y encontrá a los miembros de tu gimnasio.</p></div>
    <Card><CardHeader><CardTitle>Listado de socios</CardTitle><CardDescription>Información de ejemplo para explorar el piloto.</CardDescription></CardHeader><CardContent className="flex flex-col gap-5">
      <div className="flex flex-col gap-3 sm:flex-row"><div className="relative flex-1"><Search className="absolute top-2.5 left-3 size-4 text-muted-foreground" /><Input className="pl-9" placeholder="Buscar por nombre, DNI o email..." aria-label="Buscar socios" value={query} onChange={e => { setQuery(e.target.value); setPage(0) }} /></div><Select value={status} onValueChange={v => { setStatus(v); setPage(0) }}><SelectTrigger className="w-full sm:w-48"><SelectValue placeholder="Estado" /></SelectTrigger><SelectContent><SelectGroup>{["Todos", "Vigente", "Por vencer", "Vencida", "Sin cobertura"].map(s => <SelectItem key={s} value={s}>{s === "Todos" ? "Todos los estados" : s}</SelectItem>)}</SelectGroup></SelectContent></Select></div>
      <div className="hidden rounded-md border md:block"><Table><TableHeader><TableRow><TableHead>Socio</TableHead><TableHead>Membresía</TableHead><TableHead>Estado</TableHead><TableHead>Vencimiento</TableHead><TableHead>Última asistencia</TableHead><TableHead><span className="sr-only">Acciones</span></TableHead></TableRow></TableHeader><TableBody>{displayed.map(m => <TableRow key={m.dni}><TableCell><MemberIdentity member={m} /></TableCell><TableCell>{m.plan}</TableCell><TableCell><Status status={m.status} /></TableCell><TableCell>{m.expiry}</TableCell><TableCell>{m.lastVisit}</TableCell><TableCell><Button variant="ghost" size="sm" asChild><a href={`#/socios/${m.dni}`}>Ver ficha <ArrowRight /></a></Button></TableCell></TableRow>)}</TableBody></Table></div>
      <div className="flex flex-col gap-3 md:hidden">{displayed.map(m => <div key={m.dni} className="flex flex-col gap-4 rounded-md border p-4"><div className="flex items-start justify-between gap-2"><MemberIdentity member={m} /><Status status={m.status} /></div><div className="grid grid-cols-2 gap-3 text-sm"><div><p className="text-xs text-muted-foreground">Membresía</p><p>{m.plan}</p></div><div><p className="text-xs text-muted-foreground">Vencimiento</p><p>{m.expiry}</p></div></div><Button variant="outline" size="sm" asChild><a href={`#/socios/${m.dni}`}>Ver ficha <ArrowRight /></a></Button></div>)}</div>
      {!displayed.length && <p className="py-8 text-center text-sm text-muted-foreground">No hay socios que coincidan con la búsqueda.</p>}
      <div className="flex flex-wrap items-center justify-between gap-3 text-sm text-muted-foreground"><span>{filtered.length} socios · Página {page + 1} de {pages}</span><div className="flex gap-2"><Button variant="outline" size="sm" disabled={page === 0} onClick={() => setPage(page - 1)}>Anterior</Button><Button variant="outline" size="sm" disabled={page >= pages - 1} onClick={() => setPage(page + 1)}>Siguiente</Button></div></div>
    </CardContent></Card></div>
}
