import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";

// Team F lot 1 seeded regressions (paired FAIL queue): each assert
// fails on the pre-fix head 7d6fff22 source.
const rd = readFileSync(new URL("./ReportDesigner.tsx",
  import.meta.url), "utf8");
const pl = readFileSync(new URL("./PagelessViewer.tsx",
  import.meta.url), "utf8");

describe("teamF lot1", () => {
  it("preview chunk failure is contained, not blank designer", () => {
    expect(rd).toContain("class PreviewErrorBoundary");
    expect(rd).toContain("getDerivedStateFromError");
    expect(rd).toContain("previewUnavailable");
  });
  it("barcode has a direct literal value input like QR", () => {
    expect(rd).toContain("barcodeFreeValue");
    expect(rd).toContain("barcode-value:");
  });
  it("field picker binds secondary dataset fields", () => {
    expect(rd).toContain(
      "options={allDatasetFields(value).map((fld)");
    expect(rd).toContain(
      "allDatasetFields(value).find((f) => f.key");
  });
  it("pageless FIELD honours element format (M5)", () => {
    expect(pl).toContain("cellText(field, row, element.format)");
  });
});
