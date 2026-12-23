import {
  afterEach, beforeEach, describe, expect, it, vi,
} from 'vitest';
import { setLocale } from '../../i18n';
import { isOrgFallbackError, orgApi, OrgApiError } from './api';

const identity = { tenant: 'default', user: 'officer1', groups: 'admin' };

function stubFetch(body: unknown, status = 200) {
  const fetchMock = vi.fn(async (_url: string, _init?: RequestInit) =>
    new Response(JSON.stringify(body), { status }));
  vi.stubGlobal('fetch', fetchMock);
  return fetchMock;
}

beforeEach(() => {
  setLocale('vi');
  vi.spyOn(console, 'debug').mockImplementation(() => {});
});
afterEach(() => vi.restoreAllMocks());

describe('orgApi approval/resolve đúng contract BE', () => {
  it('approvalCheck gửi {approverId, initiatorId, amount}, không userId/currency', async () => {
    const fetchMock = stubFetch({
      allowed: true, reasons: ['WITHIN_LIMIT: ...'], requiredLevel: 3,
      limit: 500_000_000, managerChain: ['manager1', 'director1'],
      approverId: 'manager1', initiatorId: 'officer1',
      amount: 100_000_000, suggestedApproverId: null,
    });
    const result = await orgApi.approvalCheck(
      identity, 'manager1', 'officer1', 100_000_000);
    const [url, init] = fetchMock.mock.calls[0];
    expect(String(url)).toBe('/api/org/approval/check');
    expect(init?.method).toBe('POST');
    expect(JSON.parse(String(init?.body))).toEqual({
      approverId: 'manager1', initiatorId: 'officer1', amount: 100_000_000,
    });
    expect(result.allowed).toBe(true);
    expect(result.chain.map((s) => s.userId)).toEqual(['manager1', 'director1']);
    expect(result.reasons).toEqual(['WITHIN_LIMIT: ...']);
  });

  it('resolve rule thường: chỉ rule + userId', async () => {
    const fetchMock = stubFetch({
      userId: 'manager1', rule: 'assigneeManager', fallback: false,
      audit: 'manager of officer1 is manager1',
    });
    const steps = await orgApi.resolve(identity, 'assigneeManager', 'officer1', {
      positionCode: 'manager', amount: 123,
    });
    expect(String(fetchMock.mock.calls[0][0]))
      .toBe('/api/org/resolve?rule=assigneeManager&userId=officer1');
    expect(steps[0]).toMatchObject({
      userId: 'manager1', via: 'assigneeManager',
      audit: 'manager of officer1 is manager1',
    });
  });

  it('resolve position gửi positionCode, không gửi amount', async () => {
    const fetchMock = stubFetch({
      userId: 'manager1', rule: 'position', fallback: false, audit: 'holder',
    });
    await orgApi.resolve(identity, 'position', 'officer1', {
      positionCode: 'manager', amount: 123,
    });
    const url = String(fetchMock.mock.calls[0][0]);
    expect(url).toContain('rule=position');
    expect(url).toContain('userId=officer1');
    expect(url).toContain('positionCode=manager');
    expect(url).not.toContain('amount=');
  });

  it('resolve authority gửi amount, không gửi positionCode', async () => {
    const fetchMock = stubFetch({
      userId: 'director1', rule: 'authority', fallback: false, audit: 'within',
    });
    await orgApi.resolve(identity, 'authority', 'officer1', {
      positionCode: 'manager', amount: 600_000_000,
    });
    const url = String(fetchMock.mock.calls[0][0]);
    expect(url).toContain('rule=authority');
    expect(url).toContain('amount=600000000');
    expect(url).not.toContain('positionCode=');
  });

  it('lỗi 400 từ BE ném OrgApiError status 400 (không fallback seed)', async () => {
    stubFetch(
      { errorCode: 'INVALID_RULE', message: 'rule must be one of ...' }, 400);
    const error = await orgApi.resolve(identity, 'escalation', 'officer1')
      .catch((e: unknown) => e);
    expect(error).toBeInstanceOf(OrgApiError);
    expect((error as OrgApiError).status).toBe(400);
    expect(isOrgFallbackError(error)).toBe(false);
  });
});

describe('isOrgFallbackError: chỉ network/5xx', () => {
  it('network (0) và 5xx → fallback; 4xx và lỗi lạ → không', () => {
    expect(isOrgFallbackError(new OrgApiError('NETWORK_ERROR', 'x', 0))).toBe(true);
    expect(isOrgFallbackError(new OrgApiError('HTTP_500', 'x', 500))).toBe(true);
    expect(isOrgFallbackError(new OrgApiError('HTTP_503', 'x', 503))).toBe(true);
    expect(isOrgFallbackError(new OrgApiError('INVALID_RULE', 'x', 400))).toBe(false);
    expect(isOrgFallbackError(new OrgApiError('FORBIDDEN', 'x', 403))).toBe(false);
    expect(isOrgFallbackError(new OrgApiError('NOT_FOUND', 'x', 404))).toBe(false);
    expect(isOrgFallbackError(new OrgApiError('CONFLICT', 'x', 409))).toBe(false);
    expect(isOrgFallbackError(new Error('boom'))).toBe(false);
  });
});

describe('orgApi sanitization (F5-D)', () => {
  const HTML_404 = '<!DOCTYPE html><html lang="en"><head>'
    + '<title>404 Not Found</title></head><body>'
    + '<h1>Not Found</h1><p>The requested URL /api/org/units '
    + 'was not found on this server.</p><hr><address>nginx</address>'
    + '</body></html>';

  it('HTML 404 thành câu không tìm thấy, không lộ thẻ/mã/path', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => new Response(HTML_404, {
      status: 404, headers: { 'Content-Type': 'text/html' },
    })));
    const error = await orgApi.resolve(identity, 'assigneeManager', 'officer1')
      .catch((e: unknown) => e) as OrgApiError;
    expect(error).toBeInstanceOf(OrgApiError);
    expect(error.status).toBe(404);
    expect(error.message).toBe('Không tìm thấy dữ liệu.');
    expect(error.message).not.toMatch(/<|404|nginx|\/api\//);
  });

  it('statusText trần 503 thành câu máy chủ lỗi (vẫn fallback seed)', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => new Response(
      'Service Unavailable', { status: 503 })));
    const error = await orgApi.resolve(identity, 'assigneeManager', 'officer1')
      .catch((e: unknown) => e) as OrgApiError;
    expect(error.message).toBe('Máy chủ đang lỗi. Thử lại sau.');
    expect(isOrgFallbackError(error)).toBe(true);
  });
});
