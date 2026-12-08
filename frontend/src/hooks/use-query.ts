import { useEffect, useState } from "react"
import { api, ApiError } from "@/lib/api"

type State<T> = { data: T | null; error: ApiError | null; loading: boolean; path: string }
export function useQuery<T>(path: string, revision = 0): State<T> {
  const [state, setState] = useState<State<T>>({ data: null, error: null, loading: true, path })
  if (state.path !== path) {
    setState({ data: null, error: null, loading: true, path })
  }
  useEffect(() => {
    let active = true
    api.get<T>(path).then(
      data => { if (active) setState({ data, error: null, loading: false, path }) },
      error => { if (active) setState({ data: null, error, loading: false, path }) },
    )
    return () => { active = false }
  }, [path, revision])
  return state
}
