import { afterEach, describe, expect, it, vi } from 'vitest';
import { fetchWithTimeout, isTimeoutError } from './http';

afterEach(() => vi.unstubAllGlobals());

function hangingFetch() {
  return vi.fn(
    (_input: unknown, init?: RequestInit) =>
      new Promise<Response>((_resolve, reject) => {
        init?.signal?.addEventListener('abort', () => {
          reject(init.signal?.reason);
        });
      }),
  );
}

describe('fetchWithTimeout (Robert L77)', () => {
  it('passes through a fast response', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(async () => new Response('ok', { status: 200 })),
    );
    const response = await fetchWithTimeout('/api/x');
    expect(response.status).toBe(200);
  });

  it('aborts with TimeoutError after the deadline', async () => {
    vi.stubGlobal('fetch', hangingFetch());
    await expect(
      fetchWithTimeout('/api/x', { timeoutMs: 20 }),
    ).rejects.toSatisfy(isTimeoutError);
  });

  it('caller abort wins and is not a timeout', async () => {
    vi.stubGlobal('fetch', hangingFetch());
    const controller = new AbortController();
    const pending = fetchWithTimeout('/api/x', {
      timeoutMs: 60_000,
      signal: controller.signal,
    });
    controller.abort();
    await expect(pending).rejects.toSatisfy(
      (error: unknown) =>
        error instanceof DOMException &&
        error.name === 'AbortError' &&
        !isTimeoutError(error),
    );
  });

  it('timeoutMs=0 disables the deadline (streaming)', async () => {
    const fetchMock = vi.fn(
      async (_input: unknown, init?: RequestInit) => {
        expect(init?.signal).toBeUndefined();
        return new Response('ok');
      },
    );
    vi.stubGlobal('fetch', fetchMock);
    await fetchWithTimeout('/api/stream', { timeoutMs: 0 });
    expect(fetchMock).toHaveBeenCalledOnce();
  });
});
