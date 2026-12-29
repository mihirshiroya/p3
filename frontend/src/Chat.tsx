import { Feedback } from "./Admin"
import { useEffect, useRef, useState } from 'react'
import { useSearchParams } from 'react-router'
import { useQuery, useMutation, useQueryClient } from '@tanstack/react-query'
import { ArrowUp, Headphones, MessageCircle, Plus, Sparkles } from 'lucide-react'
import { api, request } from './api'

type Message = { sender: 'AI' | 'CUSTOMER' | 'AGENT'; seq: number; content: string; confirmation?: string }
type Conversation = { id: string; messages: Message[] }

function useStream(id: string) {
  const cache = useQueryClient()
  useEffect(() => {
    if (!id) return
    const controller = new AbortController()
    const { signal } = controller
    let timer: ReturnType<typeof setTimeout>
    async function connect() {
      try {
        const response = await request('/conversations/' + id + '/stream', { signal })
        const reader = response.body!.getReader()
        const reload = () => cache.invalidateQueries({ queryKey: ['chat', id] })
        reload()
        const decoder = new TextDecoder()
        let buffer = ''
        while (!signal.aborted) {
          const { value, done } = await reader.read()
          if (done) break
          buffer += decoder.decode(value, { stream: true })
          const events = buffer.split(/\r?\n\r?\n/)
          buffer = events.pop()!
          if (events.some(e => e.includes('data:'))) reload()
        }
      } catch {
        // Periodic history sync remains active until the stream reconnects.
      } finally {
        if (!signal.aborted) timer = setTimeout(connect, 3000)
      }
    }
    connect()
    return () => { controller.abort(); clearTimeout(timer) }
  }, [cache, id])
}

export function Thread({ id, staff = false, readOnly = false, onCreated }: {
  id: string; staff?: boolean; readOnly?: boolean; onCreated?: (id: string) => void
}) {
  const [text, setText] = useState('')
  const cache = useQueryClient()
  const end = useRef<HTMLDivElement>(null)
  const chat = useQuery({
    queryKey: ['chat', id],
    queryFn: () => api<Conversation>('/conversations/' + id),
    enabled: !!id, refetchInterval: 10000,
  })
  useStream(id)
  const messages = chat.data?.messages || []
  useEffect(() => { end.current?.scrollIntoView?.({ block: 'nearest' }) }, [messages.length])
  const pending = useRef<{ content: string; clientMessageId: string; id: string } | undefined>(undefined)
  const send = useMutation({
    mutationFn: async (content: string) => {
      if (pending.current?.content !== content)
        pending.current = { id, content, clientMessageId: crypto.randomUUID() }
      const turn = pending.current
      if (!turn.id) turn.id = String((await api<Conversation>('/conversations', {})).id)
      await api('/conversations/' + turn.id + '/messages', { clientMessageId: turn.clientMessageId, content })
      return turn.id
    },
    onSuccess: thread => {
      pending.current = undefined
      setText('')
      cache.invalidateQueries({ queryKey: ['chat', thread] })
      cache.invalidateQueries({ queryKey: ['history'] })
      if (!id) onCreated?.(thread)
    },
  })
  return <section className="thread">
    <div className="transcript" role="log" aria-label="Messages">
      {chat.isLoading ? 'Loading history…' : !messages.length && !staff && !chat.error &&
        <div className="welcome">
          <Sparkles className="mx-auto text-blue-600 mb-3" size={36}/>
          <h2>What can we help with?</h2>
          <p>Ask about an order or speak to the support team.</p>
          <button onClick={() => setText('Track order ')}>Track an order</button>
          <button onClick={() => setText('I would like a refund for order ')}>Request a refund</button>
          <button disabled={send.isPending} onClick={() => send.mutate('I need a human agent')}><Headphones size={16}/>Talk to a person</button>
        </div>}
      {messages.map(m => <article className={(m.sender === 'CUSTOMER') !== staff ? 'mine' : ''} key={m.seq}>
        <small>{m.sender === 'CUSTOMER' ? 'Customer' : m.sender === 'AI' ? 'ResolveAI' : 'Support agent'}</small>
        <p>{m.content}</p>
        {!staff && m.confirmation && m === messages.at(-1) && <button className="primary mt-2"
          disabled={send.isPending} onClick={() => send.mutate('CONFIRM ' + m.confirmation)}>Confirm action</button>}
      </article>)}
      {send.isPending && <div role="status">{staff ? 'Sending…' : 'Working on your request…'}</div>}
      <div ref={end} />
    </div>
    {(send.error || chat.error) && <p role="alert">{(send.error || chat.error)?.message}</p>}
    {!readOnly && <form className="composer" onSubmit={e => {
      e.preventDefault()
      if (text.trim() && !send.isPending) send.mutate(text.trim())
    }}>
      <input aria-label="Message" placeholder="Write a message…" value={text} maxLength={2000}
        disabled={send.isPending} onChange={e => setText(e.target.value)} />
      <button className="primary" disabled={!text.trim() || send.isPending} aria-label="Send"><ArrowUp size={20}/></button>
    </form>}
    {!staff && id && messages.length > 0 && <Feedback id={id} />}
  </section>
}

export function Chat() {
  const [params, setParams] = useSearchParams()
  const key = params.get('chat') || ''
  const id = /^[a-z0-9-]+$/i.test(key) ? key : ''
  const history = useQuery({ queryKey: ['history'], queryFn: () => api<Conversation[]>('/conversations') })
  return <main className="workspace">
    <aside>
      <button className="primary" onClick={() => setParams({})}><Plus size={18}/> New chat</button>
      <h3>Conversations</h3>
      {history.error && <p role="alert">{history.error.message}</p>}
      {history.data?.map(c => <button key={c.id} aria-current={id === String(c.id)} onClick={() => setParams({chat:String(c.id)})}>
        <MessageCircle size={17}/> Chat #{String(c.id).slice(0,8)}
      </button>)}
    </aside>
    <Thread key={id} id={id} onCreated={chat => setParams({chat})} />
  </main>
}
