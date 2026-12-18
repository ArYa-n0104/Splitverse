import { describe, expect, it } from 'vitest';
import { HI } from './hi';
import { t } from './i18n';
import { setPrefs } from './prefs';

describe('Hindi text', () => {
  it('keeps every {slot} from the English sentence', () => {
    for (const [en, hi] of Object.entries(HI)) {
      const slots = (s: string) => (s.match(/\{\w+\}/g) ?? []).sort().join(',');
      expect(slots(hi), en).toBe(slots(en));
    }
  });

  it('switches language and falls back to English', () => {
    setPrefs({ lang: 'hi' });
    expect(t('Settings')).toBe('सेटिंग्स');
    expect(t('Hi {name}', { name: 'Asha' })).toBe('नमस्ते Asha');
    expect(t('A sentence nobody translated')).toBe('A sentence nobody translated');
    setPrefs({ lang: 'en' });
    expect(t('Settings')).toBe('Settings');
  });
});
