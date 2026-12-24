import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import {
  ELEMENT_SPEC, EMPTY_STATE_SELECTORS, PANEL_FILL_SELECTORS,
  evaluateElementConvention, evaluateEmptyInGrid, evaluatePanelFill,
} from './uiGateLayoutRules';
import { P1_ELEMENT_CONVENTIONS } from './uiGateElementSpec';

const box = (x: number, y: number, width: number, height: number) =>
  ({ x, y, width, height });

describe('UI Gate layout rules (panel-fill / empty-in-grid / control-part)', () => {
  it('panel-fill âm: panel chạm đáy viewport', () => {
    expect(evaluatePanelFill([{
      selector: '.hub-list', kind: 'listview', top: 100, bottom: 884,
      height: 784, visible: true, contentBottom: 884, scrollable: true,
    }], 900)).toEqual([]);
  });

  it('panel-fill dương: panel dừng giữa màn, nội dung kề kéo dài', () => {
    const findings = evaluatePanelFill([{
      selector: '.hub-list', kind: 'listview', top: 100, bottom: 500,
      height: 400, visible: true, contentBottom: 880, scrollable: false,
    }], 900);
    expect(findings.map((f) => f.rule)).toContain('panel-fill-viewport');
  });

  it('empty-in-grid âm: empty duy nhất căn giữa container', () => {
    expect(evaluateEmptyInGrid([{
      selector: '.hub-empty-state', visible: true, soleContent: true,
      container: box(0, 0, 400, 600), empty: box(100, 220, 200, 160),
    }])).toEqual([]);
  });

  it('empty-in-grid dương: dính mép trên / tràn container', () => {
    const stuck = evaluateEmptyInGrid([{
      selector: '.hub-empty-state', visible: true, soleContent: true,
      container: box(0, 0, 400, 600), empty: box(100, 0, 200, 160),
    }]);
    expect(stuck.map((f) => f.rule)).toContain('empty-not-centered');
    const overflow = evaluateEmptyInGrid([{
      selector: '.mock-empty-data', visible: true, soleContent: true,
      container: box(0, 0, 300, 200), empty: box(0, 0, 340, 200),
    }]);
    expect(overflow.map((f) => f.rule)).toContain('empty-overflow');
  });

  it('empty kèm nội dung khác không ép căn giữa', () => {
    expect(evaluateEmptyInGrid([{
      selector: '.ant-empty', visible: true, soleContent: false,
      container: box(0, 0, 400, 600), empty: box(0, 0, 400, 120),
    }])).toEqual([]);
  });

  it('control-part P1: savedView clear neo end, smartInput suffix', () => {
    const bad = evaluateElementConvention([{
      id: 'sv', kind: 'savedView', state: 'closed',
      width: 320, height: 32,
      parts: [
        { part: 'clear', centerX: 20, centerY: 16, width: 14 },
        { part: 'value', centerX: 180, centerY: 16, width: 220 },
        {
          part: 'suffix', centerX: 300, centerY: 16, width: 14,
          icon: 'chevronRight',
        },
      ],
    }]);
    const rules = bad.map((f) => f.rule);
    expect(rules).toContain('control-part-inline-anchor');
    expect(rules).toContain('icon-direction-state');
    const ok = evaluateElementConvention([{
      id: 'si', kind: 'smartInput', state: 'closed',
      width: 260, height: 32,
      parts: [
        { part: 'value', centerX: 110, centerY: 16, width: 200 },
        { part: 'clear', centerX: 222, centerY: 16, width: 14 },
        { part: 'suffix', centerX: 244, centerY: 16, width: 14 },
      ],
    }]);
    expect(ok).toEqual([]);
  });

  it('convention P1: 16 type có spec slot + khai category/value/aria', () => {
    expect(P1_ELEMENT_CONVENTIONS).toHaveLength(16);
    for (const entry of P1_ELEMENT_CONVENTIONS) {
      expect(ELEMENT_SPEC[entry.type], entry.type).toBeDefined();
      expect(ELEMENT_SPEC[entry.type].slots.length).toBeGreaterThan(0);
      expect(entry.emptyState.length).toBeGreaterThan(0);
      expect(entry.aria.length).toBeGreaterThan(0);
      if (entry.category === 'display') {
        expect(entry.value, entry.type).toBe('none');
      } else {
        expect(entry.value, entry.type).not.toBe('none');
      }
    }
  });

  it('linter DOM tools khớp spec TS (không drift)', () => {
    const conventionJs = readFileSync(
      '../tools/ui-gate/element-convention-rule.js', 'utf8');
    for (const kind of Object.keys(ELEMENT_SPEC)) {
      expect(conventionJs, kind).toContain(kind);
    }
    const panelJs = readFileSync(
      '../tools/ui-gate/panel-fill-rule.js', 'utf8');
    for (const selector of PANEL_FILL_SELECTORS) {
      expect(panelJs, selector).toContain(selector);
    }
    const emptyJs = readFileSync(
      '../tools/ui-gate/empty-in-grid-rule.js', 'utf8');
    for (const selector of EMPTY_STATE_SELECTORS) {
      expect(emptyJs, selector).toContain(selector);
    }
  });

  it('CSS empty-state lớp chung căn giữa trong khung', () => {
    const css = readFileSync('src/styles.css', 'utf8');
    const block = css.slice(css.indexOf(
      '.empty-state,.hub-empty-state,.work-empty-state'));
    expect(block).toContain('align-items:center');
    expect(block).toContain('justify-content:center');
    expect(css).toContain('.mock-empty-data{display:flex;'
      + 'flex-direction:column;align-items:center;justify-content:center');
  });
});
