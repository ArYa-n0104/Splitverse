import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { get } from '../lib/api';
import { useCurrencies } from '../lib/hooks';
import { formatMoney } from '../lib/money';
import type { Insights, Me } from '../lib/types';
import { CategoryIcon, Empty } from '../components/ui';

export default function InsightsPage({ me }: { me: Me }) {
  return (
    <div className="stack">
      <h1>Insights</h1>
      <p className="muted">Your share of everything you've split, by month, category and table. Settle-up payments aren't counted as spending.</p>
      <InsightsView me={me} defaultCurrency={me.defaultCurrency} />
    </div>
  );
}

const RANGES = [3, 6, 12] as const;

/** Spending summary for one table (groupId) or for you across everything. */
export function InsightsView({ me, groupId, defaultCurrency }: { me: Me; groupId?: string; defaultCurrency: string }) {
  const [months, setMonths] = useState<number>(6);
  const [currency, setCurrency] = useState<string | null>(null);
  const [table, setTable] = useState(false);
  const { digits } = useCurrencies();
  const q = new URLSearchParams({ months: String(months) });
  if (groupId) q.set('groupId', groupId);
  if (currency) q.set('currency', currency);
  const ins = useQuery({ queryKey: ['insights', groupId ?? 'me', months, currency], queryFn: () => get<Insights>(`/api/insights?${q}`) });
  const d = ins.data;
  const cur = d?.currency ?? currency ?? defaultCurrency;
  const fmt = (m: number) => formatMoney(m, cur, digits(cur));
  const group = d?.scope === 'group';

  return (
    <div className="stack" data-testid="insights">
      <div className="filters row wrap">
        <div className="segmented" role="group" aria-label="Time range">
          {RANGES.map((r) => (
            <button key={r} className={months === r ? 'on' : ''} aria-pressed={months === r} onClick={() => setMonths(r)}>{r} months</button>
          ))}
        </div>
        {d && d.currencies.length > 1 && (
          <select aria-label="Currency" value={cur} onChange={(e) => setCurrency(e.target.value)}>
            {d.currencies.map((c) => <option key={c}>{c}</option>)}
          </select>
        )}
        <div className="grow" />
        <label className="inline-check small"><input type="checkbox" checked={table} onChange={(e) => setTable(e.target.checked)} /> Show as tables</label>
      </div>

      {ins.isError && <Empty title="Couldn't load insights" />}
      {!d && !ins.isError && <div className="empty">Loading…</div>}
      {d && !d.currencies.length && <Empty title="Nothing to show yet"><p>Add an expense and your spending shows up here.</p></Empty>}
      {d && !!d.currencies.length && (
        <>
          <div className="tiles">
            {group && <Tile label={`Table spending, last ${months} months`} value={fmt(d.totalMinor)} />}
            <Tile label={group ? 'Your share' : `Your share, last ${months} months`} value={fmt(d.myShareMinor)} />
            <Tile label="Monthly average" value={fmt(Math.round((group ? d.totalMinor : d.myShareMinor) / months))} />
          </div>

          <div className="card">
            <h2>{group ? 'Table spending by month' : 'Your share by month'}</h2>
            {table ? (
              <DataTable head={['Month', group ? 'Table' : 'Your share', ...(group ? ['Your share'] : [])]}
                rows={d.byMonth.map((m) => [monthLabel(m.month, true), fmt(group ? m.totalMinor : m.myShareMinor), ...(group ? [fmt(m.myShareMinor)] : [])])} />
            ) : (
              <MonthChart data={d.byMonth.map((m) => ({ label: monthLabel(m.month), full: monthLabel(m.month, true), value: group ? m.totalMinor : m.myShareMinor }))} fmt={fmt} />
            )}
          </div>

          <div className="grid2">
            <div className="card">
              <h2>By category</h2>
              {table ? (
                <DataTable head={['Category', group ? 'Table' : 'Your share']}
                  rows={d.byCategory.map((c) => [cap(c.category), fmt(group ? c.totalMinor : c.myShareMinor)])} />
              ) : (
                <HBars items={d.byCategory.map((c) => ({ key: c.category, label: cap(c.category), icon: c.category, value: group ? c.totalMinor : c.myShareMinor }))} fmt={fmt} />
              )}
            </div>
            {group && d.byPerson && (
              <div className="card">
                <h2>Who paid, who used</h2>
                <DataTable head={['Person', 'Paid', 'Share', 'Difference']}
                  rows={d.byPerson.map((p) => [p.userId === me.id ? 'You' : p.name, fmt(p.paidMinor), fmt(p.shareMinor),
                    (p.paidMinor - p.shareMinor >= 0 ? '+' : '−') + fmt(Math.abs(p.paidMinor - p.shareMinor))])} />
                <p className="muted small">Paid is what each person put in during this period; share is what their part of those bills came to.</p>
              </div>
            )}
            {!group && d.byTable && (
              <div className="card">
                <h2>By table</h2>
                {table ? (
                  <DataTable head={['Table', 'Your share']} rows={d.byTable.map((t) => [t.name, fmt(t.myShareMinor)])} />
                ) : (
                  <HBars items={d.byTable.map((t) => ({ key: t.groupId ?? 'none', label: t.name, value: t.myShareMinor }))} fmt={fmt} />
                )}
              </div>
            )}
          </div>
        </>
      )}
    </div>
  );
}

function Tile({ label, value }: { label: string; value: string }) {
  return (
    <div className="tile">
      <div className="small muted">{label}</div>
      <div className="tile-value">{value}</div>
    </div>
  );
}

const cap = (s: string) => s[0].toUpperCase() + s.slice(1);
function monthLabel(ym: string, full = false) {
  const [y, m] = ym.split('-').map(Number);
  return new Date(y, m - 1, 1).toLocaleString(undefined, full ? { month: 'long', year: 'numeric' } : { month: 'short' });
}

/** Column chart, one series, drawn as SVG. Hover or focus a column for its exact value. */
function MonthChart({ data, fmt }: { data: { label: string; full: string; value: number }[]; fmt: (m: number) => string }) {
  const [hover, setHover] = useState<number | null>(null);
  const W = 640, H = 220, pad = { l: 8, r: 8, t: 26, b: 26 };
  const max = Math.max(1, ...data.map((d) => d.value));
  const plotH = H - pad.t - pad.b;
  const slot = (W - pad.l - pad.r) / data.length;
  const bw = Math.min(44, slot * 0.6);
  const peak = data.reduce((best, d, i) => (d.value > data[best].value ? i : best), 0);
  return (
    <div className="chart">
      <svg viewBox={`0 0 ${W} ${H}`} role="img" aria-label={data.map((d) => `${d.full}: ${fmt(d.value)}`).join('; ')}>
        <line x1={pad.l} x2={W - pad.r} y1={H - pad.b} y2={H - pad.b} className="axis" />
        {data.map((d, i) => {
          const h = (d.value / max) * plotH;
          const x = pad.l + i * slot + (slot - bw) / 2;
          const y = H - pad.b - h;
          const show = hover === i || (hover === null && i === peak && d.value > 0);
          return (
            <g key={i} onMouseEnter={() => setHover(i)} onMouseLeave={() => setHover(null)} onFocus={() => setHover(i)} onBlur={() => setHover(null)} tabIndex={0}>
              <rect x={pad.l + i * slot} y={pad.t - 20} width={slot} height={plotH + 20} fill="transparent" />
              {h > 0 && <path d={roundTop(x, y, bw, h, Math.min(4, h))} className={hover === i ? 'bar on' : 'bar'} />}
              <text x={x + bw / 2} y={H - 8} textAnchor="middle" className="tick">{d.label}</text>
              {show && <text x={x + bw / 2} y={y - 6} textAnchor="middle" className="val">{fmt(d.value)}</text>}
            </g>
          );
        })}
      </svg>
    </div>
  );
}

function roundTop(x: number, y: number, w: number, h: number, r: number) {
  return `M${x},${y + h}V${y + r}Q${x},${y} ${x + r},${y}H${x + w - r}Q${x + w},${y} ${x + w},${y + r}V${y + h}Z`;
}

/** Horizontal bars, sorted largest first, value labels in text ink at the end. */
function HBars({ items, fmt }: { items: { key: string; label: string; icon?: string; value: number }[]; fmt: (m: number) => string }) {
  const top = items.slice(0, 8);
  const rest = items.slice(8).reduce((s, i) => s + i.value, 0);
  const rows = rest > 0 ? [...top, { key: 'other', label: 'Everything else', value: rest }] : top;
  const max = Math.max(1, ...rows.map((r) => r.value));
  return (
    <ul className="hbars">
      {rows.map((r) => (
        <li key={r.key} title={`${r.label}: ${fmt(r.value)}`}>
          <span className="hb-label ellipsis">{r.icon && <CategoryIcon category={r.icon} />}{r.label}</span>
          <span className="hb-track"><span className="hb-bar" style={{ width: `${Math.max(1, (r.value / max) * 100)}%` }} /></span>
          <span className="hb-val">{fmt(r.value)}</span>
        </li>
      ))}
    </ul>
  );
}

function DataTable({ head, rows }: { head: string[]; rows: string[][] }) {
  return (
    <table className="datatable">
      <thead><tr>{head.map((h, i) => <th key={h} className={i ? 'num' : ''}>{h}</th>)}</tr></thead>
      <tbody>{rows.map((r, i) => <tr key={i}>{r.map((c, j) => <td key={j} className={j ? 'num' : ''}>{c}</td>)}</tr>)}</tbody>
    </table>
  );
}
