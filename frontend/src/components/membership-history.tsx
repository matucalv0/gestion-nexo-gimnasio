import { useState } from "react"
import { Badge } from "@/components/ui/badge"
import { Separator } from "@/components/ui/separator"
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table"
import { LocalPagination } from "@/components/local-pagination"
import { date, days } from "@/lib/presentation"
import type { Membership } from "@/lib/api"

function conditions(contract: Membership) {
  return [contract.duracionContratada != null ? `Duración: ${days(contract.duracionContratada)}` : null,
    contract.tipoContratado, contract.cupoSemanalContratado != null ? `${contract.cupoSemanalContratado} por semana` : null,
    contract.modalidadInicio ? `Inicio: ${contract.modalidadInicio}` : null,
    contract.inicioContratado || contract.finContratado ? `Contratado: ${date(contract.inicioContratado)} — ${date(contract.finContratado)}` : null,
  ].filter(Boolean).join(" · ")
}
function Records({ records, extensionIds, independentIds }: { records: Membership[]; extensionIds: number[]; independentIds: number[] }) {
  const status = (c: Membership) => extensionIds.includes(c.idSm) ? "Extiende cobertura continua" : independentIds.includes(c.idSm) ? "Programada independiente" : c.estadoCobertura ?? "Sin estado"
  return <><div className="hidden md:block"><Table><TableHeader><TableRow><TableHead>Plan</TableHead><TableHead>Período</TableHead><TableHead>Estado</TableHead><TableHead>Condiciones</TableHead></TableRow></TableHeader><TableBody>{records.map(c => <TableRow key={c.idSm}><TableCell>{c.nombreMembresia ?? "Membresía"}</TableCell><TableCell>{date(c.fechaInicio)} — {date(c.fechaHasta)}</TableCell><TableCell><Badge variant="outline">{status(c)}</Badge></TableCell><TableCell className="whitespace-normal text-muted-foreground">{conditions(c) || "—"}</TableCell></TableRow>)}</TableBody></Table></div><div className="flex flex-col gap-3 md:hidden">{records.map(c => <div key={c.idSm} className="flex flex-col gap-2 border-b py-3"><div className="flex flex-wrap items-center justify-between gap-2"><p className="text-sm font-medium">{c.nombreMembresia ?? "Membresía"}</p><Badge variant="outline">{status(c)}</Badge></div><p className="text-sm">{date(c.fechaInicio)} — {date(c.fechaHasta)}</p>{conditions(c) && <p className="text-xs text-muted-foreground">{conditions(c)}</p>}</div>)}</div></>
}
export function MembershipHistory({ contracts, currentId, extensionIds, independentIds }: { contracts: Membership[]; currentId?: number; extensionIds: number[]; independentIds: number[] }) {
  const [page, setPage] = useState(0)
  const future = contracts.filter(c => c.estadoCobertura === "FUTURA").slice().sort((a, b) => a.fechaInicio.localeCompare(b.fechaInicio) || a.idSm - b.idSm)
  const history = contracts.filter(c => c.estadoCobertura !== "FUTURA" && c.idSm !== currentId).slice().sort((a, b) => b.fechaInicio.localeCompare(a.fechaInicio) || b.idSm - a.idSm)
  const pages = Math.max(1, Math.ceil(history.length / 10))
  return <div className="flex flex-col gap-5"><section className="flex flex-col gap-3"><h3 className="text-sm font-semibold">Programadas ({future.length})</h3>{future.length ? <Records records={future} extensionIds={extensionIds} independentIds={independentIds} /> : <p className="text-sm text-muted-foreground">No hay membresías programadas.</p>}</section><Separator /><section className="flex flex-col gap-3"><h3 className="text-sm font-semibold">Historial ({history.length})</h3>{history.length ? <><Records records={history.slice(page * 10, page * 10 + 10)} extensionIds={extensionIds} independentIds={independentIds} /><LocalPagination label="Páginas de membresías" page={page} pages={pages} onChange={setPage} /></> : <p className="text-sm text-muted-foreground">No hay períodos anteriores.</p>}</section></div>
}
