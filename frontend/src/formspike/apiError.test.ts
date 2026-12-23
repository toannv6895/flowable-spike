import {
  afterEach, beforeEach, describe, expect, it, vi,
} from 'vitest';
import { setLocale } from '../i18n';
import { describeError, FormApiError, requestJson } from './api';

beforeEach(() => {
  setLocale('vi');
  vi.spyOn(console, 'debug').mockImplementation(() => {});
});
afterEach(() => vi.restoreAllMocks());

// Wave1 regression (runtime-1/ui-1/adv-1): InlineError showed raw
// "NETWORK_ERROR (HTTP 0): ..." because describeError formatted the
// code+status into the UI string. The source string itself must be
// plain language now, whichever surface renders it.
describe('describeError', () => {
  it('network error: no error code / HTTP status', () => {
    const text = describeError(new FormApiError(
      'NETWORK_ERROR',
      'Không kết nối được máy chủ. Kiểm tra kết nối rồi thử lại.',
      0,
    ));
    expect(text).not.toMatch(/NETWORK_ERROR|HTTP/);
    expect(text).toContain('Không kết nối được máy chủ');
  });

  it('server error: keeps plain message, drops code/status', () => {
    const text = describeError(new FormApiError(
      'TASK_FILTER_INVALID', 'Bộ lọc không hợp lệ.', 400,
    ));
    expect(text).toBe('Bộ lọc không hợp lệ.');
  });
});

// F5-D: requestJson không được để HTML/statusText thô của proxy
// (backend vắng) vào FormApiError.message — banner/toast render
// message trực tiếp.
describe('requestJson sanitization', () => {
  const identity = { tenant: 'default', user: 'olivia', groups: '' };
  const HTML_404 = '<!DOCTYPE html><html lang="en"><head>'
    + '<title>404 Not Found</title></head><body>'
    + '<h1>Not Found</h1><p>The requested URL /api/forms/tasks '
    + 'was not found on this server.</p><hr><address>nginx</address>'
    + '</body></html>';

  it('HTML 404 nguyên khối thành câu không tìm thấy, code/status giữ', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => new Response(HTML_404, {
      status: 404, headers: { 'Content-Type': 'text/html' },
    })));
    const error = await requestJson(identity, '/api/forms/tasks')
      .catch((e: unknown) => e) as FormApiError;
    expect(error).toBeInstanceOf(FormApiError);
    expect(error.status).toBe(404);
    expect(error.errorCode).toBe('HTTP_404');
    expect(error.message).toBe('Không tìm thấy dữ liệu.');
    expect(error.message).not.toMatch(/<|404|nginx|\/api\//);
    expect(describeError(error)).toBe('Không tìm thấy dữ liệu.');
  });

  it('JSON message là HTML lồng nhau vẫn bị chặn theo status', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => new Response(JSON.stringify({
      errorCode: 'HTTP_502', message: HTML_404,
    }), { status: 502 })));
    const error = await requestJson(identity, '/api/forms/tasks')
      .catch((e: unknown) => e) as FormApiError;
    expect(error.message).toBe('Máy chủ đang lỗi. Thử lại sau.');
    expect(error.message).not.toMatch(/<|502|nginx/);
  });

  it('message nghiệp vụ giữ nguyên, mã/UUID bị bóc', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => new Response(JSON.stringify({
      errorCode: 'TASK_NOT_FOUND',
      message: 'Việc 3f6b2c1e-1234-4abc-9def-0123456789ab không tồn tại.',
    }), { status: 404 })));
    const error = await requestJson(identity, '/api/forms/tasks')
      .catch((e: unknown) => e) as FormApiError;
    expect(error.errorCode).toBe('TASK_NOT_FOUND');
    expect(error.message).toBe('Việc … không tồn tại.');
  });
});
