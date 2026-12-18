import { useState } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { errorText, post } from '../lib/api';
import type { ReminderSent } from '../lib/types';

/**
 * Sends a fixed, friendly reminder: no free text, so it can't be used to send someone abuse or a
 * phishing link in Splitmint's name. The server checks there's really money owed and allows one per
 * person per day.
 */
export default function RemindButton({ to, name, groupId }: { to: string; name: string; groupId?: string }) {
  const qc = useQueryClient();
  const [state, setState] = useState<'idle' | 'busy' | 'sent'>('idle');
  const [msg, setMsg] = useState<string | null>(null);
  async function send() {
    setState('busy');
    setMsg(null);
    try {
      const r = await post<ReminderSent>('/api/reminders', { toUserId: to, groupId: groupId ?? null });
      setState('sent');
      setMsg(r.emailed ? `Reminder sent to ${name} for ${r.owed}` : `Reminder sent in the app (${name} turned off reminder emails)`);
      qc.invalidateQueries({ queryKey: ['activity'] });
    } catch (e) {
      setState('idle');
      setMsg(errorText(e));
    }
  }
  return (
    <span className="remind">
      <button className="btn sm ghost" onClick={send} disabled={state !== 'idle'}>
        {state === 'sent' ? 'Reminded' : state === 'busy' ? 'Sending…' : 'Remind'}
      </button>
      {msg && <span className="small muted remind-msg" role="status">{msg}</span>}
    </span>
  );
}
