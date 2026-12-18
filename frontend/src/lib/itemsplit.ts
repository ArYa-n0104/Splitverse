// Split a bill item by item. Each item is shared evenly by the people who had it; whatever is left
// between the items and the amount paid (tax, service charge, tip, or a discount) is shared in
// proportion to what each person ate. Everything is integer minor units, and the shares always add
// up to the total exactly, using the same largest-remainder rule as the server.
import { splitByWeights } from './money';

export type BillItem = { name: string; amountMinor: number; people: string[] };
export type ItemSplit = { shares: Record<string, number>; subtotals: Record<string, number>; extrasMinor: number };

export class ItemSplitError extends Error {}

export function itemSplit(items: BillItem[], totalMinor: number): ItemSplit {
  if (!items.length) throw new ItemSplitError('There are no items to split');
  const subtotals: Record<string, number> = {};
  let itemsSum = 0;
  for (const it of items) {
    if (!it.people.length) throw new ItemSplitError(`Pick who had "${it.name}"`);
    if (!Number.isSafeInteger(it.amountMinor) || it.amountMinor < 0) throw new ItemSplitError(`"${it.name}" has an amount that isn't valid`);
    itemsSum += it.amountMinor;
    const parts = splitByWeights(it.amountMinor, it.people.map(() => 1));
    it.people.forEach((p, i) => (subtotals[p] = (subtotals[p] ?? 0) + parts[i]));
  }
  const ids = Object.keys(subtotals);
  const extras = totalMinor - itemsSum;
  if (itemsSum === 0) throw new ItemSplitError('The items add up to zero');
  if (-extras > itemsSum) throw new ItemSplitError('The discount is bigger than the items');
  const weights = ids.map((id) => subtotals[id]);
  const extra = splitByWeights(Math.abs(extras), weights);
  const shares: Record<string, number> = {};
  ids.forEach((id, i) => (shares[id] = subtotals[id] + Math.sign(extras) * extra[i]));
  return { shares, subtotals, extrasMinor: extras };
}
