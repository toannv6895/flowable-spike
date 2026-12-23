import { describe, expect, it } from 'vitest';
import { errorDetail, friendlyError, friendlyErrorText } from './errorText';
import {
  editorVersion, publishEditorVersion, subscribeEditorVersion,
} from './editorVersion';

describe('friendlyErrorText', () => {
  it('bỏ errorCode + HTTP status, giữ message', () => {
    expect(friendlyErrorText(
      'DESIGN_MODEL_IN_USE (HTTP 409): Model đang được tham chiếu.'))
      .toBe('Model đang được tham chiếu.');
    expect(friendlyErrorText('Deploy thất bại: VALIDATION (HTTP 400): Thiếu key.'))
      .toBe('Deploy thất bại: Thiếu key.');
    expect(friendlyErrorText('DESIGN_MODEL_IN_USE: Đang dùng.'))
      .toBe('Đang dùng.');
  });

  it('bỏ (404)/(HTTP 403) đứng một mình, không đụng nhãn thường', () => {
    expect(friendlyErrorText(
      "Chưa có definition BPMN 'x' trên server (404) — Save để tạo mới."))
      .toBe("Chưa có definition BPMN 'x' trên server — Save để tạo mới.");
    expect(friendlyErrorText('Validate không đạt (HTTP 422).'))
      .toBe('Validate không đạt.');
    expect(friendlyErrorText('Xung đột khi lưu (VERSION_CONFLICT): bản mới hơn.'))
      .toBe('Xung đột khi lưu: bản mới hơn.');
    expect(friendlyErrorText('Validate thất bại: thiếu outcome.'))
      .toBe('Validate thất bại: thiếu outcome.');
  });

  it('start process lỗi engine thành câu tiếng người (wave1b ui-1)', () => {
    const toast = friendlyErrorText(
      "Process start failed for 'customerOnboarding': No catching "
      + "boundary event found for error with errorCode '', neither "
      + 'in same process nor in parent process');
    expect(toast).toBe('Chưa bắt đầu được — kiểm tra mô hình có '
      + 'vấn đề gì không rồi thử lại.');
    expect(toast).not.toMatch(/boundary|errorCode|customerOnboarding/);
  });

  it('không lộ unknown type moddle thô (ui-2)', () => {
    expect(friendlyErrorText('unknown type <sr:Service>'))
      .not.toContain('sr:Service');
    expect(friendlyError(new Error('unknown type <flowable:Field>')))
      .not.toContain('unknown type');
  });

  it('không lộ UUID thô', () => {
    expect(friendlyErrorText(
      'Scope 3f6b2c1e-1234-4abc-9def-0123456789ab không tồn tại.'))
      .toBe('Scope … không tồn tại.');
  });

  it('vị trí XML parser 0-based hiện thành 1-based', () => {
    expect(friendlyErrorText(
      'unparsable content nested error line: 0 column: 0'))
      .toContain('dòng 1, cột 1');
  });

  it('backend down: không lộ NETWORK_ERROR/HTTP 0/tên công nghệ/cổng', () => {
    const toast = friendlyErrorText(
      'NETWORK_ERROR (HTTP 0): Cannot connect to the backend. '
      + 'Check the Spring Boot app on port 8080.');
    expect(toast).toBe(
      'Không kết nối được máy chủ. Kiểm tra kết nối rồi thử lại.');
    expect(toast).not.toMatch(/NETWORK_ERROR|HTTP|Spring|8080|backend/);
    expect(friendlyError(Object.assign(
      new Error('Cannot connect to the backend.'), {
        errorCode: 'NETWORK_ERROR', status: 0,
      }))).toBe('Không kết nối được máy chủ. Kiểm tra kết nối rồi thử lại.');
    // Qua proxy khi máy chủ tắt: 500 + statusText trần cũng phải sạch.
    expect(friendlyErrorText('HTTP_500 (HTTP 500): Internal Server Error'))
      .not.toMatch(/Internal|HTTP|500/);
  });

  it('JSON dump timestamp/status/path không lộ ra UI', () => {
    const toast = friendlyErrorText(JSON.stringify({
      timestamp: '2026-12-19T00:00:00Z', status: 500,
      error: 'Internal Server Error',
      path: '/api/design/governance/apps/loanApp/models/action/x/revisions',
    }));
    expect(toast).toBe('Máy chủ đang lỗi. Thử lại sau.');
    expect(toast).not.toMatch(/500|Internal|\/api\/|timestamp/);
  });

  it('mã lỗi sau tiền tố câu (list cũ) không lộ ra UI', () => {
    // Regression wave1: InlineError ghép "Danh sách có thể đã cũ. "
    // + describeError(...) nên mã không còn ở đầu chuỗi.
    const stale = friendlyErrorText(
      'Danh sách có thể đã cũ. NETWORK_ERROR (HTTP 0): '
      + 'Không kết nối được máy chủ. Kiểm tra kết nối rồi thử lại.');
    expect(stale).toBe('Danh sách có thể đã cũ. '
      + 'Không kết nối được máy chủ. Kiểm tra kết nối rồi thử lại.');
    expect(stale).not.toMatch(/NETWORK_ERROR|HTTP/);
    expect(friendlyErrorText(
      'Danh sách có thể đã cũ. NETWORK_ERROR: '
      + 'Không kết nối được máy chủ.'))
      .not.toMatch(/NETWORK_ERROR/);
  });

  it('chuỗi chỉ còn mã kỹ thuật thì dùng câu chung', () => {
    expect(friendlyErrorText('(HTTP 500)')).toBe('Có lỗi xảy ra. Thử lại sau.');
  });
});

describe('friendlyError / errorDetail', () => {
  const apiError = Object.assign(new Error('Không có quyền deploy.'), {
    errorCode: 'FORBIDDEN', status: 403,
  });

  it('message thân thiện không chứa code/status, detail giữ đủ', () => {
    expect(friendlyError(apiError)).toBe('Không có quyền deploy.');
    expect(errorDetail(apiError))
      .toBe('FORBIDDEN · HTTP 403 · Không có quyền deploy.');
  });

  it('5xx không lộ message nội bộ của server', () => {
    expect(friendlyError(Object.assign(new Error('boom stack'), {
      errorCode: 'INTERNAL', status: 500,
    }))).toBe('Máy chủ đang lỗi. Thử lại sau.');
  });

  it('409 tiếng Anh của server không lọt vào locale VI (ui-1)', () => {
    expect(friendlyError(Object.assign(
      new Error('This task was just changed by someone else; '
        + 'reload and try again'),
      { errorCode: 'WORK_TASK_CONFLICT', status: 409 })))
      .toBe('Xung đột với dữ liệu hiện tại. Tải lại rồi thử lại.');
  });

  it('message rỗng/mã thô thì fallback theo status', () => {
    expect(friendlyError(Object.assign(new Error(''), { status: 404 })))
      .toBe('Không tìm thấy dữ liệu.');
    expect(friendlyError(new Error('INTERNAL_ERROR'), 'Thử lại.'))
      .toBe('Thử lại.');
  });
});

describe('editorVersion registry', () => {
  it('publish/subscribe/clear theo tab, version definition là nguồn duy nhất', () => {
    const seen: (number | null)[] = [];
    const off = subscribeEditorVersion(
      () => seen.push(editorVersion('template/a')));
    try {
      publishEditorVersion('template/a', 1);
      publishEditorVersion('template/a', 1);
      publishEditorVersion('template/a', 2);
      publishEditorVersion('template/a', null);
      expect(seen).toEqual([1, 2, null]);
      expect(editorVersion('template/a')).toBeNull();
      expect(editorVersion('query/b')).toBeNull();
    } finally {
      off();
      publishEditorVersion('template/a', null);
    }
  });
});

describe('cmmn deploy toast (ui-2)', () => {
  it('deploy blocked không lộ key/biểu thức/vị trí, tiếng Việt sạch', () => {
    const toast = friendlyErrorText(
      "Deploy blocked for 'armyCmmnQaUiR21': the model has validation "
      + "errors: Sentry condition '${approved &&}' is not a valid "
      + 'expression: syntax error at position 12');
    expect(toast).not.toContain('armyCmmnQaUiR21');
    expect(toast).not.toContain('approved');
    expect(toast).not.toContain('position');
    expect(toast).toContain('Chưa triển khai được');
  });
});

describe('wave1 new-vote ui-1', () => {
  it('backend definition-miss không hiện tiếng Anh thô', () => {
    const out = friendlyErrorText(
      "No cmmn definition 'armyCmmnUiCase' in this tenant");
    expect(out).not.toContain('armyCmmnUiCase');
    expect(out).not.toContain('tenant');
  });
});

describe('wave1 regression locale (outsider form + case permission)', () => {
  it('câu tiếng Anh của server hiện tiếng Việt ở locale VI', () => {
    expect(friendlyErrorText('You are not involved in this task'))
      .toBe('Bạn không tham gia task này.');
    expect(friendlyErrorText(
      'FORBIDDEN (HTTP 403): You are not involved in this task'))
      .toBe('Bạn không tham gia task này.');
    expect(friendlyErrorText(
      'You do not have permission for this action. '
      + 'Ask an administrator to grant access.'))
      .toBe('Không có quyền thực hiện thao tác này. '
        + 'Liên hệ quản trị viên để được cấp quyền.');
    expect(friendlyError(Object.assign(
      new Error('You are not involved in this task'),
      { errorCode: 'FORBIDDEN', status: 403 })))
      .toBe('Bạn không tham gia task này.');
  });
});

describe('wave1b hub-audit dev round 2 locale (ui-4/adv-7)', () => {
  it('errorCode Hub map sang text VI, không lộ mã/EN thô', () => {
    const suspended = Object.assign(
      new Error('Process instance is suspended; activate it '
        + 'before changing variables'),
      { errorCode: 'HUB_INSTANCE_SUSPENDED', status: 400 });
    expect(friendlyError(suspended)).toBe(
      'Phiên chạy đang tạm dừng; kích hoạt lại trước khi sửa biến.');
    const conflict = Object.assign(
      new Error('Variable was changed by someone else; reload '
        + 'the instance and try again'),
      { errorCode: 'HUB_VARIABLE_CONFLICT', status: 409 });
    expect(friendlyError(conflict)).toContain('tải lại');
    expect(friendlyError(conflict)).not.toContain('HUB_');
  });
  it('câu EN server không errorCode vẫn dịch', () => {
    expect(friendlyErrorText(
      'Process instance is suspended; activate it before '
      + 'changing variables')).toContain('tạm dừng');
    expect(friendlyErrorText(
      'The operation is not allowed in the current state'))
      .toContain('trạng thái hiện tại');
    expect(friendlyErrorText('Audit index is not available'))
      .toContain('đang tắt');
    expect(friendlyErrorText('from must not be after to'))
      .toContain('Ngày bắt đầu');
  });
});

describe('friendlyErrorText — HTML proxy (F5-D)', () => {
  const HTML_404 = '<!DOCTYPE html><html lang="en"><head>'
    + '<title>404 Not Found</title></head><body>'
    + '<h1>Not Found</h1><p>The requested URL /api/design/models '
    + 'was not found on this server.</p><hr><address>nginx</address>'
    + '</body></html>';

  it('HTML nguyên khối không lên UI; có status thì câu theo loại lỗi', () => {
    expect(friendlyErrorText(HTML_404, 404))
      .toBe('Không tìm thấy dữ liệu.');
    expect(friendlyErrorText(HTML_404))
      .toBe('Có lỗi xảy ra. Thử lại sau.');
    expect(friendlyErrorText(HTML_404, 404))
      .not.toMatch(/<|404|nginx|\/api\//);
  });

  it('friendlyError mang status: HTML 404 thành câu không tìm thấy', () => {
    const error = Object.assign(new Error(HTML_404), {
      errorCode: 'HTTP_404', status: 404,
    });
    expect(friendlyError(error)).toBe('Không tìm thấy dữ liệu.');
  });

  it('thẻ inline trong message nghiệp vụ bị strip, giữ nội dung', () => {
    expect(friendlyErrorText(
      'Model <b>đang được tham chiếu</b> bởi app khác.'))
      .toBe('Model đang được tham chiếu bởi app khác.');
  });
});
