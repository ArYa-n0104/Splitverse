import { useState } from 'react';
import { Modal } from './ui';
import { t } from '../lib/i18n';
import tourMp4 from '../assets/tour/splitmint-tour.mp4?url';
import tourWebm from '../assets/tour/splitmint-tour.webm?url';
import tourVtt from '../assets/tour/splitmint-tour.vtt?url';
import tourPoster from '../assets/tour/poster.jpg?url';

/** The steps the tour video shows, also given as text under it for anyone who can't watch it. */
export const TOUR_STEPS = [
  'Make a table and add friends by email.',
  'Add a bill and say who paid.',
  'Split it evenly, by percent, by shares or item by item.',
  'See who pays whom, in as few payments as possible.',
  'Press "Why?" to see every expense behind a balance.',
  'Settle up by UPI, with the amount already filled in.',
  'On a trip, add bills in another currency; trip mode turns them into rupees at the day\'s rate.',
  'Share a join link as a QR code or on WhatsApp.',
];

/** A button that opens the 90-second tour video. It never plays by itself, so sound only starts when someone presses play. */
export function TourButton({ label, className = 'btn ghost' }: { label: string; className?: string }) {
  const [open, setOpen] = useState(false);
  return (
    <>
      <button type="button" className={className} onClick={() => setOpen(true)}>
        <svg viewBox="0 0 16 16" width="14" height="14" aria-hidden="true" className="tour-play"><path d="M4 2.5v11l9-5.5z" fill="currentColor" /></svg>
        {label}
      </button>
      {open && <TourDialog onClose={() => setOpen(false)} />}
    </>
  );
}

function TourDialog({ onClose }: { onClose: () => void }) {
  return (
    <Modal title={t('How Splitmint works, in 90 seconds')} onClose={onClose}>
      <div className="tour">
        {/* Step titles are part of the picture; the captions track has every spoken word, for watching without sound. */}
        <video controls preload="metadata" playsInline poster={tourPoster} width="1280" height="720"
          aria-label={t('A 90-second tour of Splitmint, with a spoken guide and captions')}>
          <source src={tourMp4} type="video/mp4" />
          <source src={tourWebm} type="video/webm" />
          <track kind="captions" src={tourVtt} srcLang="en" label="English" />
          <p>{t('Your browser can\'t play this video.')} <a href={tourMp4}>{t('Download it')}</a></p>
        </video>
        <p className="muted small">{t('With a spoken guide. Turn on captions (CC) to read along. Recorded from the app with made-up people and money.')}</p>
        <details>
          <summary>{t('What the video shows')}</summary>
          <ol className="small">{TOUR_STEPS.map((s) => <li key={s}>{t(s)}</li>)}</ol>
        </details>
      </div>
    </Modal>
  );
}
