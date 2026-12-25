/**
 * UI Gate deterministic linter: panel-fill (desktop).
 *
 * Lõi hình học thuần, không phụ thuộc DOM, để seeded dương/âm chạy
 * trong vitest; adapter DOM ở tools/ui-gate/panel-fill-rule.js thu
 * thập candidate từ trang thật rồi gọi bản mirror của cùng logic
 * (test parity giữ hai bản không drift).
 *
 * Tham khảo open-source trước khi tự tạo (2026-12-25): Galen
 * Framework (Apache-2.0, Java/Selenium, bản ổn định 2.4.4 từ 2019)
 * kiểm vị trí tương đối bằng spec language riêng, không có khái niệm
 * scroll-ownership/dead-area/footer-anchor và kéo theo Selenium;
 * axe-core (MPL-2.0) có pattern rule = selector pre-filter + checks
 * nhưng chỉ có rule accessibility, không có rule hình học panel;
 * renderlint/OverflowLint còn trẻ, khóa vào Playwright và thiên về
 * overflow/overlap. Quyết định: adopt pattern selector-prefilter +
 * finding shape (rule/severity/selector/bbox/measured/expected),
 * build lõi hình học thuần + adapter DOM mỏng, không thêm dependency.
 */

export const PANEL_FILL_THRESHOLDS = {
  /** Lệch đáy khỏi đường đáy kỳ vọng > ngưỡng này là finding. */
  deviationWarnPx: 8,
  /** Trống dưới đáy viewport > ngưỡng này là lỗi cứng. */
  hardGapPx: 48,
  /** Đáy panel kề nhau lệch > ngưỡng này là finding. */
  panelAsymmetryPx: 8,
  /** Đáy card cùng hàng lệch > ngưỡng này là finding. */
  cardAsymmetryPx: 2,
  /** Gap ngang được phép = gutter + ngưỡng này. */
  inlineGapSlackPx: 8,
  defaultGutterPx: 16,
  /**
   * Inset đáy shell mặc định: panel sticky top 72px,
   * height calc(100dvh - 88px) nên đáy kỳ vọng = viewport - 16px.
   */
  defaultBottomInsetPx: 16,
  /** Dead area > ngưỡng này cần lý do khai báo. */
  deadAreaWarnRatio: 0.15,
  /** Dead area > ngưỡng này là lỗi, trừ canvas/preview/empty chủ đích. */
  deadAreaErrorRatio: 0.25,
  emptyCenterTolerancePx: 24,
} as const;

export type PanelFillRuleId =
  | 'panel-fill-viewport'
  | 'panel-bottom-asymmetry'
  | 'panel-inline-dead-gap'
  | 'scroll-region-ownership'
  | 'empty-in-fill-region'
  | 'footer-anchor'
  | 'dead-area-budget';

export interface PanelRect {
  x: number;
  y: number;
  width: number;
  height: number;
}

export interface PanelFillFinding {
  rule: PanelFillRuleId;
  severity: 'warning' | 'error';
  selector: string;
  bbox?: { x: number; y: number; w: number; h: number };
  measured: string;
  expected: string;
}

export interface PanelFillCandidate {
  selector: string;
  kind: 'panel' | 'listview' | 'card';
  top: number;
  bottom: number;
  height: number;
  visible: boolean;
  /** Bottom of the tallest sibling/content column in viewport coords. */
  contentBottom: number;
  scrollable: boolean;
  x?: number;
  width?: number;
  /** Nhóm cùng hàng cho panel-bottom-asymmetry; mặc định một nhóm. */
  rowId?: string;
  /**
   * Panel được khai báo phải fill viewport (data-ui-gate-fill).
   * Không khai báo thì chỉ áp rule khi panel cuộn được hoặc nội dung
   * kề bên kéo dài hơn đáy panel quá hardGapPx (trang ngắn không
   * bị bắt oan).
   */
  fillExpected?: boolean;
  /**
   * Card auto-height đã khai báo (data-ui-gate-auto-height): miễn
   * panel-fill-viewport và panel-bottom-asymmetry. Panel/listview
   * khai auto-height không được miễn.
   */
  autoHeightDeclared?: boolean;
  /** Đáy kỳ vọng (toạ độ viewport); mặc định suy từ sibling/inset. */
  expectedBottom?: number;
  /** Bottom của cột kề bên trong viewport, nếu đo được riêng. */
  siblingBottom?: number;
  /** Biên cột chứa panel cho panel-inline-dead-gap. */
  columnLeft?: number;
  columnRight?: number;
  gutterPx?: number;
  /** Card/panel auto-width đã khai báo: miễn inline-dead-gap. */
  autoWidthDeclared?: boolean;
}

export interface PanelFillOptions {
  hardGapPx?: number;
  bottomInsetPx?: number;
  gutterPx?: number;
}

function bboxOf(
  x: number | undefined,
  y: number,
  width: number | undefined,
  height: number,
): PanelFillFinding['bbox'] {
  if (x === undefined || width === undefined) return undefined;
  return {
    x: Math.round(x), y: Math.round(y),
    w: Math.round(width), h: Math.round(height),
  };
}

function isUsable(c: PanelFillCandidate, viewportHeight: number): boolean {
  const minHeight = c.kind === 'card' ? 40 : 120;
  const minVisible = c.kind === 'card' ? 40 : 120;
  return c.visible && c.height > minHeight
    && c.top < viewportHeight - minVisible;
}

function isAutoHeightExempt(c: PanelFillCandidate): boolean {
  return c.kind === 'card' && c.autoHeightDeclared === true;
}

/**
 * Đường đáy kỳ vọng: khai báo tường minh thắng; sibling trong
 * viewport là đường đáy của hàng; còn lại là đáy viewport trừ
 * inset shell. Panel kéo qua đường này (full-bleed/trang cuộn)
 * không bị tính lệch.
 */
function resolveExpectedBottom(
  c: PanelFillCandidate,
  viewportHeight: number,
  options: PanelFillOptions,
): number {
  if (c.expectedBottom !== undefined) return c.expectedBottom;
  // Chỉ siblingBottom đo riêng mới là đường đáy hàng; contentBottom
  // gồm cả trang kéo dài nên không dùng làm đường đáy kỳ vọng.
  if (c.siblingBottom !== undefined && c.siblingBottom > c.bottom) {
    return c.siblingBottom;
  }
  return viewportHeight
    - (options.bottomInsetPx ?? PANEL_FILL_THRESHOLDS.defaultBottomInsetPx);
}

function fillApplies(
  c: PanelFillCandidate,
  hardGapPx: number,
): boolean {
  if (isAutoHeightExempt(c)) return false;
  if (c.fillExpected !== undefined) return c.fillExpected;
  return c.scrollable || c.contentBottom > c.bottom + hardGapPx;
}

/**
 * panel-fill-viewport + panel-bottom-asymmetry.
 *
 * - Lệch đáy khỏi đường đáy kỳ vọng > 8px: finding (warning);
 *   trống dưới đáy viewport > 48px: lỗi cứng (error), trừ card
 *   auto-height đã khai báo.
 * - Đáy panel kề nhau (cùng rowId) lệch > 8px, card cùng hàng
 *   lệch > 2px: finding. Chỉ xét hàng panel khi cột cao nhất đã
 *   chạm đường đáy kỳ vọng (hàng chưa fill thì panel-fill đã bắt
 *   từng panel); hàng card xét bất kể vị trí trong trang.
 *
 * Tham số thứ ba giữ tương thích ngược: số = hardGapPx.
 */
export function evaluatePanelFill(
  candidates: PanelFillCandidate[],
  viewportHeight: number,
  optionsOrHardGap: PanelFillOptions | number = {},
): PanelFillFinding[] {
  const options: PanelFillOptions = typeof optionsOrHardGap === 'number'
    ? { hardGapPx: optionsOrHardGap }
    : optionsOrHardGap;
  const hardGapPx = options.hardGapPx ?? PANEL_FILL_THRESHOLDS.hardGapPx;
  const findings: PanelFillFinding[] = [];
  const usable = candidates.filter((c) => isUsable(c, viewportHeight));

  for (const c of usable) {
    if (!fillApplies(c, hardGapPx)) continue;
    const expectedBottom = resolveExpectedBottom(c, viewportHeight, options);
    const deviation = expectedBottom - c.bottom;
    if (deviation <= PANEL_FILL_THRESHOLDS.deviationWarnPx) continue;
    const gapBelow = viewportHeight - c.bottom;
    findings.push({
      rule: 'panel-fill-viewport',
      severity: gapBelow > hardGapPx ? 'error' : 'warning',
      selector: c.selector,
      bbox: bboxOf(c.x, c.top, c.width, c.height),
      measured: `bottom=${Math.round(c.bottom)}`
        + ` lệch đáy kỳ vọng ${Math.round(deviation)}px`
        + ` gapBelow=${Math.round(gapBelow)}px`
        + ` contentBottom=${Math.round(c.contentBottom)}`,
      expected: `đáy panel/listview lệch đường đáy kỳ vọng`
        + ` <= ${PANEL_FILL_THRESHOLDS.deviationWarnPx}px`
        + ` (trống dưới > ${hardGapPx}px là lỗi cứng,`
        + ' trừ card auto-height khai báo)',
    });
  }

  const rows = new Map<string, PanelFillCandidate[]>();
  for (const c of usable) {
    if (isAutoHeightExempt(c)) continue;
    const rowId = c.rowId ?? 'default';
    const row = rows.get(rowId) ?? [];
    row.push(c);
    rows.set(rowId, row);
  }
  for (const row of rows.values()) {
    if (row.length < 2) continue;
    const rowExpected = Math.max(...row.map(
      (c) => resolveExpectedBottom(c, viewportHeight, options),
    ));
    // Panel kéo qua đường đáy hàng coi như chạm đường đáy khi so lệch.
    const bottoms = row.map((c) => Math.min(c.bottom, rowExpected));
    const max = Math.max(...bottoms);
    const allCards = row.every((c) => c.kind === 'card');
    if (!allCards
      && max < rowExpected - PANEL_FILL_THRESHOLDS.deviationWarnPx) {
      continue;
    }
    row.forEach((c, i) => {
      const diff = max - bottoms[i];
      const tolerance = c.kind === 'card'
        ? PANEL_FILL_THRESHOLDS.cardAsymmetryPx
        : PANEL_FILL_THRESHOLDS.panelAsymmetryPx;
      if (diff <= tolerance) return;
      findings.push({
        rule: 'panel-bottom-asymmetry',
        severity: diff > hardGapPx ? 'error' : 'warning',
        selector: c.selector,
        bbox: bboxOf(c.x, c.top, c.width, c.height),
        measured: `bottom=${Math.round(bottoms[i])}`
          + ` lệch đáy ${c.kind === 'card' ? 'card' : 'panel'}`
          + ` cao nhất cùng hàng ${Math.round(diff)}px`,
        expected: `đáy ${c.kind === 'card' ? 'card cùng hàng' : 'panel kề nhau'}`
          + ` lệch nhau <= ${tolerance}px`,
      });
    });
  }
  return findings;
}

/**
 * panel-inline-dead-gap: panel phải fill cột chứa nó; gap ngang
 * mỗi bên không quá gutter + 8px. Chỉ xét candidate đo được biên
 * cột (adapter DOM chỉ đo khi panel là con duy nhất của cột hoặc
 * có data-ui-gate-column, tránh bắt oan cột kề bên).
 */
export function evaluatePanelInlineDeadGap(
  candidates: PanelFillCandidate[],
  options: PanelFillOptions = {},
): PanelFillFinding[] {
  const findings: PanelFillFinding[] = [];
  for (const c of candidates) {
    if (!c.visible || c.autoWidthDeclared) continue;
    if (c.x === undefined || c.width === undefined
      || c.columnLeft === undefined || c.columnRight === undefined) {
      continue;
    }
    const gutter = c.gutterPx ?? options.gutterPx
      ?? PANEL_FILL_THRESHOLDS.defaultGutterPx;
    const allowed = gutter + PANEL_FILL_THRESHOLDS.inlineGapSlackPx;
    const leftGap = c.x - c.columnLeft;
    const rightGap = c.columnRight - (c.x + c.width);
    const excess = Math.max(leftGap, rightGap) - allowed;
    if (excess <= 0) continue;
    findings.push({
      rule: 'panel-inline-dead-gap',
      severity: excess > PANEL_FILL_THRESHOLDS.hardGapPx
        ? 'error' : 'warning',
      selector: c.selector,
      bbox: bboxOf(c.x, c.top, c.width, c.height),
      measured: `gap trái=${Math.round(leftGap)}px`
        + ` gap phải=${Math.round(rightGap)}px gutter=${gutter}px`,
      expected: `gap ngang mỗi bên <= gutter + `
        + `${PANEL_FILL_THRESHOLDS.inlineGapSlackPx}px`
        + ' (panel fill cột chứa nó)',
    });
  }
  return findings;
}

export interface ScrollRegionCandidate {
  selector: string;
  kind: 'main' | 'nested' | 'header' | 'toolbar' | 'pager' | 'footer';
  /** Vùng thật sự cuộn dọc được (overflow + nội dung tràn). */
  scrollable: boolean;
  /** Vùng cuộn lồng đã khai báo (data-ui-gate-nested-scroll). */
  declaredNested?: boolean;
  /** Header/toolbar/pager nằm trong vùng cuộn chính, cuộn theo. */
  insideMainScroll?: boolean;
  /** Đã khai báo chủ đích cuộn theo (data-ui-gate-scroll-away). */
  declaredScrollAway?: boolean;
}

export interface ScrollOwnershipCandidate {
  selector: string;
  visible: boolean;
  /** Nội dung panel tràn chiều cao, cần vùng cuộn chính. */
  contentOverflows?: boolean;
  regions: ScrollRegionCandidate[];
}

/**
 * scroll-region-ownership: một panel chỉ có một vùng cuộn chính;
 * vùng cuộn lồng phải khai báo; header/toolbar/pager không cuộn
 * theo vùng chính (trừ khai báo chủ đích; sticky/fixed do adapter
 * DOM loại trước khi vào candidate).
 */
export function evaluateScrollRegionOwnership(
  candidates: ScrollOwnershipCandidate[],
): PanelFillFinding[] {
  const findings: PanelFillFinding[] = [];
  for (const c of candidates) {
    if (!c.visible) continue;
    const scrollable = c.regions.filter((r) => r.scrollable);
    const mains = scrollable.filter((r) => r.kind === 'main');
    const undeclared = scrollable.filter((r) => !r.declaredNested
      && r.kind !== 'header' && r.kind !== 'toolbar'
      && r.kind !== 'pager' && r.kind !== 'footer');
    if (mains.length > 1 || undeclared.length > 1) {
      const offenders = mains.length > 1 ? mains : undeclared;
      findings.push({
        rule: 'scroll-region-ownership',
        severity: 'error',
        selector: c.selector,
        measured: `${offenders.length} vùng cuộn chưa khai báo lồng: `
          + offenders.map((r) => r.selector).join(', '),
        expected: 'một vùng cuộn chính/panel; vùng cuộn lồng'
          + ' khai báo data-ui-gate-nested-scroll',
      });
    } else if (c.contentOverflows && undeclared.length === 0) {
      findings.push({
        rule: 'scroll-region-ownership',
        severity: 'error',
        selector: c.selector,
        measured: 'nội dung tràn chiều cao nhưng không có vùng cuộn chính',
        expected: 'một vùng cuộn chính/panel khi nội dung tràn',
      });
    }
    for (const r of c.regions) {
      if ((r.kind === 'header' || r.kind === 'toolbar'
        || r.kind === 'pager')
        && r.insideMainScroll && !r.declaredScrollAway) {
        findings.push({
          rule: 'scroll-region-ownership',
          severity: 'error',
          selector: r.selector,
          measured: `${r.kind} nằm trong vùng cuộn chính của ${c.selector}`,
          expected: 'header/toolbar/pager đứng yên ngoài vùng cuộn chính',
        });
      }
    }
  }
  return findings;
}

export interface EmptyInFillCandidate {
  selector: string;
  visible: boolean;
  /** Empty state là nội dung duy nhất của vùng fill. */
  soleContent: boolean;
  region: PanelRect;
  empty: PanelRect;
}

/**
 * empty-in-fill-region: empty state duy nhất trong vùng fill phải
 * nằm trọn trong vùng và căn giữa vùng (không dính mép trên của
 * wrapper con). Dung sai tâm max(24px, 10% cạnh vùng) như
 * empty-in-grid.
 */
export function evaluateEmptyInFillRegion(
  candidates: EmptyInFillCandidate[],
): PanelFillFinding[] {
  const findings: PanelFillFinding[] = [];
  for (const c of candidates) {
    if (!c.visible || !c.soleContent) continue;
    const { region, empty } = c;
    if (region.width <= 0 || region.height < 120) continue;
    const overflowX = Math.max(region.x - empty.x,
      (empty.x + empty.width) - (region.x + region.width));
    const overflowY = Math.max(region.y - empty.y,
      (empty.y + empty.height) - (region.y + region.height));
    if (overflowX > 1 || overflowY > 1) {
      findings.push({
        rule: 'empty-in-fill-region',
        severity: 'error',
        selector: c.selector,
        bbox: bboxOf(empty.x, empty.y, empty.width, empty.height),
        measured: `tràn vùng fill x=${Math.round(overflowX)}px`
          + ` y=${Math.round(overflowY)}px`,
        expected: 'empty state nằm trọn trong vùng fill',
      });
      continue;
    }
    const dx = (empty.x + empty.width / 2) - (region.x + region.width / 2);
    const dy = (empty.y + empty.height / 2)
      - (region.y + region.height / 2);
    const tol = PANEL_FILL_THRESHOLDS.emptyCenterTolerancePx;
    const tolX = Math.max(tol, region.width * 0.1);
    const tolY = Math.max(tol, region.height * 0.1);
    if (Math.abs(dx) > tolX || Math.abs(dy) > tolY) {
      findings.push({
        rule: 'empty-in-fill-region',
        severity: 'warning',
        selector: c.selector,
        bbox: bboxOf(empty.x, empty.y, empty.width, empty.height),
        measured: `lệch tâm vùng fill dx=${Math.round(dx)}px`
          + ` dy=${Math.round(dy)}px`
          + ` vùng=${Math.round(region.width)}x${Math.round(region.height)}`,
        expected: `tâm empty state lệch tâm vùng fill`
          + ` <= max(${tol}px, 10% cạnh)`,
      });
    }
  }
  return findings;
}

export interface FooterAnchorCandidate {
  selector: string;
  visible: boolean;
  footerBottom: number;
  panelBottom: number;
  /** Đáy footer kỳ vọng (đáy panel trừ padding); mặc định panelBottom. */
  expectedBottom?: number;
  /** Footer nằm trong vùng cuộn, cuộn theo nội dung. */
  scrollsWithContent?: boolean;
  /** Footer flow theo nội dung đã khai báo (data-ui-gate-footer-flow). */
  flowDeclared?: boolean;
  rect?: PanelRect;
}

/**
 * footer-anchor: footer/pager của panel fill phải neo đáy panel
 * (lệch > 8px finding, > 48px lỗi cứng), không cuộn theo nội dung
 * và không tràn khỏi panel.
 */
export function evaluateFooterAnchor(
  candidates: FooterAnchorCandidate[],
): PanelFillFinding[] {
  const findings: PanelFillFinding[] = [];
  for (const c of candidates) {
    if (!c.visible || c.flowDeclared) continue;
    const expectedBottom = c.expectedBottom ?? c.panelBottom;
    const gap = expectedBottom - c.footerBottom;
    const overflow = c.footerBottom - c.panelBottom;
    const problems: string[] = [];
    if (gap > PANEL_FILL_THRESHOLDS.deviationWarnPx) {
      problems.push(`đáy footer cách đáy kỳ vọng ${Math.round(gap)}px`);
    }
    if (overflow > 2) {
      problems.push(`footer tràn khỏi panel ${Math.round(overflow)}px`);
    }
    if (c.scrollsWithContent) {
      problems.push('footer cuộn theo nội dung');
    }
    if (problems.length === 0) continue;
    findings.push({
      rule: 'footer-anchor',
      severity: gap > PANEL_FILL_THRESHOLDS.hardGapPx
        || overflow > 2 || c.scrollsWithContent ? 'error' : 'warning',
      selector: c.selector,
      bbox: c.rect
        ? bboxOf(c.rect.x, c.rect.y, c.rect.width, c.rect.height)
        : undefined,
      measured: problems.join('; '),
      expected: `footer neo đáy panel, lệch <= `
        + `${PANEL_FILL_THRESHOLDS.deviationWarnPx}px, không cuộn theo`,
    });
  }
  return findings;
}

export interface DeadAreaCandidate {
  selector: string;
  visible: boolean;
  region: PanelRect;
  /** Diện tích trống đo được trong vùng (px², đã trừ padding). */
  deadAreaPx: number;
  /** Lý do khai báo cho dead area 15-25%. */
  declaredReason?: string;
  /** Canvas/preview/empty chủ đích: miễn lỗi cứng > 25%. */
  exemptKind?: 'canvas' | 'preview' | 'empty';
}

/**
 * dead-area-budget: trống > 15% diện tích vùng cần lý do khai
 * báo (warning nếu chưa có); > 25% là lỗi cứng trừ vùng
 * canvas/preview/empty chủ đích đã khai báo.
 */
export function evaluateDeadAreaBudget(
  candidates: DeadAreaCandidate[],
): PanelFillFinding[] {
  const findings: PanelFillFinding[] = [];
  for (const c of candidates) {
    if (!c.visible) continue;
    const area = c.region.width * c.region.height;
    if (area <= 0) continue;
    const ratio = c.deadAreaPx / area;
    const pct = `${(ratio * 100).toFixed(1)}%`;
    if (ratio > PANEL_FILL_THRESHOLDS.deadAreaErrorRatio) {
      if (c.exemptKind) continue;
      findings.push({
        rule: 'dead-area-budget',
        severity: 'error',
        selector: c.selector,
        bbox: bboxOf(c.region.x, c.region.y, c.region.width, c.region.height),
        measured: `dead area ${pct} diện tích vùng`,
        expected: 'dead area <= 25% trừ canvas/preview/empty chủ đích'
          + ' khai báo data-ui-gate-dead-area',
      });
    } else if (ratio > PANEL_FILL_THRESHOLDS.deadAreaWarnRatio) {
      if (c.declaredReason || c.exemptKind) continue;
      findings.push({
        rule: 'dead-area-budget',
        severity: 'warning',
        selector: c.selector,
        bbox: bboxOf(c.region.x, c.region.y, c.region.width, c.region.height),
        measured: `dead area ${pct} diện tích vùng, chưa khai báo lý do`,
        expected: 'dead area > 15% cần lý do khai báo'
          + ' data-ui-gate-dead-area-reason',
      });
    }
  }
  return findings;
}

/** Candidate gộp một panel: hình học + các section tuỳ chọn. */
export interface PanelLayoutCandidate extends PanelFillCandidate {
  scroll?: Omit<ScrollOwnershipCandidate, 'selector' | 'visible'>;
  footers?: FooterAnchorCandidate[];
  empties?: EmptyInFillCandidate[];
  deadArea?: Omit<DeadAreaCandidate, 'selector' | 'visible'>;
}

/** Chạy đủ 7 rule panel-fill trên candidate gộp. */
export function evaluatePanelLayout(
  candidates: PanelLayoutCandidate[],
  viewportHeight: number,
  options: PanelFillOptions = {},
): PanelFillFinding[] {
  const findings: PanelFillFinding[] = [
    ...evaluatePanelFill(candidates, viewportHeight, options),
    ...evaluatePanelInlineDeadGap(candidates, options),
  ];
  for (const c of candidates) {
    if (c.scroll) {
      findings.push(...evaluateScrollRegionOwnership([{
        selector: c.selector, visible: c.visible, ...c.scroll,
      }]));
    }
    if (c.footers) findings.push(...evaluateFooterAnchor(c.footers));
    if (c.empties) {
      findings.push(...evaluateEmptyInFillRegion(c.empties));
    }
    if (c.deadArea) {
      findings.push(...evaluateDeadAreaBudget([{
        selector: c.selector, visible: c.visible, ...c.deadArea,
      }]));
    }
  }
  return findings;
}

export const PANEL_FILL_SELECTORS = [
  '.hub-sidebar', '.hub-rbac-list', '.hub-split .hub-list',
  '.hub-oauth-split > .hub-list', '.audit-list-col',
  '.work-sidebar-wrap', '.work-listcol',
  '.inspect-side',
  '.design-model-scroll', '.design-home-panel',
  '.workspace-app-menu', '[data-testid="p1s-side-panel"]',
  '.rd-panel', '.rd-canvas',
] as const;

/** Selector khai báo tường minh cho adapter DOM. */
export const PANEL_FILL_DECLARATION_ATTRIBUTES = [
  'data-ui-gate-fill',
  'data-ui-gate-auto-height',
  'data-ui-gate-auto-width',
  'data-ui-gate-row',
  'data-ui-gate-column',
  'data-ui-gate-gutter',
  'data-ui-gate-bottom-inset',
  'data-ui-gate-nested-scroll',
  'data-ui-gate-scroll-away',
  'data-ui-gate-footer',
  'data-ui-gate-footer-flow',
  'data-ui-gate-dead-area',
  'data-ui-gate-dead-area-reason',
] as const;
