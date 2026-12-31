import {
  afterEach, describe, expect, it, vi,
} from 'vitest';
import { workApi } from './api';

// Gate B designer load: draft=true chỉ khi designer mở definition;
// runtime mặc định không draft (chỉ bản đã xuất bản).
const identity = { tenant: 'default', user: 'admin', groups: '' };

afterEach(() => vi.restoreAllMocks());

describe('gate B draft load urls', () => {
  it('form/page designer GET mang ?draft=true, runtime thì không', async () => {
    const urls: string[] = [];
    vi.stubGlobal('fetch', vi.fn(async (url: string) => {
      urls.push(String(url));
      return new Response(JSON.stringify({ key: 'k', components: [] }), {
        status: 200, headers: { 'Content-Type': 'application/json' },
      });
    }));
    await workApi.getFormDefinition(identity, 'my form', true);
    await workApi.getFormDefinition(identity, 'my form');
    await workApi.getPageDefinition(identity, 'my page', true);
    await workApi.getPageDefinition(identity, 'my page');
    expect(urls[0]).toContain('/api/forms/my%20form?draft=true');
    expect(urls[1]).toContain('/api/forms/my%20form');
    expect(urls[1]).not.toContain('draft=true');
    expect(urls[2]).toContain('?draft=true');
    expect(urls[3]).not.toContain('draft=true');
  });
});
