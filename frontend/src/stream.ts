import { useEffect, useState } from 'react'
import { useQueryClient } from '@tanstack/react-query'
import { request } from './api'

type Fragment = { seq: number; text: string }

export async function consumeEvents(body: ReadableStream<Uint8Array>, onToken: (value: Fragment) => void, onRefresh: () => void) {
  const decoder = new TextDecoder()
  const reader = body.getReader()
  let buffer = ''
  try {
    while (true) {
      const {value, done} = await reader.read()
      if (done) return
      const events = (buffer + decoder.decode(value, {stream:true})).split(/\r?\n\r?\n/)
      buffer = events.pop()!
      for (const raw of events) {
        const lines = raw.split(/\r?\n/)
        const name = lines.find(line => line.startsWith('event:'))?.slice(6).trim()
        const data = lines.filter(line => line.startsWith('data:')).map(line => line.slice(5).trimStart()).join('\n')
        if (name === 'token') {
          const token = JSON.parse(data)
          if (Number.isInteger(token.seq) && typeof token.text === 'string') onToken(token)
        } else if (data === 'refresh' || name === 'refresh') onRefresh()
      }
    }
  } finally {
    await reader.cancel().catch(() => {})
  }
}

export function useStream(id: string) {
  const cache = useQueryClient()
  const [ready, setReady] = useState(false)
  const [partial, setPartial] = useState<Fragment>()
  const [offline, setOffline] = useState(false)
  useEffect(() => {
    if (!id) return
    const controller = new AbortController()
    const {signal} = controller
    // A buffered or unsupported stream must never prevent a turn being sent.
    const fallback = setTimeout(() => setReady(true), 1500)
    let timer: ReturnType<typeof setTimeout>
    async function connect() {
      try {
        const response = await request('/conversations/' + id + '/stream', {signal})
        await consumeEvents(response.body!, token => {
          setPartial(last => last?.seq === token.seq ? {...token, text:last.text + token.text} : token)
        }, () => {
          setReady(true)
          setOffline(false)
          cache.invalidateQueries({queryKey:['chat',id]}).then(() => setPartial(undefined))
        })
      } catch {
        // The durable, sequenced history also covers events missed during reconnect.
      } finally {
        if (!signal.aborted) {
          setOffline(true)
          setPartial(undefined)
          cache.invalidateQueries({queryKey:['chat',id]})
          timer = setTimeout(connect, 3000)
        }
      }
    }
    connect()
    return () => { controller.abort(); clearTimeout(fallback); clearTimeout(timer) }
  }, [cache, id])
  return {ready, partial, offline}
}
