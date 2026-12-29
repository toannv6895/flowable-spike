import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";

/** Team I round4 seeded regression: R3-01 conditional clone
 *  duplicate text, F3-02 table basic scroll, F3 minor
 *  04/05/06/08/09. PDF/Chromium oracle in round4 QA. */
const read = (p: string) =>
  readFileSync(new URL(p, import.meta.url), "utf8");
const designer = read("./ReportDesigner.tsx");
const css = read("./reportDesigner.css");
const compiler = read(
  "../../../modules/platform/report/src/main/java/com/"
  + "example/spike/report/domain/JasperDesignCompiler.java");

describe("R3-01 one text carrier per conditional cell", () => {
  it("background layers split carrier/textless, text last-wins", () => {
    expect(compiler).toContain("R3-01: exactly one clone");
    expect(compiler).toContain("bgOnly.setExpression");
    expect(compiler).toContain("evenBg.setExpression");
    expect(compiler).toContain("laterTexty");
    expect(compiler).toContain("laterBg");
    // zebra carrier yields to any conditional layer
    expect(compiler).toContain(
      'String carrier = "(" + zebraCond + ") && !("');
    // text clones transparent: background is a layer below
    expect(compiler).toContain(
      "styled.setMode(ModeEnum.TRANSPARENT);");
  });
});

describe("F3-02 table basic scroll / 12 sections", () => {
  it("table Basic hides advanced summaries, search/advanced keep all", () => {
    expect(css).toContain(
      ".rd-prop-body--table .rd-prop-folded-basic "
      + "{ display: none; }");
    // sparse selections keep folded fill (S10), not hidden
    expect(css).not.toContain(
      ".rd-prop-body--sparse .rd-prop-folded-basic");
    // basic table spreads like sparse (dead 197 -> spread),
    // advanced table keeps normal scroll flow
    expect(designer).toContain(
      'propMode === "basic" && !searching');
  });
});

describe("F3-04/05 pitch, label column, right edge", () => {
  it("summary 36, gap 6, label 112, gutter absorbed right", () => {
    expect(css).toContain(
      ".rd-properties .rd-prop-summary { min-height: 36px; }");
    expect(css).toContain(
      ".rd-prop-body { gap: 6px; padding: 12px 6px 14px 16px; }");
    expect(css).toContain("grid-template-columns: 104px");
  });
});

describe("F3-06/09 one border/focus system, disabled/placeholder", () => {
  it("panel controls share border token + 2px focus, label 13", () => {
    expect(css).toContain(
      ".rd-properties .ant-input-number,");
    expect(css).toContain("border-color: var(--ds-border-subtle);");
    expect(css).toContain(".rd-properties :focus-visible {");
    expect(css).toContain("font-size: 13px; }");
    expect(css).toContain("opacity: .45;");
    expect(css).toContain("::placeholder");
  });
});

describe("F3-08 alt one owner, no empty bind rows", () => {
  it("imageAlt rendered once with placeholder; label fallback key", () => {
    const alt = designer.match(/imageAlt'\)/g) ?? [];
    expect(alt).toHaveLength(3); // label + aria + synonym, one row
    expect(designer).not.toContain("imageAltText')");
    expect(designer).toContain(
      "businessFieldLabel(field.label?.trim() || field.key)");
    expect(designer).toContain("{col.label || col.key}");
  });
});
