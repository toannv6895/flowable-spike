import { createElement } from 'react';
import { renderToString } from 'react-dom/server';
import { describe, expect, it } from 'vitest';
import { FormProblems } from './FormProblems';

describe('FormProblems structured UI (P2 V2)', () => {
  it('hiện message+suggestion, không lộ code/path/problemId trong text', () => {
    const html = renderToString(createElement(FormProblems, {
      problems: [{
        problemId: 'invalidComponent', code: 'invalidComponent',
        path: 'components[0].components[2]',
        message: 'Thành phần chưa hợp lệ.',
        description: '[invalidComponent] components[0] HTTP 400',
        suggestion: 'Mở thành phần được đánh dấu và sửa cấu hình.',
      }],
    }));
    const text = html.replace(/<[^>]+>/g, '');
    expect(text).toContain('Thành phần chưa hợp lệ.');
    expect(text).toContain('Mở thành phần được đánh dấu');
    expect(text).not.toContain('invalidComponent');
    expect(text).not.toContain('components[0]');
    expect(text).not.toContain('HTTP');
    // path chỉ ở data attribute cho điều hướng/test, không phải text.
    expect(html).toContain('data-problem-path="components[0].components[2]"');
  });
});
