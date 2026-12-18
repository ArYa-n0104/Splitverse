import { useEffect, useRef, type ReactNode } from 'react';
import { formatMoney } from '../lib/money';
import { useCurrencies } from '../lib/hooks';

export function Logo({ size = 34 }: { size?: number }) {
  // A coin cut into two halves that sit slightly apart: drawn for Splitmint, not borrowed from anyone.
  return (
    <svg viewBox="0 0 64 64" width={size} height={size} aria-hidden="true">
      <rect width="64" height="64" rx="16" fill="#f2a93b" />
      <path d="M29 13a19 19 0 0 0 0 38z" fill="#3f1d38" transform="translate(-1 1)" />
      <path d="M35 13a19 19 0 0 1 0 38z" fill="#fbf6ee" transform="translate(1 -1)" />
    </svg>
  );
}

function hash(s: string): number {
  let h = 0;
  for (let i = 0; i < s.length; i++) h = (h * 31 + s.charCodeAt(i)) | 0;
  return Math.abs(h);
}

export function Avatar({ id, name, lg }: { id: string; name: string; lg?: boolean }) {
  const initials = name.split(/\s+/).filter(Boolean).slice(0, 2).map((w) => w[0]!.toUpperCase()).join('') || '?';
  return <span className={`avatar av${hash(id) % 8}${lg ? ' lg' : ''}`} aria-hidden="true">{initials}</span>;
}

export function Money({ minor, currency, signed, className }: { minor: number; currency: string; signed?: boolean; className?: string }) {
  const { digits } = useCurrencies();
  const tone = signed ? (minor > 0 ? 'back' : minor < 0 ? 'owe' : '') : '';
  return <span className={`amount ${tone} ${className ?? ''}`}>{formatMoney(signed ? Math.abs(minor) : minor, currency, digits(currency))}</span>;
}

/** "you get back 12.00" / "you owe 4.50" / "settled up" across currencies. */
export function BalanceLine({ amounts, who = 'you' }: { amounts: { currency: string; amount: number }[]; who?: string }) {
  if (!amounts.length) return <span className="muted">settled up</span>;
  return (
    <span>
      {amounts.map((a, i) => (
        <span key={a.currency}>
          {i > 0 && ' · '}
          <span className={a.amount > 0 ? 'back' : 'owe'}>
            {a.amount > 0 ? `${who === 'you' ? 'you get back' : who + ' owes you'} ` : `${who === 'you' ? 'you owe' : 'you owe ' + who} `}
          </span>
          <Money minor={a.amount} currency={a.currency} signed />
        </span>
      ))}
    </span>
  );
}

export function Modal({ title, onClose, children, footer }: { title: string; onClose: () => void; children: ReactNode; footer?: ReactNode }) {
  const ref = useRef<HTMLDivElement>(null);
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => e.key === 'Escape' && onClose();
    document.addEventListener('keydown', onKey);
    ref.current?.querySelector<HTMLElement>('input, select, textarea, button')?.focus();
    return () => document.removeEventListener('keydown', onKey);
  }, [onClose]);
  return (
    <div className="backdrop" onMouseDown={(e) => e.target === e.currentTarget && onClose()}>
      <div className="modal" role="dialog" aria-modal="true" aria-label={title} ref={ref}>
        <header>
          <h2>{title}</h2>
          <button className="x" onClick={onClose} aria-label="Close">×</button>
        </header>
        <div className="body">{children}</div>
        {footer && <footer>{footer}</footer>}
      </div>
    </div>
  );
}

export function ErrorBox({ error }: { error?: string | null }) {
  return error ? <div className="error" role="alert">{error}</div> : null;
}

export function Field({ label, hint, children }: { label: string; hint?: ReactNode; children: ReactNode }) {
  return (
    <div className="field">
      <label>
        {label}
        <div className="control">{children}</div>
      </label>
      {hint && <div className="hint">{hint}</div>}
    </div>
  );
}

const ICONS: Record<string, string> = {
  general: '🧾', food: '🍜', groceries: '🛒', rent: '🏠', utilities: '💡', transport: '🚌', travel: '🧳', stay: '🛏️',
  entertainment: '🎟️', shopping: '🛍️', health: '🩺', gifts: '🎁', education: '📚', other: '✳️',
};
export function CategoryIcon({ category, payment }: { category: string; payment?: boolean }) {
  return <span className={`cat${payment ? ' pay' : ''}`} aria-hidden="true">{payment ? '🤝' : ICONS[category] ?? '🧾'}</span>;
}

export function DateChip({ date }: { date: string }) {
  const d = new Date(date + 'T00:00:00');
  return (
    <span className="datechip">
      {d.toLocaleString(undefined, { month: 'short' })}
      <b>{d.getDate()}</b>
    </span>
  );
}

export function Empty({ title, children }: { title: string; children?: ReactNode }) {
  return (
    <div className="empty">
      <svg viewBox="0 0 64 64" aria-hidden="true">
        <ellipse cx="32" cy="40" rx="26" ry="10" fill="#eadfd3" />
        <ellipse cx="32" cy="37" rx="18" ry="6" fill="#fffdf9" stroke="#eadfd3" strokeWidth="2" />
        <path d="M26 24c0-4 4-4 4-8M34 24c0-4 4-4 4-8" stroke="#f2a93b" strokeWidth="3" fill="none" strokeLinecap="round" />
      </svg>
      <h3>{title}</h3>
      {children}
    </div>
  );
}

export function when(iso: string): string {
  const d = new Date(iso);
  const diff = (Date.now() - d.getTime()) / 1000;
  if (diff < 60) return 'just now';
  if (diff < 3600) return `${Math.floor(diff / 60)} min ago`;
  if (diff < 86400) return `${Math.floor(diff / 3600)} h ago`;
  return d.toLocaleDateString(undefined, { day: 'numeric', month: 'short', year: d.getFullYear() === new Date().getFullYear() ? undefined : 'numeric' });
}
