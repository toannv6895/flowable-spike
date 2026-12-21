import { describe, expect, it } from 'vitest';
import { describeError, FormApiError } from './api';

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
