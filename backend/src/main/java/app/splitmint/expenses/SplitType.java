package app.splitmint.expenses;

/**
 * How an expense total is divided between the people who share it.
 * EQUAL      - everyone listed pays the same; the odd minor units rotate.
 * EXACT      - each value is an amount in minor units; they must add up to the total.
 * PERCENT    - each value is basis points (12.5% = 1250); they must add up to 10000.
 * SHARES     - each value is a whole number of shares (e.g. 2 for a couple, 1 for a single).
 * ADJUSTMENT - each value is a +/- adjustment in minor units; the rest is split equally.
 */
public enum SplitType { EQUAL, EXACT, PERCENT, SHARES, ADJUSTMENT }
