import { afterEach, describe, expect, it, vi } from 'vitest';
import { defaultTemplateModelInput, templatesApi } from './api';

const identity = { tenant: 'default', user: 'olivia', groups: 'access-forms' };

afterEach(() => vi.restoreAllMocks());

describe('templatesApi', () => {
  it('list/get/deploy/delete đúng contract URL + method + body', async () => {
    const fetchMock = vi.fn(async (_url: string, _init?: RequestInit) =>
      new Response(JSON.stringify({ items: [] }), { status: 200 }));
    vi.stubGlobal('fetch', fetchMock);

    await templatesApi.list(identity);
    expect(String(fetchMock.mock.calls[0][0]))
      .toBe('/api/platform-api/template-models');

    await templatesApi.get(identity, 'acceptanceLetter');
    expect(String(fetchMock.mock.calls[1][0]))
      .toBe('/api/platform-api/template-models/acceptanceLetter');

    await templatesApi.deploy(identity, 'acceptanceLetter', {
      name: 'Acceptance letter',
      templateType: 'document',
      variations: [
        { country: null, language: null, fileName: 'letter.docx',
          templateFileResourceId: 'res-1' },
        { country: 'VN', language: 'vi', fileName: 'thu.docx',
          contentBase64: 'aGVsbG8=' },
      ],
    });
    const deployInit = fetchMock.mock.calls[2][1] as RequestInit;
    expect(deployInit.method).toBe('PUT');
    expect(JSON.parse(String(deployInit.body))).toMatchObject({
      templateType: 'document',
      variations: [
        { fileName: 'letter.docx', templateFileResourceId: 'res-1' },
        { country: 'VN', language: 'vi', contentBase64: 'aGVsbG8=' },
      ],
    });

    await templatesApi.delete(identity, 'acceptanceLetter');
    expect((fetchMock.mock.calls[3][1] as RequestInit).method).toBe('DELETE');
  });

  it('defaultTemplateModelInput seed 1 variation text mặc định', () => {
    const input = defaultTemplateModelInput('acceptanceLetter', 'Letter');
    expect(input.templateType).toBe('text');
    expect(input.variations).toHaveLength(1);
    expect(input.variations[0]).toMatchObject({
      country: null, language: null, fileName: 'acceptanceLetter.txt',
    });
    expect(atob(input.variations[0].contentBase64 ?? ''))
      .toContain('${customerName}');
  });
});
