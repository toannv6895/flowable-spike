import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import { propSearchHighlight } from "./propertiesRegistry";

/** Team I round3-retest F3 seeded regression: dead sparse,
 *  table basic fields, affordance column/coverage, search
 *  highlight + title-match section not empty. */
const read = (p: string) =>
  readFileSync(new URL(p, import.meta.url), "utf8");
const designer = read("./ReportDesigner.tsx");
const css = read("./reportDesigner.css");
const section = read("./PropSection.tsx");

describe("F3-07 search highlight", () => {
  it("diacritic-insensitive mark segments", () => {
    expect(propSearchHighlight("Màu chữ", "mau"))
      .toEqual([{ text: "Màu", hit: true },
        { text: " chữ", hit: false }]);
    expect(propSearchHighlight("Khổ giấy", "kho"))
      .toEqual([{ text: "Khổ", hit: true },
        { text: " giấy", hit: false }]);
    expect(propSearchHighlight("Màu nền", "nền"))
      .toEqual([{ text: "Màu ", hit: false },
        { text: "nền", hit: true }]);
    // Synonym-only / no literal hit: plain, row still shown.
    expect(propSearchHighlight("Chú giải", "legend"))
      .toEqual([{ text: "Chú giải", hit: false }]);
    expect(propSearchHighlight("Màu chữ", ""))
      .toEqual([{ text: "Màu chữ", hit: false }]);
  });
  it("propRow + switchRow render mark; title-match un-hides grid", () => {
    expect(designer).toContain("propSearchHighlight(label, propQuery)");
    expect(designer).toContain('className="rd-search-mark"');
    expect(section).toContain("rd-search-title-match");
    expect(css).toContain(
      ".rd-prop-body.searching .rd-search-title-match .rd-grid2");
    expect(css).toContain(".rd-search-mark {");
  });
});

describe("F3-03 affordance straight column + coverage", () => {
  it("menu pinned right edge; every propRow/switchRow has menu", () => {
    expect(css).toContain(
      ".rd-row .rd-prop-menu, .rd-switch-line .rd-prop-menu {\n  margin-left: auto;");
    expect(designer).toContain("{(gate?.menu ?? {}) && (");
    expect(designer).toContain("data-prop-menu={gate?.id ?? label}");
    // switch rows (zebra/header bold) carry the same menu and
    // clicking it must not toggle the switch via <label>.
    expect(designer).toContain('className="rd-switch-line rd-row"');
    expect(designer).toContain("onClick={(e) => e.preventDefault()}");
  });
});

describe("F3-01 dead sparse + F3-02 table basic/scroll", () => {
  it("sparse footer no longer absorbs space-evenly free space", () => {
    expect(css).toContain(
      ".rd-prop-body--sparse > .rd-prop-foot { margin-top: 0; }");
    expect(css).toContain("justify-content: space-evenly;");
  });
  it("closed-section pitch and table density tightened", () => {
    expect(css).toContain(".rd-prop-body { gap: 8px; }");
    expect(css).toContain(
      '.rd-prop-body--table > [data-ui-gate-prop-section="content"]');
  });
  it("headerMode + zebra are basic BANG-level fields, one owner", () => {
    const headerMode = designer.match(/reportTable\.headerMode/g) ?? [];
    // label in propRow + aria-label only (moved, not duplicated)
    expect(headerMode).toHaveLength(2);
    const zebra = designer.match(/reportTable\.zebra/g) ?? [];
    expect(zebra).toHaveLength(1);
    expect(designer).toContain('id: "table.header-mode"');
    const bang = designer.indexOf('id="table-level-table"');
    const headerRow = designer.indexOf('id: "table.header-mode"');
    const style = designer.indexOf('id="table-style"');
    expect(bang).toBeGreaterThan(-1);
    expect(headerRow).toBeGreaterThan(bang);
    expect(headerRow).toBeLessThan(style);
  });
});
