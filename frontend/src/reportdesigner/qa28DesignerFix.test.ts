import { describe, expect, it } from "vitest";
import {
  addElement, applyTableWizard, changeDataSource,
  createEmptyReport, defaultElement, validateLocal,
} from "./designerModel";
import { mm, type ReportDefinition } from "./reportTypes";
import { sanitizeApiErrorMessage } from "../api/errorSanitize";
import { readFileSync } from "node:fs";

/** QA28 designer cluster regression (RG-FBK-001/RG-DES-002/
 *  RG-EXP-001 seeded): D-4/A-2 overlap, R-1 raw dump, E-1 source
 *  switch, C-2 wizard replace, G-3 dirty-on-view, G-2 guard,
 *  H-2/H-9 import feedback. */
function base(): ReportDefinition {
  const def = createEmptyReport("qa28", "QA28");
  def.dataset = {
    sourceType: "RECORD_TYPE", sourceKey: "src_a", maxRows: 10000,
    fields: [
      { key: "region", label: "Khu vực", type: "STRING" },
      { key: "product", label: "Sản phẩm", type: "STRING" },
      { key: "amount", label: "Thành tiền", type: "MONEY" },
    ],
  };
  return def;
}
const detail = (def: ReportDefinition) =>
  def.bands.find((b) => b.type === "DETAIL")!;

describe("QA28 D-4/A-2 overlap parity", () => {
  it("label+barcode then wizard table: issue before save", () => {
    let def = base();
    def = addElement(def, detail(def).key, {
      ...defaultElement("TEXT", def), text: "Nhãn" });
    def = addElement(def, detail(def).key,
      defaultElement("BARCODE", def));
    const { def: next } = applyTableWizard(def, {
      fieldKeys: ["region", "amount"], groupFieldKeys: [],
      totals: [{ fieldKey: "amount", aggregate: "SUM", scope: "GRAND" }],
    });
    const codes = validateLocal(next).map((i) => i.code);
    expect(codes).toContain("ELEMENT_OVERLAP");
  });

  it("label added beside DETAIL table redirects; forced clash still flagged", () => {
    const { def } = applyTableWizard(base(), {
      fieldKeys: ["region", "amount"], groupFieldKeys: [], totals: [],
    });
    // UX28-01: palette placement must not create the clash.
    const next = addElement(def, detail(def).key, {
      key: "note1", type: "TEXT", text: "Ghi chú",
      x: mm(0), y: mm(31), width: mm(80), height: mm(8),
    });
    expect(next.bands.find((b) =>
      b.elements.some((e) => e.key === "note1"))?.type)
      .not.toBe("DETAIL");
    expect(validateLocal(next).map((i) => i.code))
      .not.toContain("ELEMENT_OVERLAP");
    // Validator parity unchanged for an authored clash.
    const forced = JSON.parse(JSON.stringify(def)) as ReportDefinition;
    forced.bands.find((b) => b.type === "DETAIL")!.elements.push({
      key: "note1", type: "TEXT", text: "Ghi chú",
      x: mm(0), y: mm(31), width: mm(80), height: mm(8),
    });
    expect(validateLocal(forced).map((i) => i.code))
      .toContain("ELEMENT_OVERLAP");
  });

  it("barcode over text in TITLE overlaps; line under text does not", () => {
    let def = base();
    def = addElement(def, "title", {
      key: "t1", type: "TEXT", text: "A",
      x: mm(0), y: mm(0), width: mm(80), height: mm(8) });
    const withBarcode = addElement(def, "title", {
      key: "b1", type: "BARCODE",
      x: mm(0), y: mm(0), width: mm(60), height: mm(12) });
    // addElement stacks below, so force authored overlap:
    detail(withBarcode);
    const forced = JSON.parse(JSON.stringify(withBarcode)) as ReportDefinition;
    forced.bands.find((b) => b.key === "title")!
      .elements.find((e) => e.key === "b1")!.y = mm(0);
    expect(validateLocal(forced).map((i) => i.code))
      .toContain("ELEMENT_OVERLAP");
    const withLine = addElement(def, "title", {
      key: "l1", type: "LINE",
      x: mm(0), y: mm(0), width: mm(80), height: mm(1) });
    expect(validateLocal(withLine).map((i) => i.code))
      .not.toContain("ELEMENT_OVERLAP");
  });
});

describe("QA28 R-1 sanitize dump (RG-FBK-001)", () => {
  it("ReportValidationError dump keeps business message only", () => {
    const out = sanitizeApiErrorMessage(
      "Định nghĩa báo cáo không hợp lệ: [ReportValidationError[code=, "
      + "path=$.bands.detail.elements.table3, message=Phần tử chồng "
      + "lên phần tử khác trong cùng dải]]", 422);
    expect(out).toContain("Phần tử chồng");
    expect(out).not.toMatch(/ReportValidationError|code=|path=|\$\./);
  });
  it("empty message never yields empty toast text", () => {
    expect(sanitizeApiErrorMessage("", 422).length).toBeGreaterThan(0);
    expect(sanitizeApiErrorMessage(
      JSON.stringify({ errors: [{ code: "X", path: "$.a",
        message: "Thứ tự sắp xếp chưa đúng" }] }), 422))
      .toContain("Thứ tự sắp xếp");
  });
});

describe("QA28 E-1 source switch", () => {
  it("grouped report switched to same-field source stays valid", () => {
    const { def } = applyTableWizard(base(), {
      fieldKeys: ["region", "product", "amount"],
      groupFieldKeys: ["region"],
      totals: [{ fieldKey: "amount", aggregate: "SUM", scope: "GRAND" }],
    });
    const { def: next, dropped } = changeDataSource(def, "src_b", [
      { key: "region", label: "Khu vực", type: "STRING" },
      { key: "product", label: "Sản phẩm", type: "STRING" },
      { key: "amount", label: "Thành tiền", type: "MONEY" },
    ]);
    expect(dropped).toBe(0);
    expect(next.dataset.sort?.[0]?.field).toBe("region");
    expect(validateLocal(next).filter((i) => i.severity === "error"))
      .toEqual([]);
  });
  it("missing fields prune group/column and count dropped", () => {
    const { def } = applyTableWizard(base(), {
      fieldKeys: ["region", "product", "amount"],
      groupFieldKeys: ["region"], totals: [],
    });
    const { def: next, dropped } = changeDataSource(def, "src_c", [
      { key: "amount", label: "Thành tiền", type: "MONEY" },
    ]);
    expect(dropped).toBeGreaterThan(0);
    expect(next.groups ?? []).toEqual([]);
    expect(detail(next).elements.find((e) => e.type === "TABLE")
      ?.table?.columns.map((c) => c.key)).toEqual(["amount"]);
    expect(validateLocal(next).map((i) => i.code))
      .not.toContain("GROUP_SORT");
  });
});

describe("QA28 C-2/G-3/G-2/H-2/H-9 source guards", () => {
  const designer = readFileSync(
    "src/reportdesigner/ReportDesigner.tsx", "utf8");
  const host = readFileSync(
    "src/reportdesigner/ReportModelEditor.tsx", "utf8");
  const wizard = readFileSync(
    "src/reportdesigner/TableWizard.tsx", "utf8");
  it("wizard warns replace; ghost is not a table", () => {
    expect(wizard).toContain("tableReplaceWarning");
    expect(designer).not.toContain('rd-detail-ghost rd-table');
  });
  it("viewing pageless does not emit into definition", () => {
    const switchMode = designer.slice(
      designer.indexOf("const switchMode"),
      designer.indexOf("const focusIssue"));
    expect(switchMode).not.toContain("ensurePagelessView");
    expect(switchMode).not.toContain("emit(");
  });
  it("export in-flight guard both layers", () => {
    expect(host).toContain("exportInFlight");
    expect(designer).toContain("exportBusy");
  });
  it("save pre-validates before persist", () => {
    const save = host.slice(host.indexOf("const save = useCallback"),
      host.indexOf("const publish = useCallback"));
    expect(save.indexOf("assertValid"))
      .toBeLessThan(save.indexOf("saveModelContent"));
  });
  it("import reject sanitized + overwrite confirm", () => {
    expect(designer).toContain("jrxmlImportFailed");
    expect(designer).toContain("jrxmlOverwriteWarning");
    expect(designer).toContain("jrxmlConfirm");
    expect(designer).not.toContain(
      "setJrxmlNotes([\n                    t('reportDesigner.jrxmlHint')])");
  });
});

describe("QA28 pairwise combos", () => {
  it("wizard twice keeps exactly one DETAIL table (canvas=saved)", () => {
    const first = applyTableWizard(base(), {
      fieldKeys: ["region", "product", "amount"],
      groupFieldKeys: [], totals: [] }).def;
    const second = applyTableWizard(first, {
      fieldKeys: ["region", "amount"], groupFieldKeys: [],
      totals: [] }).def;
    expect(detail(second).elements.filter((e) => e.type === "TABLE"))
      .toHaveLength(1);
    expect(validateLocal(second).filter((i) => i.severity === "error"))
      .toEqual([]);
  });
  it("source switch does not hide a DETAIL overlap", () => {
    const { def } = applyTableWizard(base(), {
      fieldKeys: ["region", "amount"], groupFieldKeys: [], totals: [] });
    const clashed = JSON.parse(JSON.stringify(def)) as ReportDefinition;
    clashed.bands.find((b) => b.type === "DETAIL")!.elements.push({
      key: "n2", type: "TEXT", text: "x",
      x: mm(0), y: mm(31), width: mm(40), height: mm(6) });
    const { def: next } = changeDataSource(clashed, "src_b", [
      { key: "region", label: "Khu vực", type: "STRING" },
      { key: "amount", label: "Thành tiền", type: "MONEY" }]);
    expect(validateLocal(next).map((i) => i.code))
      .toContain("ELEMENT_OVERLAP");
  });
});
