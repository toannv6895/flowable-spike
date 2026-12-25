/**
 * UI Gate layout rules (desktop): panel-fill 7 rule ở
 * uiGatePanelFill (panel-fill-viewport, panel-bottom-asymmetry,
 * panel-inline-dead-gap, scroll-region-ownership,
 * empty-in-fill-region, footer-anchor, dead-area-budget),
 * empty-in-grid ở file này, control-part ở uiGateElementSpec;
 * file này gom điểm vào một chỗ cho test/linter dùng chung.
 */
export {
  PANEL_FILL_DECLARATION_ATTRIBUTES, PANEL_FILL_SELECTORS,
  PANEL_FILL_THRESHOLDS, evaluateDeadAreaBudget,
  evaluateEmptyInFillRegion, evaluateFooterAnchor, evaluatePanelFill,
  evaluatePanelInlineDeadGap, evaluatePanelLayout,
  evaluateScrollRegionOwnership,
} from './uiGatePanelFill';
export type {
  DeadAreaCandidate, EmptyInFillCandidate, FooterAnchorCandidate,
  PanelFillCandidate, PanelFillFinding, PanelFillOptions,
  PanelFillRuleId, PanelLayoutCandidate, PanelRect,
  ScrollOwnershipCandidate, ScrollRegionCandidate,
} from './uiGatePanelFill';
export { evaluateElementConvention, ELEMENT_SPEC } from './uiGateElementSpec';
export {
  FORMAT_KINDS_BY_FIELD_TYPE, PROPERTIES_DECLARATION_ATTRIBUTES,
  PROPERTIES_SECTION_TAXONOMY, PROPERTIES_THRESHOLDS,
  evaluatePropertiesPanel,
} from './uiGateProperties';
export type {
  PropertiesFinding, PropertiesGateOptions, PropertiesPanelCandidate,
  PropertiesRuleId, PropertyRowCandidate, PropertySectionCandidate,
} from './uiGateProperties';


export interface EmptyInGridCandidate {
  selector: string;
  visible: boolean;
  container: { x: number; y: number; width: number; height: number };
  empty: { x: number; y: number; width: number; height: number };
  /** Empty state là nội dung duy nhất của container. */
  soleContent: boolean;
}

export interface EmptyInGridFinding {
  rule: 'empty-outside-container' | 'empty-not-centered'
    | 'empty-overflow';
  selector: string;
  measured: string;
  expected: string;
}

/**
 * Empty state duy nhất trong panel/lưới: phải nằm trọn trong
 * container và tâm lệch tâm container không quá dung sai
 * (mặc định max(24px, 10% cạnh container)). Empty kèm nội dung
 * khác (soleContent=false) chỉ kiểm tràn, không ép căn giữa.
 */
export function evaluateEmptyInGrid(
  candidates: EmptyInGridCandidate[],
  tolerancePx = 24,
): EmptyInGridFinding[] {
  const findings: EmptyInGridFinding[] = [];
  for (const c of candidates) {
    if (!c.visible || c.container.width <= 0 || c.container.height <= 0) {
      continue;
    }
    const { container: box, empty } = c;
    const overflowX = Math.max(box.x - empty.x,
      (empty.x + empty.width) - (box.x + box.width));
    const overflowY = Math.max(box.y - empty.y,
      (empty.y + empty.height) - (box.y + box.height));
    if (overflowX > 1 || overflowY > 1) {
      findings.push({
        rule: 'empty-overflow', selector: c.selector,
        measured: `tràn x=${Math.round(overflowX)}px`
          + ` y=${Math.round(overflowY)}px`,
        expected: 'empty state nằm trọn trong container',
      });
      continue;
    }
    if (!c.soleContent) continue;
    const dx = (empty.x + empty.width / 2) - (box.x + box.width / 2);
    const dy = (empty.y + empty.height / 2) - (box.y + box.height / 2);
    const tolX = Math.max(tolerancePx, box.width * 0.1);
    const tolY = Math.max(tolerancePx, box.height * 0.1);
    if (Math.abs(dx) > tolX || Math.abs(dy) > tolY) {
      findings.push({
        rule: 'empty-not-centered', selector: c.selector,
        measured: `lệch tâm dx=${Math.round(dx)}px dy=${Math.round(dy)}px`
          + ` container=${Math.round(box.width)}x${Math.round(box.height)}`,
        expected: 'tâm empty state lệch tâm container'
          + ` <= max(${tolerancePx}px, 10% cạnh)`,
      });
    }
  }
  return findings;
}

/** Selector empty state dùng chung cho linter DOM empty-in-grid. */
export const EMPTY_STATE_SELECTORS = [
  '.empty-state', '.hub-empty-state', '.work-empty-state',
  '.lifecycle-empty-state', '.mock-empty-data', '.ant-empty',
] as const;
