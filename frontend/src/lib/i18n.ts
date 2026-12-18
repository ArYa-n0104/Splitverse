// Translation without a library: the English text is the key, so the code stays readable and any
// string without a Hindi entry simply shows in English. {name}-style slots are filled from vars.
import { getPrefs, usePrefs } from './prefs';
import { HI } from './hi';

export function t(en: string, vars?: Record<string, string | number>): string {
  const lang = getPrefs().lang;
  let s = lang === 'hi' ? (HI[en] ?? en) : en;
  if (vars) for (const [k, v] of Object.entries(vars)) s = s.split(`{${k}}`).join(String(v));
  return s;
}

/** Re-renders the caller when the language changes; returns t for convenience. */
export function useT() {
  usePrefs();
  return t;
}
