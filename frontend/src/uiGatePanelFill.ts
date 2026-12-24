export interface PanelFillCandidate {
  selector: string;
  kind: 'panel' | 'listview';
  top: number;
  bottom: number;
  height: number;
  visible: boolean;
  /** Bottom of the tallest sibling/content column in document coords. */
  contentBottom: number;
  scrollable: boolean;
}

export interface PanelFillFinding {
  rule: 'panel-fill-viewport' | 'panel-bottom-asymmetry';
  selector: string;
  measured: string;
  expected: string;
}

/**
 * UI Gate deterministic rule: a desktop side panel / listview must not
 * stop well above the viewport bottom while sibling content continues
 * below it (white dead space on one side). Pure geometry so seeded
 * positive/negative cases run in vitest without a browser.
 */
export function evaluatePanelFill(
  candidates: PanelFillCandidate[],
  viewportHeight: number,
  gapTolerance = 48,
): PanelFillFinding[] {
  const findings: PanelFillFinding[] = [];
  const usable = candidates.filter((c) => c.visible && c.height > 120
    && c.top < viewportHeight - 120);
  for (const c of usable) {
    const gapBelow = viewportHeight - c.bottom;
    const contentContinues = c.contentBottom > c.bottom + gapTolerance;
    if (gapBelow > gapTolerance && contentContinues) {
      findings.push({
        rule: 'panel-fill-viewport',
        selector: c.selector,
        measured: `bottom=${Math.round(c.bottom)} gapBelow=${Math.round(gapBelow)}px contentBottom=${Math.round(c.contentBottom)}`,
        expected: `đáy panel/listview cách đáy viewport <= ${gapTolerance}px khi nội dung kề bên còn kéo dài`,
      });
    }
  }
  // Panel kéo qua đáy viewport coi như chạm đáy khi so lệch cột.
  const bottoms = usable.map((c) => Math.min(c.bottom, viewportHeight));
  if (bottoms.length > 1) {
    const max = Math.max(...bottoms);
    const min = Math.min(...bottoms);
    if (max - min > gapTolerance && viewportHeight - max <= gapTolerance) {
      const shortest = usable.find((c) => Math.min(c.bottom, viewportHeight) === min);
      if (shortest) {
        findings.push({
          rule: 'panel-bottom-asymmetry',
          selector: shortest.selector,
          measured: `bottom=${Math.round(min)} lệch đáy cột cao nhất ${Math.round(max - min)}px`,
          expected: `đáy các panel/listview cùng hàng lệch nhau <= ${gapTolerance}px`,
        });
      }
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
] as const;
