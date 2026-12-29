import { create } from 'zustand'

export type Session = {
  accessToken: string
  email: string
  role: 'CUSTOMER' | 'AGENT' | 'SUPERVISOR' | 'ADMIN'
}

export const useSession = create<{ user?: Session }>(() => ({}))
let refreshRequest: Promise<Session | undefined> | undefined

export function refresh() {
  if (!refreshRequest) {
    const original = useSession.getState().user
    refreshRequest = fetch('/api/v1/auth/refresh', { method: 'POST' })
      .then(async r => r.ok ? await r.json() as Session : undefined)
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
  if (session) headers.set('Authorization', 'Bearer ' + session.accessToken)
  const response = await fetch('/api/v1' + path, { ...init, headers })
  if (response.status === 401 && retry && session) {
    const next = session === useSession.getState().user ? await refresh() : useSession.getState().user
    if (next && next.email === session.email && next.role === session.role) {
      return request(path, init, false)
    }
  }
  if (!response.ok) {
    const data = await response.json().catch(() => null)
    throw new Error(data?.detail || data?.message || 'Request failed (' + response.status + ')')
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
