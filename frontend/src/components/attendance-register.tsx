import { useEffect, useRef, useState } from "react"
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { Label } from "@/components/ui/label"
import { api, ApiError, type AttendanceAvailability, type Member } from "@/lib/api"
import { date, days } from "@/lib/presentation"

type Feedback = { kind: "success" | "error" | "uncertain"; text: string; member?: Member; availability?: AttendanceAvailability }

function playFeedback(success: boolean) {
  try {
    const context = new AudioContext()
    const oscillator = context.createOscillator()
    const gain = context.createGain()
    oscillator.frequency.value = success ? 800 : 300
    gain.gain.value = 0.1
    oscillator.connect(gain).connect(context.destination)
    oscillator.onended = () => { void context.close() }
    oscillator.start()
    oscillator.stop(context.currentTime + 0.15)
  } catch {
    // Audio is optional; the visible result remains authoritative.
  }
}

export function AttendanceRegister({ onExpired, onRegistered }: { onExpired: () => void; onRegistered: () => void }) {
  const [query, setQuery] = useState("")
  const [results, setResults] = useState<Member[]>([])
  const [searchError, setSearchError] = useState("")
  const [feedback, setFeedback] = useState<Feedback | null>(null)
  const [busy, setBusy] = useState(false)
  const [highlight, setHighlight] = useState(-1)
  const input = useRef<HTMLInputElement>(null)
  const locked = useRef(false)

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => { if (e.key === "F2") { e.preventDefault(); input.current?.focus() } }
    window.addEventListener("keydown", onKey)
    return () => window.removeEventListener("keydown", onKey)
  }, [])
  useEffect(() => { if (!busy) input.current?.focus() }, [busy])

  useEffect(() => {
    let active = true
    const term = query.trim()
    if (!term || busy) return
    const timer = window.setTimeout(() => {
      api.get<Member[]>(`/socios/search?q=${encodeURIComponent(term)}`).then(
        data => { if (active) { setResults(data); setHighlight(-1); setSearchError("") } },
        error => { if (active) { setResults([]); if (error instanceof ApiError && error.kind === "auth") onExpired(); else setSearchError(error instanceof ApiError && error.kind === "forbidden" ? "No tenés permisos para buscar socios." : "No se pudo buscar socios. Revisá la conexión.") } },
      )
    }, 250)
    return () => { active = false; window.clearTimeout(timer) }
  }, [query, busy, onExpired])

  async function register(dni: string, selected?: Member) {
    if (locked.current) return
    locked.current = true
    setBusy(true)
    setFeedback(null)
    setResults([])
    try {
      const member = selected ?? await api.get<Member>(`/socios/${encodeURIComponent(dni)}`)
      let response: Response
      try {
        response = await fetch(`/api/socios/${encodeURIComponent(dni)}/asistencias`, { method: "POST", credentials: "same-origin", headers: { Accept: "application/json" } })
      } catch {
        playFeedback(false)
        setFeedback({ kind: "uncertain", text: `No se recibió respuesta para DNI ${dni}. Consultá el historial antes de intentar nuevamente.` })
        onRegistered()
        return
      }
      if (response.status === 401) { onExpired(); return }
      if (response.status === 408 || response.status >= 500) {
        playFeedback(false)
        setFeedback({ kind: "uncertain", text: `No se pudo confirmar el resultado para DNI ${dni}. Consultá el historial antes de intentar nuevamente.` })
        onRegistered()
        return
      }
      if (!response.ok) {
        playFeedback(false)
        const body = await response.json().catch(() => null) as { message?: string } | null
        setFeedback({ kind: "error", text: body?.message ?? `Registro rechazado (HTTP ${response.status}).` })
        return
      }
      setQuery("")
      playFeedback(true)
      setFeedback({ kind: "success", text: `Asistencia registrada · ${member.nombre} · DNI ${member.dni}. El estado se consulta en la actividad.`, member })
      onRegistered()
      api.get<AttendanceAvailability>(`/socios/${encodeURIComponent(dni)}/asistencias-disponibles`).then(
        availability => setFeedback(previous => previous?.member?.dni === dni ? { ...previous, availability } : previous),
        () => {},
      )
    } catch (error) {
      playFeedback(false)
      if (error instanceof ApiError && error.kind === "auth") onExpired()
      else if (error instanceof ApiError && error.kind === "forbidden") setFeedback({ kind: "error", text: "No tenés permisos para consultar el socio; no se envió el registro." })
      else if (error instanceof ApiError && error.status === 404) setFeedback({ kind: "error", text: `No se encontró socio con DNI ${dni}.` })
      else setFeedback({ kind: "error", text: "No se pudo consultar el socio; no se envió el registro." })
    } finally {
      locked.current = false
      setBusy(false)
      input.current?.focus()
    }
  }

  function submit() {
    const term = query.trim()
    if (/^\d{7,8}$/.test(term)) void register(term)
    else if (highlight >= 0 && results[highlight]) void register(results[highlight].dni, results[highlight])
    else if (results.length === 1) void register(results[0].dni, results[0])
    else setFeedback({ kind: "error", text: "Ingresá un DNI de 7 u 8 dígitos o seleccioná un socio." })
  }

  return <div className="flex flex-col gap-3">
    <Label htmlFor="attendance-search">DNI o nombre del socio</Label>
    <div className="flex flex-wrap gap-2">
      <Input id="attendance-search" ref={input} value={query} disabled={busy} placeholder="Ingresá DNI o buscá por nombre" autoComplete="off" className="min-w-0 flex-1"
        onChange={e => { setQuery(e.target.value); setResults([]); setSearchError(""); setHighlight(-1) }}
        onKeyDown={e => {
          if (e.key === "Enter") { e.preventDefault(); if (!e.repeat) submit() }
          else if (e.key === "ArrowDown" && results.length) { e.preventDefault(); setHighlight(i => Math.min(i + 1, results.length - 1)) }
          else if (e.key === "ArrowUp" && results.length) { e.preventDefault(); setHighlight(i => Math.max(i - 1, -1)) }
          else if (e.key === "Escape") { setResults([]); setHighlight(-1) }
        }} />
      <Button type="button" disabled={busy || !query.trim()} onClick={submit}>{busy ? "Registrando…" : "Registrar"}</Button>
    </div>
    <p className="text-xs text-muted-foreground">DNI + Enter · F2 para volver al campo</p>
    {searchError && <p role="alert" className="text-sm text-destructive">{searchError}</p>}
    {results.length > 0 && <ul aria-label="Resultados de socios" className="flex max-h-64 flex-col gap-1 overflow-y-auto rounded-md border p-1">{results.map((member, i) => <li key={member.dni}><Button type="button" variant={i === highlight ? "secondary" : "ghost"} className="h-auto w-full justify-start" disabled={busy} onClick={() => void register(member.dni, member)}><span className="flex flex-col items-start"><span>{member.nombre}</span><span className="text-xs text-muted-foreground">DNI {member.dni}</span></span></Button></li>)}</ul>}
    {feedback && <Alert variant={feedback.kind === "success" ? "default" : "destructive"} role="status"><AlertTitle>{feedback.kind === "success" ? "Registro confirmado" : feedback.kind === "uncertain" ? "Resultado incierto" : "No se registró"}</AlertTitle><AlertDescription>{feedback.text}{feedback.member?.nombreMembresia && <span> · Plan: {feedback.member.nombreMembresia}.</span>}{feedback.member?.fechaVencimientoMembresia && <span> · Período vigente hasta {date(feedback.member.fechaVencimientoMembresia)}{feedback.member.diasRestantes != null && ` (${days(feedback.member.diasRestantes)} restantes)`}.</span>}{feedback.availability && <span> · Cupo disponible: {feedback.availability.disponibles === 2147483647 ? "ilimitado" : feedback.availability.disponibles}; utilizadas: {feedback.availability.utilizadas}.</span>}</AlertDescription></Alert>}
  </div>
}
