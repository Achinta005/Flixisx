import { ArrowRight, Eye, EyeOff, LockKeyhole, Mail, UserRound } from 'lucide-react'
import { useState, type FormEvent } from 'react'
import { client, type Account } from '../platform/client'

export function Brand() {
  return <span className="brand"><span className="brand-icon"><svg aria-hidden="true" viewBox="0 0 58 42" fill="currentColor">
      <rect x="1" y="18" width="6" height="22" rx="2"/><rect x="12" y="10" width="6" height="30" rx="2"/>
      <rect x="23" y="4" width="6" height="36" rx="2"/><rect x="34" y="14" width="6" height="26" rx="2"/>
      <path d="M45 24v16l12-8z"/></svg></span>
    <span>Flixisx</span></span>
}

export function SignIn({ onSignIn, notice }: { onSignIn: (account: Account) => void; notice?: string }) {
  const [registering, setRegistering] = useState(false)
  const [showPassword, setShowPassword] = useState(false)
  const [message, setMessage] = useState('')
  const [busy, setBusy] = useState(false)

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (busy) return
    const form = new FormData(event.currentTarget)
    const email = String(form.get('email') ?? '').trim().toLowerCase()
    const password = String(form.get('password') ?? '')
    let created = false
    setMessage('')
    setBusy(true)
    try {
      if (registering) {
        await client.register(String(form.get('name') ?? '').trim(), email, password)
        created = true
        setRegistering(false)
      }
      onSignIn(await client.signIn(email, password))
    } catch (error) {
      setMessage(created ? 'Account created. Sign in to continue.' : error instanceof Error ? error.message : 'Could not sign in.')
    } finally { setBusy(false) }
  }

  return <main className="auth-page">
    <div className="auth-art" aria-hidden="true">
      {[1, 5, 3, 2, 7, 6, 4, 8, 1, 5, 8, 4, 3, 7, 6, 2].map((id, index) =>
        <img key={index} alt="" src={`./art/${index % 2 === Math.floor(index/4) % 2 ? 'music' : 'movies'}-${id}.webp`} />)}
    </div>
    <section className="auth-card" aria-label={registering ? 'Create a Flixisx account' : 'Sign in to Flixisx'}>
      <header className="auth-brand"><Brand /><h1>{registering ? 'Create your account' : 'Welcome back'}</h1>
        <p>{registering ? 'Build your personal music and movie library.' : 'Sign in to your music and movie library.'}</p></header>
      <div className="segmented" aria-label="Account action">
        <button type="button" aria-pressed={!registering} disabled={busy} onClick={() => { setRegistering(false); setMessage('') }}>Sign in</button>
        <button type="button" aria-pressed={registering} disabled={busy} onClick={() => { setRegistering(true); setMessage('') }}>Create account</button>
      </div>
      {(message || notice) && <p className="inline-error" role="alert">{message || notice}</p>}
      <form onSubmit={submit}>
        {registering && <label>Full name<span className="input-wrap"><UserRound /><input placeholder="Your name" name="name" autoComplete="name" required maxLength={160} /></span></label>}
        <label>Email<span className="input-wrap"><Mail /><input placeholder="you@example.com" name="email" type="email" autoComplete="username" required autoCapitalize="none" spellCheck={false} /></span></label>
        <div className="form-field"><label htmlFor="password">Password</label><div className="input-wrap"><LockKeyhole />
          <input placeholder={registering ? "At least 6 characters" : "Enter your password"} id="password" name="password" type={showPassword ? 'text' : 'password'} required
            autoComplete={registering ? 'new-password' : 'current-password'} minLength={registering ? 6 : undefined} />
          <button type="button" className="icon-button" onClick={() => setShowPassword(value => !value)}
            aria-label={showPassword ? 'Hide password' : 'Show password'}>{showPassword ? <EyeOff size={18} /> : <Eye size={18} />}</button>
        </div></div>
        <button type="submit" className="button primary" disabled={busy}>
          {busy ? 'Please wait…' : registering ? 'Create account' : 'Sign in'} <ArrowRight />
        </button>
      </form>
    </section>
  </main>
}
