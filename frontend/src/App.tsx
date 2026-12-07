import { useCallback, useEffect, useState } from "react"
import { AppShell } from "@/layouts/app-shell"
import { Dashboard } from "@/pages/dashboard"
import { Members } from "@/pages/members"
import { MemberDetail } from "@/pages/member-detail"
import { Login } from "@/pages/login"
import { api, ApiError, type Session } from "@/lib/api"
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert"
import { Button } from "@/components/ui/button"
import { Skeleton } from "@/components/ui/skeleton"

export default function App() {
  const [path, setPath] = useState(window.location.hash.slice(1) || "/")
  const [user, setUser] = useState<Session | null>(null)
  const [sessionState, setSessionState] = useState<"loading" | "ready" | "error">("loading")
  const [sessionError, setSessionError] = useState("")
  const [attempt, setAttempt] = useState(0)
  const [expired, setExpired] = useState(false)
  const onExpired = useCallback(() => { setUser(null); setExpired(true) }, [])
  useEffect(() => {
    let active = true
    api.me().then(value => {
      if (active) { setUser(value); setSessionState("ready") }
    }, error => {
      if (!active) return
      if (error instanceof ApiError && error.kind === "auth") {
        setUser(null); setSessionState("ready")
      } else {
        setSessionError(error instanceof ApiError ? error.message : "No se pudo recuperar la sesión.")
        setSessionState("error")
      }
    })
    return () => { active = false }
  }, [attempt])
  useEffect(() => {
    const update = () => setPath(window.location.hash.slice(1) || "/")
    window.addEventListener("hashchange", update)
    return () => window.removeEventListener("hashchange", update)
  }, [])
  const detail = path.match(/^\/socios\/([^/]+)$/)
  const page = detail ? "Ficha del socio" : path === "/socios" ? "Socios" : "Panel"
  if (sessionState === "loading") return <div className="mx-auto flex max-w-sm flex-col gap-3 p-8"><Skeleton className="h-12 w-full" /><Skeleton className="h-32 w-full" /></div>
  if (sessionState === "error") return <div className="mx-auto flex max-w-lg flex-col gap-4 p-8"><Alert variant="destructive"><AlertTitle>No se pudo verificar la sesión</AlertTitle><AlertDescription>{sessionError}</AlertDescription></Alert><Button onClick={() => { setSessionState("loading"); setAttempt(value => value + 1) }}>Reintentar</Button></div>
  if (!user) return <Login expired={expired} onLogin={value => { setUser(value); setExpired(false) }} />
  async function logout() {
    try { await api.logout(); setUser(null); setExpired(false) }
    catch { window.alert("No se pudo cerrar la sesión en el servidor. Reintentá con conexión.") }
  }
  return <AppShell page={page} user={user} onLogout={logout}>{detail ? <MemberDetail key={detail[1]} dni={decodeURIComponent(detail[1])} onExpired={onExpired} /> : path === "/socios" ? <Members onExpired={onExpired} /> : <Dashboard onExpired={onExpired} />}</AppShell>
}
