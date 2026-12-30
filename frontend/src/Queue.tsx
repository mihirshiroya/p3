import {Review} from './TicketTools'
import { useEffect, useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api, request, useSession } from './api'
import { Thread } from './Chat'

type Ticket = {
  id: string; conversationId: string; priority: string; summary: string
  reason: string; assignee?: string; due: string; status: string
  tags?: string[]; responseDue: string; firstResponseAt?: string
  approvalId?: string; email: string; orderId?: string
}

function responseLate(ticket: Ticket, now: number) {
  return Date.parse(ticket.responseDue) < (ticket.firstResponseAt ? Date.parse(ticket.firstResponseAt) : now)
}

function breached(ticket: Ticket, now: number) {
  return responseLate(ticket, now) || Date.parse(ticket.due) < now
}

function Sla({ticket, now}: {ticket: Ticket; now: number}) {
  const minutes = (date: string) => {
    const remaining = Date.parse(date) - now
    const duration = Math.ceil(Math.abs(remaining) / 60000)
    return remaining < 0 ? duration + 'm overdue' : duration + 'm left'
  }
  return <div className="flex flex-wrap gap-2 text-sm">
    <span className={responseLate(ticket,now) ? 'breach' : 'target'}>
      First response · {ticket.firstResponseAt
        ? responseLate(ticket,now) ? 'Late' : 'On time'
        : minutes(ticket.responseDue)}
    </span>
    <span className={Date.parse(ticket.due) < now ? 'breach' : 'target'}>
      Resolution · {minutes(ticket.due)}
    </span>
  </div>
}

function Reassign({ticket}: {ticket: Ticket}) {
  const cache = useQueryClient()
  const roster = useQuery({queryKey:['roster'], queryFn:() => api<string[]>('/tickets/staff')})
  const assign = useMutation({
    mutationFn: (email: string) => api('/tickets/' + ticket.id + '/reassign', {email}),
    onSuccess: () => cache.invalidateQueries({queryKey:['tickets']}),
  })
  return <form className="flex flex-wrap sm:flex-nowrap" onSubmit={e => {
    e.preventDefault()
    assign.mutate(String(new FormData(e.currentTarget).get('email')))
  }}>
    <select key={ticket.assignee} aria-label="New assignee" name="email" defaultValue="" required>
      <option value="">Choose a specialist</option>
      {roster.data?.filter(email => email !== ticket.assignee && email !== ticket.email)
        .map(email => <option key={email}>{email}</option>)}
    </select>
    <button disabled={assign.isPending || roster.isLoading}>Reassign</button>
    {(roster.error || assign.error) && <p role="alert">{(roster.error || assign.error)?.message}</p>}
  </form>
}

function useLiveQueue() {
  const token = useSession(s => s.user?.accessToken)
  const cache = useQueryClient()
  useEffect(() => {
    if (!token) return
    let socket: WebSocket
    let timer: ReturnType<typeof setTimeout>
    function connect() {
      socket = new WebSocket((location.protocol === 'https:' ? 'wss://' : 'ws://') + location.host + '/api/v1/live')
      socket.onopen = () => socket.send(token!)
      socket.onmessage = event => {
        if (event.data === 'refresh') {
          cache.invalidateQueries({queryKey:['tickets']})
          cache.invalidateQueries({queryKey:['chat']})
        }
      }
      socket.onclose = () => { timer = setTimeout(connect, 3000) }
    }
    connect()
    return () => {
      clearTimeout(timer)
      socket.onclose = null
      socket.close()
    }
  }, [token, cache])
}

function Attachments({ ticket }: { ticket: Ticket }) {
  const base = '/orders/' + ticket.orderId + '/evidence'
  const customer = '?customer=' + encodeURIComponent(ticket.email)
  const files = useQuery({
    queryKey: ['evidence', ticket.id],
    queryFn: () => api<{id: string; kind: string}[]>(base + customer)
  })
  const download = useMutation({
    mutationFn: async (id: string) => {
      const response = await request(base + '/' + id + customer)
      const url = URL.createObjectURL(await response.blob())
      const link = document.createElement('a')
      link.href = url
      link.download = 'evidence-' + id
      link.click()
      setTimeout(() => URL.revokeObjectURL(url), 60000)
    }
  })
  return <>
    {files.data?.map(file => <button key={file.id} onClick={() => download.mutate(file.id)}>Download {file.kind.toLowerCase()} photo</button>)}
    {(files.error || download.error) && <p role="alert">Could not load evidence.</p>}
  </>
}

function Case({ ticket, now }: { ticket: Ticket; now: number }) {
  const role = useSession(s => s.user?.role)
  const email = useSession(s => s.user?.email)
  const cache = useQueryClient()
  const [reason, setReason] = useState('')
  const mine = ticket.assignee === email
  const act = useMutation({
    mutationFn: (action: string) => action === 'APPROVE' || action === 'REJECT'
      ? api('/approvals/' + ticket.approvalId + '/decision', {decision:action, reason})
      : api('/tickets/' + ticket.id + '/' + action, {}),
    onSuccess: () => {
      cache.invalidateQueries({ queryKey: ['tickets'] })
      cache.invalidateQueries({ queryKey: ['chat'] })
      setReason('')
    },
  })
  return <div className="case">
    <div className="panel">
      <h3>{ticket.email} · {ticket.reason}</h3>
      <p>{ticket.summary}</p>
      <Sla ticket={ticket} now={now}/>
      <p>{ticket.status} · {ticket.assignee || 'Unassigned'} · Due {new Date(ticket.due).toLocaleString()}</p>
      <div>
        {ticket.orderId && (mine || role === 'ADMIN' || role === 'SUPERVISOR') && <Attachments ticket={ticket}/>}
        {!ticket.assignee && <button disabled={act.isPending} className="primary" onClick={() => act.mutate('claim')}>Claim ticket</button>}
        {mine && !ticket.approvalId && <>
          <button disabled={act.isPending} onClick={() => act.mutate('resolve')}>Mark resolved</button>
          <button disabled={act.isPending} onClick={() => act.mutate('release')}>Return to AI</button>
        </>}
      </div>
      {(role === 'SUPERVISOR' || role === 'ADMIN') && <Reassign ticket={ticket}/>}
      {ticket.approvalId && <div className="flex flex-wrap md:flex-nowrap">
        <input aria-label="Decision reason" placeholder="Decision reason" value={reason} onChange={e => setReason(e.target.value)}/>
        <button disabled={act.isPending || !reason.trim()} onClick={() => act.mutate('APPROVE')}>Approve</button>
        <button disabled={act.isPending || !reason.trim()} onClick={() => act.mutate('REJECT')}>Reject</button>
      </div>}
      {mine && <Review id={ticket.id} tags={ticket.tags || []}/>}
      {act.error && <p role="alert">{act.error.message}</p>}
    </div>
    <Thread staff readOnly={!mine} id={String(ticket.conversationId)}/>
  </div>
}

export function Queue() {
  useLiveQueue()
  const [now, setNow] = useState(Date.now)
  const [lateOnly, setLateOnly] = useState(false)
  useEffect(() => {
    const timer = setInterval(() => setNow(Date.now()), 10000)
    return () => clearInterval(timer)
  }, [])
  const [selected, select] = useState<string>()
  const [filter, setFilter] = useState('')
  const queue = useQuery({ queryKey:['tickets'], queryFn: () => api<Ticket[]>('/tickets'), refetchInterval: 10000 })
  const overdue = queue.data?.filter(t => breached(t,now)).length || 0
  const matches = queue.data?.filter(t => (!lateOnly || breached(t,now)) && [t.email,t.reason,t.priority,t.id,t.summary,...(t.tags || [])].join(' ').toLowerCase().includes(filter.toLowerCase()))
  const current = matches?.find(t => t.id === selected) || matches?.[0]
  return <main className="workspace">
    <aside>
      <input placeholder="Find a ticket" aria-label="Find a ticket" value={filter} onChange={e => setFilter(e.target.value)}/>
      <button className="whitespace-nowrap" aria-pressed={lateOnly} onClick={() => setLateOnly(!lateOnly)}>
        <span aria-live="polite" className={overdue ? 'breach' : 'target'}>{overdue} SLA breaches</span>
        {lateOnly ? 'Show all' : 'Filter'}
      </button>
      {matches?.map(t => <button key={t.id} aria-current={current?.id === t.id} onClick={() => select(t.id)}>
        <span className="truncate text-left">
          <small className={breached(t,now) ? 'text-red-700' : ''}>
            #{t.id.slice(0,6)} · {t.priority} {breached(t,now) && '· Overdue'}
          </small>
          <br/>{t.reason} {t.tags?.join(' · ')}<br/><small>{t.email}</small>
        </span>
      </button>)}
    </aside>
    {queue.error ? <p role="alert">{queue.error.message}</p> : current ? <Case key={current.id} ticket={current} now={now}/> :
      <p className="m-auto">{queue.isLoading ? 'Checking queue…' : 'No matching tickets.'}</p>}
  </main>
}
