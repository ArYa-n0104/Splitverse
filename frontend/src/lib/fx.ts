// Trip mode: turning an amount paid in one currency into the table's currency.
// The rounding matches the server exactly (multiply by the rate, shift by the difference in
// decimal places, round half away from zero), because the server checks the result.

const RATE = /^\d{1,6}(\.\d{1,8})?$/;

/** The rate as typed, cleaned up, or null when it isn't one the server would take. */
export function cleanRate(raw: string): string | null {
  const s = raw.trim().replace(/,/g, '');
  if (!RATE.test(s) || Number(s) <= 0) return null;
  return s;
}

export function convertMinor(minor: number, fromDigits: number, toDigits: number, rate: string): number {
  const [whole, frac = ''] = rate.split('.');
  const r = BigInt(whole + frac);
  const scale = frac.length - (toDigits - fromDigits); // divide by 10^scale after multiplying
  let n = BigInt(minor) * r;
  if (scale <= 0) return Number(n * 10n ** BigInt(-scale));
  const div = 10n ** BigInt(scale);
  const neg = n < 0n;
  if (neg) n = -n;
  let q = n / div;
  if ((n % div) * 2n >= div) q += 1n;
  return Number(neg ? -q : q);
}

/**
 * Scales amounts that added up to one total so they add up to another, keeping each as close as
 * possible to its share and never losing a paisa (largest remainder).
 */
export function scaleTo(amounts: number[], newTotal: number): number[] {
  const sum = amounts.reduce((a, b) => a + b, 0);
  if (sum <= 0) return amounts.map(() => 0);
  const T = BigInt(newTotal), S = BigInt(sum);
  const base = amounts.map((a) => (BigInt(a) * T) / S);
  let left = T - base.reduce((a, b) => a + b, 0n);
  const order = amounts.map((a, i) => ({ i, r: (BigInt(a) * T) % S })).sort((x, y) => (y.r > x.r ? 1 : y.r < x.r ? -1 : x.i - y.i));
  for (let k = 0; left > 0n && k < order.length; k++, left--) base[order[k].i] += 1n;
  return base.map(Number);
}
