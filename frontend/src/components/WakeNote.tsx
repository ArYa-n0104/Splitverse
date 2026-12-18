import { useWaking } from '../lib/wake';
import { useT } from '../lib/i18n';

/**
 * A small note at the top while a sleeping free server starts up. The live region is always in the page
 * (empty and invisible when there is nothing to say) so screen readers announce the text when it appears.
 */
export default function WakeNote() {
  const t = useT();
  const waking = useWaking();
  return (
    <div className="wake-note" role="status" aria-live="polite">
      {waking && (
        <>
          <span className="wake-dot" aria-hidden="true" />
          {t('Waking up the server… this can take up to a minute after a quiet spell.')}
        </>
      )}
    </div>
  );
}
