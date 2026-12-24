import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import {
  evaluateElementConvention, type DsElementBox,
} from './uiGateElementSpec';

const builder = readFileSync('src/components/FormBuilder.tsx', 'utf8');
const mock = builder.slice(builder.indexOf('function CanvasMock'));
const css = readFileSync('src/styles.css', 'utf8');
const block = css.slice(css.indexOf('Element convention MockControl'));

const select = (over: Partial<DsElementBox>): DsElementBox => ({
  id: 'sel', kind: 'select', state: 'closed', width: 220, height: 32,
  parts: [
    { part: 'value', centerX: 90, centerY: 16, width: 160 },
    { part: 'suffix', centerX: 204, centerY: 16, width: 14,
      icon: 'chevronDown' },
  ],
  ...over,
});

/** Seeded quy chuẩn element: dương phải bắt, âm không báo oan. */
describe('element convention gate', () => {
  it('âm: select chuẩn suffix cuối phải, icon đóng đúng', () => {
    expect(evaluateElementConvention([select({})])).toEqual([]);
  });

  it('dương: mũi tên dropdown trái bị inline-anchor + slot-order', () => {
    const bad = select({ parts: [
      { part: 'suffix', centerX: 14, centerY: 16, width: 14,
        icon: 'chevronDown' },
      { part: 'value', centerX: 120, centerY: 16, width: 160 },
    ] });
    const rules = evaluateElementConvention([bad]).map((f) => f.rule);
    expect(rules).toContain('control-part-inline-anchor');
    expect(rules).toContain('slot-order-visual-dom');
  });

  it('dương: chevron sai hướng/trạng thái, rotation khi đóng', () => {
    const bad = select({ parts: [
      { part: 'value', centerX: 90, centerY: 16, width: 160 },
      { part: 'suffix', centerX: 204, centerY: 16, width: 14,
        icon: 'chevronRight', rotation: 90 },
    ] });
    expect(evaluateElementConvention([bad])
      .filter((f) => f.rule === 'icon-direction-state')).toHaveLength(2);
  });

  it('dương: hình nhảy qua trạng thái; âm: clear xuất hiện không nhảy', () => {
    const filled = select({ id: 'sel:filled', state: 'filled',
      height: 36, parts: [
        { part: 'value', centerX: 80, centerY: 18, width: 140 },
        { part: 'clear', centerX: 186, centerY: 18, width: 14 },
        { part: 'suffix', centerX: 204, centerY: 18, width: 14,
          icon: 'chevronDown' },
      ] });
    expect(evaluateElementConvention([select({ id: 'sel:closed' }), filled])
      .map((f) => f.rule)).toContain('state-geometry-stability');
    const stable = { ...filled, height: 32, parts: filled.parts.map(
      (p) => ({ ...p, centerY: 16 })) };
    expect(evaluateElementConvention([select({ id: 'sel:closed' }), stable]))
      .toEqual([]);
  });

  it('dương: mock thiếu suffix lệch runtime; âm: mock khớp runtime', () => {
    const runtime = select({});
    const mockBad = select({ id: 'mock1', mockOf: 'select', parts: [
      { part: 'value', centerX: 110, centerY: 16, width: 200 },
    ] });
    expect(evaluateElementConvention([runtime, mockBad])
      .map((f) => f.rule)).toContain('mock-runtime-parity');
    const mockOk = select({ id: 'mock2', mockOf: 'select' });
    expect(evaluateElementConvention([runtime, mockOk])).toEqual([]);
  });

  it('âm: prefix trái/search, back trước label không báo oan', () => {
    const text: DsElementBox = {
      id: 'q', kind: 'text', state: 'closed', width: 220, height: 32,
      parts: [
        { part: 'prefix', centerX: 16, centerY: 16, width: 14 },
        { part: 'value', centerX: 110, centerY: 16, width: 160 },
        { part: 'clear', centerX: 204, centerY: 16, width: 14 },
      ],
    };
    expect(evaluateElementConvention([text])).toEqual([]);
  });

  it('MockControl lớp chung gắn hook spec, cấm glyph mock', () => {
    expect(builder).toContain('function MockControl(');
    expect(builder).toContain('data-ds-mock-of={kind}');
    expect(builder).toContain('data-ds-part={part}');
    for (const glyph of ['◉', '○', '☑', '☐', '●', '⇪', '↗', '▣', '▥', '▤']) {
      expect(mock).not.toContain(glyph);
    }
    expect(mock).not.toContain('component.value ?? 40');
  });

  it('mock đủ part runtime: stepper/eye/upload/external/warning', () => {
    for (const action of ['chevronUp', 'eye', 'external',
      'calendar', 'chevronDown']) {
      expect(mock).toContain(`action="${action}"`);
    }
    expect(mock).toContain("'warning'");
    expect(mock).toContain("'upload'");
    expect(block).toContain('.builder-mock .mock-stepper{');
    expect(block).toContain('margin-inline-start:auto');
  });
});
