import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import { PROP_SECTIONS } from "./propertiesRegistry";

const propSection = readFileSync(
  "src/reportdesigner/PropSection.tsx", "utf8");
const tsx = readFileSync(
  "src/reportdesigner/ReportDesigner.tsx", "utf8");
const css = readFileSync(
  "src/reportdesigner/reportDesigner.css", "utf8");
const layer = css.slice(css.indexOf("Chrome P2 icon/thumbnail"));

/** Chrome P2 (2026-12-31): section-header meaning icons +
 *  per-template thumbnails. Icon constitution: utility/group
 *  identity only, no decoration, no per-row icons, same meaning
 *  same icon. Chevron stays right, title stays accessible name,
 *  S1 search title-match unchanged. */
describe("chrome P2 section icons + template thumbnails", () => {
  it("every section declares a meaning icon; reuse only same-meaning pairs", () => {
    expect(PROP_SECTIONS.length).toBe(30);
    for (const s of PROP_SECTIONS) expect(s.icon, s.id).toBeTruthy();
    const byIcon = new Map<string, string[]>();
    for (const s of PROP_SECTIONS) {
      byIcon.set(s.icon, [...(byIcon.get(s.icon) ?? []), s.id]);
    }
    const reused = [...byIcon.entries()]
      .filter(([, ids]) => ids.length > 1)
      .map(([icon, ids]) => [icon, ids.sort().join("+")]).sort();
    // Both "advanced" sections and both "style" sections share
    // one meaning, so one icon; no other generic reuse.
    expect(reused).toEqual([
      ["advanced", "advanced+report-advanced"],
      ["style", "style-library+table-style"],
    ]);
    // Spot-check guessable mappings.
    const iconOf = (id: string) =>
      PROP_SECTIONS.find((s) => s.id === id)?.icon;
    expect(iconOf("permissions")).toBe("permissions");
    expect(iconOf("band-print")).toBe("print");
    expect(iconOf("chart-axis")).toBe("axis");
    expect(iconOf("data")).toBe("data");
    expect(iconOf("table-level-column")).toBe("column");
    expect(iconOf("table-footer")).toBe("footer");
  });

  it("header renders 14px aria-hidden icon before title, chevron right", () => {
    expect(propSection).toContain("rd-prop-summary-icon");
    expect(propSection).toContain("data-section-icon={def.icon}");
    const iconAt = propSection.indexOf("rd-prop-summary-icon");
    const titleAt = propSection.indexOf("rd-prop-summary-title");
    expect(iconAt).toBeGreaterThan(-1);
    expect(iconAt).toBeLessThan(titleAt);
    // Icon adds no text: S1 titleText/search unchanged.
    expect(propSection).toContain(
      "typeof title === \"string\" ? title : \"\"");
    expect(layer).toContain("width: 14px; height: 14px");
    expect(layer).toContain("font-size: 14px");
    // Chevron pseudo still pinned right in the 320px panel.
    expect(css).toContain(
      ".rd-prop-fold > summary.rd-prop-summary::before "
      + "{ order: 3; margin-left: auto; }");
    expect(css).toContain("320px");
    // No per-row icons: propRow/switchRow surfaces untouched.
    expect(tsx).not.toContain("rd-prop-row-icon");
  });

  it("each template has its own icon + layout sketch, reason kept", () => {
    for (const [key, icon] of [
      ["invoice", "FileTextOutlined"],
      ["debt", "WalletOutlined"],
      ["payroll", "TeamOutlined"],
      ["balance", "AccountBookOutlined"],
      ["dashboard", "DashboardIcon"],
    ] as const) {
      expect(tsx, key).toContain("key === \"" + key + "\"");
      expect(tsx, key).toContain("<" + icon + " />");
    }
    expect(tsx).toContain("data-template-thumb={key}");
    // Distinct sketches, not one generic thumb.
    for (const cls of ["rd-thumb-kpis", "rd-thumb-bars",
      "rd-thumb-row person", "rd-thumb-cols", "rd-thumb-title"]) {
      expect(tsx, cls).toContain(cls);
      expect(css, cls).toContain("." + cls.split(" ")[0]);
    }
    // Disabled reason still on the card.
    expect(tsx).toContain("rd-template-reason");
    expect(tsx).toContain(
      "t('reportDesigner.chooseDataSourceInDataPanel')");
    // Equal tiles: fixed thumb + card floor with/without reason.
    expect(css).toContain("width: 52px; height: 66px");
    expect(layer).toContain(".rd-template { min-height: 88px; }");
  });
});
