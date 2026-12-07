import { Avatar, AvatarFallback } from "@/components/ui/avatar"
import { Badge } from "@/components/ui/badge"
import type { Member } from "@/features/demo"

export function MemberIdentity({ member }: { member: Member }) {
  return <div className="flex min-w-0 items-center gap-3"><Avatar><AvatarFallback>{member.initials}</AvatarFallback></Avatar><div className="min-w-0"><p className="truncate font-medium">{member.name}</p><p className="text-xs text-muted-foreground">DNI {member.dni}</p></div></div>
}
export function Status({ status }: { status: Member["status"] }) {
  return <Badge variant={status === "Vencida" ? "destructive" : status === "Vigente" ? "secondary" : "outline"}>{status}</Badge>
}
