/**
 * Left panel width preference for the report designer.
 * Width covers rail (68px) + panel; the 6px splitter column and the
 * 320px properties panel sit outside it. Native pointer/keyboard
 * splitter (WAI-ARIA window splitter pattern, as in
 * react-resizable-panels / allotment) instead of a new dependency:
 * one handle does not justify restructuring the workspace grid.
 */
export const LEFT_PANEL_MIN_WIDTH = 260;
export const LEFT_PANEL_DEFAULT_WIDTH = 312;
export const LEFT_PANEL_MAX_WIDTH = 440;
export const LEFT_PANEL_STORAGE_KEY =
  "orchestrate-report-left-panel-width";

const SPLITTER_WIDTH = 6;
const PROPERTIES_WIDTH = 320;
const CANVAS_MIN_WIDTH = 300;

export function clampLeftPanelWidth(
  width: number, max: number = LEFT_PANEL_MAX_WIDTH,
): number {
  if (!Number.isFinite(width)) return LEFT_PANEL_DEFAULT_WIDTH;
  return Math.min(Math.max(Math.round(width), LEFT_PANEL_MIN_WIDTH),
    Math.max(LEFT_PANEL_MIN_WIDTH, max));
}

/** Widest the left panel may grow without squeezing the canvas
 *  under its minimum or covering the properties panel. */
export function leftPanelMaxWidth(workspaceWidth: number): number {
  if (!workspaceWidth) return LEFT_PANEL_MAX_WIDTH;
  return Math.min(LEFT_PANEL_MAX_WIDTH, Math.max(
    LEFT_PANEL_MIN_WIDTH,
    workspaceWidth - SPLITTER_WIDTH - PROPERTIES_WIDTH
      - CANVAS_MIN_WIDTH));
}

export function parseStoredLeftPanelWidth(
  raw: string | null | undefined,
): number {
  if (raw == null) return LEFT_PANEL_DEFAULT_WIDTH;
  const parsed = Number(raw);
  return Number.isFinite(parsed) && parsed > 0
    ? clampLeftPanelWidth(parsed) : LEFT_PANEL_DEFAULT_WIDTH;
}

/** Window-splitter keys: arrows step (Shift = coarse), Home/End
 *  jump to min/max. Returns null for keys the splitter ignores. */
export function leftPanelWidthForKey(
  key: string, current: number, max: number, coarse: boolean,
): number | null {
  const step = coarse ? 24 : 8;
  switch (key) {
    case "ArrowLeft": return clampLeftPanelWidth(current - step, max);
    case "ArrowRight": return clampLeftPanelWidth(current + step, max);
    case "Home": return LEFT_PANEL_MIN_WIDTH;
    case "End": return Math.max(LEFT_PANEL_MIN_WIDTH, max);
    default: return null;
  }
}
