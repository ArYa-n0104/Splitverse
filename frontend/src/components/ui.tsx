import { useEffect, useRef, type ReactNode } from 'react';
import { formatMoney } from '../lib/money';
import { useCurrencies } from '../lib/hooks';
import { t } from '../lib/i18n';

export function Logo({ size = 34 }: { size?: number }) {
  // A coin cut into two halves that sit slightly apart, on a black tile: drawn for Splitmint.
  return (
    <svg viewBox="0 0 64 64" width={size} height={size} aria-hidden="true">
      <rect width="64" height="64" rx="12" fill="#1c1a16" stroke="#3a3630" strokeWidth="2" />
      <path d="M29 13a19 19 0 0 0 0 38z" fill="#efe8db" transform="translate(-1 1)" />
      <path d="M35 13a19 19 0 0 1 0 38z" fill="#d6a77a" transform="translate(1 -1)" />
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
  if (!amounts.length) return <span className="muted">{t('settled up')}</span>;
  return (
    <span>
      {amounts.map((a, i) => (
        <span key={a.currency}>
          {i > 0 && ' · '}
          <span className={a.amount > 0 ? 'back' : 'owe'}>
            {a.amount > 0 ? (who === 'you' ? t('you get back') : t('{name} owes you', { name: who })) : (who === 'you' ? t('you owe') : t('you owe {name}', { name: who }))}{' '}
          </span>
          <Money minor={a.amount} currency={a.currency} signed />
        </span>
      ))}
    </span>
  );
}

export function Modal({ title, onClose, children, footer }: { title: string; onClose: () => void; children: ReactNode; footer?: ReactNode }) {
  const ref = useRef<HTMLDivElement>(null);
  const close = useRef(onClose);
  close.current = onClose;
  useEffect(() => {
    // Remember what had focus, keep Tab inside the dialog, and hand focus back when it closes.
    const opener = document.activeElement as HTMLElement | null;
    const focusable = () =>
      Array.from(ref.current?.querySelectorAll<HTMLElement>('a[href], button:not([disabled]), input:not([disabled]), select:not([disabled]), textarea:not([disabled]), [tabindex]:not([tabindex="-1"])') ?? [])
        .filter((el) => el.offsetParent !== null || el === document.activeElement);
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        e.stopPropagation();
        close.current();
        return;
      }
      if (e.key !== 'Tab') return;
      const els = focusable();
      if (!els.length) return;
      const first = els[0];
      const last = els[els.length - 1];
      if (e.shiftKey && (document.activeElement === first || !ref.current?.contains(document.activeElement))) {
        e.preventDefault();
        last.focus();
      } else if (!e.shiftKey && (document.activeElement === last || !ref.current?.contains(document.activeElement))) {
        e.preventDefault();
        first.focus();
      }
    };
    document.addEventListener('keydown', onKey);
    (ref.current?.querySelector<HTMLElement>('.body input, .body select, .body textarea, .body button') ?? focusable()[0])?.focus();
    return () => {
      document.removeEventListener('keydown', onKey);
      if (opener && document.contains(opener)) opener.focus();
    };
  }, []);
  return (
    <div className="backdrop" onMouseDown={(e) => e.target === e.currentTarget && onClose()}>
      <div className="modal" role="dialog" aria-modal="true" aria-labelledby="modal-title" ref={ref}>
        <header>
          <h2 id="modal-title">{title}</h2>
          <button className="x" onClick={onClose} aria-label={t('Close')}>×</button>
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
        <ellipse className="empty-shadow" cx="32" cy="40" rx="26" ry="10" />
        <ellipse className="empty-plate" cx="32" cy="37" rx="18" ry="6" strokeWidth="2" />
        <path d="M26 24c0-4 4-4 4-8M34 24c0-4 4-4 4-8" stroke="#a2361c" strokeWidth="3" fill="none" strokeLinecap="round" />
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
