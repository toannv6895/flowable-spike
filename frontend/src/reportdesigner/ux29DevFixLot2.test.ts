import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import {
  addPaletteElement, createEmptyReport, defaultElement,
  validateLocal,
} from "./designerModel";

/**
 * Seeded regression — dev-fix lot 2 (2026-12-29):
 * ELE-05 major subreport placeholder poisoning preview/export,
 * ELE-08 major sort direction silent no-op without a field.
 */
describe("ELE-05 subreport placeholder", () => {
  it("default is an explicit placeholder, no fake key", () => {
    const def = createEmptyReport("ele05", "ELE05");
    const sub = defaultElement("SUBREPORT", def);
    expect(sub.subreport?.placeholder).toBe(true);
    expect(sub.subreport?.reportKey).toBe("");
  });

  it("placeholder is a warning, never a hard save error", () => {
    const def = createEmptyReport("ele05b", "ELE05B");
    const next = addPaletteElement(def, "detail",
      defaultElement("SUBREPORT", def), { implicit: true });
    const issues = validateLocal(next)
      .filter((i) => i.code.startsWith("SUBREPORT"));
    expect(issues).toHaveLength(1);
    expect(issues[0].severity).toBe("warning");
    expect(issues[0].code).toBe("SUBREPORT_PLACEHOLDER");
  });

  it("a real empty key without the flag still errors", () => {
    const def = createEmptyReport("ele05c", "ELE05C");
    const el = defaultElement("SUBREPORT", def);
    el.subreport = { reportKey: "", parameters: [] };
    const next = addPaletteElement(def, "detail", el,
      { implicit: true });
    const errors = validateLocal(next)
      .filter((i) => i.code === "SUBREPORT_KEY"
        && i.severity === "error");
    expect(errors).toHaveLength(1);
  });
});

describe("ELE-08 sort direction needs a field", () => {
  it("wizard disables Tăng/Giảm until a sort field is picked", () => {
    const src = readFileSync(
      new URL("./TableWizard.tsx", import.meta.url), "utf8");
    expect(src).toContain("disabled={!sortField}");
    expect(src).toContain("tableSortNeedField");
  });
});
