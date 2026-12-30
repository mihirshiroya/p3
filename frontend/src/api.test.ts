import { afterEach, expect, test, vi } from 'vitest'
import { api, type Session, useSession } from './api'

const customer: Session = {accessToken:'expired', email:'demo@example.org', role:'CUSTOMER'}

afterEach(() => {
  useSession.setState({user:undefined})
  vi.unstubAllGlobals()
})

test('concurrent unauthorized requests share a refresh and use the rotated token', async () => {
  useSession.setState({user:customer})
  const fetcher = vi.fn(async (url: string, init: RequestInit) => {
    if (url.endsWith('/refresh')) return Response.json({...customer,accessToken:'rotated'})
    if (new Headers(init.headers).get('Authorization') === 'Bearer rotated') return Response.json({ok:true})
    return new Response(null,{status:401})
  })
  vi.stubGlobal('fetch', fetcher)
  const results = await Promise.all([api('/orders'),api('/conversations')])
  expect(results).toEqual([{ok:true},{ok:true}])
  expect(fetcher.mock.calls.filter(([url]) => url.endsWith('/refresh'))).toHaveLength(1)
})

test('expired writes cannot replay after a change in account', async () => {
  useSession.setState({user:customer})
  const fetcher = vi.fn(async (url: string) => url.endsWith('/refresh')
    ? Response.json({...customer,email:'another@example.org'})
    : new Response(null,{status:401}))
  vi.stubGlobal('fetch', fetcher)
  await expect(api('/conversations/1/messages',{content:'Private'})).rejects.toThrow('401')
  expect(fetcher.mock.calls).toHaveLength(2)
  expect(useSession.getState().user).toBeUndefined()
})

test('a temporary refresh outage leaves the session available for retry', async () => {
  useSession.setState({user:customer})
  vi.stubGlobal('fetch', vi.fn(async (url: string) => new Response(null,{status:url.endsWith('/refresh') ? 503 : 401})))
  await expect(api('/orders')).rejects.toMatchObject({status:503})
  expect(useSession.getState().user).toEqual(customer)
})

test('logout uses the refresh cookie even after the bearer expires', async () => {
  useSession.setState({user:customer})
  const fetcher = vi.fn(async (_url: string, init: RequestInit) => {
    expect(new Headers(init.headers).has('Authorization')).toBe(false)
    return new Response(null,{status:204})
  })
  vi.stubGlobal('fetch', fetcher)
  await api('/auth/logout', {})
  expect(fetcher.mock.calls).toHaveLength(1)
})
