import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import {
  LEFT_PANEL_DEFAULT_WIDTH, LEFT_PANEL_MAX_WIDTH,
  LEFT_PANEL_MIN_WIDTH, clampLeftPanelWidth, leftPanelMaxWidth,
  leftPanelWidthForKey, parseStoredLeftPanelWidth,
} from "./leftPanel";

const css = readFileSync(
  "src/reportdesigner/reportDesigner.css", "utf8");
const tsx = readFileSync(
  "src/reportdesigner/ReportDesigner.tsx", "utf8");

describe("report designer left panel width", () => {
  it("clamps to min/max and falls back on garbage", () => {
    expect(clampLeftPanelWidth(100)).toBe(LEFT_PANEL_MIN_WIDTH);
    expect(clampLeftPanelWidth(999)).toBe(LEFT_PANEL_MAX_WIDTH);
    expect(clampLeftPanelWidth(320.6)).toBe(321);
    expect(clampLeftPanelWidth(Number.NaN))
      .toBe(LEFT_PANEL_DEFAULT_WIDTH);
    expect(clampLeftPanelWidth(400, 300)).toBe(300);
  });

  it("max width keeps canvas and properties room", () => {
    expect(leftPanelMaxWidth(1440)).toBe(LEFT_PANEL_MAX_WIDTH);
    expect(leftPanelMaxWidth(1024)).toBe(398);
    expect(leftPanelMaxWidth(800)).toBe(LEFT_PANEL_MIN_WIDTH);
    expect(leftPanelMaxWidth(0)).toBe(LEFT_PANEL_MAX_WIDTH);
  });

  it("restores the stored preference, ignores invalid values", () => {
    expect(parseStoredLeftPanelWidth("360")).toBe(360);
    expect(parseStoredLeftPanelWidth("9999"))
      .toBe(LEFT_PANEL_MAX_WIDTH);
    expect(parseStoredLeftPanelWidth(null))
      .toBe(LEFT_PANEL_DEFAULT_WIDTH);
    expect(parseStoredLeftPanelWidth("abc"))
      .toBe(LEFT_PANEL_DEFAULT_WIDTH);
    expect(parseStoredLeftPanelWidth("-5"))
      .toBe(LEFT_PANEL_DEFAULT_WIDTH);
  });

  it("window-splitter keys step, jump, and ignore the rest", () => {
    expect(leftPanelWidthForKey("ArrowRight", 280, 440, false))
      .toBe(288);
    expect(leftPanelWidthForKey("ArrowLeft", 312, 440, true))
      .toBe(288);
    expect(leftPanelWidthForKey("ArrowLeft", 244, 440, false))
      .toBe(LEFT_PANEL_MIN_WIDTH);
    expect(leftPanelWidthForKey("Home", 360, 440, false))
      .toBe(LEFT_PANEL_MIN_WIDTH);
    expect(leftPanelWidthForKey("End", 280, 398, false)).toBe(398);
    expect(leftPanelWidthForKey("a", 280, 440, false)).toBeNull();
    expect(leftPanelWidthForKey("Delete", 280, 440, false))
      .toBeNull();
  });
});

describe("report designer left panel layout", () => {
  it("tiles cannot push the grid track past the panel edge", () => {
    expect(css).toContain(
      "grid-template-columns: minmax(0, 1fr) minmax(0, 1fr)");
    expect(css).toContain(".rd-tile { min-width: 0; width: 100%;");
    expect(css).toContain(".rd-rail-btn span {");
  });

  it("one shared ScrollCue region per left tab, search pinned", () => {
    expect(tsx.match(/<ScrollCue className="rd-panel-body"/g))
      .toHaveLength(4);
    expect(tsx).toContain(
      'className="rd-panel-tools rd-palette-search"');
    expect(tsx).toContain("catalogEntries.length === 0");
  });

  it("splitter is a focusable separator with value range", () => {
    expect(tsx).toContain('className="rd-left-resize" role="separator"');
    expect(tsx).toContain('aria-orientation="vertical"');
    expect(tsx).toContain("aria-valuenow={effectiveLeftWidth}");
    expect(tsx).toContain("onDoubleClick={() => setLeftWidth("
      + "LEFT_PANEL_DEFAULT_WIDTH)}");
    expect(css).toContain(
      "grid-template-columns: var(--rd-left-w, 312px) 6px");
    expect(css).toContain(".rd-left-resize:focus-visible");
  });
});
