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

  it('không lộ UUID thô', () => {
    expect(friendlyErrorText(
      'Scope 3f6b2c1e-1234-4abc-9def-0123456789ab không tồn tại.'))
      .toBe('Scope … không tồn tại.');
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
