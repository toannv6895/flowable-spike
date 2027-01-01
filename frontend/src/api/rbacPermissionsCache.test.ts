import { afterEach, describe, expect, it, vi } from 'vitest';
import { clearMyPermissionsCache, loadMyPermissions } from './rbacPermissions';

const identity = { tenant: 't6', user: 'u1', groups: '' } as never;
afterEach(() => { clearMyPermissionsCache(); vi.unstubAllGlobals(); });

describe('loadMyPermissions cache (L54 failure-poisoning)', () => {
  it('lỗi tải không giữ null vĩnh viễn: lần sau tải lại thật', async () => {
    const fetchMock = vi.fn()
      .mockRejectedValueOnce(new Error('network'))
      .mockResolvedValueOnce(new Response(
        JSON.stringify({ permissions: ['work:task:read'] }),
        { status: 200, headers: { 'Content-Type': 'application/json' } }));
    vi.stubGlobal('fetch', fetchMock);
    await expect(loadMyPermissions(identity)).resolves.toBeNull();
    const second = await loadMyPermissions(identity);
    expect(fetchMock).toHaveBeenCalledTimes(2);
    expect(second?.has('work:task:read')).toBe(true);
  });

  it('thành công thì dùng cache, không fetch lại', async () => {
    const fetchMock = vi.fn(async () => new Response(
      JSON.stringify({ permissions: [] }),
      { status: 200, headers: { 'Content-Type': 'application/json' } }));
    vi.stubGlobal('fetch', fetchMock);
    await loadMyPermissions(identity);
    await loadMyPermissions(identity);
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });
});
