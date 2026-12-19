import { useEffect, useState } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import QRCode from 'qrcode';
import { errorText, get, patch, post, put } from '../lib/api';
import { useCurrencies } from '../lib/hooks';
import type { Me, SecurityEvent, SessionInfo } from '../lib/types';
import { ErrorBox, Field, when } from '../components/ui';
import { setPrefs, usePrefs, type Lang, type Theme } from '../lib/prefs';
import { t } from '../lib/i18n';

export default function SettingsPage({ me }: { me: Me }) {
  return (
    <div className="stack">
      <h1>{t('Settings')}</h1>
      <Appearance />
      <div className="grid2">
        <Profile me={me} />
        <Password />
      </div>
      <div className="grid2">
        <UpiCard me={me} />
        <ReminderCard me={me} />
      </div>
      <TwoFactor me={me} />
      <Sessions />
      <Events />
    </div>
  );
}

function Appearance() {
  const { theme, lang } = usePrefs();
  const themes: [Theme, string][] = [['system', t('Same as this device')], ['light', t('Light')], ['dark', t('Dark')]];
  return (
    <div className="card">
      <h2>{t('Look and language')}</h2>
      <p className="muted small">{t('These are saved on this device only.')}</p>
      <div className="grid2">
        <fieldset className="choices">
          <legend>{t('Colours')}</legend>
          {themes.map(([value, label]) => (
            <label key={value} className="radio">
              <input type="radio" name="theme" value={value} checked={theme === value} onChange={() => setPrefs({ theme: value })} /> {label}
            </label>
          ))}
        </fieldset>
        <Field label={t('Language')} hint={t('Messages written by the server, like errors and activity, stay in English for now.')}>
          <select value={lang} onChange={(e) => setPrefs({ lang: e.target.value as Lang })}>
            <option value="en" lang="en">English</option>
            <option value="hi" lang="hi">हिन्दी (Hindi)</option>
          </select>
        </Field>
      </div>
    </div>
  );
}

function useForm() {
  const [msg, setMsg] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const run = async (fn: () => Promise<unknown>, ok?: string) => {
    setMsg(null);
    setError(null);
    try {
      await fn();
      if (ok) setMsg(ok);
      return true;
    } catch (e) {
      setError(errorText(e));
      return false;
    }
  };
  const banner = <>{msg && <div className="notice">{msg}</div>}<ErrorBox error={error} /></>;
  return { run, banner };
}

function Profile({ me }: { me: Me }) {
  const qc = useQueryClient();
  const { list } = useCurrencies();
  const [displayName, setName] = useState(me.displayName);
  const [defaultCurrency, setCur] = useState(me.defaultCurrency);
  const f = useForm();
  return (
    <form className="card" onSubmit={(e) => { e.preventDefault(); f.run(async () => qc.setQueryData(['me'], await patch<Me>('/api/me', { displayName, defaultCurrency })), 'Saved'); }}>
      <h2>{t('Profile')}</h2>
      {f.banner}
      <Field label="Name"><input value={displayName} onChange={(e) => setName(e.target.value)} maxLength={80} /></Field>
      <Field label="Email" hint="Your email is how people add you. It can't be changed yet."><input value={me.email} disabled /></Field>
      <Field label="Default currency">
        <select value={defaultCurrency} onChange={(e) => setCur(e.target.value)}>{list.map((c) => <option key={c.code} value={c.code}>{c.code} · {c.name}</option>)}</select>
      </Field>
      <button className="btn">Save</button>
    </form>
  );
}

function UpiCard({ me }: { me: Me }) {
  const qc = useQueryClient();
  const [upiId, setUpi] = useState(me.upiId ?? '');
  const [password, setPw] = useState('');
  const f = useForm();
  async function save(value: string) {
    const ok = await f.run(() => put('/api/me/upi', { upiId: value, password }), value ? 'UPI ID saved. We emailed you about the change.' : 'UPI ID removed.');
    if (ok) {
      setPw('');
      if (!value) setUpi('');
      await qc.invalidateQueries({ queryKey: ['me'] });
    }
  }
  return (
    <form className="card" onSubmit={(e) => { e.preventDefault(); save(upiId.trim()); }}>
      <h2>{t('UPI for settling up')}</h2>
      {f.banner}
      <p className="muted small">
        Add your UPI ID and people who share a table with you get a "Pay with UPI" button and QR code when they settle up with you.
        Splitmint never moves money or sees your bank details. It only fills in your UPI ID and the amount in their UPI app.
      </p>
      <Field label="Your UPI ID" hint="Looks like name@bank. Only people you share expenses with can use it.">
        <input value={upiId} onChange={(e) => setUpi(e.target.value)} maxLength={100} placeholder="yourname@okbank" autoComplete="off" spellCheck={false} />
      </Field>
      <Field label="Current password" hint="Needed so nobody at an unlocked laptop can send your friends' money elsewhere.">
        <input type="password" autoComplete="current-password" value={password} onChange={(e) => setPw(e.target.value)} />
      </Field>
      <div className="row wrap">
        <button className="btn">Save UPI ID</button>
        {me.upiId && <button type="button" className="btn ghost" onClick={() => save('')}>Remove</button>}
      </div>
    </form>
  );
}

function ReminderCard({ me }: { me: Me }) {
  const qc = useQueryClient();
  const f = useForm();
  return (
    <div className="card">
      <h2>{t('Emails')}</h2>
      {f.banner}
      <p className="muted small">
        People you owe can send you a reminder, at most once a day each. It always shows in your Activity.
        Choose whether it also comes by email.
      </p>
      <label className="inline-check">
        <input type="checkbox" checked={me.reminderEmails}
          onChange={(e) => f.run(async () => qc.setQueryData(['me'], await patch<Me>('/api/me', { reminderEmails: e.target.checked })), 'Saved')} />
        Email me when someone sends a reminder
      </label>
      <p className="muted small gap-top">
        Early each month you get a short email with what you spent last month and who still owes whom.
      </p>
      <label className="inline-check">
        <input type="checkbox" checked={me.monthlySummary ?? true}
          onChange={(e) => f.run(async () => qc.setQueryData(['me'], await patch<Me>('/api/me', { monthlySummary: e.target.checked })), 'Saved')} />
        Send me the monthly summary
      </label>
    </div>
  );
}

function Password() {
  const [currentPassword, setCur] = useState('');
  const [newPassword, setNew] = useState('');
  const f = useForm();
  const qc = useQueryClient();
  return (
    <form className="card" onSubmit={async (e) => {
      e.preventDefault();
      if (await f.run(() => post('/api/me/password', { currentPassword, newPassword }), 'Password changed. Other devices were signed out.')) {
        setCur(''); setNew(''); qc.invalidateQueries({ queryKey: ['sessions'] });
      }
    }}>
      <h2>{t('Password')}</h2>
      {f.banner}
      <Field label="Current password"><input type="password" autoComplete="current-password" value={currentPassword} onChange={(e) => setCur(e.target.value)} /></Field>
      <Field label="New password" hint="At least 10 characters. Common passwords are refused."><input type="password" autoComplete="new-password" value={newPassword} onChange={(e) => setNew(e.target.value)} /></Field>
      <button className="btn">Change password</button>
    </form>
  );
}

function TwoFactor({ me }: { me: Me }) {
  const qc = useQueryClient();
  const f = useForm();
  const [setup, setSetup] = useState<{ secret: string; otpauthUri: string } | null>(null);
  const [qr, setQr] = useState<string | null>(null);
  const [code, setCode] = useState('');
  const [password, setPassword] = useState('');
  const [codes, setCodes] = useState<string[] | null>(null);

  useEffect(() => {
    if (setup) QRCode.toDataURL(setup.otpauthUri, { margin: 1, width: 200, color: { dark: '#1c1a16', light: '#ffffff' } }).then(setQr);
  }, [setup]);
  const refresh = () => qc.invalidateQueries({ queryKey: ['me'] });

  return (
    <div className="card">
      <div className="spread"><h2>{t('Two-step sign-in')}</h2><span className={`pill ${me.twoFactorEnabled ? 'back' : 'grey'}`}>{me.twoFactorEnabled ? 'On' : 'Off'}</span></div>
      {f.banner}
      {codes && (
        <div className="notice">
          <p><b>Save these recovery codes somewhere safe.</b> Each one works once if you lose your phone. They won't be shown again.</p>
          <div className="codes">{codes.map((c) => <span key={c}>{c}</span>)}</div>
        </div>
      )}
      {!me.twoFactorEnabled && !setup && (
        <>
          <p className="muted">Ask for a code from an authenticator app (Google Authenticator, 1Password, Aegis…) each time you sign in.</p>
          <button className="btn" onClick={() => f.run(async () => setSetup(await post('/api/me/2fa/setup')))}>Set up</button>
        </>
      )}
      {!me.twoFactorEnabled && setup && (
        <form className="row wrap" onSubmit={async (e) => {
          e.preventDefault();
          await f.run(async () => {
            const r = await post<{ recoveryCodes: string[] }>('/api/me/2fa/enable', { code });
            setCodes(r.recoveryCodes); setSetup(null); setCode(''); refresh();
          }, 'Two-step sign-in is on.');
        }}>
          {qr && <img src={qr} alt="QR code to scan with your authenticator app" width={200} height={200} />}
          <div className="grow">
            <p className="small muted">Scan the code, or type this key into the app:</p>
            <div className="codebox">{setup.secret}</div>
            <Field label="6-digit code from the app"><input inputMode="numeric" autoComplete="one-time-code" value={code} onChange={(e) => setCode(e.target.value)} /></Field>
            <button className="btn">Turn on</button>
          </div>
        </form>
      )}
      {me.twoFactorEnabled && (
        <>
          <p className="muted small">{me.recoveryCodesLeft} recovery codes left.</p>
          <div className="grid2">
            <Field label="Password"><input type="password" value={password} onChange={(e) => setPassword(e.target.value)} autoComplete="current-password" /></Field>
            <Field label="Code (to turn off)"><input inputMode="numeric" value={code} onChange={(e) => setCode(e.target.value)} /></Field>
          </div>
          <div className="row wrap">
            <button className="btn ghost" onClick={() => f.run(async () => {
              const r = await post<{ recoveryCodes: string[] }>('/api/me/2fa/recovery-codes', { password });
              setCodes(r.recoveryCodes); setPassword(''); refresh();
            }, 'New recovery codes made. The old ones no longer work.')}>New recovery codes</button>
            <button className="btn danger" onClick={() => f.run(async () => {
              await post('/api/me/2fa/disable', { password, code }); setPassword(''); setCode(''); setCodes(null); refresh();
            }, 'Two-step sign-in is off.')}>Turn off</button>
          </div>
        </>
      )}
    </div>
  );
}

function agent(ua: string): string {
  const b = /Edg\//.test(ua) ? 'Edge' : /Firefox\//.test(ua) ? 'Firefox' : /Chrome\//.test(ua) ? 'Chrome' : /Safari\//.test(ua) ? 'Safari' : 'Browser';
  const os = /Windows/.test(ua) ? 'Windows' : /Android/.test(ua) ? 'Android' : /iPhone|iPad/.test(ua) ? 'iOS' : /Mac OS/.test(ua) ? 'macOS' : /Linux/.test(ua) ? 'Linux' : '';
  return os ? `${b} on ${os}` : b;
}

function Sessions() {
  const qc = useQueryClient();
  const s = useQuery({ queryKey: ['sessions'], queryFn: () => get<SessionInfo[]>('/api/me/sessions') });
  const f = useForm();
  return (
    <div className="card">
      <div className="spread"><h2>{t('Where you\'re signed in')}</h2>
        <button className="btn sm danger" onClick={() => f.run(async () => { await post('/api/me/sessions/revoke-others'); qc.invalidateQueries({ queryKey: ['sessions'] }); }, 'Signed out everywhere else.')}>Sign out other devices</button>
      </div>
      {f.banner}
      <ul className="list">
        {s.data?.map((x) => (
          <li key={x.id}>
            <span className="grow">
              <span className="title">{agent(x.userAgent ?? '')} {x.current && <span className="pill back">this device</span>}</span>
              <span className="muted small">{x.ip} · signed in {when(x.signedInAt)} · last seen {when(x.lastSeenAt)}</span>
            </span>
          </li>
        ))}
      </ul>
    </div>
  );
}

const EVENT_NAMES: Record<string, string> = {
  LOGIN_SUCCESS: 'Signed in', LOGIN_FAILED: 'Wrong password', ACCOUNT_LOCKED: 'Sign-in paused after too many tries',
  PASSWORD_CHANGED: 'Password changed', PASSWORD_RESET: 'Password reset', TWO_FACTOR_ENABLED: 'Two-step sign-in turned on',
  TWO_FACTOR_DISABLED: 'Two-step sign-in turned off', RECOVERY_CODES_REGENERATED: 'New recovery codes', SESSIONS_REVOKED: 'Signed out other devices',
  EMAIL_VERIFIED: 'Email confirmed', RECOVERY_CODE_USED: 'Recovery code used', LOGIN_BLOCKED_LOCKED: 'Sign-in tried while paused',
  PASSWORD_RESET_REQUESTED: 'Password reset requested', SIGNUP_STARTED: 'Account created',
};

function Events() {
  const e = useQuery({ queryKey: ['events'], queryFn: () => get<SecurityEvent[]>('/api/me/security-events') });
  return (
    <div className="card flush">
      <h2 className="card-head">Security log</h2>
      <p className="muted small card-head">Recent sign-ins and account changes. If something here wasn't you, change your password.</p>
      <ul className="list">
        {e.data?.map((x, i) => (
          <li key={i}>
            <span className="grow">
              <span className="title">{EVENT_NAMES[x.event] ?? x.event.replace(/_/g, ' ').toLowerCase()}</span>
              <span className="muted small">{when(x.createdAt)} · {x.ip} · {agent(x.userAgent ?? '')}{x.detail && <> · {x.detail}</>}</span>
            </span>
          </li>
        ))}
      </ul>
    </div>
  );
}
