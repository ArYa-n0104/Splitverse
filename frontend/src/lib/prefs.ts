// Look-and-feel choices that live on this device only: colour theme and language.
// A tiny store (no library) so any component can read them and re-render when they change.
import { useSyncExternalStore } from 'react';

export type Theme = 'system' | 'light' | 'dark';
export type Lang = 'en' | 'hi';
type Prefs = { theme: Theme; lang: Lang };

const KEY = 'splitmint.prefs';
const listeners = new Set<() => void>();

function load(): Prefs {
  try {
    const p = JSON.parse(localStorage.getItem(KEY) ?? '{}') as Partial<Prefs>;
    return {
      // Dark is the default look; "Match device" and light stay one tap away in Settings.
      theme: p.theme === 'light' || p.theme === 'system' ? p.theme : 'dark',
      lang: p.lang === 'hi' ? 'hi' : 'en',
    };
  } catch {
    return { theme: 'dark', lang: 'en' };
  }
}

let state: Prefs = typeof localStorage === 'undefined' ? { theme: 'dark', lang: 'en' } : load();

export function getPrefs(): Prefs {
  return state;
}

export function setPrefs(p: Partial<Prefs>) {
  state = { ...state, ...p };
  try {
    localStorage.setItem(KEY, JSON.stringify(state));
  } catch {
    /* private mode: keep it for this visit only */
  }
  apply();
  listeners.forEach((l) => l());
}

export function usePrefs(): Prefs {
  return useSyncExternalStore(
    (l) => {
      listeners.add(l);
      return () => listeners.delete(l);
    },
    () => state,
  );
}

const dark = typeof matchMedia === 'undefined' ? null : matchMedia('(prefers-color-scheme: dark)');

/** Puts the theme and language on <html>, so CSS and screen readers pick them up. */
export function apply() {
  if (typeof document === 'undefined') return;
  const root = document.documentElement;
  const isDark = state.theme === 'dark' || (state.theme === 'system' && !!dark?.matches);
  root.dataset.theme = isDark ? 'dark' : 'light';
  root.style.colorScheme = isDark ? 'dark' : 'light';
  root.lang = state.lang;
  document.querySelector('meta[name="theme-color"]')?.setAttribute('content', isDark ? '#0c0c0b' : '#121110');
}

dark?.addEventListener('change', () => {
  if (state.theme === 'system') {
    apply();
    listeners.forEach((l) => l());
  }
});
