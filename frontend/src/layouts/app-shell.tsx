import { useEffect, useState, type ReactNode } from "react"
import { LayoutDashboard, LogOut, Moon, Sun, Users } from "lucide-react"
import { Avatar, AvatarFallback } from "@/components/ui/avatar"
import { Badge } from "@/components/ui/badge"
import { Button } from "@/components/ui/button"
import { Separator } from "@/components/ui/separator"
import { Sidebar, SidebarContent, SidebarFooter, SidebarGroup, SidebarGroupLabel, SidebarHeader, SidebarInset, SidebarMenu, SidebarMenuButton, SidebarMenuItem, SidebarProvider, SidebarTrigger, useSidebar } from "@/components/ui/sidebar"
import type { Session } from "@/lib/api"

function Navigation({ page }: { page: string }) {
  const { isMobile, setOpenMobile } = useSidebar()
  const closeMobile = () => { if (isMobile) setOpenMobile(false) }
  return <SidebarContent><SidebarGroup><SidebarGroupLabel>GENERAL</SidebarGroupLabel><SidebarMenu>
    <SidebarMenuItem><SidebarMenuButton asChild isActive={page === "Panel"} tooltip="Panel"><a href="#/" onClick={closeMobile}><LayoutDashboard /><span>Panel</span></a></SidebarMenuButton></SidebarMenuItem>
    <SidebarMenuItem><SidebarMenuButton asChild isActive={page !== "Panel"} tooltip="Socios"><a href="#/socios" onClick={closeMobile}><Users /><span>Socios</span></a></SidebarMenuButton></SidebarMenuItem>
  </SidebarMenu></SidebarGroup></SidebarContent>
}

export function AppShell({ children, page, user, onLogout }: { children: ReactNode; page: string; user: Session; onLogout: () => void }) {
  const [dark, setDark] = useState(() => localStorage.getItem("nexo-demo-theme") === "dark")
  const role = user.roles.map(value => value.replace(/^ROLE_/, "")).join(", ")
  useEffect(() => { document.documentElement.classList.toggle("dark", dark); localStorage.setItem("nexo-demo-theme", dark ? "dark" : "light") }, [dark])
  return <SidebarProvider>
    <Sidebar collapsible="icon">
      <SidebarHeader className="p-4 group-data-[collapsible=icon]:p-2">
        <SidebarMenu><SidebarMenuItem><SidebarMenuButton asChild size="lg" tooltip="NEXO · Panel"><a href="#/" aria-label="NEXO · Panel"><img src="/branding/nexologo.png" alt="" className="size-9 shrink-0 rounded-md object-contain group-data-[collapsible=icon]:size-8" /><span className="flex flex-col group-data-[collapsible=icon]:hidden"><strong className="text-base tracking-tight">NEXO</strong><span className="text-xs text-muted-foreground">Gestión de gimnasio</span></span></a></SidebarMenuButton></SidebarMenuItem></SidebarMenu>
      </SidebarHeader>
      <Navigation page={page} />
      <SidebarFooter className="p-4 group-data-[collapsible=icon]:p-2"><Separator /><div className="flex items-center gap-3 py-3 group-data-[collapsible=icon]:justify-center"><Avatar className="group-data-[collapsible=icon]:size-8"><AvatarFallback>{user.username.slice(0, 2).toUpperCase()}</AvatarFallback></Avatar><div className="min-w-0 group-data-[collapsible=icon]:hidden"><p className="truncate text-sm font-medium">{user.username}</p><p className="text-xs text-muted-foreground">{role}</p></div></div><SidebarMenu><SidebarMenuItem><SidebarMenuButton tooltip="Cerrar sesión" onClick={onLogout} aria-label="Cerrar sesión" className="border border-sidebar-border"><LogOut /><span>Cerrar sesión</span></SidebarMenuButton></SidebarMenuItem></SidebarMenu></SidebarFooter>
    </Sidebar>
    <SidebarInset className="min-w-0 bg-muted/30">
      <header className="flex h-16 items-center gap-3 border-b bg-background px-4 md:px-8"><SidebarTrigger /><Separator orientation="vertical" className="h-5!" /><span className="text-sm font-medium">{page}</span><div className="ml-auto flex items-center gap-3"><Badge variant="outline">Entorno sintético</Badge><Button variant="ghost" size="icon" onClick={() => setDark(!dark)} aria-label={dark ? "Activar tema claro" : "Activar tema oscuro"}>{dark ? <Sun /> : <Moon />}</Button></div></header>
      <main className="mx-auto w-full max-w-7xl p-4 md:p-8">{children}</main>
    </SidebarInset>
  </SidebarProvider>
}
