import {useEffect, useRef, useState} from 'react'
import {NavLink, useLocation, useNavigate} from 'react-router'
import {Asterisk, House, Settings2, Package, ChartPie, Bell, Search, LogOut, Inbox, Command, ArrowUpRight} from 'lucide-react'
import {useSession} from './api'

export function Mark(){return <Asterisk size={30} strokeWidth={3.2} color="var(--blue)"/>}

export function Frame({logout}:{logout:()=>void}){
  const user=useSession(s=>s.user)!
  const customer=user.role==='CUSTOMER'
  const pages=customer ? [
    {url:'/',label:'Support',Icon:House},{url:'/orders',label:'Orders',Icon:Package},{url:'/updates',label:'Updates',Icon:Bell}
  ] : [
    {url:'/',label:'Overview',Icon:House},{url:'/inbox',label:'Inbox',Icon:Inbox},
    {url:'/metrics',label:'Metrics',Icon:ChartPie},
    ...(user.role==='ADMIN'?[{url:'/admin',label:'Administration',Icon:Settings2}]:[])
  ]
  const dialog=useRef<HTMLDialogElement>(null)
  const [text,setText]=useState('')
  const navigate=useNavigate()
  const {pathname}=useLocation()
  const page=pages.find(p=>p.url===pathname)
  function open(){setText('');dialog.current?.showModal()}
  useEffect(()=>{
    const listener=(e:KeyboardEvent)=>{
      if((e.metaKey||e.ctrlKey)&&e.key.toLowerCase()==='k'){e.preventDefault();open()}
    }
    window.addEventListener('keydown',listener)
    return ()=>window.removeEventListener('keydown',listener)
  },[])
  const choices=pages.filter(p=>p.label.toLowerCase().includes(text.trim().toLowerCase()))
  function go(url:string){dialog.current?.close();navigate(url)}
  return <>
    <nav className="rail" aria-label="Main">
      <Mark/>
      {pages.map(({url,label,Icon})=><NavLink key={url} to={url} title={label} aria-label={label}><Icon size={17}/><span>{label}</span></NavLink>)}
      <button onClick={logout} aria-label="Sign out" title="Sign out"><LogOut size={17}/></button>
    </nav>
    <header className="bar">
      <b>{page?.label}</b>
      <button onClick={open} className="finder"><Search size={14}/>Quick search <kbd><Command size={11}/> K</kbd></button>
      <span title={user.email}>{user.role.toLowerCase()}</span>
      <strong title={user.email}>{user.email.slice(0,2).toUpperCase()}</strong>
    </header>
    <dialog ref={dialog} onClick={e=>{if(e.target===dialog.current)dialog.current.close()}}>
      <section>
        <input autoFocus placeholder="Search pages or jump to a ticket" aria-label="Quick search" value={text} onChange={e=>setText(e.target.value)}
          onKeyDown={e=>{if(e.key==='Enter')dialog.current?.querySelector('button')?.click()}}/>
        {choices.map(({url,label,Icon})=><button key={url} onClick={()=>go(url)}><Icon size={16}/>{label}</button>)}
        {!customer && text.trim() && <button onClick={()=>go('/inbox?q='+encodeURIComponent(text.trim()))}><ArrowUpRight size={16}/>Search tickets for “{text}”</button>}
        {customer&&!choices.length&&<p>No matching pages</p>}
        <small>Enter to open · Esc to close</small>
      </section>
    </dialog>
  </>
}
