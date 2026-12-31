import {Link} from 'react-router'
import { Package } from 'lucide-react'
import { useQuery, useMutation } from '@tanstack/react-query'
import { api } from './api'

type Order = { id: string; amount: number; status: string; address: string }

function OrderCard({ order }: { order: Order }) {
  const path = '/orders/' + order.id + '/evidence'
  const checklist = useQuery({
    queryKey:['checklist',order.id],
    queryFn:() => api<{complete:boolean; missing:string[]}>(path + '/checklist'),
  })
  const upload = useMutation({
    onSuccess: () => checklist.refetch(),
    mutationFn: (form: FormData) => api(path, form),
  })
  return <section className="panel">
    <h3 className="flex items-center gap-2"><Package size={20}/>Order #{order.id}</h3>
    <div className="introline"><em>{order.status.replaceAll('_',' ')}</em><strong>₹{order.amount.toLocaleString('en-IN')}</strong></div>
    <p>{order.address}</p>
    {checklist.error && <p role="alert">{checklist.error.message}</p>}
    {checklist.data && <p role="status">{checklist.data.complete ? 'Damage evidence complete'
      : 'For a damage claim, add photos of ' + checklist.data.missing.join(' and ').toLowerCase() + '.'}</p>}
    <Link className="order-link" to={'/?order='+encodeURIComponent(order.id)}>Ask about this order ↗</Link>
    <form className="grid gap-2"  onSubmit={e => {
      e.preventDefault()
      upload.mutate(new FormData(e.currentTarget))
    }}>
      <label>Photo type
        <select name="kind" defaultValue="DAMAGE">
          <option value="DAMAGE">Product damage</option>
          <option value="PACKAGE">Packaging</option>
          <option value="LABEL">Shipping label (optional)</option>
        </select>
      </label>
      <label>Damage photo (JPEG or PNG, up to 3 MB)
        <input type="file" name="file" accept="image/jpeg,image/png" required onChange={() => upload.reset()}/>
      </label>
      <button disabled={upload.isPending || upload.isSuccess}>Upload evidence</button>
      {upload.isSuccess && <p role="status">Attached to order #{order.id}. Mention this order in chat to request help.</p>}
      {upload.error && <p role="alert">{upload.error.message}</p>}
    </form>
  </section>
}

export function Orders() {
  const orders = useQuery({ queryKey: ['orders'], queryFn: () => api<Order[]>('/orders') })
  return <main className="dashboard">
    <h2>My orders</h2>
    {orders.error && <p role="alert">{orders.error.message}</p>}
    {orders.isLoading && <p>Loading orders…</p>}
    {orders.data?.length === 0 && <p>No orders yet.</p>}
    <div className="orders">{orders.data?.map(order => <OrderCard key={order.id} order={order}/>)}</div>
  </main>
}
