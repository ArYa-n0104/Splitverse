import { Link } from 'react-router';
import { Logo } from '../components/ui';

export default function Landing() {
  return (
    <div className="landing">
      <nav>
        <Link to="/" className="brand"><Logo /> Splitmint</Link>
        <div className="row">
          <Link to="/login" className="btn ghost">Sign in</Link>
          <Link to="/register" className="btn accent">Start a table</Link>
        </div>
      </nav>
      <section className="hero">
        <div>
          <h1>One bill, split fairly. <em>No maths in the group chat.</em></h1>
          <p>Splitmint keeps track of who paid for what across flats, trips and dinners, and tells everyone exactly what their share is.</p>
          <div className="row wrap">
            <Link to="/register" className="btn accent">Create a free account</Link>
            <Link to="/login" className="btn ghost">I already have one</Link>
          </div>
        </div>
        <PlateArt />
      </section>
      <section className="features">
        <Feature icon="👥" title="Tables for every crowd">Make a table for the flat, the Goa trip or Friday lunch. Add people by email. They get an invite.</Feature>
        <Feature icon="➗" title="Split it any way">Evenly, exact amounts, percentages, shares or even-plus-extras, with several payers. Cents always add up.</Feature>
        <Feature icon="🔀" title="Fewer payments">Splitmint works out the shortest list of who pays whom, so a table of eight settles in seven transfers or fewer.</Feature>
        <Feature icon="🌍" title="Many currencies">Each expense keeps its own currency, and balances stay separate per currency, so no surprise exchange rates.</Feature>
        <Feature icon="🔁" title="Repeats and receipts">Rent and subscriptions add themselves. Snap a receipt, leave a comment, and export a table to a spreadsheet.</Feature>
        <Feature icon="🔐" title="Locked down">Two-step sign-in, email checks, rate limits, signed-in device list and a security log you can read.</Feature>
      </section>
      <p className="fineprint">Splitmint is an original student project. It is not affiliated with, or endorsed by, any other expense-sharing service.</p>
    </div>
  );
}

function Feature({ icon, title, children }: { icon: string; title: string; children: React.ReactNode }) {
  return (
    <div className="card">
      <span className="icon" aria-hidden="true">{icon}</span>
      <h3>{title}</h3>
      <p className="muted">{children}</p>
    </div>
  );
}

export function PlateArt() {
  // One receipt, cut into four even shares that go to four people. Drawn for Splitmint.
  const people: [number, number, string][] = [[60, 70, '#f2a93b'], [300, 70, '#2c6e8f'], [60, 230, '#b3364f'], [300, 230, '#4b6b3a']];
  return (
    <svg className="plate" viewBox="0 0 360 300" role="img" aria-label="A bill split into four equal shares">
      <rect x="10" y="10" width="340" height="280" rx="40" fill="#3f1d38" />
      {people.map(([x, y], i) => (
        <path key={`l${i}`} d={`M180 150L${x} ${y}`} stroke="#7d4a70" strokeWidth="4" strokeDasharray="2 10" strokeLinecap="round" />
      ))}
      <path d="M130 70h100v150l-10 8-10-8-10 8-10-8-10 8-10-8-10 8-10-8-10 8-10-8z" fill="#fbf6ee" />
      <rect x="146" y="90" width="68" height="8" rx="4" fill="#e6d9c8" />
      <rect x="146" y="110" width="50" height="8" rx="4" fill="#e6d9c8" />
      <rect x="146" y="130" width="58" height="8" rx="4" fill="#e6d9c8" />
      <path d="M154 182h52" stroke="#f2a93b" strokeWidth="6" strokeLinecap="round" />
      <circle cx="180" cy="164" r="6" fill="#f2a93b" />
      <circle cx="180" cy="200" r="6" fill="#f2a93b" />
      {people.map(([x, y, c], i) => (
        <g key={`p${i}`}>
          <circle cx={x} cy={y} r="30" fill="#fbf6ee" />
          <circle cx={x} cy={y} r="18" fill={c} />
        </g>
      ))}
    </svg>
  );
}
