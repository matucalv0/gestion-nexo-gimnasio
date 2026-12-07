import { useEffect, useState } from "react"
import { AppShell } from "@/layouts/app-shell"
import { Dashboard } from "@/pages/dashboard"
import { Members } from "@/pages/members"
import { MemberDetail } from "@/pages/member-detail"

export default function App() {
  const [path, setPath] = useState(window.location.hash.slice(1) || "/")
  useEffect(() => {
    const update = () => setPath(window.location.hash.slice(1) || "/")
    window.addEventListener("hashchange", update)
    return () => window.removeEventListener("hashchange", update)
  }, [])
  const detail = path.match(/^\/socios\/([^/]+)$/)
  const page = detail ? "Ficha del socio" : path === "/socios" ? "Socios" : "Panel"
  return <AppShell page={page}>{detail ? <MemberDetail dni={decodeURIComponent(detail[1])} /> : path === "/socios" ? <Members /> : <Dashboard />}</AppShell>
}
