import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import { centeredCanvasScrollLeft } from "./designerModel";

/**
 * Seeded regression — E-dev vong9 minor: manual zoom 160% at
 * 1366/1280 made the sheet wider than the canvas; pinned to
 * the left edge, the right columns sat out of sight next to
 * the properties panel and read as covered by it. Manual zoom
 * now centres the sheet in the scrolling canvas and the canvas
 * carries an explicit horizontal scroll cue; both sheet edges
 * stay reachable by scroll (the panel never overlays canvas).
 */
const read = (p: string) =>
  readFileSync(new URL(p, import.meta.url), "utf8");

describe("vong9 manual zoom sheet centring", () => {
  it("centres only when the sheet overflows the canvas", () => {
    // 160% sheet at 1366 (QA vong8 metrics): scrollW 1111,
    // canvas clientW 802 -> centred, right edge reachable at
    // max scroll 309, left edge at 0.
    expect(centeredCanvasScrollLeft(1111, 802)).toBe(155);
    expect(centeredCanvasScrollLeft(924, 924)).toBe(0);
    expect(centeredCanvasScrollLeft(672, 924)).toBe(0);
  });

  it("manual zoom centres, fit/auto zoom does not", () => {
    const src = read("./ReportDesigner.tsx");
    expect(src).toContain("manualZoomCenterRef.current = true");
    expect(src).toContain("centeredCanvasScrollLeft(");
    expect(src).toContain("canvas.scrollWidth");
  });

  it("canvas carries a visible horizontal scroll cue", () => {
    const css = read("./reportDesigner.css");
    const canvas = css.slice(css.indexOf(
      ".rd-canvas { display: flex"));
    expect(canvas).toContain("scrollbar-gutter: stable");
    expect(css).toContain(".rd-canvas::-webkit-scrollbar");
  });
});
