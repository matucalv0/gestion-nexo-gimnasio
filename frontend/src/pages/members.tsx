import { useState } from "react"
import { ArrowRight, Search } from "lucide-react"
import { Button } from "@/components/ui/button"
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card"
import { Input } from "@/components/ui/input"
import { Select, SelectContent, SelectGroup, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select"
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table"
import { QueryState } from "@/components/query-state"
import { useQuery } from "@/hooks/use-query"
import type { Member, Page } from "@/lib/api"

export function Members({ onExpired }: { onExpired: () => void }) {
  const [query, setQuery] = useState("")
  const [status, setStatus] = useState("TODOS")
  const [page, setPage] = useState(0)
  const params = new URLSearchParams({ page: String(page), size: "10", q: query, activo: status })
  const result = useQuery<Page<Member>>(`/socios/listado-extendido?${params}`)
  return <div className="flex flex-col gap-7"><div><h1 className="text-3xl font-semibold tracking-tight">Socios</h1><p className="mt-1 text-muted-foreground">Consultá y encontrá a los miembros de tu gimnasio.</p></div><Card><CardHeader><CardTitle>Listado de socios</CardTitle><CardDescription>Cobertura según el servidor.</CardDescription></CardHeader><CardContent className="flex flex-col gap-5">
    <div className="flex flex-col gap-3 sm:flex-row"><div className="relative flex-1"><Search className="absolute top-2.5 left-3 size-4 text-muted-foreground" /><Input className="pl-9" placeholder="Buscar por nombre o DNI..." aria-label="Buscar socios" value={query} onChange={e => { setQuery(e.target.value); setPage(0) }} /></div><Select value={status} onValueChange={v => { setStatus(v); setPage(0) }}><SelectTrigger className="w-full sm:w-48"><SelectValue /></SelectTrigger><SelectContent><SelectGroup>{[["TODOS", "Todos"], ["ACTIVOS", "Vigentes"], ["VENCIDOS", "Vencidos"], ["FUTUROS", "Futuros"], ["SIN_MEMBRESIA", "Sin membresía"]].map(([value, label]) => <SelectItem key={value} value={value}>{label}</SelectItem>)}</SelectGroup></SelectContent></Select></div>
    <QueryState loading={result.loading} error={result.error} onExpired={onExpired} />
    {result.data && <><div className="hidden rounded-md border md:block"><Table><TableHeader><TableRow><TableHead>Socio</TableHead><TableHead>Membresía</TableHead><TableHead>Vencimiento</TableHead><TableHead>Última asistencia</TableHead><TableHead><span className="sr-only">Acciones</span></TableHead></TableRow></TableHeader><TableBody>{result.data.content.map(m => <TableRow key={m.dni}><TableCell><p className="font-medium">{m.nombre}</p><p className="text-xs text-muted-foreground">DNI {m.dni}</p></TableCell><TableCell>{m.nombreMembresia ?? "—"}</TableCell><TableCell>{m.fechaVencimiento ?? "—"}</TableCell><TableCell>{m.ultimaAsistencia?.replace("T", " ") ?? "—"}</TableCell><TableCell><Button variant="ghost" size="sm" asChild><a href={`#/socios/${encodeURIComponent(m.dni)}`}>Ver ficha <ArrowRight /></a></Button></TableCell></TableRow>)}</TableBody></Table></div>
    <div className="flex flex-col gap-3 md:hidden">{result.data.content.map(m => <div key={m.dni} className="flex flex-col gap-3 rounded-md border p-4"><div><p className="font-medium">{m.nombre}</p><p className="text-xs text-muted-foreground">DNI {m.dni}</p></div><div className="grid grid-cols-2 gap-3 text-sm"><div><p className="text-xs text-muted-foreground">Membresía</p>{m.nombreMembresia ?? "—"}</div><div><p className="text-xs text-muted-foreground">Vencimiento</p>{m.fechaVencimiento ?? "—"}</div></div><Button variant="outline" size="sm" asChild><a href={`#/socios/${encodeURIComponent(m.dni)}`}>Ver ficha <ArrowRight /></a></Button></div>)}</div>
    {result.data.content.length === 0 && <p className="py-8 text-center text-sm text-muted-foreground">No se encontraron socios.</p>}<div className="flex flex-wrap items-center justify-between gap-3 text-sm text-muted-foreground"><span>{result.data.totalElements} socios · Página {result.data.page + 1} de {Math.max(1, result.data.totalPages)}</span><div className="flex gap-2"><Button variant="outline" size="sm" disabled={page === 0} onClick={() => setPage(page - 1)}>Anterior</Button><Button variant="outline" size="sm" disabled={page + 1 >= result.data.totalPages} onClick={() => setPage(page + 1)}>Siguiente</Button></div></div></>}
  </CardContent></Card></div>
}
