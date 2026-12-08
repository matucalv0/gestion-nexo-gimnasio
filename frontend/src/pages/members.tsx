import { useState } from "react"
import { ArrowRight, Search } from "lucide-react"
import { Button } from "@/components/ui/button"
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card"
import { Input } from "@/components/ui/input"
import { Select, SelectContent, SelectGroup, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select"
import { Tabs, TabsList, TabsTrigger } from "@/components/ui/tabs"
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table"
import { QueryState } from "@/components/query-state"
import { CoverageSummary, MemberAvatar, MembershipStatus } from "@/components/member-presentation"
import { useQuery } from "@/hooks/use-query"
import type { CategorizedMembers, Member } from "@/lib/api"

const categories = [
  { value: "TODOS", label: "Todos", count: "totalTodos" },
  { value: "ACTIVOS", label: "Activos", count: "totalActivos" },
  { value: "VENCIDOS", label: "Vencidos", count: "totalVencidos" },
  { value: "FUTUROS", label: "Programados", count: "totalFuturos" },
  { value: "SIN_MEMBRESIA", label: "Sin membresía", count: "totalSinMembresia" },
] as const

function Identity({ member }: { member: Member }) {
  return <div className="flex min-w-0 items-center gap-3"><MemberAvatar name={member.nombre} /><div className="min-w-0"><p className="font-medium">{member.nombre}</p><p className="text-xs text-muted-foreground">DNI {member.dni}</p></div></div>
}

export function Members({ onExpired }: { onExpired: () => void }) {
  const [query, setQuery] = useState("")
  const [status, setStatus] = useState("TODOS")
  const [page, setPage] = useState(0)
  const params = new URLSearchParams({ page: String(page), size: "20", q: query, activo: status })
  const result = useQuery<CategorizedMembers>(`/socios?${params}`)
  function changeStatus(value: string) { setStatus(value); setPage(0) }
  return <div className="flex flex-col gap-7"><div><h1 className="text-3xl font-semibold tracking-tight">Socios</h1><p className="mt-1 text-muted-foreground">Consultá la cobertura y los datos de tus socios.</p></div><Card><CardHeader><CardTitle>Listado de socios</CardTitle><CardDescription>Buscá por nombre o DNI y elegí una categoría.</CardDescription></CardHeader><CardContent className="flex flex-col gap-5">
    <div className="relative"><Search className="absolute top-2.5 left-3 size-4 text-muted-foreground" /><Input className="pl-9" placeholder="Buscar por nombre o DNI..." aria-label="Buscar socios" value={query} onChange={e => { setQuery(e.target.value); setPage(0) }} /></div>
    <div className="hidden lg:block"><Tabs value={status} onValueChange={changeStatus}><TabsList className="h-auto flex-wrap justify-start">{categories.map(category => <TabsTrigger key={category.value} value={category.value}>{category.label}{result.data && ` (${result.data[category.count]})`}</TabsTrigger>)}</TabsList></Tabs></div>
    <div className="lg:hidden"><Select value={status} onValueChange={changeStatus}><SelectTrigger className="w-full" aria-label="Filtrar socios por categoría"><SelectValue /></SelectTrigger><SelectContent><SelectGroup>{categories.map(category => <SelectItem key={category.value} value={category.value}>{category.label}{result.data && ` (${result.data[category.count]})`}</SelectItem>)}</SelectGroup></SelectContent></Select></div>
    <QueryState loading={result.loading} error={result.error} onExpired={onExpired} />
    {result.data && <><div className="hidden rounded-md border lg:block"><Table><TableHeader><TableRow><TableHead>Socio</TableHead><TableHead>Contacto</TableHead><TableHead>Membresía</TableHead><TableHead>Cobertura</TableHead><TableHead><span className="sr-only">Acciones</span></TableHead></TableRow></TableHeader><TableBody>{result.data.socios.map(member => <TableRow key={member.dni}><TableCell><Identity member={member} /></TableCell><TableCell><p>{member.telefono || "—"}</p><p className="text-xs text-muted-foreground">{member.email || "—"}</p></TableCell><TableCell><MembershipStatus member={member} /></TableCell><TableCell><CoverageSummary member={member} /></TableCell><TableCell><Button variant="ghost" size="sm" asChild><a href={`#/socios/${encodeURIComponent(member.dni)}`}>Ver ficha <ArrowRight /></a></Button></TableCell></TableRow>)}</TableBody></Table></div>
    <div className="flex flex-col gap-3 lg:hidden">{result.data.socios.map(member => <div key={member.dni} className="flex flex-col gap-4 rounded-md border p-4"><div className="flex flex-wrap items-start justify-between gap-3"><Identity member={member} /><MembershipStatus member={member} /></div><div className="grid grid-cols-2 gap-3 text-sm"><div><p className="text-xs text-muted-foreground">Contacto</p><p>{member.telefono || "—"}</p><p className="break-all text-xs text-muted-foreground">{member.email || "—"}</p></div><div><p className="text-xs text-muted-foreground">Cobertura</p><CoverageSummary member={member} /></div></div><Button variant="outline" size="sm" asChild><a href={`#/socios/${encodeURIComponent(member.dni)}`}>Ver ficha <ArrowRight /></a></Button></div>)}</div>
    {result.data.socios.length === 0 && <p className="py-8 text-center text-sm text-muted-foreground">No se encontraron socios.</p>}<div className="flex flex-wrap items-center justify-between gap-3 text-sm text-muted-foreground"><span>{result.data.totalElements} socios · Página {result.data.pageNumber + 1} de {Math.max(1, result.data.totalPages)}</span><div className="flex gap-2"><Button variant="outline" size="sm" disabled={page === 0} onClick={() => setPage(page - 1)}>Anterior</Button><Button variant="outline" size="sm" disabled={page + 1 >= result.data.totalPages} onClick={() => setPage(page + 1)}>Siguiente</Button></div></div></>}
  </CardContent></Card></div>
}
