import { describe, expect, it } from 'vitest';
import { cleanRate, convertMinor, scaleTo } from './fx';

describe('trip mode conversion', () => {
  it('matches the server rounding', () => {
    expect(convertMinor(10000, 2, 2, '2.4567')).toBe(24567);   // THB 100.00 -> ₹245.67
    expect(convertMinor(360000, 2, 2, '2.45')).toBe(882000);
    expect(convertMinor(1, 2, 2, '0.5')).toBe(1);              // half rounds up
    expect(convertMinor(-1, 2, 2, '0.5')).toBe(-1);            // and away from zero below it
    expect(convertMinor(1500, 0, 2, '0.5678')).toBe(85170);    // JPY 1500 -> ₹851.70
    expect(convertMinor(12345, 2, 0, '1.5')).toBe(185);        // ₹123.45 -> 185 yen
  });
  it('scales split amounts without losing a paisa', () => {
    const out = scaleTo([3333, 3333, 3334], 24567);
    expect(out.reduce((a, b) => a + b, 0)).toBe(24567);
    out.forEach((v, i) => expect(Math.abs(v - ([3333, 3333, 3334][i] * 24567) / 10000)).toBeLessThan(1));
    expect(scaleTo([100, 0], 250)).toEqual([250, 0]);
  });
  it('only takes rates the server will take', () => {
    expect(cleanRate(' 83.25 ')).toBe('83.25');
    expect(cleanRate('1,234.5')).toBe('1234.5');
    expect(cleanRate('0')).toBeNull();
    expect(cleanRate('1.123456789')).toBeNull();
    expect(cleanRate('abc')).toBeNull();
  });
});
