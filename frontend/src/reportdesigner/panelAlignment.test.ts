import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";

const css = readFileSync(
  "src/reportdesigner/reportDesigner.css", "utf8");
const tsx = readFileSync(
  "src/reportdesigner/ReportDesigner.tsx", "utf8");
const layer = css.slice(css.indexOf("Alignment blueprint layer"));

/** Blueprint px: panel 320 = pad12 + label96+gap12 (108 col)
 *  + control160 (120-280) + gutter28 (280-308) + pad12.
 *  Toolbar zones fixed; selection/mode only toggles disabled,
 *  so segmented/actions never shift. */
describe("report designer alignment blueprint", () => {
  it("panel phải/trái 320, hàng label108 + gutter28 giữ chỗ", () => {
    expect(layer).toContain(
      "var(--rd-left-w, 320px) 6px minmax(0, 1fr) 320px");
    expect(layer).toContain(
      "grid-template-columns: 108px minmax(0, 1fr)");
    expect(layer).toContain("padding-right: 28px");
    expect(layer).toContain(".rd-row .rd-prop-menu");
  });

  it("search + Cơ bản/Nâng cao full-width chia đều", () => {
    expect(layer).toContain("flex-direction: column");
    expect(layer).toContain(".rd-prop-mode { width: 100%");
    expect(layer).toContain(
      ".rd-prop-mode .ant-segmented-item { flex: 1 1 0");
  });

  it("toolbar 3 vùng cố định, contextual disabled giữ chỗ", () => {
    expect(layer).toContain(
      "grid-template-columns: 250px 452px minmax(0, 1fr)");
    expect(layer).toContain(".rd-mode-seg { width: 264px");
    expect(tsx).toContain("rd-toolbar-context");
    expect(tsx).toContain("rd-issue-slot");
    // align/B-I always rendered, gated by disabled only
    expect(tsx).not.toContain(
      "primary && (TEXT_BEARING_TYPES.includes(primary.type)");
  });

  it("zoom/vấn đề một nơi: status không lặp", () => {
    const status = tsx.slice(tsx.indexOf("const statusBar"),
      tsx.indexOf("const jumpItems"));
    expect(status).not.toContain("rd-issues");
    expect(status).not.toContain("Math.round(zoom * 100)");
    expect(layer).toContain(
      "grid-template-columns: minmax(0, 1fr) 220px auto auto");
  });

  it("lề có nhãn, chip cột lưới 2, chevron phải, band luôn hiện", () => {
    expect(tsx).toContain("rd-stack-label");
    expect(layer).toContain(
      ".rd-column-picker-strip {\n  display: grid; "
      + "grid-template-columns: 1fr 1fr");
    expect(layer).toContain(".rd-group-head > .anticon");
    expect(layer).toContain(".rd-band-pill { opacity: .55");
  });
});
