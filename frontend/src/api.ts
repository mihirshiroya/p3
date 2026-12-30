import { create } from 'zustand'

export type Session = {
  accessToken: string
  email: string
  role: 'CUSTOMER' | 'AGENT' | 'SUPERVISOR' | 'ADMIN'
}

export const useSession = create<{ user?: Session }>(() => ({}))
let refreshRequest: Promise<Session | undefined> | undefined

// Browser tabs share the rotating cookie. Serialize rotations across tabs where available.
async function sessionOperation<T>(operation: () => Promise<T>): Promise<T> {
  return globalThis.navigator?.locks
    ? navigator.locks.request('resolveai-session', operation)
    : operation()
}

export class ApiError extends Error {
  constructor(readonly status: number, message: string) { super(message) }
}

export function refresh() {
  if (!refreshRequest) {
    const original = useSession.getState().user
    refreshRequest = sessionOperation(async () => {
      if (original !== useSession.getState().user) return undefined
      const response = await fetch('/api/v1/auth/refresh', { method: 'POST' })
      if (response.status === 401) return undefined
      if (!response.ok) throw new ApiError(response.status, 'Could not reach your session. Try again.')
      return await response.json() as Session
    })
      .then(user => {
        if (original !== useSession.getState().user) return undefined
        if (original && (original.email !== user?.email || original.role !== user?.role)) user = undefined
        useSession.setState({ user })
        return user
      })
      .finally(() => { refreshRequest = undefined })
  }
  return refreshRequest
}

export async function request(path: string, init: RequestInit = {}, retry = true): Promise<Response> {
  const session = useSession.getState().user
  const headers = new Headers(init.headers)
  const auth = path.startsWith('/auth/')
  if (session && !auth) headers.set('Authorization', 'Bearer ' + session.accessToken)
  const execute = () => fetch('/api/v1' + path, { ...init, headers })
  const response = await (auth ? sessionOperation(execute) : execute())
  const current = useSession.getState().user
  if (session && (session.email !== current?.email || session.role !== current?.role))
    throw new ApiError(401, 'Your session changed. Please sign in again.')
  if (response.status === 401 && retry && session && !auth) {
    const next = session === useSession.getState().user ? await refresh() : useSession.getState().user
    if (next && next.email === session.email && next.role === session.role) {
      return request(path, init, false)
    }
  }
  if (!response.ok) {
    const data = await response.json().catch(() => null)
    const fallback = response.status === 429 ? 'Too many requests. Please wait a minute and retry.'
      : 'Request failed (' + response.status + ')'
    throw new ApiError(response.status, data?.detail || data?.message || fallback)
  }
  return response
}

export async function api<T = void>(path: string, body?: unknown, method = body === undefined ? 'GET' : 'POST'): Promise<T> {
  const upload = body instanceof FormData
  const result = await request(path, {
    method,
    headers: body === undefined || upload ? {} : { 'Content-Type': 'application/json' },
    body: upload ? body : JSON.stringify(body),
  })
  const text = await result.text()
  return text ? JSON.parse(text) as T : undefined as T
}
