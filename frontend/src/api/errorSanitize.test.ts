import {
  afterEach, beforeEach, describe, expect, it, vi,
} from 'vitest';
import { setLocale } from '../i18n';
import { api } from './client';
import { designApi } from './design';
import {
  apiErrorFallback, errorDetailForConsole, sanitizeApiErrorMessage,
  sanitizeErrorForUi,
} from './errorSanitize';
import { ApiError } from './types';

// F5-B regression: banner Design home từng phơi nguyên HTML + mã
// 404 thô khi backend vắng. Mọi ca dưới đây phải ra câu tiếng
// Việt thân thiện, không HTML/errorCode/HTTP status/UUID.

const identity = { tenant: 'default', user: 'olivia', groups: '' };
const UUID = '3f6b2c1e-1234-4abc-9def-0123456789ab';
const HTML_404 = '<!DOCTYPE html><html lang="en"><head>'
  + '<title>404 Not Found</title></head><body>'
  + '<h1>Not Found</h1><p>The requested URL /api/design/models '
  + 'was not found on this server.</p><hr><address>nginx</address>'
  + '</body></html>';

beforeEach(() => {
  setLocale('vi');
  vi.spyOn(console, 'debug').mockImplementation(() => {});
});
afterEach(() => vi.restoreAllMocks());

describe('sanitizeApiErrorMessage — HTML', () => {
  it('HTML 404 nguyên khối thành câu không tìm thấy, không lộ thẻ/mã/path', () => {
    const out = sanitizeApiErrorMessage(HTML_404, 404);
    expect(out).toBe('Không tìm thấy dữ liệu.');
    expect(out).not.toMatch(/<|404|nginx|\/api\//);
  });

  it('HTML 502/500 thành câu máy chủ lỗi; HTML không status thành câu chung', () => {
    expect(sanitizeApiErrorMessage(
      '<html><body><h1>502 Bad Gateway</h1></body></html>', 502))
      .toBe('Máy chủ đang lỗi. Thử lại sau.');
    expect(sanitizeApiErrorMessage(HTML_404))
      .toBe('Có lỗi xảy ra. Thử lại sau.');
  });

  it('thẻ inline trong message nghiệp vụ bị strip, giữ nội dung', () => {
    expect(sanitizeApiErrorMessage(
      'Model <b>đang được tham chiếu</b> bởi app khác.', 409))
      .toBe('Model đang được tham chiếu bởi app khác.');
  });
});

describe('sanitizeApiErrorMessage — JSON error code', () => {
  it('JSON dump timestamp/status/path không lộ, câu theo status', () => {
    const out = sanitizeApiErrorMessage(JSON.stringify({
      timestamp: '2026-12-23T00:00:00Z', status: 404,
      error: 'Not Found', path: '/api/design/models',
    }), 404);
    expect(out).toBe('Không tìm thấy dữ liệu.');
    expect(out).not.toMatch(/404|Not Found|\/api\/|timestamp/);
  });

  it('JSON có errorCode + message: giữ message, bỏ code/UUID/HTTP', () => {
    const out = sanitizeApiErrorMessage(JSON.stringify({
      errorCode: 'DESIGN_MODEL_NOT_FOUND',
      message: `Model ${UUID} không tồn tại (HTTP 404).`,
      status: 404,
    }), 404);
    expect(out).toBe('Model … không tồn tại.');
    expect(out).not.toMatch(/DESIGN_|404|3f6b2c1e/);
  });

  it('message JSON là HTML lồng nhau vẫn bị chặn theo status', () => {
    expect(sanitizeApiErrorMessage(JSON.stringify({
      errorCode: 'HTTP_404', message: HTML_404, status: 404,
    }), 404)).toBe('Không tìm thấy dữ liệu.');
  });
});

describe('sanitizeApiErrorMessage — UUID/mã/status trong text', () => {
  it('UUID trong message thành …, mã lỗi và (HTTP …) bị bỏ', () => {
    expect(sanitizeApiErrorMessage(
      `DESIGN_MODEL_IN_USE (HTTP 409): Scope ${UUID} đang được dùng.`, 409))
      .toBe('Scope … đang được dùng.');
    expect(sanitizeApiErrorMessage(
      `Bản ghi ${UUID} đã bị xoá.`, 404)).toBe('Bản ghi … đã bị xoá.');
  });

  it('chuỗi chỉ còn mã kỹ thuật/statusText trần thành câu theo loại lỗi', () => {
    expect(sanitizeApiErrorMessage('HTTP_404', 404))
      .toBe('Không tìm thấy dữ liệu.');
    expect(sanitizeApiErrorMessage('Not Found', 404))
      .toBe('Không tìm thấy dữ liệu.');
    expect(sanitizeApiErrorMessage('Internal Server Error', 500))
      .toBe('Máy chủ đang lỗi. Thử lại sau.');
    expect(sanitizeApiErrorMessage('', 403))
      .toBe(apiErrorFallback(403));
  });

  it('message nghiệp vụ tiếng Việt và nhãn thường được giữ nguyên', () => {
    expect(sanitizeApiErrorMessage('Thiếu key của model.', 422))
      .toBe('Thiếu key của model.');
    expect(sanitizeApiErrorMessage('SLA: thiếu lịch nghỉ.', 422))
      .toBe('SLA: thiếu lịch nghỉ.');
  });
});

describe('sanitizeErrorForUi — theo loại lỗi', () => {
  it('mạng: status 0 / NETWORK_ERROR / Failed to fetch', () => {
    const network = 'Không kết nối được máy chủ. '
      + 'Kiểm tra kết nối rồi thử lại.';
    expect(sanitizeErrorForUi(new ApiError('NETWORK_ERROR', 'x', 0)))
      .toBe(network);
    expect(sanitizeErrorForUi(new TypeError('Failed to fetch')))
      .toBe(network);
    expect(apiErrorFallback(0)).toBe(network);
  });

  it('403 tiếng Anh của server thành câu quyền tiếng Việt; 403 VI giữ nguyên', () => {
    expect(sanitizeErrorForUi(Object.assign(
      new Error('no deploy permission'),
      { errorCode: 'FORBIDDEN', status: 403 })))
      .toContain('Không có quyền');
    expect(sanitizeErrorForUi(new ApiError(
      'FORBIDDEN', 'Không có quyền deploy.', 403)))
      .toBe('Không có quyền deploy.');
  });

  it('5xx không lộ message nội bộ; detail kỹ thuật chỉ ở console helper', () => {
    const error = Object.assign(new Error(`boom ${UUID} stack`), {
      errorCode: 'INTERNAL', status: 500,
    });
    expect(sanitizeErrorForUi(error)).toBe('Máy chủ đang lỗi. Thử lại sau.');
    expect(errorDetailForConsole(error)).toContain('INTERNAL');
    expect(errorDetailForConsole(error)).toContain('HTTP 500');
  });

  it('lỗi HTML 404 dạng FormApiError (đường Design home) sạch', () => {
    const error = Object.assign(new Error(HTML_404), {
      errorCode: 'HTTP_404', status: 404,
    });
    expect(sanitizeErrorForUi(error)).toBe('Không tìm thấy dữ liệu.');
  });
});

describe('integration — api client khi backend vắng', () => {
  it('listDefinitions nhận HTML 404: ApiError message sạch, status/code giữ', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => new Response(HTML_404, {
      status: 404, headers: { 'Content-Type': 'text/html' },
    })));
    const error = await api.listDefinitions(identity)
      .catch((e: unknown) => e) as ApiError;
    expect(error).toBeInstanceOf(ApiError);
    expect(error.status).toBe(404);
    expect(error.errorCode).toBe('HTTP_404');
    expect(error.message).toBe('Không tìm thấy dữ liệu.');
    expect(error.message).not.toMatch(/<|404|nginx/);
  });

  it('JSON errorCode + UUID: message sạch, errorCode giữ cho logic', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => new Response(JSON.stringify({
      errorCode: 'SERVICE_NOT_FOUND',
      message: `Service ${UUID} không tồn tại.`,
    }), { status: 404 })));
    const error = await api.listDefinitions(identity)
      .catch((e: unknown) => e) as ApiError;
    expect(error.errorCode).toBe('SERVICE_NOT_FOUND');
    expect(error.message).toBe('Service … không tồn tại.');
  });

  it('exportAppPackage nhận HTML 404: FormApiError message sạch', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => new Response(HTML_404, {
      status: 404, headers: { 'Content-Type': 'text/html' },
    })));
    await expect(designApi.exportAppPackage(identity, 'loanApp', 'default'))
      .rejects.toMatchObject({
        status: 404, message: 'Không tìm thấy dữ liệu.',
      });
  });
});
