import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ASLEEP_AFTER_MS, SLOW_AFTER_MS, mayBeAsleep, resetWake, track, wakeServer } from './wake';

import * as wake from './wake';

function deferred<T>() {
  let resolve!: (v: T) => void, reject!: (e: unknown) => void;
  const promise = new Promise<T>((a, b) => { resolve = a; reject = b; });
  return { promise, resolve, reject };
}

describe('wake', () => {
  beforeEach(() => { vi.useFakeTimers(); resetWake(); });
  afterEach(() => { vi.useRealTimers(); });

  it('says the server is waking only when a first request is slow', async () => {
    const seen: boolean[] = [];
    const off = wake.subscribeWaking(() => seen.push(wake.isWaking()));
    const d = deferred<string>();
    const p = track(d.promise);
    await vi.advanceTimersByTimeAsync(SLOW_AFTER_MS - 1);
    expect(wake.isWaking()).toBe(false);
    await vi.advanceTimersByTimeAsync(1);
    expect(wake.isWaking()).toBe(true);
    d.resolve('ok');
    await expect(p).resolves.toBe('ok');
    expect(wake.isWaking()).toBe(false);
    expect(seen).toEqual([true, false]);
    off();
  });

  it('stays quiet for a slow request soon after the server answered', async () => {
    await track(Promise.resolve(1));
    expect(mayBeAsleep()).toBe(false);
    const d = deferred<number>();
    track(d.promise);
    await vi.advanceTimersByTimeAsync(SLOW_AFTER_MS * 4);   // a long receipt scan, say
    expect(wake.isWaking()).toBe(false);
    d.resolve(2);
  });

  it('expects the server may be asleep again after a quiet spell', async () => {
    await track(Promise.resolve(1));
    await vi.advanceTimersByTimeAsync(ASLEEP_AFTER_MS + 1);
    expect(mayBeAsleep()).toBe(true);
  });

  it('passes failures through and clears the note when nothing is waiting', async () => {
    const d = deferred<number>();
    const p = track(d.promise);
    await vi.advanceTimersByTimeAsync(SLOW_AFTER_MS);
    expect(wake.isWaking()).toBe(true);
    d.reject(new Error('offline'));
    await expect(p).rejects.toThrow('offline');
    expect(wake.isWaking()).toBe(false);
    expect(mayBeAsleep()).toBe(true);
  });

  it('pings the liveness path once, without cookies, and never throws', async () => {
    const f = vi.fn().mockRejectedValue(new Error('down'));
    await wakeServer(f as unknown as typeof fetch);
    expect(f).toHaveBeenCalledWith('/actuator/health/liveness', { cache: 'no-store', credentials: 'omit' });
  });
});
