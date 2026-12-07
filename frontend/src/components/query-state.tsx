import { useEffect } from "react"
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert"
import { Skeleton } from "@/components/ui/skeleton"
import type { ApiError } from "@/lib/api"

export function QueryState({ loading, error, onExpired }: { loading: boolean; error: ApiError | null; onExpired: () => void }) {
  useEffect(() => { if (error?.kind === "auth") onExpired() }, [error, onExpired])
  if (loading) return <div className="flex flex-col gap-3"><Skeleton className="h-12 w-full" /><Skeleton className="h-28 w-full" /></div>
  if (error) return <Alert variant="destructive"><AlertTitle>No se pudo cargar la información</AlertTitle><AlertDescription>{error.message}</AlertDescription></Alert>
  return null
}
