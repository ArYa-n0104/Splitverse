import { useEffect, useRef, useState } from 'react';
import { Link, useNavigate, useSearchParams } from 'react-router';
import { useQueryClient } from '@tanstack/react-query';
import { errorText, post } from '../lib/api';
import type { Me } from '../lib/types';
import { ErrorBox, Field, Logo } from '../components/ui';
import { PlateArt } from './Landing';
import { DemoButton } from '../components/Demo';

function AuthFrame({ title, sub, children }: { title: string; sub?: React.ReactNode; children: React.ReactNode }) {
  return (
    <div className="auth">
      <div className="art">
        <Link to="/" className="brand"><Logo /> Splitmint</Link>
        <div>
          <h1>Shared costs, sorted out kindly.</h1>
          <p>Track what everyone put in, see who owes whom, and settle up in as few payments as possible.</p>
        </div>
        <PlateArt />
      </div>
      <div className="panel">
        <div className="authbox">
          <h1>{title}</h1>
          {sub && <p className="muted">{sub}</p>}
          {children}
        </div>
      </div>
    </div>
  );
}

function safeNext(raw: string | null): string {
  // Only same-site paths, so a crafted ?next= can't bounce someone to another site after sign-in.
  return raw && raw.startsWith('/') && !raw.startsWith('//') && !raw.startsWith('/\\') ? raw : '/dashboard';
}

export function Login() {
  const qc = useQueryClient();
  const nav = useNavigate();
  const [params] = useSearchParams();
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [code, setCode] = useState('');
  const [step, setStep] = useState<'password' | 'code'>('password');
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const joining = (params.get('next') ?? '').startsWith('/join/');

  async function submit(e: React.FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      const res = step === 'password'
        ? await post<Me | { twoFactorRequired: true }>('/api/auth/login', { email, password })
        : await post<Me>('/api/auth/login/2fa', { code });
      if ('twoFactorRequired' in res) {
        setStep('code');
        setPassword('');
      } else {
        qc.setQueryData(['me'], res);
        nav(safeNext(params.get('next')), { replace: true });
      }
    } catch (err) {
      setError(errorText(err));
    } finally {
      setBusy(false);
    }
  }

  return (
    <AuthFrame title={step === 'password' ? (joining ? 'Sign in to join the table' : 'Welcome back') : 'One more step'}
      sub={step === 'password' ? <>New here? <Link to="/register">Create an account</Link>{joining && ', then open the link again or sign in here.'}</> : 'Enter the 6-digit code from your authenticator app, or one of your recovery codes.'}>
      <form onSubmit={submit}>
        <ErrorBox error={error} />
        {step === 'password' ? (
          <>
            <Field label="Email"><input type="email" autoComplete="username" value={email} onChange={(e) => setEmail(e.target.value)} required /></Field>
            <Field label="Password"><input type="password" autoComplete="current-password" value={password} onChange={(e) => setPassword(e.target.value)} required /></Field>
          </>
        ) : (
          <Field label="Code"><input autoComplete="one-time-code" inputMode="numeric" value={code} onChange={(e) => setCode(e.target.value)} autoFocus required /></Field>
        )}
        <button className="btn block" disabled={busy}>{busy ? 'Checking…' : step === 'password' ? 'Sign in' : 'Verify'}</button>
        <p className="small muted gap-top"><Link to="/forgot-password">Forgot your password?</Link></p>
      </form>
      {step === 'password' && <div className="demo-alt"><span>or</span><DemoButton className="btn ghost block" /></div>}
    </AuthFrame>
  );
}

export function Register() {
  const [form, setForm] = useState({ displayName: '', email: '', password: '' });
  const [done, setDone] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const set = (k: keyof typeof form) => (e: React.ChangeEvent<HTMLInputElement>) => setForm({ ...form, [k]: e.target.value });

  async function submit(e: React.FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      const r = await post<{ message: string }>('/api/auth/register', form);
      setDone(r.message);
    } catch (err) {
      setError(errorText(err));
    } finally {
      setBusy(false);
    }
  }

  if (done) return <AuthFrame title="Check your inbox" sub={done}><p><Link to="/login">Back to sign in</Link></p></AuthFrame>;
  return (
    <AuthFrame title="Start a table" sub={<>Already have an account? <Link to="/login">Sign in</Link></>}>
      <form onSubmit={submit}>
        <ErrorBox error={error} />
        <Field label="Your name"><input autoComplete="name" value={form.displayName} onChange={set('displayName')} maxLength={80} required /></Field>
        <Field label="Email"><input type="email" autoComplete="email" value={form.email} onChange={set('email')} required /></Field>
        <Field label="Password" hint="At least 10 characters. A short sentence works well.">
          <input type="password" autoComplete="new-password" value={form.password} onChange={set('password')} minLength={10} maxLength={128} required />
        </Field>
        <button className="btn block" disabled={busy}>{busy ? 'Creating…' : 'Create account'}</button>
      </form>
    </AuthFrame>
  );
}

export function VerifyEmail() {
  const [params] = useSearchParams();
  const [state, setState] = useState<{ ok?: string; error?: string }>({});
  const ran = useRef(false);
  useEffect(() => {
    if (ran.current) return; // the token works once; don't spend it twice under StrictMode
    ran.current = true;
    const token = params.get('token') ?? '';
    post<{ message: string }>('/api/auth/verify-email', { token })
      .then((r) => setState({ ok: r.message }))
      .catch((e) => setState({ error: errorText(e) }));
  }, [params]);
  return (
    <AuthFrame title="Confirming your email">
      {state.ok && <div className="notice">{state.ok}</div>}
      <ErrorBox error={state.error} />
      {!state.ok && !state.error && <p className="muted">One moment…</p>}
      <Link to="/login" className="btn">Go to sign in</Link>
    </AuthFrame>
  );
}

export function ForgotPassword() {
  const [email, setEmail] = useState('');
  const [msg, setMsg] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  async function submit(e: React.FormEvent) {
    e.preventDefault();
    try {
      const r = await post<{ message: string }>('/api/auth/forgot-password', { email });
      setMsg(r.message);
    } catch (err) {
      setError(errorText(err));
    }
  }
  return (
    <AuthFrame title="Reset your password" sub="We'll email you a link that works for 30 minutes.">
      <form onSubmit={submit}>
        {msg && <div className="notice">{msg}</div>}
        <ErrorBox error={error} />
        <Field label="Email"><input type="email" value={email} onChange={(e) => setEmail(e.target.value)} required /></Field>
        <button className="btn block">Send link</button>
        <p className="small gap-top"><Link to="/login">Back to sign in</Link></p>
      </form>
    </AuthFrame>
  );
}

export function ResetPassword() {
  const [params] = useSearchParams();
  const [password, setPassword] = useState('');
  const [msg, setMsg] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  async function submit(e: React.FormEvent) {
    e.preventDefault();
    try {
      const r = await post<{ message: string }>('/api/auth/reset-password', { token: params.get('token') ?? '', password });
      setMsg(r.message);
      setError(null);
    } catch (err) {
      setError(errorText(err));
    }
  }
  return (
    <AuthFrame title="Choose a new password" sub="This signs you out everywhere else.">
      {msg ? <><div className="notice">{msg}</div><Link to="/login" className="btn">Sign in</Link></> : (
        <form onSubmit={submit}>
          <ErrorBox error={error} />
          <Field label="New password" hint="At least 10 characters."><input type="password" autoComplete="new-password" value={password} onChange={(e) => setPassword(e.target.value)} required /></Field>
          <button className="btn block">Save password</button>
        </form>
      )}
    </AuthFrame>
  );
}
