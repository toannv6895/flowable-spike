import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
const tw = readFileSync(new URL("./TableWizard.tsx", import.meta.url), "utf8");
const dm = readFileSync(new URL("./designerModel.ts", import.meta.url), "utf8");
describe("teamF lot4", () => {
  it("wizard exposes STT row-number toggle", () => {
    expect(tw).toContain('t("reportTable.rowNumber")');
    expect(tw).toContain("rowNumber,");
    expect(dm).toContain("config.rowNumber");
  });
});
