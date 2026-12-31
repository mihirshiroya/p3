import {Charts,useInsights} from './Insights'
import {useState} from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api } from './api'

function useResource<T>(path: string) {
  return useQuery({queryKey: [path], queryFn: () => api<T>(path)})
}

type Policy = { riskKeywords?: string; humanOnly: boolean; version: number; autoLimit: number; supervisorLimit: number }
type Intent = { code: string; enabled: boolean; requiredFields: string }
type Document = { id: number; title: string }
type User = { email: string; role: string }

export function Admin() {
  const [query,setQuery]=useState('')
  const cache = useQueryClient()
  const policy = useResource<Policy>('/admin/policies')
  const intents = useResource<Intent[]>('/admin/intents')
  const docs = useResource<Document[]>('/admin/documents')
  const users = useResource<User[]>('/admin/users')
  const update = useMutation({
    mutationFn: ({ path, data, method = 'PUT' }: { path: string; data?: unknown; method?: string }) =>
      api('/admin/' + path, data, method),
    onSuccess: (_, {path}) => cache.invalidateQueries({queryKey:['/admin/' + path.split('/')[0]]}),
  })
  const rules = policy.data
  const error = update.error || policy.error || intents.error || docs.error || users.error
  return <main className="dashboard">
    <h2>Administration</h2>
    <Evaluations />
    <div className="sticky top-0 bg-white">
      {error && <p role="alert">{error.message}</p>}
      {update.isSuccess && <p className="p-2 text-emerald-800" role="status">Saved {update.variables.path}</p>}
    </div>
    <fieldset disabled={update.isPending}>
      {rules && <form key={rules.version} className="panel" onSubmit={e => {
        e.preventDefault()
        const fields = new FormData(e.currentTarget)
        update.mutate({path:'policies', data:{
          version:rules.version, riskKeywords:fields.get("riskKeywords"), humanOnly:fields.has('humanOnly'),
          autoLimit:Number(fields.get('autoLimit')), supervisorLimit:Number(fields.get('supervisorLimit'))
        }})
      }}>
        <h3>Refund policy · version {rules.version}</h3>
        <label>Risk keywords (comma-separated)<input name="riskKeywords" maxLength={500} defaultValue={rules.riskKeywords}/></label>
        <label>Automatic limit (INR)<input type="number" name="autoLimit" min="0" required defaultValue={rules.autoLimit}/></label>
        <label>Supervisor threshold (INR)<input type="number" name="supervisorLimit" min="0" required defaultValue={rules.supervisorLimit}/></label>
        <label className="flex"><input type="checkbox" name="humanOnly" defaultChecked={rules.humanOnly}/> Route all messages to people</label>
        <button className="primary">Publish policy</button>
      </form>}
      <section className="panel">
        <h3>Intent registry</h3>
        <p>Required fields can include orderId, amount and address, separated by commas.</p>
        {intents.data?.map(item => <form key={item.code} className="grid sm:grid-cols-3 gap-2" onSubmit={e => {
          e.preventDefault()
          const fields = new FormData(e.currentTarget)
          update.mutate({path:'intents/' + item.code,data:{enabled:fields.has('enabled'),requiredFields:fields.get('required')}})
        }}>
          <label className="flex items-center"><input type="checkbox" name="enabled" defaultChecked={item.enabled}/>{item.code}</label>
          <input aria-label={'Required fields for ' + item.code} name="required" defaultValue={item.requiredFields}/>
          <button>Apply</button>
        </form>)}
      </section>
      <section className="panel">
        <h3>Knowledge documents</h3>
        <form onSubmit={e => {
          e.preventDefault()
          update.mutate({path:'documents',method:'POST',data:new FormData(e.currentTarget)})
        }}>
          <input type="file" accept=".txt" name="file" aria-label="Text document" required/>
          <button>Upload document</button>
        </form>
        {docs.data?.map(doc => <div key={doc.id}>{doc.title}
          <button onClick={() => {
            if (window.confirm('Delete ' + doc.title + '?')) update.mutate({path:'documents/' + doc.id,method:'DELETE'})
          }}>Delete</button>
        </div>)}
      </section>
      <section className="panel">
        <h3>Account roles</h3>
        <input type="search" aria-label="Filter accounts" placeholder="Filter by email or role" value={query} onChange={e=>setQuery(e.target.value)}/>
        {users.data?.filter(user=>(user.email+' '+user.role).toLowerCase().includes(query.toLowerCase())).map(user => <form key={user.email} className="grid sm:grid-cols-3 gap-2 items-center" onSubmit={e => {
          e.preventDefault()
          const role = new FormData(e.currentTarget).get('role')
          if (window.confirm('Set ' + user.email + ' to ' + role + '?')) update.mutate({path:'users',data:{email:user.email,role}})
        }}>
          <span className="break-all">{user.email}</span>
          <select name="role" aria-label={'Role for ' + user.email} defaultValue={user.role}>
            {['CUSTOMER','AGENT','SUPERVISOR','ADMIN'].map(role => <option key={role}>{role}</option>)}
          </select>
          <button>Set role</button>
        </form>)}
      </section>
    </fieldset>
  </main>
}

export function Analytics() {
  const data=useInsights()
  const summary={data:data.stats,error:data.error}
  function download(){
    const csv=['Metric,Value',...Object.entries(summary.data||{}).map(([k,v])=>JSON.stringify(k)+','+v)].join('\n')
    const link=document.createElement('a')
    link.href=URL.createObjectURL(new Blob([csv],{type:'text/csv'}))
    link.download='resolve-metrics.csv'
    link.click()
    setTimeout(()=>URL.revokeObjectURL(link.href),1000)
  }
  return <main className="dashboard">
    <div className="introline"><h2>Support metrics</h2><button className="primary" disabled={!summary.data} onClick={download}>Export CSV</button></div><Charts data={data}/>
    {summary.error && <p role="alert">{summary.error.message}</p>}
    <div className="grid sm:grid-cols-3 gap-2">
      {Object.entries(summary.data || {}).map(([name, value]) => <section className="panel" key={name}>
        <h3 className="capitalize">{name.replace(/_/g,' ').toLowerCase()}</h3>
        <strong className="text-3xl">{value.toLocaleString('en-IN',{maximumFractionDigits:2})}</strong>
      </section>)}
    </div>
  </main>
}

export function Feedback({ id }: { id: string }) {
  const [thumbsUp,setThumbsUp] = useState<boolean>()
  const rate = useMutation({ mutationFn:(rating: number) => api('/conversations/' + id + '/feedback',{rating,thumbsUp}) })
  return <div className="text-center text-sm">
    {rate.isSuccess ? 'Thanks for your feedback!' : <>
      Helpful?
      <button aria-pressed={thumbsUp === true} onClick={()=>setThumbsUp(true)}>Yes {thumbsUp === true && '✓'}</button>
      <button aria-pressed={thumbsUp === false} onClick={()=>setThumbsUp(false)}>No {thumbsUp === false && '✓'}</button>
      <span>Submit your rating</span>
      {[1,2,3,4,5].map(n => <button key={n} className="p-2" disabled={rate.isPending} onClick={() => rate.mutate(n)}>{n}</button>)}
      {rate.error && <p role="alert">{rate.error.message}</p>}
    </>}
  </div>
}

type Run = {
  id: number; createdAt: string
  score: {
    model: string; prompt: string; correct: number; total: number
    scopePrecision: number; scopeRecall: number; missedSafety: number; failures: number
  }
}

function Evaluations() {
  const path = '/evaluations/runs'
  const history = useResource<Run[]>(path)
  const run = useMutation({
    mutationFn: (live: boolean) => api(path + '?live=' + live, {}),
    onSuccess: () => history.refetch(),
  })
  return <details className="panel">
    <summary className="cursor-pointer font-semibold">Evaluation lab</summary>
    <button disabled={run.isPending} onClick={() => run.mutate(false)}>Run offline</button>
    <button disabled={run.isPending} onClick={() => {
      if (window.confirm('Send evaluation cases to the configured model? Provider fees may apply.')) run.mutate(true)
    }}>Run with live model</button>
    {run.isPending && <p role="status">Scoring test cases…</p>}
    {(history.error || run.error) && <p role="alert">{(history.error || run.error)?.message}</p>}
    {history.data?.map(({id, createdAt, score}) => <div className="border-t border-slate-200 py-2" key={id}>
      <strong>{score.model} · {score.prompt}</strong> · {new Date(createdAt).toLocaleString()}
      <p>{score.correct}/{score.total} correct · {score.missedSafety} missed safety cases · {score.failures} failures</p>
      <p>Out-of-scope precision {(100*score.scopePrecision).toFixed(1)}% · Recall {(100*score.scopeRecall).toFixed(1)}%</p>
    </div>)}
  </details>
}
