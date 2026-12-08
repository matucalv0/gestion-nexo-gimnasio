import { Avatar, AvatarFallback } from "@/components/ui/avatar"
import { Badge } from "@/components/ui/badge"
import type { Member } from "@/lib/api"
import { date, days } from "@/lib/presentation"

export function MemberAvatar({ name }: { name: string }) {
  const initials = name.trim().split(/\s+/).slice(0, 2).map(part => part[0]).join("").toUpperCase()
  return <Avatar><AvatarFallback>{initials || "?"}</AvatarFallback></Avatar>
}

export function MembershipStatus({ member }: { member: Member }) {
  if (member.tieneMembresiaVigente) return <Badge variant="active">{member.nombreMembresia ? `${member.nombreMembresia} · Vigente` : "Vigente"}</Badge>
  if (member.contratacionesFuturas?.length) return <Badge variant="scheduled">Programada · sin cobertura hoy</Badge>
  if (member.diasVencidos != null) return <Badge variant="destructive">Vencida</Badge>
  return <Badge variant="outline">Sin membresía</Badge>
}

export function CoverageSummary({ member }: { member: Member }) {
  if (member.tieneMembresiaVigente) return <div className="flex flex-col gap-1 text-xs"><span>Período: {days(member.diasRestantes)} {member.diasRestantes != null && member.diasRestantes <= 5 && <Badge variant="warning">Por vencer</Badge>}</span><span className="text-muted-foreground">Continuos: {days(member.diasCoberturaContinua)}</span><span className="text-muted-foreground">Vence: {date(member.fechaVencimientoMembresia)}</span></div>
  if (member.contratacionesFuturas?.length) return <span className="text-xs text-muted-foreground">Próxima: {date(member.contratacionesFuturas[0].fechaInicio)}</span>
  if (member.diasVencidos != null) return <div className="text-xs"><p>Venció hace {days(member.diasVencidos)}</p><p className="text-muted-foreground">{date(member.ultimaMembresiaVencimiento)}</p></div>
  return <span className="text-muted-foreground">—</span>
}
