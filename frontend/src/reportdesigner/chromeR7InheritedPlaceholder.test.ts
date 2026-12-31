import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";

/** R7 seeded regression (chrome residual partial): a fresh
 * column's inherited min/max placeholder was clipped to
 * "T."/"A." (inner input 8-12px in the 159px composite), and
 * inherited rows had no dimmed marker distinct from the solid
 * changed marker. Panel 320 / gutter 28 stay intact. */

const tsx = () => readFileSync(
  "src/reportdesigner/ReportDesigner.tsx", "utf8");
const css = () => readFileSync(
  "src/reportdesigner/reportDesigner.css", "utf8");
const msgs = () => readFileSync(
  "src/reportdesigner/messages/designerMessages.ts", "utf8");

describe("R7 inherited placeholder + marker", () => {
  it("min/max mini fields use a fitting inherited token, full text in title", () => {
    const src = tsx();
    const block = src.slice(src.indexOf("columnMinMaxFlex"),
      src.indexOf("columnColSpan"));
    // The 8-12px inner input cannot show "Tự động"/"Auto".
    expect(block).not.toContain('placeholder={t("reportTable.auto")}');
    expect(block).toContain('placeholder="—"');
    expect(block).toContain("propInherited");
    expect(block).toContain("rd-inherited");
  });

  it("fresh column min-max row is inherited, not changed by the flex seed", () => {
    const src = tsx();
    const block = src.slice(src.indexOf("column.min-max-flex"),
      src.indexOf("columnColSpan"));
    expect(block).toContain("inherited: !selected.minWidth");
    expect(block).toContain("selected.flexWeight !== 1");
  });

  it("inherited rows render a hollow dimmed marker distinct from changed", () => {
    const src = tsx();
    expect(src).toContain("inherited?: boolean");
    expect(src).toContain("rd-prop-marker-inherited");
    expect(src).toContain("data-ui-gate-prop-inherited");
    expect(src).toContain("data-ui-gate-prop-marker-inherited");
    const style = css();
    expect(style).toContain(".rd-prop-marker-inherited");
    expect(style).toContain("background: transparent");
  });

  it("column placeholder rows carry the inherited gate", () => {
    const src = tsx();
    for (const id of ["column.padding-override",
      "column.font-size-override",
      "column.header-font-size-override"]) {
      const at = src.indexOf(id);
      expect(at, id).toBeGreaterThan(-1);
      expect(src.slice(at, at + 900)).toContain("inherited:");
    }
  });

  it("inherited marker label exists in both locales", () => {
    const m = msgs();
    expect(m).toContain("Kế thừa — chưa ghi đè");
    expect(m).toContain("Inherited — not overridden");
  });
});
