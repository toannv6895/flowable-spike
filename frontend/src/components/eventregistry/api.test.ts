import {
  afterEach, beforeEach, describe, expect, it, vi,
} from 'vitest';
import { setLocale } from '../../i18n';
import { eventApi, EventApiError } from './api';

// F5-D: message/statusText thô (HTML proxy khi backend vắng) không
// được vào EventApiError.message — panel render message trực tiếp.
const identity = { tenant: 'default', user: 'olivia', groups: '' };
const HTML_404 = '<!DOCTYPE html><html lang="en"><head>'
  + '<title>404 Not Found</title></head><body>'
  + '<h1>Not Found</h1><p>The requested URL /api/event-registry/events '
  + 'was not found on this server.</p><hr><address>nginx</address>'
  + '</body></html>';

beforeEach(() => {
  setLocale('vi');
  vi.spyOn(console, 'debug').mockImplementation(() => {});
});
afterEach(() => vi.restoreAllMocks());

describe('eventApi sanitization', () => {
  it('listEvents nhận HTML 404: message sạch, status/code giữ', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => new Response(HTML_404, {
      status: 404, headers: { 'Content-Type': 'text/html' },
    })));
    const error = await eventApi.listEvents(identity)
      .catch((e: unknown) => e) as EventApiError;
    expect(error).toBeInstanceOf(EventApiError);
    expect(error.status).toBe(404);
    expect(error.errorCode).toBe('HTTP_404');
    expect(error.message).toBe('Không tìm thấy dữ liệu.');
    expect(error.message).not.toMatch(/<|404|nginx|\/api\//);
  });

  it('mappingXmlSnippet nhận HTML 500: câu máy chủ lỗi', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => new Response(
      '<html><body><h1>500 Internal Server Error</h1></body></html>',
      { status: 500, headers: { 'Content-Type': 'text/html' } })));
    const error = await eventApi.mappingXmlSnippet(identity, 'orderCreated')
      .catch((e: unknown) => e) as EventApiError;
    expect(error.message).toBe('Máy chủ đang lỗi. Thử lại sau.');
    expect(error.message).not.toMatch(/<|500|Internal/);
  });

  it('JSON errorCode + message nghiệp vụ: giữ message, bỏ UUID', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => new Response(JSON.stringify({
      errorCode: 'CHANNEL_NOT_FOUND',
      message: 'Kênh 3f6b2c1e-1234-4abc-9def-0123456789ab không tồn tại.',
    }), { status: 404 })));
    const error = await eventApi.listChannels(identity)
      .catch((e: unknown) => e) as EventApiError;
    expect(error.errorCode).toBe('CHANNEL_NOT_FOUND');
    expect(error.message).toBe('Kênh … không tồn tại.');
  });
});
