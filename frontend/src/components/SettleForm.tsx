import { useEffect, useRef, useState } from 'react';
import QRCode from 'qrcode';
import { useQueryClient } from '@tanstack/react-query';
import { errorText, get, newKey, post } from '../lib/api';
import { useCurrencies } from '../lib/hooks';
import { parseMinor, toInput } from '../lib/money';
import type { Me, PayLink, UserSummary } from '../lib/types';
import { isOffline, queue } from '../lib/outbox';
import { t } from '../lib/i18n';
import { ErrorBox, Field, Modal } from './ui';

type Props = {
  me: Me; people: UserSummary[]; groupId?: string;
  initial?: { from: string; to: string; currency: string; amount: number };
  onClose: () => void;
  onQueued?: () => void;
};

/** Records money that changed hands outside the app (cash, bank transfer). Splitmint never moves money itself. */
export default function SettleForm({ me, people, groupId, initial, onClose, onQueued }: Props) {
  const qc = useQueryClient();
  const { list: currencies, digits } = useCurrencies();
  const key = useRef(newKey());
  const others = people.filter((p) => p.id !== me.id);
  const [from, setFrom] = useState(initial?.from ?? me.id);
  const [to, setTo] = useState(initial?.to ?? others[0]?.id ?? '');
  const [currency, setCurrency] = useState(initial?.currency ?? me.defaultCurrency);
  const [amount, setAmount] = useState(initial ? toInput(initial.amount, digits(initial.currency)) : '');
  const [date, setDate] = useState(new Date().toISOString().slice(0, 10));
  const [notes, setNotes] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function record(method: 'UPI' | 'OTHER') {
    const minor = parseMinor(amount, digits(currency));
    if (from === to) return setError(t('Pick two different people'));
    if (from !== me.id && to !== me.id && !groupId) return setError(t('One side of the payment has to be you'));
    if (!minor) return setError(t('Enter the amount that was paid'));
    setBusy(true);
    setError(null);
    const body = { groupId: groupId ?? null, fromUserId: from, toUserId: to, currency, amountMinor: minor, date, notes: notes || null, method };
    const later = () => {
      queue({ key: key.current, path: '/api/payments', body, label: t('Payment') });
      onQueued?.();
      onClose();
    };
    if (!navigator.onLine) return later();
    try {
      await post('/api/payments', body, { idempotencyKey: key.current });
      await qc.invalidateQueries();
      onClose();
    } catch (err) {
      if (isOffline(err)) return later();
      setError(errorText(err));
    } finally {
      setBusy(false);
    }
  }

  function submit(e: React.FormEvent) {
    e.preventDefault();
    record('OTHER');
  }

  const payee = people.find((p) => p.id === to);
  const upiMinor = parseMinor(amount, digits(currency));
  const canUpi = from === me.id && to !== me.id && currency === 'INR' && !!payee?.hasUpi;

  const label = (p: UserSummary) => (p.id === me.id ? t('You') : p.displayName);
  return (
    <Modal title={t('Settle up')} onClose={onClose} footer={
      <>
        <button className="btn ghost" type="button" onClick={onClose}>{t('Cancel')}</button>
        <button className="btn" form="settle-form" disabled={busy}>{busy ? t('Saving…') : t('Record payment')}</button>
      </>
    }>
      <form id="settle-form" onSubmit={submit} noValidate>
        <ErrorBox error={error} />
        <p className="muted small">{t("Splitmint doesn't move money. Pay each other however you like, then note it here so the balances update.")}</p>
        <div className="grid2">
          <Field label={t('Who paid')}>
            <select value={from} onChange={(e) => setFrom(e.target.value)}>{people.map((p) => <option key={p.id} value={p.id}>{label(p)}</option>)}</select>
          </Field>
          <Field label={t('Who got the money')}>
            <select value={to} onChange={(e) => setTo(e.target.value)}>{people.map((p) => <option key={p.id} value={p.id}>{label(p)}</option>)}</select>
          </Field>
          <Field label={t('Amount')}>
            <div className="row">
              <select className="currency-select" value={currency} onChange={(e) => setCurrency(e.target.value)} aria-label={t('Currency')}>
                {currencies.map((c) => <option key={c.code} value={c.code}>{c.code}</option>)}
              </select>
              <input inputMode="decimal" value={amount} onChange={(e) => setAmount(e.target.value)} aria-label={t('Amount')} />
            </div>
          </Field>
          <Field label={t('Date')}><input type="date" value={date} onChange={(e) => setDate(e.target.value)} /></Field>
        </div>
        {canUpi && <UpiPay key={`${to}:${upiMinor}`} to={to} amountMinor={upiMinor} groupId={groupId} name={payee!.displayName} busy={busy} onPaid={() => record('UPI')} />}
        <Field label={t('Note (optional)')}><input value={notes} onChange={(e) => setNotes(e.target.value)} maxLength={1000} placeholder={t('Bank transfer')} /></Field>
      </form>
    </Modal>
  );
}

/**
 * Builds a UPI payment request (upi://pay) for the payee's UPI ID. The phone's own UPI app does the
 * payment and asks for the PIN; Splitmint only sees that you came back and recorded it.
 */
function UpiPay({ to, amountMinor, groupId, name, busy, onPaid }: { to: string; amountMinor: number | null; groupId?: string; name: string;
  busy: boolean; onPaid: () => void }) {
  const [link, setLink] = useState<PayLink | null>(null);
  const [qr, setQr] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  useEffect(() => {
    if (link) QRCode.toDataURL(link.uri, { margin: 1, width: 220, color: { dark: '#1c1a16', light: '#ffffff' } }).then(setQr);
  }, [link]);

  async function load() {
    setError(null);
    if (!amountMinor) return setError(t('Enter the amount first'));
    try {
      const q = new URLSearchParams({ to, amountMinor: String(amountMinor) });
      if (groupId) q.set('groupId', groupId);
      setLink(await get<PayLink>(`/api/upi/pay-link?${q}`));
    } catch (e) {
      setError(errorText(e));
    }
  }

  if (!link) {
    return (
      <div className="upi-box">
        <ErrorBox error={error} />
        <div className="spread wrap">
          <span className="small">{t('{name} takes UPI.', { name })}</span>
          <button type="button" className="btn sm accent" onClick={load}>{t('Pay with UPI')}</button>
        </div>
      </div>
    );
  }
  return (
    <div className="upi-box" data-testid="upi-pay">
      <div className="upi-grid">
        {qr && <img src={qr} width={180} height={180} alt={t('UPI QR code to pay {name}', { name: link.payeeName })} />}
        <div className="stack-sm">
          <div className="small muted">{t('Pay to')}</div>
          <div><b>{link.payeeName}</b> · <code>{link.upiId}</code></div>
          <a className="btn sm" href={link.uri}>{t('Open UPI app')}</a>
          <p className="small muted">
            {t('On a computer, scan the code with any UPI app. Check the name your app shows before you enter your PIN.')}
          </p>
          <button type="button" className="btn sm accent" disabled={busy} onClick={onPaid}>{t("I've paid, ask {name} to confirm", { name: link.payeeName })}</button>
          <p className="small muted">{t("Splitmint can't see your bank, so this counts once {name} confirms the money arrived.", { name: link.payeeName })}</p>
        </div>
      </div>
    </div>
  );
}
