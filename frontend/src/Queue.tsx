import { useEffect, useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api, request, useSession } from './api'
import { Thread } from './Chat'

type Ticket = {
  id: string; conversationId: string; priority: string; summary: string
  reason: string; assignee?: string; due: string; status: string
  approvalId?: string; email: string; orderId?: string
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
    queryFn: () => api<{id: string}[]>(base + customer)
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
    {files.data?.map(file => <button key={file.id} onClick={() => download.mutate(file.id)}>Download photo #{file.id}</button>)}
    {(files.error || download.error) && <p role="alert">Could not load evidence.</p>}
  </>
}

function Case({ ticket }: { ticket: Ticket }) {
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
      <p>{ticket.status} · {ticket.assignee || 'Unassigned'} · Due {new Date(ticket.due).toLocaleString()}</p>
      <div>
        {ticket.orderId && <Attachments ticket={ticket}/>}
        {!ticket.assignee && <button disabled={act.isPending} className="primary" onClick={() => act.mutate('claim')}>Claim ticket</button>}
        {mine && !ticket.approvalId && <>
          <button disabled={act.isPending} onClick={() => act.mutate('resolve')}>Mark resolved</button>
          <button disabled={act.isPending} onClick={() => act.mutate('release')}>Return to AI</button>
        </>}
      </div>
      {ticket.approvalId && <div className="flex flex-wrap md:flex-nowrap">
        <input aria-label="Decision reason" placeholder="Decision reason" value={reason} onChange={e => setReason(e.target.value)}/>
        <button disabled={act.isPending || !reason.trim()} onClick={() => act.mutate('APPROVE')}>Approve</button>
        <button disabled={act.isPending || !reason.trim()} onClick={() => act.mutate('REJECT')}>Reject</button>
      </div>}
      {act.error && <p role="alert">{act.error.message}</p>}
    </div>
    <Thread staff readOnly={!mine} id={String(ticket.conversationId)}/>
  </div>
}

export function Queue() {
  useLiveQueue()
  const [selected, select] = useState<string>()
  const [filter, setFilter] = useState('')
  const queue = useQuery({ queryKey:['tickets'], queryFn: () => api<Ticket[]>('/tickets'), refetchInterval: 10000 })
  const matches = queue.data?.filter(t => [t.email,t.reason,t.priority,t.id,t.summary].join(' ').toLowerCase().includes(filter.toLowerCase()))
  const current = matches?.find(t => t.id === selected) || matches?.[0]
  return <main className="workspace">
    <aside>
      <input placeholder="Find a ticket" aria-label="Find a ticket" value={filter} onChange={e => setFilter(e.target.value)}/>
      {matches?.map(t => <button key={t.id} aria-current={current?.id === t.id} onClick={() => select(t.id)}>
        <span className="truncate text-left">
          <small className={Date.parse(t.due) < Date.now() ? 'text-red-700' : ''}>
            #{t.id} · {t.priority} {Date.parse(t.due) < Date.now() && '· Overdue'}
          </small>
          <br/>{t.reason}
        </span>
      </button>)}
    </aside>
    {queue.error ? <p role="alert">{queue.error.message}</p> : current ? <Case key={current.id} ticket={current}/> :
      <p className="m-auto">{queue.isLoading ? 'Checking queue…' : 'No matching tickets.'}</p>}
  </main>
}
