import { Updates } from "./Updates"
import { Admin, Analytics } from "./Admin"
import { Queue } from "./Queue"
import { Orders } from "./Orders"
import { Chat } from "./Chat"
import { useEffect, useState } from 'react'
import { NavLink, Navigate, Route, Routes, useNavigate } from 'react-router'
import { useQueryClient } from '@tanstack/react-query'
import { useForm } from 'react-hook-form'
import { z } from 'zod'
import { ArrowRight, Layers, LogOut, MessagesSquare, PackageCheck, UserRoundCheck } from 'lucide-react'
import { type Session, api, refresh, useSession } from './api'

function Brand() {
  return <strong className="brand"><Layers size={32} />ResolveAI</strong>
}

function SignIn() {
  const [create, setCreate] = useState(false)
  const { register, handleSubmit, formState, setError, clearErrors } = useForm<{ email: string; password: string }>()
  const submit = handleSubmit(async fields => {
    try {
      if (!z.email().safeParse(fields.email).success) throw Error('Please check your email address.')
      let user = await api<Session>('/auth/' + (create ? 'register' : 'login'), fields)
      if (create && !user?.accessToken) user = await api<Session>('/auth/login', fields)
      useSession.setState({ user })
    } catch (error) {
      setError('root', { message: (error as Error).message })
    }
  })
  return <main className="auth">
    <section>
      <Brand />
      <div className="intro">
        <h1>How can we<br/> help today?</h1>
        <p><PackageCheck /> Track orders and manage returns</p>
        <p><MessagesSquare /> Pick up any conversation</p>
        <p><UserRoundCheck /> Reach a person when you need one</p>
      </div>
    </section>
    <form onSubmit={submit}>
      <h2>{create ? 'Create your account' : 'Welcome back'}</h2>
      <p>{create ? 'Sign up for customer support.' : 'Sign in to your support workspace.'}</p>
      <label>Email address<input type="email" autoComplete="email" required {...register('email')} /></label>
      <label>Password<input type="password" required minLength={create ? 8 : undefined}
        autoComplete={create ? 'new-password' : 'current-password'} {...register('password')} /></label>
      {formState.errors.root && <p role="alert">{formState.errors.root.message}</p>}
      <button disabled={formState.isSubmitting} className="primary">{create ? 'Create account' : 'Sign in'} <ArrowRight size={18}/></button>
      <button type="button" onClick={() => { setCreate(!create); clearErrors() }}>
        {create ? 'Already registered? Sign in' : 'New customer? Create an account'}
      </button>
    </form>
  </main>
}

export default function App() {
  const user = useSession(s => s.user)
  const [busy, setBusy] = useState(true)
  const [error, setError] = useState('')
  const navigate = useNavigate()
  const cache = useQueryClient()
  useEffect(() => {
    refresh().catch(() => setError('Could not reach the server.')).finally(() => setBusy(false))
  }, [])
  useEffect(() => { if (!user) cache.clear() }, [user, cache])
  if (busy) return <div className="p-8"><Brand /></div>
  if (!user) return <SignIn />
  async function logout() {
    try {
      await api('/auth/logout', {})
      useSession.setState({ user: undefined })
      navigate('/')
    } catch { setError('Sign out failed. Please retry.') }
  }
  return <div className="shell">
    <header>
      <Brand />
      <nav><NavLink to="/">{user.role === "CUSTOMER" ? "Support" : "Queue"}</NavLink>{user.role === "CUSTOMER" && <NavLink to="/orders">Orders</NavLink>}
        {user.role !== "CUSTOMER" && <NavLink to="/metrics">Metrics</NavLink>}
        {user.role === "ADMIN" && <NavLink to="/admin">Admin</NavLink>}
        {user.role === "CUSTOMER" && <NavLink to="/updates">Updates</NavLink>}
      </nav>
      <span className="ml-auto hidden sm:block truncate">{user.email} · {user.role.toLowerCase()}</span>
      <button onClick={logout} aria-label="Sign out" title="Sign out"><LogOut size={18}/></button>
    </header>
    {error && <p role="alert">{error}</p>}
    <Routes>
      {user.role === "CUSTOMER" && <Route path="/updates" element={<Updates />} />}
      {user.role !== "CUSTOMER" && <Route path="/metrics" element={<Analytics />} />}
      {user.role === "ADMIN" && <Route path="/admin" element={<Admin />} />}
      {user.role === "CUSTOMER" && <Route path="/orders" element={<Orders />} />}
      <Route path="/" element={user.role === "CUSTOMER" ? <Chat /> : <Queue />} />
      <Route path="*" element={<Navigate replace to="/" />} />
    </Routes>
  </div>
}
