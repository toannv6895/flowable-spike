import { describe, expect, it } from "vitest";
import { createEmptyReport, validateLocal } from "./designerModel";
import { mm, type ReportDefinition } from "./reportTypes";

/** Team F round2: font14 page-break warning (C7 S3). */
describe("teamF round2 fixes", () => {
  it("warns when table font is 14pt, silent at 9pt", () => {
    const def: ReportDefinition = createEmptyReport("f2", "F2");
    def.dataset = { sourceType: "RECORD_TYPE", sourceKey: "src",
      maxRows: 100, fields: [
        { key: "a", label: "A", type: "STRING" }] };
    const detail = def.bands.find((b) => b.type === "DETAIL")!;
    detail.elements = [{ key: "t1", type: "TABLE",
      x: mm(0), y: mm(0), width: mm(180), height: mm(30),
      table: { columns: [], style: { fontSizePt: 14 } } } as never];
    expect(validateLocal(def).filter(
      (i) => i.code === "TABLE_FONT_LARGE")).toHaveLength(1);
    (detail.elements[0].table!.style!).fontSizePt = 9;
    expect(validateLocal(def).filter(
      (i) => i.code === "TABLE_FONT_LARGE")).toHaveLength(0);
  });
});
