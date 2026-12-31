import {useSearchParams} from "react-router"
import {Charts,Pulse,levels,risk,useInsights} from "./Insights"
import {CalendarDays, ArrowUpDown, Inbox, Search} from "lucide-react"
import {Review} from './TicketTools'
import { useEffect, useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api, request, useSession } from './api'
import { Thread } from './Chat'

export type Ticket = {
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
      <h3>{ticket.email} · {ticket.reason.replaceAll("_"," ").toLowerCase()}</h3>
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

export function Queue({inbox=false}:{inbox?:boolean}) {
  useLiveQueue()
  const [now, setNow] = useState(Date.now)
  useEffect(() => {
    const timer = setInterval(() => setNow(Date.now()), 10000)
    return () => clearInterval(timer)
  }, [])
  const [selected, select] = useState<string>()
  const [params,setParams]=useSearchParams()
  const filter=params.get('q')||''
  const user=useSession(s=>s.user)!
  const data=useInsights()
  const [tab,setTab]=useState('All')
  const [urgent,setUrgent]=useState(false)
  const queue=useQuery({queryKey:['tickets'],queryFn:()=>api<Ticket[]>('/tickets'),refetchInterval:10000})
  const tickets=queue.data||[]
  const matches=tickets.filter(t=>{
    if(![t.email,t.reason,t.priority,t.id,t.summary,t.assignee,...(t.tags||[])].join(' ').toLowerCase().replaceAll('_',' ').includes(filter.trim().toLowerCase().replaceAll('_',' ')))return false
    if(tab==='Mine')return t.assignee===user.email
    if(tab==='Unassigned')return !t.assignee
    if(tab==='Approvals')return !!t.approvalId
    if(tab==='Late')return breached(t,now)
    return tab==='All'||levels[risk(t,now)]===tab
  })
  const deadline=(t:Ticket)=>Date.parse(t.firstResponseAt?t.due:t.responseDue)
  if(urgent)matches.sort((a,b)=>deadline(a)-deadline(b))
  const current=matches.find(t=>t.id===selected)||matches[0]
  const hour=new Date(now).getHours()
  const name=user.email.split(/[.@]/)[0]
  return <main className={'overview '+(inbox?'focused':'')}>
    <div className="introline">
      <div><h2>{inbox?'Team inbox':'Good '+(hour<12?'morning':hour<18?'afternoon':'evening')+', '+name[0].toUpperCase()+name.slice(1)}</h2>
        <p>{tickets.length?'Here’s what’s waiting in your queue right now.':'Your queue is clear.'}</p></div>
      <span><CalendarDays size={14}/>Today · {new Date(now).toLocaleDateString('en-GB',{day:'numeric',month:'short',year:'numeric'})}</span>
    </div>
    {data.error&&<p role="alert">{data.error.message}</p>}
    {!inbox&&<Pulse data={data} tickets={tickets} now={now} choose={i=>{setTab(levels[i]);setParams({})}}/>}
    <div className="duo middle">
      <section className="sheet feed">
        <h3>Live queue <em>{matches.length}</em>
          <button aria-pressed={urgent} onClick={()=>setUrgent(!urgent)}><ArrowUpDown size={13}/>{urgent?'Deadline first':'Priority first'}</button></h3>
        <div className="ticketsearch"><Search size={14}/><input type="search" placeholder="Search tickets" aria-label="Find a ticket" value={filter} onChange={e=>setParams({q:e.target.value},{replace:true})}/></div>
        <div className="views">{['All','Unassigned','Mine','Approvals','Late',...(levels.includes(tab)?[tab]:[])].map(label=>
          <button key={label} aria-pressed={tab===label} onClick={()=>setTab(label)}>{label}</button>)}</div>
        <div className="rows">{matches.map(t=><button key={t.id} aria-current={current?.id===t.id} onClick={()=>select(t.id)}>
          <span>#{t.id.slice(0,6)} · {t.priority}</span>
          <em className={'risk'+risk(t,now)}>{levels[risk(t,now)]}</em>
          <b>{t.reason.replaceAll('_',' ').toLowerCase()}{t.orderId?' — Order #'+t.orderId:''}</b>
          <span>{t.email} · {t.assignee?.split('@')[0]||'Unassigned'} {t.tags?.join(' · ')}</span>
        </button>)}</div>
      </section>
      {queue.error?<p role="alert">{queue.error.message}</p>:current?<Case key={current.id} ticket={current} now={now}/>:
        <div className="sheet blank"><Inbox/><p>{queue.isLoading?'Checking queue…':'No matching tickets.'}</p>
        {(filter||tab!=='All')&&<button onClick={()=>{setTab('All');setParams({})}}>Clear filters</button>}</div>}
    </div>
    {!inbox&&<Charts data={data}/>}
  </main>
}
