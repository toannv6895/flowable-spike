import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import {
  addPaletteElement, applyTableWizard, buildBlankTableElement,
  createEmptyReport, defaultElement, draftBlockingIssues,
  isBlankTableElement, isLiteralOnlyReport, validateLocal,
} from "./designerModel";
import {
  TABLE_ROW_MIN_HEIGHT_MAX_MM, TABLE_ROW_MIN_HEIGHT_MIN_MM,
  printableWidthMm, type ReportDefinition,
} from "./reportTypes";

/** T1 seeded regression: blank-table 1-drag creation (no
 * source gate, no wizard gate), bind-afterwards, and the F3
 * row min-height limit shared by panel/schema/validator. */

function boundDef(): ReportDefinition {
  const def = createEmptyReport("t1bound", "Bảng lương");
  def.dataset = {
    sourceType: "RECORD_TYPE", sourceKey: "t1_luong",
    maxRows: 10000,
    fields: [
      { key: "phongBan", label: "Phòng ban", type: "STRING" },
      { key: "nhanVien", label: "Nhân viên", type: "STRING" },
      { key: "luong", label: "Lương", type: "MONEY" },
    ],
  };
  return def;
}

const errors = (def: ReportDefinition) => validateLocal(def)
  .filter((i) => i.severity === "error");

describe("T1 blank table creation", () => {
  it("palette default is a blank table with no source chosen", () => {
    const def = createEmptyReport("t1blank", "Bảng trống");
    expect(def.dataset.sourceKey).toBe("");
    const table = defaultElement("TABLE", def);
    expect(isBlankTableElement(table)).toBe(true);
    expect(table.table?.columns).toHaveLength(3);
    expect(table.table?.columns.map((c) => c.key))
      .toEqual(["col1", "col2", "col3"]);
    expect(table.table?.columns.every(
      (c) => c.expression.kind === "LITERAL"
        && c.expression.value === "")).toBe(true);
    const widthSum = table.table!.columns
      .reduce((sum, c) => sum + c.width.value, 0);
    expect(Math.abs(widthSum - printableWidthMm(def)))
      .toBeLessThan(0.05);
    const next = addPaletteElement(def, "detail", table);
    expect(next.bands.find((b) => b.type === "DETAIL")
      ?.elements.some((e) => e.type === "TABLE")).toBe(true);
    // Static content: no dataset hard error, draft saves.
    expect(isLiteralOnlyReport(next)).toBe(true);
    expect(errors(next)).toEqual([]);
    expect(draftBlockingIssues(next)).toEqual([]);
  });

  it("blank even when a source is already chosen (no auto-bind)", () => {
    const table = defaultElement("TABLE", boundDef());
    expect(isBlankTableElement(table)).toBe(true);
    expect(table.table?.columns.some(
      (c) => c.expression.kind === "FIELD")).toBe(false);
  });

  it("binds afterwards through the wizard replace path", () => {
    const blank = addPaletteElement(
      createEmptyReport("t1bind", "Gắn nguồn"), "detail",
      buildBlankTableElement(
        createEmptyReport("t1bind", "Gắn nguồn")));
    const withSource: ReportDefinition = {
      ...blank, dataset: boundDef().dataset,
    };
    const { def, ref } = applyTableWizard(withSource, {
      fieldKeys: ["phongBan", "nhanVien", "luong"],
      groupFieldKeys: [],
      totals: [{ fieldKey: "luong", aggregate: "SUM",
        scope: "GRAND" }],
    });
    expect(ref).not.toBeNull();
    const table = def.bands.find((b) => b.type === "DETAIL")
      ?.elements.find((e) => e.type === "TABLE");
    expect(table?.table?.columns.map((c) => c.key))
      .toEqual(["phongBan", "nhanVien", "luong"]);
    expect(isBlankTableElement(table)).toBe(false);
    expect(errors(def)).toEqual([]);
  });

  it("any FIELD dependency brings the dataset gate back", () => {
    const def = createEmptyReport("t1gate", "Cổng dữ liệu");
    const table = buildBlankTableElement(def);
    table.table!.columns[0].expression =
      { kind: "FIELD", ref: "luong" };
    expect(isBlankTableElement(table)).toBe(false);
    const next = addPaletteElement(def, "detail", table);
    expect(isLiteralOnlyReport(next)).toBe(false);
    expect(errors(next).map((i) => i.code))
      .toContain("DATASET_SOURCE");

    const footer = buildBlankTableElement(def);
    footer.table!.columns[0].footerExpression = {
      kind: "FUNCTION", function: "SUM",
      args: [{ kind: "FIELD", ref: "luong" }],
    };
    expect(isBlankTableElement(footer)).toBe(false);

    const printWhen = buildBlankTableElement(def);
    printWhen.printWhen = { kind: "FIELD", ref: "luong" };
    const gated = addPaletteElement(def, "detail", printWhen);
    expect(isLiteralOnlyReport(gated)).toBe(false);
  });

  it("creation path never opens the wizard", () => {
    const tsx = readFileSync(
      "src/reportdesigner/ReportDesigner.tsx", "utf8");
    // addToBand body: no TABLE wizard gate remains.
    const addToBand = tsx.slice(
      tsx.indexOf("const addToBand"),
      tsx.indexOf("const patchPrimary"));
    expect(addToBand).not.toContain("setWizardOpen");
    expect(addToBand).toContain("defaultElement");
  });
});

describe("T1 F3 row min-height shared limit", () => {
  it("panel bounds equal the schema contract 3-40mm", () => {
    expect(TABLE_ROW_MIN_HEIGHT_MIN_MM).toBe(3);
    expect(TABLE_ROW_MIN_HEIGHT_MAX_MM).toBe(40);
    const schema = JSON.parse(readFileSync(
      "../contracts/report/report-definition.schema.json",
      "utf8")) as {
        $defs?: Record<string, {
          properties?: Record<string, {
            minimum?: number; maximum?: number }>;
        }>;
        definitions?: Record<string, {
          properties?: Record<string, {
            minimum?: number; maximum?: number }>;
        }>;
      };
    const rowDef = schema.$defs?.tableRowDef
      ?? schema.definitions?.tableRowDef;
    expect(rowDef?.properties?.minHeightMm?.minimum)
      .toBe(TABLE_ROW_MIN_HEIGHT_MIN_MM);
    expect(rowDef?.properties?.minHeightMm?.maximum)
      .toBe(TABLE_ROW_MIN_HEIGHT_MAX_MM);
  });

  it("every minHeight panel input uses the shared bounds", () => {
    const tsx = readFileSync(
      "src/reportdesigner/ReportDesigner.tsx", "utf8");
    expect(tsx).not.toContain("max={60}");
    const uses = tsx.match(
      /max=\{(?:TABLE_ROW_MIN_HEIGHT_MAX_MM|REPORT_LIMITS\.tableRowMinHeightMm\.max)\}/g) ?? [];
    // detail row + header/groupHeader/groupFooter/footer row
    expect(uses.length).toBeGreaterThanOrEqual(2);
  });
});
