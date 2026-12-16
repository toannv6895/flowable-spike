import { describe, expect, it } from 'vitest';
import { highlightXml } from './modelingShared';

describe('highlightXml', () => {
  it('tô tag/attr/value và escape HTML', () => {
    const html = highlightXml('<userTask id="a" name="x &amp; y"/>');
    expect(html).toContain('xml-tag');
    expect(html).toContain('xml-attr');
    expect(html).toContain('xml-value');
    expect(html).not.toContain('<userTask');
  });
  it('comment giữ nguyên dạng span', () => {
    expect(highlightXml('<!-- hi -->')).toContain('xml-comment');
  });
});
