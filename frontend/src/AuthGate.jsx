import { useEffect, useState } from 'react'
import { apiFetch } from './api'
import { Button } from './components/ui/button'

export default function AuthGate({ children }) {
  const [authenticated, setAuthenticated] = useState(false)
  const [checking, setChecking] = useState(true)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [notice, setNotice] = useState('')

  useEffect(() => {
    const controller = new AbortController()
    function expired() {
      setAuthenticated(false)
      setError('')
      setNotice('Your session ended. Sign in to continue.')
    }

    apiFetch('/api/auth/session', { signal: controller.signal }).then(response => {
      if (response.ok) setAuthenticated(true)
      else if (response.status !== 401) throw new Error('Could not check your session.')
    }).catch(failure => {
      if (!controller.signal.aborted) setError(failure.message)
    }).finally(() => {
      if (!controller.signal.aborted) setChecking(false)
    })

    window.addEventListener('ledger-session-ended', expired)
    return () => {
      controller.abort()
      window.removeEventListener('ledger-session-ended', expired)
    }
  }, [])

  async function signIn(event) {
    event.preventDefault()
    const body = new URLSearchParams(new FormData(event.currentTarget))
    setBusy(true)
    setError('')
    setNotice('')
    try {
      const response = await apiFetch('/api/auth/login', { method: 'POST', body })
      if (response.status === 401) throw new Error('Incorrect username or password.')
      if (!response.ok) throw new Error('Could not sign in. Try again.')
      setAuthenticated(true)
    } catch (failure) {
      setError(failure.message)
    } finally {
      setBusy(false)
    }
  }

  async function signOut() {
    setBusy(true)
    setError('')
    try {
      const response = await apiFetch('/api/auth/logout', { method: 'POST' })
      if (!response.ok) throw new Error('Could not sign out. Try again.')
      setAuthenticated(false)
    } catch (failure) {
      setError(failure.message)
    } finally {
      setBusy(false)
    }
  }

  if (authenticated) return children({ onLogout: signOut, signingOut: busy, signOutError: error })

  return <main className="mx-auto grid min-h-dvh max-w-md content-center px-5 py-10">
    <section className="rounded-2xl border border-line bg-card p-6 sm:p-8">
      <p className="font-semibold text-muted">Ledger</p>
      <h1 className="mt-2 font-display text-4xl">Sign in</h1>
      {checking ? <p className="mt-4 text-sm text-muted" role="status">Checking your session…</p>
        : <form className="mt-5 grid gap-4" onSubmit={signIn}>
          <label><span className="caption">Username</span>
            <input className="field" name="username" autoComplete="username" required disabled={busy} />
          </label>
          <label><span className="caption">Password</span>
            <input className="field" name="password" type="password" autoComplete="current-password" required disabled={busy} />
          </label>
          {notice && <p role="status" className="text-sm text-muted">{notice}</p>}
          {error && <p role="alert" className="text-sm text-alert">{error}</p>}
          <Button type="submit" disabled={busy}>{busy ? 'Signing in…' : 'Sign in'}</Button>
        </form>}
    </section>
  </main>
}
