import { Link } from 'react-router'
import { useQuery } from '@tanstack/react-query'
import { api } from './api'

type Notice = {id: string; chat: string; content: string; created: number}
type Memory = {chat: string; summary: string; updated: number}

export function Updates() {
  const alerts = useQuery({
    queryKey:['notifications'], queryFn: () => api<Notice[]>('/notifications'), refetchInterval: 15000
  })
  const memory = useQuery({
    queryKey:['memory'], queryFn: () => api<Memory[]>('/memory'), refetchInterval: 15000
  })
  return <main className="dashboard">
    <h2>Ticket updates</h2>
    {alerts.error && <p role="alert">{alerts.error.message}</p>}
    {alerts.data?.length === 0 && <p>No updates yet.</p>}
    {alerts.data?.map(item => <Link key={item.id} className="panel hover:border-blue-500" to={'/?chat=' + item.chat}>
      <small>{new Date(item.created).toLocaleString()}</small>
      {item.content}
    </Link>)}
    <h2 className="mt-6">Conversation summaries</h2>
    {memory.error && <p role="alert">{memory.error.message}</p>}
    {memory.data?.length === 0 && <p>No summaries yet.</p>}
    {memory.data?.map(item => <Link key={item.chat} className="panel hover:border-blue-500" to={'/?chat=' + item.chat}>
      <small>{new Date(item.updated).toLocaleString()}</small>
      {item.summary}
    </Link>)}
  </main>
}
