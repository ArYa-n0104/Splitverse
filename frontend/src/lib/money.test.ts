import { describe, expect, it } from 'vitest';
import { parseMinor, parseSignedMinor, parseBasisPoints, splitByWeights, toInput } from './money';

describe('parseMinor', () => {
  it('parses exactly, without floating point', () => {
    expect(parseMinor('0.1', 2)).toBe(10);
    expect(parseMinor('19.99', 2)).toBe(1999);
    expect(parseMinor('1,234.5', 2)).toBe(123450);
    expect(parseMinor('.5', 2)).toBe(50);
    expect(parseMinor('500', 0)).toBe(500);
    expect(parseMinor('1.234', 3)).toBe(1234);
  });
  it('rejects too many decimals and junk', () => {
    expect(parseMinor('1.234', 2)).toBeNull();
    expect(parseMinor('1.5', 0)).toBeNull();
    expect(parseMinor('abc', 2)).toBeNull();
    expect(parseMinor('-3', 2)).toBeNull();
    expect(parseMinor('.', 2)).toBeNull();
    expect(parseMinor('', 2)).toBeNull();
  });
  it('round trips', () => {
    for (const v of [0, 1, 10, 99, 100, 123456789]) expect(parseMinor(toInput(v, 2), 2)).toBe(v);
  });
});

describe('signed and percent', () => {
  it('handles adjustments and basis points', () => {
    expect(parseSignedMinor('-5.50', 2)).toBe(-550);
    expect(parseSignedMinor('+2', 2)).toBe(200);
    expect(parseBasisPoints('12.5')).toBe(1250);
    expect(parseBasisPoints('100.01')).toBeNull();
  });
});

describe('splitByWeights', () => {
  it('always adds up to the total', () => {
    expect(splitByWeights(1000, [1, 1, 1])).toEqual([334, 333, 333]);
    for (let t = 0; t < 500; t++) {
      const w = [1 + (t % 5), 2, 3 + (t % 2)];
      const parts = splitByWeights(t * 7 + 1, w);
      expect(parts.reduce((a, b) => a + b, 0)).toBe(t * 7 + 1);
    }
  });
});
