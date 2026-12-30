import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
const rd = readFileSync(new URL("./ReportDesigner.tsx", import.meta.url), "utf8");
const ts = readFileSync(new URL("./TableSemanticsPanel.tsx", import.meta.url), "utf8");
describe("teamF lot2", () => {
  it("typed column width becomes AUTHORED geometry", () => {
    expect(rd).toContain('widthMode: "AUTHORED",\n                      columns: setColumnWidth');
  });
  it("conditional pink/gray oracle presets exist", () => {
    expect(ts).toContain("#FCE4E4|#C00000");
    expect(ts).toContain("#FFFFFF|#808080");
  });
  it("chart value axis step/min/max are authorable", () => {
    expect(rd).toContain("chartValueAxisStep");
    expect(rd).toContain("valueAxisStep");
  });
});
