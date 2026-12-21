import { describe, expect, it } from 'vitest';
import { breadcrumbSegments, showBreadcrumb } from './breadcrumb';

describe('breadcrumbSegments', () => {
  it('bỏ segment rỗng/trắng (model mở ngoài workspace/app)', () => {
    const segments = breadcrumbSegments([
      { key: 'home', label: 'Trang chủ' },
      { key: 'workspace', label: '' },
      { key: 'app', label: '  ' },
    ]);
    expect(segments).toEqual([{ key: 'home', label: 'Trang chủ' }]);
    expect(showBreadcrumb(segments)).toBe(false);
  });

  it('giữ đủ cấp có nhãn và hiện trail từ hai cấp', () => {
    const segments = [
      { key: 'home', label: 'Trang chủ' },
      { key: 'workspace', label: 'Kho' },
      { key: 'app', label: 'Ứng dụng' },
    ];
    expect(breadcrumbSegments(segments)).toHaveLength(3);
    expect(showBreadcrumb(segments)).toBe(true);
  });
});
