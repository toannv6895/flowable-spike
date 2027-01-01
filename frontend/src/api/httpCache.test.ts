import { afterEach, describe, expect, it, vi } from 'vitest';
import { fetchWithTimeout } from './http';

afterEach(() => vi.unstubAllGlobals());

describe('fetchWithTimeout freshness (L54/L77)', () => {
  it('mặc định cache no-store, caller ghi đè được', async () => {
    const fetchMock = vi.fn(async (_u: string, _i?: RequestInit) => new Response('{}'));
    vi.stubGlobal('fetch', fetchMock);
    await fetchWithTimeout('/api/x');
    expect(fetchMock.mock.calls[0][1]).toMatchObject({ cache: 'no-store' });
    await fetchWithTimeout('/api/x', { cache: 'force-cache' });
    expect(fetchMock.mock.calls[1][1]).toMatchObject({ cache: 'force-cache' });
  });
});
