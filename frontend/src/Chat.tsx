import {Replies} from './TicketTools'
import { Feedback } from './Admin'
import { useEffect, useRef, useState } from 'react'
import { useSearchParams } from 'react-router'
import { useQuery, useQueryClient } from '@tanstack/react-query'
import { ArrowUp, Headphones, MessageCircle, Plus, Sparkles } from 'lucide-react'
import { api, useSession } from './api'
import { useStream } from './stream'

type Message = { sender: 'AI' | 'CUSTOMER' | 'AGENT'; seq: number; content: string; confirmation?: string; clientMessageId?: string }
type Conversation = { id: string; messages: Message[]; owner?: 'AI' | 'HUMAN' | 'QUEUE' }
type Turn = { clientMessageId: string; content: string; created: number }

function restore(key: string): Turn | undefined {
  try {
    const saved = JSON.parse(sessionStorage.getItem(key) || 'null')
    if (saved?.clientMessageId && Date.now() - saved.created < 300000) return saved
    sessionStorage.removeItem(key)
  } catch { /* Storage may be disabled by the browser. */ }
}

function remember(key: string, turn?: Turn) {
  try {
    if (turn) sessionStorage.setItem(key, JSON.stringify(turn))
    else sessionStorage.removeItem(key)
  } catch { /* Keep using the in-memory turn. */ }
}

export function Thread({ id, staff = false, readOnly = false, onCreated, initial }: {
  id: string; staff?: boolean; readOnly?: boolean; onCreated?: (id: string, turn: Turn) => void; initial?: Turn
}) {
  const user = useSession(s => s.user)!
  const prefix = 'pending-turn:' + user.email + ':'
  const key = prefix + id
  const [pending, setPending] = useState<Turn | undefined>(() => restore(key) || initial)
  const [error, setError] = useState('')
  const [search]=useSearchParams()
  const order=search.get('order')
  const [text, setText] = useState(()=>!staff && !id && order && /^\d{1,18}$/.test(order)?'Track order '+order:'')
  const cache = useQueryClient()
  const end = useRef<HTMLDivElement>(null)
  const input = useRef<HTMLInputElement>(null)
  const chat = useQuery({
    queryKey: ['chat', id],
    queryFn: () => api<Conversation>('/conversations/' + id),
    enabled: !!id, refetchInterval: 10000,
  })
  const {ready, partial, offline} = useStream(id)
  const messages = chat.data?.messages || []
  const confirmed = !!pending && messages.some(m => m.clientMessageId === pending.clientMessageId)
  const last = messages.at(-1)
  const fragment = partial && partial.seq > (last?.seq || 0) && chat.data?.owner !== 'HUMAN' ? partial : undefined
  useEffect(() => { const log=end.current?.parentElement; if(log) log.scrollTop=log.scrollHeight }, [messages.length, pending, fragment])
  const started = useRef<string | undefined>(undefined)
  useEffect(() => {
    if (!pending) return
    if (confirmed) {
      remember(key)
      setPending(undefined)
      setError('')
      return
    }
    if (readOnly || error || (id && !ready) || started.current === pending.clientMessageId) return
    started.current = pending.clientMessageId
    async function deliver(turn: Turn) {
      if (!id) {
        const chat = await api<Conversation>('/conversations', {clientConversationId:turn.clientMessageId})
        remember(prefix + chat.id, turn)
        onCreated?.(chat.id, turn)
        remember(key)
        cache.invalidateQueries({queryKey:['history']})
        return
      }
      await api('/conversations/' + id + '/messages', {content:turn.content, clientMessageId:turn.clientMessageId})
      // SSE normally triggers the query. Also recover when the stream or its final event is lost.
      setTimeout(() => cache.invalidateQueries({queryKey:['chat',id]}), staff || offline ? 0 : 3000)
    }
    deliver(pending).catch(reason => {
      setError(reason.message)
      started.current = undefined
    })
  }, [id,pending,key,prefix,cache,error,staff,readOnly,confirmed,onCreated,ready,offline])

  function send(content: string) {
    if (pending || !content.trim() || readOnly) return
    const turn = {clientMessageId:crypto.randomUUID(), content:content.trim(), created:Date.now()}
    remember(key, turn)
    setPending(turn)
    setText('')
  }

  function draft(content: string) {
    setText(content)
    input.current?.focus()
  }

  return <section className="thread">
    {!staff && id && <div className="flex justify-between items-center mt-2 text-sm">
      <span>{chat.data?.owner === 'QUEUE' ? 'Waiting for a specialist' : chat.data?.owner === 'HUMAN' ? 'Specialist connected' : 'ResolveAI assistant'}</span>
      {chat.data?.owner === 'AI' && <button disabled={!!pending} onClick={() => send('I need a human agent')}><Headphones size={16}/>Talk to a person</button>}
    </div>}
    {offline && <small role="status">Reconnecting live updates… History sync remains active.</small>}
    <div className="transcript" role="log" aria-label="Messages">
      {!pending && (chat.isLoading ? 'Loading history…' : !messages.length && !staff && !chat.error &&
        <div className="welcome">
          <Sparkles className="mx-auto text-blue-600 mb-3" size={36}/>
          <h2>What can we help with?</h2>
          <p>Ask about an order or speak to the support team.</p>
          <button onClick={() => draft('Track order ')}>Track an order</button>
          <button onClick={() => draft('I would like a refund for order ')}>Request a refund</button>
          <button onClick={() => send('I need a human agent')}><Headphones size={16}/>Talk to a person</button>
        </div>)}
      {messages.map(m => <article className={(m.sender === 'CUSTOMER') !== staff ? 'mine' : ''} key={m.seq}>
        <small>{m.sender === 'CUSTOMER' ? 'Customer' : m.sender === 'AI' ? 'ResolveAI' : 'Support agent'}</small>
        <p>{m.content.startsWith('CONFIRM ') ? 'Action confirmed' : m.content}</p>
        {!staff && m.confirmation && m === last && <button className="primary mt-2"
          disabled={!!pending} onClick={() => send('CONFIRM ' + m.confirmation)}>Confirm action</button>}
      </article>)}
      {pending && !confirmed && <article className="mine">
        <small>{error ? 'Delivery unconfirmed' : 'Sending…'}</small>
        <p>{pending.content.startsWith('CONFIRM ') ? 'Confirming action…' : pending.content}</p>
      </article>}
      {fragment ? <article><small>ResolveAI</small><p>{fragment.text}</p></article>
        : pending && !staff && !error && <div role="status">Working on your request…</div>}
      <div ref={end}/>
    </div>
    {error && <div role="alert">{error}
      <button onClick={() => setError('')}>Retry delivery</button>
      <button onClick={() => { remember(key); setPending(undefined); setError('') }}>Dismiss</button>
    </div>}
    {chat.error && <p role="alert">{chat.error.message}</p>}
    {staff && !readOnly && <Replies text={text} draft={draft}/>}
    {!readOnly && <form className="composer" onSubmit={e => { e.preventDefault(); send(text) }}>
      <input ref={input} aria-label="Message" placeholder="Write a message…" value={text} maxLength={2000}
        onChange={e => setText(e.target.value)} />
      <button className="primary" disabled={!text.trim() || !!pending} aria-label="Send"><ArrowUp size={20}/></button>
    </form>}
    {!staff && id && messages.length > 0 && <Feedback id={id} />}
  </section>
}

export function Chat() {
  const [params, setParams] = useSearchParams()
  const key = params.get('chat') || ''
  const id = /^[a-z0-9-]+$/i.test(key) ? key : ''
  const first = useRef<{ id:string; turn:Turn } | undefined>(undefined)
  useEffect(() => { if (first.current?.id === id) first.current = undefined }, [id])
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
    <Thread key={id || params.get('order') || ''} id={id} initial={first.current?.id === id ? first.current.turn : undefined} onCreated={(chat, turn) => {
      first.current = {id:chat, turn}
      setParams({chat})
    }} />
  </main>
}
