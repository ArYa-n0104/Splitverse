import { Link } from 'react-router';
import { Logo } from '../components/ui';
import { DemoButton } from '../components/Demo';
import { TourButton } from '../components/Tour';

export default function Landing() {
  return (
    <div className="lp">
      <header className="lp-top">
        <Link to="/" className="lp-brand"><Logo size={30} /> Splitmint</Link>
        <nav aria-label="Main">
          <ul className="lp-links">
            <li><a href="#what">What it does</a></li>
            <li><a href="#how">How it works</a></li>
            <li><a href="#faq">Questions</a></li>
          </ul>
        </nav>
        <div className="lp-auth">
          <Link to="/login" className="lp-textlink">Sign in</Link>
          <Link to="/register" className="btn accent">Start a table</Link>
        </div>
      </header>

      <main>
        <section className="lp-hero">
          <div className="lp-hero-text">
            <p className="lp-label">For flats, trips and the office chai fund</p>
            <h1>
              Goa was fun. Working out{' '}
              <span className="lp-mark">who owes whom<Scribble /></span>{' '}
              shouldn't be the hard part.
            </h1>
            <p className="lp-intro">
              Add what you paid, pick who it was for, and Splitmint keeps a running tab for everyone, down to the last paisa.
              When it's time to settle, it suggests the fewest UPI payments that clear it all.
            </p>
            <div className="lp-actions">
              <Link to="/register" className="btn accent lg">Create a free account</Link>
              <DemoButton />
            </div>
            <div className="lp-actions lp-actions-2">
              <TourButton label="Watch how it works (90 sec)" className="lp-textlink lp-watch" />
              <Link to="/login" className="lp-textlink">I already have an account</Link>
            </div>
            <p className="lp-small">Free, no ads. Works on your phone, and in Hindi too. The demo needs no email and clears itself within a day.</p>
          </div>
          <figure className="lp-shot">
            <img src="/img/overview.jpg" width="1200" height="760"
              alt="Splitmint's overview screen with demo data: Meera gets back about ₹7,700 in total from Kabir and Tara, with the latest flat and Goa trip expenses listed below." />
            <figcaption>The overview screen, filled with demo data.</figcaption>
          </figure>
        </section>

        <section id="what" className="lp-what" aria-labelledby="what-h">
          <div className="lp-what-head">
            <h2 id="what-h">Made for the way we actually split money</h2>
            <p>Rent that changes when someone moves out. A dinner where two people paid. Someone who skipped the starter. Splitmint handles the messy cases, not just "divide by four".</p>
          </div>
          <ul className="lp-rows">
            <Row icon={<IconSplit />} title="Splits that match real life">Evenly, exact amounts, percentages, shares, or item by item from a photo of the bill. The person who skipped the starter doesn't pay for it.</Row>
            <Row icon={<IconUpi />} title="UPI, not IOUs">Settle with a QR code or a UPI link that already has the amount filled in. The payment counts once the other person confirms the money arrived.</Row>
            <Row icon={<IconRoute />} title="Fewer transfers">Instead of everyone paying everyone, Splitmint works out the shortest list. A flat of five settles in four payments or fewer.</Row>
            <Row icon={<IconRepeat />} title="Rent adds itself">Monthly rent, Wi-Fi and the Netflix share repeat on their own, so nobody has to remember on the 1st.</Row>
            <Row icon={<IconTicks />} title="Edits need a second yes">Turn on approval for a table and any change to an expense waits until someone else agrees. Every version stays in the history.</Row>
            <Row icon={<IconLock />} title="Your account stays yours">Two-step sign-in, a list of signed-in devices, a security log you can read, and a CSV export whenever you want to leave.</Row>
          </ul>
        </section>

        <section id="how" className="lp-how" aria-labelledby="how-h">
          <h2 id="how-h">How it works</h2>
          <p className="lp-how-video"><TourButton label="Watch the 90-second tour" /></p>
          <ol>
            <li><b>Make a table.</b> Call it "Flat 4B" or "Goa, Dec" and invite people by email.</li>
            <li><b>Add expenses as they happen.</b> Type "chai 120 with Kabir", or scan the bill.</li>
            <li><b>Settle up.</b> Pay the suggested amounts by UPI and mark them done.</li>
          </ol>
        </section>

        <section id="faq" className="lp-faq" aria-labelledby="faq-h">
          <h2 id="faq-h">Questions people ask</h2>
          <details><summary>Is it really free?</summary><p>Yes. There are no paid plans and no ads. It's a student project, run on free hosting.</p></details>
          <details><summary>Does Splitmint move money?</summary><p>No. It tells you who owes whom and opens your own UPI app with the amount filled in. The money never passes through Splitmint.</p></details>
          <details><summary>Can I bring balances from another app?</summary><p>Yes. Import a CSV export and Splitmint shows you a preview, matches the names, and only adds the rows once.</p></details>
          <details><summary>What if the server is asleep?</summary><p>On free hosting the server naps after a quiet spell. The page tells you it's waking up, and it's ready in under a minute.</p></details>
        </section>

        <section className="lp-end">
          <p>Next bill's on someone. Make sure it's written down.</p>
          <div className="lp-actions">
            <Link to="/register" className="btn accent lg">Create a free account</Link>
            <DemoButton className="btn ghost lg" label="Look around the demo first" />
          </div>
        </section>
      </main>

      <footer className="lp-foot">
        <span className="lp-brand small"><Logo size={22} /> Splitmint</span>
        <p>An original student project. Not affiliated with, or endorsed by, any other expense-sharing service.</p>
      </footer>
    </div>
  );
}

function Row({ icon, title, children }: { icon: React.ReactNode; title: string; children: React.ReactNode }) {
  return (
    <li>
      <span className="lp-ico" aria-hidden="true">{icon}</span>
      <div><h3>{title}</h3><p>{children}</p></div>
    </li>
  );
}

// A loose pen stroke under the words that matter. Drawn by hand as one path.
function Scribble() {
  return (
    <svg className="lp-scribble" viewBox="0 0 300 18" preserveAspectRatio="none" aria-hidden="true">
      <path d="M3 13c38-6 79-9 121-8 31 1 52 4 83 2 30-2 56-6 90-5" />
    </svg>
  );
}

// One small icon set, drawn for this page: 24px grid, 1.75 stroke, round ends.
function Ico({ children }: { children: React.ReactNode }) {
  return <svg viewBox="0 0 24 24" width="24" height="24" fill="none" stroke="currentColor" strokeWidth="1.75" strokeLinecap="round" strokeLinejoin="round">{children}</svg>;
}
const IconSplit = () => <Ico><circle cx="12" cy="12" r="8" /><path d="M12 4v16M12 12l6.5 4.5" /></Ico>;
const IconUpi = () => <Ico><rect x="7" y="3" width="10" height="18" rx="2" /><path d="M10 9l2-2 2 2M12 7v7M10.5 18h3" /></Ico>;
const IconRoute = () => <Ico><circle cx="5" cy="6" r="2" /><circle cx="19" cy="18" r="2" /><circle cx="19" cy="6" r="2" /><path d="M7 6h10M6.5 7.5l11 9" /></Ico>;
const IconRepeat = () => <Ico><path d="M4 11a7 7 0 0 1 12-4.5L18 8M20 13a7 7 0 0 1-12 4.5L6 16" /><path d="M18 4v4h-4M6 20v-4h4" /></Ico>;
const IconTicks = () => <Ico><path d="M3 12.5l3.5 3.5L13 9.5M10.5 15l1 1L21 6.5" /></Ico>;
const IconLock = () => <Ico><rect x="5" y="10" width="14" height="10" rx="2" /><path d="M8 10V7a4 4 0 0 1 8 0v3M12 14v2" /></Ico>;

export function PlateArt() {
  // One receipt, cut into four even shares that go to four people. Drawn for Splitmint.
  const people: [number, number, string][] = [[60, 70, '#d6a77a'], [300, 70, '#86d0a3'], [60, 230, '#f0a185'], [300, 230, '#e6dac4']];
  return (
    <svg className="plate" viewBox="0 0 360 300" role="img" aria-label="A bill split into four equal shares">
      <rect x="10" y="10" width="340" height="280" rx="40" fill="#2b2824" stroke="#3a3630" strokeWidth="2" />
      {people.map(([x, y], i) => (
        <path key={`l${i}`} d={`M180 150L${x} ${y}`} stroke="#a89a82" strokeWidth="4" strokeDasharray="2 10" strokeLinecap="round" />
      ))}
      <path d="M130 70h100v150l-10 8-10-8-10 8-10-8-10 8-10-8-10 8-10-8-10 8-10-8z" fill="#efe8db" />
      <rect x="146" y="90" width="68" height="8" rx="4" fill="#dcd7cc" />
      <rect x="146" y="110" width="50" height="8" rx="4" fill="#dcd7cc" />
      <rect x="146" y="130" width="58" height="8" rx="4" fill="#dcd7cc" />
      <path d="M154 182h52" stroke="#a89a82" strokeWidth="6" strokeLinecap="round" />
      <circle cx="180" cy="164" r="6" fill="#a89a82" />
      <circle cx="180" cy="200" r="6" fill="#a89a82" />
      {people.map(([x, y, c], i) => (
        <g key={`p${i}`}>
          <circle cx={x} cy={y} r="30" fill="#3a3630" />
          <circle cx={x} cy={y} r="18" fill={c} />
        </g>
      ))}
    </svg>
  );
}
