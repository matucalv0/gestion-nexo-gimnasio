import { useState, type FormEvent } from "react"
import { Activity } from "lucide-react"
import { Alert, AlertDescription } from "@/components/ui/alert"
import { Button } from "@/components/ui/button"
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card"
import { Input } from "@/components/ui/input"
import { api, ApiError, type Session } from "@/lib/api"

export function Login({ onLogin, expired }: { onLogin: (user: Session) => void; expired: boolean }) {
  const [username, setUsername] = useState("")
  const [password, setPassword] = useState("")
  const [error, setError] = useState("")
  const [pending, setPending] = useState(false)
  async function submit(event: FormEvent) {
    event.preventDefault()
    setError(""); setPending(true)
    try { await api.login(username, password); setPassword(""); onLogin(await api.me()) }
    catch (e) { setError(e instanceof ApiError ? e.message : "No se pudo iniciar sesión.") }
    finally { setPending(false) }
  }
  return <div className="flex min-h-svh items-center justify-center bg-muted/30 p-4"><Card className="w-full max-w-sm"><CardHeader><div className="mb-3 flex size-10 items-center justify-center rounded-md bg-primary text-primary-foreground"><Activity /></div><CardTitle>Ingresar a Nexo</CardTitle><CardDescription>Vista previa conectada a una instancia sintética.</CardDescription></CardHeader><CardContent><form onSubmit={submit} className="flex flex-col gap-4">{expired && <Alert><AlertDescription>La sesión terminó. Ingresá nuevamente.</AlertDescription></Alert>}{error && <Alert variant="destructive"><AlertDescription>{error}</AlertDescription></Alert>}<label className="flex flex-col gap-2 text-sm font-medium">Usuario<Input autoComplete="username" required value={username} onChange={e => setUsername(e.target.value)} /></label><label className="flex flex-col gap-2 text-sm font-medium">Contraseña<Input type="password" autoComplete="current-password" required value={password} onChange={e => setPassword(e.target.value)} /></label><Button type="submit" disabled={pending}>{pending ? "Ingresando..." : "Ingresar"}</Button></form></CardContent></Card></div>
}
