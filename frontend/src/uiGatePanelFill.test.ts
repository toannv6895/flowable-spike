import { readFileSync } from 'node:fs';
import { createRequire } from 'node:module';
import { describe, expect, it } from 'vitest';
import {
  PANEL_FILL_DECLARATION_ATTRIBUTES, PANEL_FILL_SELECTORS,
  PANEL_FILL_THRESHOLDS, evaluateDeadAreaBudget,
  evaluateEmptyInFillRegion, evaluateFooterAnchor, evaluatePanelFill,
  evaluatePanelInlineDeadGap, evaluatePanelLayout,
  evaluateScrollRegionOwnership,
  type PanelFillCandidate, type PanelLayoutCandidate,
} from './uiGatePanelFill';

const VH = 900;
// Đáy kỳ vọng mặc định = 900 - 16 (inset shell) = 884.
const panel = (
  overrides: Partial<PanelFillCandidate> = {},
): PanelFillCandidate => ({
  selector: '.panel', kind: 'panel', top: 72, bottom: 884, height: 812,
  visible: true, contentBottom: 884, scrollable: true,
  x: 272, width: 400, ...overrides,
});
const card = (
  overrides: Partial<PanelFillCandidate> = {},
): PanelFillCandidate => panel({
  selector: '.card', kind: 'card', top: 100, bottom: 400, height: 300,
  contentBottom: 400, scrollable: false, fillExpected: false,
  ...overrides,
});
const rules = (findings: { rule: string }[]) =>
  findings.map((f) => f.rule);

describe('panel-fill-viewport: lệch >8 finding, trống >48 lỗi cứng', () => {
  it('âm: chạm đáy kỳ vọng 884, full-bleed 900, inset 24 (876)', () => {
    expect(evaluatePanelFill([panel()], VH)).toEqual([]);
    expect(evaluatePanelFill([panel({ bottom: 900 })], VH)).toEqual([]);
    expect(evaluatePanelFill([panel({ bottom: 876 })], VH)).toEqual([]);
  });

  it('biên: lệch đúng 8px qua, 9px warning', () => {
    expect(evaluatePanelFill([panel({ bottom: 876 })], VH)).toEqual([]);
    const findings = evaluatePanelFill([panel({ bottom: 875 })], VH);
    expect(rules(findings)).toEqual(['panel-fill-viewport']);
    expect(findings[0].severity).toBe('warning');
  });

  it('biên lỗi cứng: trống đúng 48px warning, 49px error', () => {
    const at48 = evaluatePanelFill([panel({ bottom: 852 })], VH);
    expect(at48[0].severity).toBe('warning');
    const at49 = evaluatePanelFill([panel({ bottom: 851 })], VH);
    expect(at49[0].severity).toBe('error');
  });

  it('dương: panel dừng giữa màn khi nội dung kề kéo dài', () => {
    const findings = evaluatePanelFill([
      panel({ bottom: 500, height: 428, contentBottom: 1500 }),
    ], VH);
    expect(rules(findings)).toEqual(['panel-fill-viewport']);
    expect(findings[0].severity).toBe('error');
    expect(findings[0].bbox).toEqual({ x: 272, y: 72, w: 400, h: 428 });
  });

  it('âm: trang ngắn, panel không cuộn, nội dung không kéo dài', () => {
    expect(evaluatePanelFill([
      panel({
        top: 160, bottom: 420, height: 260,
        contentBottom: 440, scrollable: false,
      }),
    ], VH)).toEqual([]);
  });

  it('khai báo fill thì trang ngắn vẫn bị xét', () => {
    const findings = evaluatePanelFill([
      panel({
        top: 160, bottom: 420, height: 260, contentBottom: 440,
        scrollable: false, fillExpected: true,
      }),
    ], VH);
    expect(rules(findings)).toEqual(['panel-fill-viewport']);
    expect(findings[0].severity).toBe('error');
  });

  it('card auto-height khai báo được miễn; panel khai auto-height thì không', () => {
    expect(evaluatePanelFill([
      card({ fillExpected: true, autoHeightDeclared: true }),
    ], VH)).toEqual([]);
    const undeclared = evaluatePanelFill([
      card({ fillExpected: true }),
    ], VH);
    expect(rules(undeclared)).toEqual(['panel-fill-viewport']);
    const panelAuto = evaluatePanelFill([
      panel({ bottom: 500, height: 428, autoHeightDeclared: true }),
    ], VH);
    expect(rules(panelAuto)).toEqual(['panel-fill-viewport']);
  });

  it('siblingBottom là đường đáy hàng khi đo được', () => {
    const findings = evaluatePanelFill([
      panel({ bottom: 860, height: 788, siblingBottom: 884 }),
    ], VH);
    expect(rules(findings)).toEqual(['panel-fill-viewport']);
    expect(findings[0].severity).toBe('warning');
    expect(findings[0].measured).toContain('lệch đáy kỳ vọng 24px');
  });
});

describe('panel-bottom-asymmetry: panel kề >8, card cùng hàng >2', () => {
  it('âm: hai panel cùng đáy 884; panel kéo qua đáy hàng coi như chạm', () => {
    expect(evaluatePanelFill([
      panel({ selector: '.a' }),
      panel({ selector: '.b', bottom: 1186, height: 1114 }),
    ], VH)).toEqual([]);
  });

  it('biên panel: lệch 8 qua, 9 warning, >48 error', () => {
    const at8 = evaluatePanelFill([
      panel({ selector: '.a', bottom: 876, height: 804 }),
      panel({ selector: '.b' }),
    ], VH);
    expect(rules(at8)).not.toContain('panel-bottom-asymmetry');
    const at9 = evaluatePanelFill([
      panel({ selector: '.a', bottom: 875, height: 803 }),
      panel({ selector: '.b' }),
    ], VH);
    const asym9 = at9.filter((f) => f.rule === 'panel-bottom-asymmetry');
    expect(asym9).toHaveLength(1);
    expect(asym9[0].severity).toBe('warning');
    const big = evaluatePanelFill([
      panel({ selector: '.a', bottom: 700, height: 628 }),
      panel({ selector: '.b' }),
    ], VH);
    const asymBig = big.filter(
      (f) => f.rule === 'panel-bottom-asymmetry');
    expect(asymBig).toHaveLength(1);
    expect(asymBig[0].severity).toBe('error');
  });

  it('hàng panel chưa fill: chỉ panel-fill, không cộng asymmetry', () => {
    const findings = evaluatePanelFill([
      panel({ selector: '.a', bottom: 700, height: 628, contentBottom: 1500 }),
      panel({ selector: '.b', bottom: 790, height: 718, contentBottom: 1500 }),
    ], VH);
    expect(rules(findings)).toEqual([
      'panel-fill-viewport', 'panel-fill-viewport',
    ]);
  });

  it('biên card cùng hàng: lệch 2 qua, 3 warning dù không chạm viewport', () => {
    expect(evaluatePanelFill([
      card({ selector: '.c1', bottom: 400 }),
      card({ selector: '.c2', bottom: 402, height: 302 }),
    ], VH)).toEqual([]);
    const findings = evaluatePanelFill([
      card({ selector: '.c1', bottom: 400 }),
      card({ selector: '.c2', bottom: 403, height: 303 }),
    ], VH);
    expect(rules(findings)).toEqual(['panel-bottom-asymmetry']);
    expect(findings[0].severity).toBe('warning');
  });

  it('card auto-height khai báo không bị asymmetry; khác rowId không so', () => {
    expect(evaluatePanelFill([
      card({ selector: '.c1', bottom: 400, autoHeightDeclared: true }),
      card({ selector: '.c2', bottom: 460, height: 360 }),
    ], VH)).toEqual([]);
    expect(evaluatePanelFill([
      card({ selector: '.c1', bottom: 400, rowId: 'r1' }),
      card({ selector: '.c2', bottom: 460, height: 360, rowId: 'r2' }),
    ], VH)).toEqual([]);
  });
});

describe('panel-inline-dead-gap: gap ngang > gutter + 8', () => {
  const inColumn = (overrides: Partial<PanelFillCandidate> = {}) =>
    panel({ columnLeft: 256, columnRight: 688, gutterPx: 16, ...overrides });

  it('âm: gap đúng gutter 16 và biên gutter+8=24', () => {
    expect(evaluatePanelInlineDeadGap([inColumn()])).toEqual([]);
    expect(evaluatePanelInlineDeadGap([
      inColumn({ x: 280, width: 384 }),
    ])).toEqual([]);
  });

  it('dương: gap 25 warning, gap vượt gutter+48 error', () => {
    const warn = evaluatePanelInlineDeadGap([
      inColumn({ x: 281, width: 383 }),
    ]);
    expect(rules(warn)).toEqual(['panel-inline-dead-gap']);
    expect(warn[0].severity).toBe('warning');
    const err = evaluatePanelInlineDeadGap([
      inColumn({ x: 340, width: 300 }),
    ]);
    expect(err[0].severity).toBe('error');
  });

  it('âm: không đo được biên cột hoặc auto-width khai báo thì bỏ qua', () => {
    expect(evaluatePanelInlineDeadGap([panel()])).toEqual([]);
    expect(evaluatePanelInlineDeadGap([
      inColumn({ x: 340, width: 300, autoWidthDeclared: true }),
    ])).toEqual([]);
  });
});

describe('scroll-region-ownership', () => {
  const base = {
    selector: '.panel', visible: true, contentOverflows: true,
  };

  it('âm: một vùng cuộn chính, toolbar/header/pager ngoài vùng cuộn', () => {
    expect(evaluateScrollRegionOwnership([{
      ...base,
      regions: [
        { selector: '.list', kind: 'main', scrollable: true },
        { selector: '.toolbar', kind: 'toolbar', scrollable: false },
        { selector: '.pager', kind: 'pager', scrollable: false },
      ],
    }])).toEqual([]);
  });

  it('âm: vùng cuộn lồng đã khai báo; không tràn thì không cần vùng cuộn', () => {
    expect(evaluateScrollRegionOwnership([{
      ...base,
      regions: [
        { selector: '.list', kind: 'main', scrollable: true },
        {
          selector: '.table-body', kind: 'nested', scrollable: true,
          declaredNested: true,
        },
      ],
    }])).toEqual([]);
    expect(evaluateScrollRegionOwnership([{
      selector: '.panel', visible: true, contentOverflows: false,
      regions: [],
    }])).toEqual([]);
  });

  it('dương: hai vùng cuộn chưa khai báo lồng', () => {
    const findings = evaluateScrollRegionOwnership([{
      ...base,
      regions: [
        { selector: '.list', kind: 'main', scrollable: true },
        { selector: '.detail', kind: 'nested', scrollable: true },
      ],
    }]);
    expect(rules(findings)).toEqual(['scroll-region-ownership']);
    expect(findings[0].severity).toBe('error');
  });

  it('dương: nội dung tràn nhưng không có vùng cuộn chính', () => {
    const findings = evaluateScrollRegionOwnership([{
      ...base, regions: [],
    }]);
    expect(rules(findings)).toEqual(['scroll-region-ownership']);
  });

  it('dương: toolbar/pager cuộn theo; khai báo scroll-away được miễn', () => {
    const findings = evaluateScrollRegionOwnership([{
      ...base,
      regions: [
        { selector: '.list', kind: 'main', scrollable: true },
        {
          selector: '.toolbar', kind: 'toolbar', scrollable: false,
          insideMainScroll: true,
        },
        {
          selector: '.pager', kind: 'pager', scrollable: false,
          insideMainScroll: true,
        },
      ],
    }]);
    expect(findings).toHaveLength(2);
    expect(evaluateScrollRegionOwnership([{
      ...base,
      regions: [
        { selector: '.list', kind: 'main', scrollable: true },
        {
          selector: '.header', kind: 'header', scrollable: false,
          insideMainScroll: true, declaredScrollAway: true,
        },
      ],
    }])).toEqual([]);
  });
});

describe('empty-in-fill-region', () => {
  const region = { x: 256, y: 72, width: 400, height: 812 };
  const centered = { x: 356, y: 398, width: 200, height: 160 };

  it('âm: empty duy nhất căn giữa vùng fill', () => {
    expect(evaluateEmptyInFillRegion([{
      selector: '.empty-state', visible: true, soleContent: true,
      region, empty: centered,
    }])).toEqual([]);
  });

  it('dương: empty dính mép trên wrapper, không giữa vùng fill', () => {
    const findings = evaluateEmptyInFillRegion([{
      selector: '.empty-state', visible: true, soleContent: true,
      region, empty: { ...centered, y: 72 },
    }]);
    expect(rules(findings)).toEqual(['empty-in-fill-region']);
    expect(findings[0].severity).toBe('warning');
  });

  it('dương: empty tràn vùng fill là error', () => {
    const findings = evaluateEmptyInFillRegion([{
      selector: '.empty-state', visible: true, soleContent: true,
      region, empty: { x: 600, y: 398, width: 200, height: 160 },
    }]);
    expect(rules(findings)).toEqual(['empty-in-fill-region']);
    expect(findings[0].severity).toBe('error');
  });

  it('âm: empty kèm nội dung khác hoặc vùng thấp không ép căn giữa', () => {
    expect(evaluateEmptyInFillRegion([{
      selector: '.ant-empty', visible: true, soleContent: false,
      region, empty: { x: 256, y: 72, width: 400, height: 120 },
    }])).toEqual([]);
    expect(evaluateEmptyInFillRegion([{
      selector: '.ant-empty', visible: true, soleContent: true,
      region: { x: 0, y: 0, width: 300, height: 100 },
      empty: { x: 0, y: 0, width: 300, height: 100 },
    }])).toEqual([]);
  });
});

describe('footer-anchor', () => {
  const footer = (overrides: Record<string, unknown> = {}) => ({
    selector: '.panel-footer', visible: true, footerBottom: 868,
    panelBottom: 884, expectedBottom: 868, ...overrides,
  });

  it('âm: footer neo đáy kỳ vọng, biên lệch 8', () => {
    expect(evaluateFooterAnchor([footer()])).toEqual([]);
    expect(evaluateFooterAnchor([
      footer({ footerBottom: 860 }),
    ])).toEqual([]);
  });

  it('dương: lệch 9 warning, lệch >48 error', () => {
    const warn = evaluateFooterAnchor([footer({ footerBottom: 859 })]);
    expect(rules(warn)).toEqual(['footer-anchor']);
    expect(warn[0].severity).toBe('warning');
    const err = evaluateFooterAnchor([footer({ footerBottom: 800 })]);
    expect(err[0].severity).toBe('error');
  });

  it('dương: footer cuộn theo nội dung hoặc tràn panel là error', () => {
    expect(evaluateFooterAnchor([
      footer({ scrollsWithContent: true }),
    ])[0].severity).toBe('error');
    expect(evaluateFooterAnchor([
      footer({ footerBottom: 900 }),
    ])[0].severity).toBe('error');
  });

  it('âm: footer flow khai báo được miễn', () => {
    expect(evaluateFooterAnchor([
      footer({ footerBottom: 600, flowDeclared: true }),
    ])).toEqual([]);
  });
});

describe('dead-area-budget: >15% cần lý do, >25% lỗi cứng', () => {
  const region = { x: 0, y: 0, width: 400, height: 800 };
  const area = region.width * region.height;
  const dead = (ratio: number, extra: Record<string, unknown> = {}) => ({
    selector: '.panel', visible: true, region,
    deadAreaPx: area * ratio, ...extra,
  });

  it('âm: đúng 15% qua; 20% có lý do qua', () => {
    expect(evaluateDeadAreaBudget([dead(0.15)])).toEqual([]);
    expect(evaluateDeadAreaBudget([
      dead(0.2, { declaredReason: 'chừa chỗ biểu đồ mở rộng' }),
    ])).toEqual([]);
  });

  it('dương: 16% chưa lý do warning; đúng 25% vẫn warning', () => {
    const warn = evaluateDeadAreaBudget([dead(0.16)]);
    expect(rules(warn)).toEqual(['dead-area-budget']);
    expect(warn[0].severity).toBe('warning');
    expect(evaluateDeadAreaBudget([dead(0.25)])[0].severity)
      .toBe('warning');
  });

  it('dương: 26% error; canvas/preview/empty chủ đích được miễn', () => {
    expect(evaluateDeadAreaBudget([dead(0.26)])[0].severity)
      .toBe('error');
    for (const exemptKind of ['canvas', 'preview', 'empty'] as const) {
      expect(evaluateDeadAreaBudget([
        dead(0.6, { exemptKind }),
      ])).toEqual([]);
    }
    // Lý do khai báo không miễn lỗi cứng >25%.
    expect(evaluateDeadAreaBudget([
      dead(0.4, { declaredReason: 'lý do nào đó' }),
    ])[0].severity).toBe('error');
  });
});

describe('clean fixture gộp: FP 0 trên đủ 7 rule', () => {
  const clean: PanelLayoutCandidate[] = [
    {
      ...panel({ selector: '.hub-sidebar', x: 16, width: 240 }),
      columnLeft: 0, columnRight: 272, gutterPx: 16,
      scroll: {
        contentOverflows: true,
        regions: [
          { selector: '.nav', kind: 'main', scrollable: true },
          { selector: '.toolbar', kind: 'toolbar', scrollable: false },
        ],
      },
      footers: [{
        selector: '.sidebar-footer', visible: true, footerBottom: 868,
        panelBottom: 884, expectedBottom: 868,
      }],
      deadArea: {
        region: { x: 16, y: 72, width: 240, height: 812 },
        deadAreaPx: 240 * 812 * 0.1,
      },
    },
    {
      ...panel({ selector: '.hub-list', x: 288, width: 800 }),
      columnLeft: 272, columnRight: 1104, gutterPx: 16,
      scroll: {
        contentOverflows: true,
        regions: [
          { selector: '.rows', kind: 'main', scrollable: true },
          {
            selector: '.table-body', kind: 'nested', scrollable: true,
            declaredNested: true,
          },
          { selector: '.pager', kind: 'pager', scrollable: false },
        ],
      },
      empties: [{
        selector: '.hub-empty-state', visible: true, soleContent: true,
        region: { x: 288, y: 72, width: 800, height: 812 },
        empty: { x: 588, y: 398, width: 200, height: 160 },
      }],
      deadArea: {
        region: { x: 288, y: 72, width: 800, height: 812 },
        deadAreaPx: 800 * 812 * 0.5, exemptKind: 'empty',
      },
    },
    card({ selector: '.card-a', x: 288, bottom: 400, rowId: 'cards' }),
    card({
      selector: '.card-b', x: 704, bottom: 402, height: 302,
      rowId: 'cards',
    }),
  ];

  it('evaluatePanelLayout trên fixture sạch trả []', () => {
    expect(evaluatePanelLayout(clean, VH)).toEqual([]);
  });

  it('fixture bẩn gộp bắt đủ 7 rule', () => {
    const dirty: PanelLayoutCandidate[] = [{
      ...panel({
        selector: '.dirty', bottom: 600, height: 528,
        contentBottom: 1500, columnLeft: 200, columnRight: 760,
        gutterPx: 16,
      }),
      scroll: {
        contentOverflows: true,
        regions: [
          { selector: '.a', kind: 'main', scrollable: true },
          { selector: '.b', kind: 'nested', scrollable: true },
          {
            selector: '.toolbar', kind: 'toolbar', scrollable: false,
            insideMainScroll: true,
          },
        ],
      },
      footers: [{
        selector: '.dirty-footer', visible: true, footerBottom: 500,
        panelBottom: 600, expectedBottom: 584,
      }],
      empties: [{
        selector: '.empty-state', visible: true, soleContent: true,
        region: { x: 272, y: 72, width: 400, height: 528 },
        empty: { x: 372, y: 72, width: 200, height: 160 },
      }],
      deadArea: {
        region: { x: 272, y: 72, width: 400, height: 528 },
        deadAreaPx: 400 * 528 * 0.4,
      },
    }, panel({ selector: '.tall' })];
    const found = new Set(rules(evaluatePanelLayout(dirty, VH)));
    expect(found).toEqual(new Set([
      'panel-fill-viewport', 'panel-bottom-asymmetry',
      'panel-inline-dead-gap', 'scroll-region-ownership',
      'empty-in-fill-region', 'footer-anchor', 'dead-area-budget',
    ]));
  });

  it('adapter DOM mirror cho cùng rule/severity trên fixture sạch + bẩn', () => {
    const require = createRequire(import.meta.url);
    const adapter = require('../../tools/ui-gate/panel-fill-rule.js') as {
      evaluatePanelLayout: (
        candidates: PanelLayoutCandidate[], viewportHeight: number,
      ) => { rule: string; severity: string; selector: string }[];
      thresholds: Record<string, number>;
      selectors: string[];
    };
    expect(adapter.evaluatePanelLayout(clean, VH)).toEqual([]);
    const dirty: PanelLayoutCandidate[] = [
      panel({ selector: '.short', bottom: 500, height: 428 }),
      panel({ selector: '.tall' }),
    ];
    const shape = (list: { rule: string; severity: string;
      selector: string }[]) => list.map(
      (f) => `${f.rule}/${f.severity}/${f.selector}`);
    expect(shape(adapter.evaluatePanelLayout(dirty, VH)))
      .toEqual(shape(evaluatePanelLayout(dirty, VH)));
    expect(adapter.thresholds).toEqual({ ...PANEL_FILL_THRESHOLDS });
    expect(adapter.selectors).toEqual([...PANEL_FILL_SELECTORS]);
  });

  it('adapter DOM chứa đủ rule id + data attribute khai báo', () => {
    const js = readFileSync(
      '../tools/ui-gate/panel-fill-rule.js', 'utf8');
    for (const rule of [
      'panel-fill-viewport', 'panel-bottom-asymmetry',
      'panel-inline-dead-gap', 'scroll-region-ownership',
      'empty-in-fill-region', 'footer-anchor', 'dead-area-budget',
    ]) {
      expect(js, rule).toContain(rule);
    }
    for (const attr of PANEL_FILL_DECLARATION_ATTRIBUTES) {
      expect(js, attr).toContain(attr);
    }
    for (const selector of PANEL_FILL_SELECTORS) {
      expect(js, selector).toContain(selector);
    }
    for (const fixture of ['panel-fill-clean', 'panel-fill-dirty',
      'panel-fill-dirty-direct-chrome']) {
      const html = readFileSync(
        `../tools/ui-gate/fixtures/${fixture}.html`, 'utf8');
      expect(html, fixture).toContain('../panel-fill-rule.js');
      expect(html, fixture).toContain('UIGatePanelFillLint');
    }
  });
});
