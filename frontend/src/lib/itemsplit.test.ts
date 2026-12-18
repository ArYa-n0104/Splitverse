import { describe, expect, it } from 'vitest';
import { itemSplit, ItemSplitError } from './itemsplit';

const sum = (r: Record<string, number>) => Object.values(r).reduce((a, b) => a + b, 0);

describe('itemSplit', () => {
  it('shares tax and tip in proportion to what each person had', () => {
    // Asha: pasta 400 + half of fries 100 = 500. Bilal: half of fries 100 + beer 300 = 400. Items 900.
    // Paid 1080 (tax and tip 180): Asha gets 100 of it, Bilal 80.
    const r = itemSplit([
      { name: 'Pasta', amountMinor: 40000, people: ['a'] },
      { name: 'Fries', amountMinor: 20000, people: ['a', 'b'] },
      { name: 'Beer', amountMinor: 30000, people: ['b'] },
    ], 108000);
    expect(r.subtotals).toEqual({ a: 50000, b: 40000 });
    expect(r.extrasMinor).toBe(18000);
    expect(r.shares).toEqual({ a: 60000, b: 48000 });
  });

  it('never loses or invents a paisa', () => {
    const r = itemSplit([
      { name: 'Thali', amountMinor: 1001, people: ['a', 'b', 'c'] },
      { name: 'Lassi', amountMinor: 333, people: ['c'] },
    ], 1500);
    expect(sum(r.shares)).toBe(1500);
  });

  it('handles a discount, and refuses items nobody had', () => {
    const r = itemSplit([{ name: 'A', amountMinor: 1000, people: ['a'] }, { name: 'B', amountMinor: 3000, people: ['b'] }], 3000);
    expect(r.shares).toEqual({ a: 750, b: 2250 });
    expect(() => itemSplit([{ name: 'Soup', amountMinor: 100, people: [] }], 100)).toThrow(ItemSplitError);
  });
});
