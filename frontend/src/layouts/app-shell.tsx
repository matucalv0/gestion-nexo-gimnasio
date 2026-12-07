import { useEffect, useState, type ReactNode } from "react"
import { Activity, LayoutDashboard, Moon, Sun, Users } from "lucide-react"
import { Avatar, AvatarFallback } from "@/components/ui/avatar"
import { Badge } from "@/components/ui/badge"
import { Button } from "@/components/ui/button"
import { Separator } from "@/components/ui/separator"
import { Sidebar, SidebarContent, SidebarFooter, SidebarGroup, SidebarGroupLabel, SidebarHeader, SidebarInset, SidebarMenu, SidebarMenuButton, SidebarMenuItem, SidebarProvider, SidebarTrigger } from "@/components/ui/sidebar"
import type { Session } from "@/lib/api"

export function AppShell({ children, page, user, onLogout }: { children: ReactNode; page: string; user: Session; onLogout: () => void }) {
  const [dark, setDark] = useState(() => localStorage.getItem("nexo-demo-theme") === "dark")
  const role = user.roles.map(value => value.replace(/^ROLE_/, "")).join(", ")
  useEffect(() => { document.documentElement.classList.toggle("dark", dark); localStorage.setItem("nexo-demo-theme", dark ? "dark" : "light") }, [dark])
  return <SidebarProvider>
    <Sidebar collapsible="icon">
      <SidebarHeader className="p-4">
        <SidebarMenu><SidebarMenuItem><SidebarMenuButton asChild size="lg"><a href="#/"><span className="flex size-9 items-center justify-center rounded-md bg-primary text-primary-foreground"><Activity /></span><span className="flex flex-col"><strong className="text-base tracking-tight">nexo</strong><span className="text-xs text-muted-foreground">Gestión de gimnasio</span></span></a></SidebarMenuButton></SidebarMenuItem></SidebarMenu>
      </SidebarHeader>
      <SidebarContent><SidebarGroup><SidebarGroupLabel>GENERAL</SidebarGroupLabel><SidebarMenu>
        <SidebarMenuItem><SidebarMenuButton asChild isActive={page === "Panel"} tooltip="Panel"><a href="#/"><LayoutDashboard /><span>Panel</span></a></SidebarMenuButton></SidebarMenuItem>
        <SidebarMenuItem><SidebarMenuButton asChild isActive={page !== "Panel"} tooltip="Socios"><a href="#/socios"><Users /><span>Socios</span></a></SidebarMenuButton></SidebarMenuItem>
      </SidebarMenu></SidebarGroup></SidebarContent>
      <SidebarFooter className="p-4"><Separator /><div className="flex items-center gap-3 py-3"><Avatar><AvatarFallback>{user.username.slice(0, 2).toUpperCase()}</AvatarFallback></Avatar><div className="min-w-0 group-data-[collapsible=icon]:hidden"><p className="truncate text-sm font-medium">{user.username}</p><p className="text-xs text-muted-foreground">{role}</p></div></div><Button variant="outline" onClick={onLogout}>Cerrar sesión</Button></SidebarFooter>
    </Sidebar>
    <SidebarInset className="min-w-0 bg-muted/30">
      <header className="flex h-16 items-center gap-3 border-b bg-background px-4 md:px-8"><SidebarTrigger /><Separator orientation="vertical" className="h-5!" /><span className="text-sm font-medium">{page}</span><div className="ml-auto flex items-center gap-3"><Badge variant="outline">Entorno sintético</Badge><Button variant="ghost" size="icon" onClick={() => setDark(!dark)} aria-label={dark ? "Activar tema claro" : "Activar tema oscuro"}>{dark ? <Sun /> : <Moon />}</Button></div></header>
      <main className="mx-auto w-full max-w-7xl p-4 md:p-8">{children}</main>
    </SidebarInset>
  </SidebarProvider>
}
