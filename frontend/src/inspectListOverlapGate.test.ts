import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import { evaluateListOverlap } from './uiGateListOverlap';

const css = readFileSync('src/styles.css', 'utf8');
const block = css.slice(css.indexOf('List item overlap 2026-12-24'));

/** Regression: list phiên Inspect chồng chéo items (flex ép hàng co). */
describe('list item overlap gate', () => {
  it('seeded dương: hàng sau top nằm trong hàng trước thì bị bắt', () => {
    const findings = evaluateListOverlap([
      { selector: '.inspect-list > *', top: 100, bottom: 164, visible: true },
      { selector: '.inspect-list > *', top: 136, bottom: 200, visible: true },
    ]);
    expect(findings.map((f) => f.rule)).toContain('list-item-overlap');
  });

  it('seeded dương: nội dung cao hơn hộp hàng (bị ép co) thì bị bắt', () => {
    const findings = evaluateListOverlap([
      { selector: '.inspect-list > *', top: 100, bottom: 132, visible: true, scrollHeight: 64, clientHeight: 32 },
    ]);
    expect(findings.map((f) => f.rule)).toContain('list-item-content-overflow');
  });

  it('seeded âm: hàng nối tiếp có gap, nội dung vừa hộp thì qua', () => {
    const findings = evaluateListOverlap([
      { selector: '.inspect-list > *', top: 100, bottom: 164, visible: true, scrollHeight: 64, clientHeight: 64 },
      { selector: '.inspect-list > *', top: 168, bottom: 232, visible: true, scrollHeight: 64, clientHeight: 64 },
      { selector: '.inspect-list > *', top: 236, bottom: 300, visible: false },
    ]);
    expect(findings).toHaveLength(0);
  });

  it('CSS lớp chung: con list cột không bị flex ép co', () => {
    expect(block).toContain('.inspect-list>*,.hub-list>*,.audit-list>*');
    expect(block).toContain('flex:0 0 auto');
    expect(block).toContain('.inspect-row-name{overflow:hidden');
    expect(block).toContain('.inspect-row-sub{overflow:hidden;text-overflow:ellipsis;white-space:nowrap');
  });
});
