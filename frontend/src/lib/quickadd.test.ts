import { describe, expect, it } from 'vitest';
import { parseQuick } from './quickadd';

const members = [
  { id: 'me', name: 'Aayushi Save' }, { id: 'r', name: 'Riya Mehta' }, { id: 'a', name: 'Arjun' }, { id: 'k', name: 'Kabir Rao' },
];
const today = new Date(2026, 11, 18); // Friday 18 Dec 2026
const opts = { members, meId: 'me', digits: (c: string) => (c === 'JPY' ? 0 : 2), defaultCurrency: 'INR', today };

describe('parseQuick', () => {
  it('reads the example sentence', () => {
    const p = parseQuick('600 for dinner with Riya and Arjun, I paid', opts);
    expect(p).toMatchObject({ amountMinor: 60000, description: 'Dinner', withIds: ['r', 'a'], payerId: 'me', category: 'food', unknownNames: [] });
    expect(p.currency).toBeUndefined();
  });

  it('understands currency words and symbols, thousands and decimals', () => {
    expect(parseQuick('₹1,250 groceries', opts)).toMatchObject({ amountMinor: 125000, currency: 'INR', description: 'Groceries', category: 'groceries' });
    expect(parseQuick('$12.50 coffee with Kabir', opts)).toMatchObject({ amountMinor: 1250, currency: 'USD', withIds: ['k'] });
    expect(parseQuick('cab 450 rs', opts)).toMatchObject({ amountMinor: 45000, currency: 'INR', description: 'Cab', category: 'transport' });
    expect(parseQuick('2.5k hotel in Goa', opts)).toMatchObject({ amountMinor: 250000, category: 'stay' });
  });

  it('finds who paid and the date', () => {
    expect(parseQuick('Riya paid 900 for movie tickets yesterday', opts)).toMatchObject({ payerId: 'r', date: '2026-12-17', amountMinor: 90000 });
    expect(parseQuick('300 snacks paid by Kabir on monday', opts)).toMatchObject({ payerId: 'k', date: '2026-12-14' });
    expect(parseQuick('rent 20000 on 1 dec', opts).date).toBe('2026-12-01');
    expect(parseQuick('rent 20000 on 25/12', opts).date).toBe('2025-12-25'); // future dates mean last year
    expect(parseQuick('lunch 200 today', opts).date).toBe('2026-12-18');
  });

  it('splits with everyone and reports names it does not know', () => {
    expect(parseQuick('pizza 1200 with everyone', opts).withIds).toEqual(['r', 'a', 'k']);
    const p = parseQuick('900 with Riya and Zoya', opts);
    expect(p.withIds).toEqual(['r']);
    expect(p.unknownNames).toEqual(['Zoya']);
  });

  it('leaves out what it cannot read instead of guessing', () => {
    const p = parseQuick('something', opts);
    expect(p.amountMinor).toBeUndefined();
    expect(p.payerId).toBeUndefined();
    expect(p.withIds).toEqual([]);
  });
});
