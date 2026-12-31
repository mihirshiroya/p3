import {useQuery} from '@tanstack/react-query'
import {api} from './api'
import type {Ticket} from './Queue'

const colors=['#145aff','#98d50b','#fe8629','#fa3946']
export const levels=['Safe','Watch','At risk','Breached']
export function risk(t:Ticket, now:number){
  const left=Math.min(Date.parse(t.due),t.firstResponseAt?Infinity:Date.parse(t.responseDue))-now
  return left<=0?3:left<=300000?2:left<=900000?1:0
}
type Trend={start:number; decisions:number[]; handoffs:number[]}
export function useInsights(){
  const stats=useQuery({queryKey:['/analytics/summary'],queryFn:()=>api<Record<string,number>>('/analytics/summary'),refetchInterval:30000})
  const activity=useQuery({queryKey:['activity'],queryFn:()=>api<Trend>('/analytics/activity'),refetchInterval:30000})
  return {stats:stats.data,trend:activity.data,error:stats.error||activity.error}
}
type Insights=ReturnType<typeof useInsights>
function Segments({trend}:{trend?:Trend}){
  const series=trend?.decisions.slice(-24)??[]
  const max=Math.max(1,...series)
  return <div className="hours" aria-label="Hourly decision volume">{series.map((v,i)=><i key={i}
    title={new Date(trend!.start+(24+i)*3600000).toLocaleString()+' · '+v+' decisions'}
    style={{background:v?'rgba(20,90,255,'+(.17+.83*v/max)+')':'#eef3ff'}}/>)}</div>
}
export function Pulse({data,tickets,now,choose}:{data:Insights;tickets:Ticket[];now:number;choose:(n:number)=>void}){
  const s=data.stats
  const counts=levels.map((_,i)=>tickets.filter(t=>risk(t,now)===i).length)
  const time=s?.['Mean first response (s)']
  return <div className="duo">
    <section className="sheet"><h3>Response performance</h3>
      <div className="numbers">
        <div>{time?Math.floor(time/60)+'m '+Math.floor(time%60)+'s':'—'}<small>First response</small></div>
        <div>{s?s.RESOLVE||0:'—'}<small>AI resolutions</small></div>
        <div>{s?.CSAT ? s.CSAT.toFixed(1) : '—'}<small>Satisfaction</small></div>
      </div>
      <Segments trend={data.trend}/>
      <div className="axis"><span>Decisions · last 24 hours</span>Now</div>
    </section>
    <section className="sheet"><h3>SLA pressure</h3>
      <div className="numbers"><div>{tickets.length}<small>Open tickets</small></div>
      <div>{counts[2]}<small>Due within 5 min</small></div></div>
      <div className="pressure">{counts.map((n,i)=>n>0&&<button key={i} aria-label={levels[i]+' tickets'} title={levels[i]+' · '+n}
        onClick={()=>choose(i)} style={{flex:n,background:colors[i]}}/>)}</div>
      <div className="legend">{levels.map((label,i)=><button key={label} onClick={()=>choose(i)}><i style={{background:colors[i]}}/>{label} <b>{counts[i]}</b></button>)}</div>
    </section>
  </div>
}
const sum=(a:number[])=>a.reduce((s,x)=>s+x,0)
export function Charts({data}:{data:Insights}){
  const s=data.stats
  const actions=['RESOLVE','CLARIFY','CONFIRM','ESCALATE','OUT_OF_SCOPE']
  const counts=actions.map(k=>s?.[k]??0)
  const recent=data.trend?.decisions.slice(24)??[]
  const prior=data.trend?.decisions.slice(0,24)??[]
  const height=Math.max(1,...recent,...prior)
  const bands=[0,1,2,3].map(i=>sum(data.trend?.handoffs.slice(24+i*6,30+i*6)??[]))
  return <div className="charts">
    <section className="sheet"><h3>Decision breakdown</h3>
    {['Resolved','Clarified','Confirmation','Escalated','Out of scope'].map((name,i)=><div key={name} className="meter">
      <i style={{width:85*counts[i]/Math.max(1,...counts)+'%'}}/><span>{name}</span><b>{counts[i]}</b></div>)}</section>
    <section className="sheet"><h3>Handoffs by time <small>Last 24h</small></h3>
    <div className="stacks">{bands.map((n,i)=><div key={i}><b>{n}</b>
      <div style={{height:n/Math.max(...bands,1)*86,background:['#9ebbf9','#bfeb78','#ffb57c','#ee9bee'][i]}}/>
      <small>{24-i*6}–{18-i*6}h ago</small></div>)}</div></section>
    <section className="sheet"><h3>Decision volume</h3>
    <div className="numbers"><div>{sum(recent)}<small>Last 24h</small></div><div>{sum(prior)}<small>Previous 24h</small></div></div>
    <div className="mirror">{recent.map((n,i)=><div key={i} title={n+' decisions vs '+prior[i]+' in the previous period'}>
      <i style={{height:Math.max(2,36*n/height)}}/><i style={{height:Math.max(2,36*prior[i]/height)}}/></div>)}</div>
    <div className="axis">Hourly comparison<span>Now</span></div></section>
  </div>
}
