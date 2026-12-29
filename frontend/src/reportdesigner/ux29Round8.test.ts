import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import {
  addPaletteElement, createEmptyReport, defaultElement,
  draftBlockingIssues, parameterValueIssues,
  parameterValueValid, placementBandKey, placementNotice,
  sampleNumber, stripEmptyParameterValues, validateLocal,
} from "./designerModel";
import { propSearchMatches } from "./propertiesRegistry";
import type { DatasetField } from "./reportTypes";

/**
 * Seeded regression — E-dev vòng8 (E-QA2 R7QA2-01/02 + partial
 * sample semantics + minors chart/TOC/search).
 */
const F = (key: string, label: string,
  type: DatasetField["type"] = "NUMBER"): DatasetField =>
  ({ key, label, type });
const read = (p: string) =>
  readFileSync(new URL(p, import.meta.url), "utf8");

describe("R7QA2-01 parameter default type gate", () => {
  it("NUMBER default abc-sai blocks save, message sanitized", () => {
    const def = createEmptyReport("r8", "R8");
    def.dataset.sourceKey = "hr";
    def.dataset.fields = [F("amount", "Thành tiền", "MONEY")];
    def.parameters = [{
      key: "rate", label: "Tỷ lệ", type: "NUMBER",
      required: false, defaultValue: "abc-sai",
    }];
    const issues = validateLocal(def).filter(
      (i) => i.code === "PARAM_DEFAULT_TYPE");
    expect(issues).toHaveLength(1);
    expect(issues[0].message).toContain("Tỷ lệ");
    expect(issues[0].message).not.toContain("abc-sai");
    expect(draftBlockingIssues(def).map((i) => i.code))
      .toContain("PARAM_DEFAULT_TYPE");
    def.parameters[0].defaultValue = "12.5";
    expect(validateLocal(def).map((i) => i.code))
      .not.toContain("PARAM_DEFAULT_TYPE");
  });

  it("typed values mirror server coerce", () => {
    const valid = (type: string, value: unknown) =>
      parameterValueValid({ type }, value);
    expect(valid("NUMBER", ".5")).toBe(true);
    expect(valid("NUMBER", "1e3")).toBe(true);
    expect(valid("NUMBER", "1e100")).toBe(false);
    expect(valid("NUMBER", "")).toBe(false);
    expect(valid("NUMBER", "12,5")).toBe(false);
    expect(valid("BOOLEAN", "true")).toBe(true);
    expect(valid("BOOLEAN", "yes")).toBe(false);
    expect(valid("DATE", "2026-12-29")).toBe(true);
    expect(valid("DATE", "2026-02-31")).toBe(false);
    expect(valid("DATETIME", "2026-12-29T09:30")).toBe(true);
    expect(valid("DATETIME", "2026-12-29T25:30")).toBe(false);
    expect(valid("RECORD_REF",
      "123e4567-e89b-12d3-a456-426614174000")).toBe(true);
    expect(valid("RECORD_REF", "abc")).toBe(false);
    expect(valid("IMAGE_REF", "https://example.com/logo.png"))
      .toBe(false);
    expect(valid("STRING", "")).toBe(true);
  });

  it("runtime values gate preview/export, empty optional strips", () => {
    const def = createEmptyReport("r8b", "R8B");
    def.parameters = [
      { key: "rate", label: "Tỷ lệ", type: "NUMBER",
        required: false },
      { key: "from", label: "Từ ngày", type: "DATE",
        required: true },
    ];
    expect(parameterValueIssues(def,
      { rate: "abc-sai", from: "2026-12-01" })
      .map((i) => i.code)).toEqual(["PARAM_VALUE_TYPE"]);
    expect(parameterValueIssues(def, { rate: "", from: "" })
      .map((i) => i.code)).toEqual(["PARAM_VALUE_REQUIRED"]);
    expect(stripEmptyParameterValues(def,
      { rate: "", from: "2026-12-01" }))
      .toEqual({ from: "2026-12-01" });
    const host = read("./ReportModelEditor.tsx");
    expect(host).toContain("PARAM_DEFAULT_TYPE");
    expect(host).toContain("parameterValueIssues(def, parameters)");
    const designer = read("./ReportDesigner.tsx");
    expect(designer).toContain("paramDraftDefaultInvalid");
    expect(designer).toContain("invalidParamIssues");
  });
});

describe("R7QA2-02 container placement", () => {
  it("palette container defaults to Summary, noticed once", () => {
    const def = createEmptyReport("r8c", "R8C");
    expect(placementBandKey(def, "detail", "CONTAINER",
      { implicit: true })).toBe("summary");
    const notice = placementNotice(def, "detail", "CONTAINER",
      { implicit: true });
    expect(notice.redirected).toBe(true);
    expect(notice.once).toBe(true);
    const next = addPaletteElement(def, "detail",
      defaultElement("CONTAINER", def), { implicit: true });
    expect(next.bands.find((b) => b.type === "DETAIL")!
      .elements.some((e) => e.type === "CONTAINER")).toBe(false);
    expect(next.bands.find((b) => b.type === "SUMMARY")!
      .elements.some((e) => e.type === "CONTAINER")).toBe(true);
  });

  it("explicit container in Detail without table warns repeat", () => {
    const def = createEmptyReport("r8d", "R8D");
    const detail = def.bands.find((b) => b.type === "DETAIL")!;
    detail.elements = [defaultElement("CONTAINER", def)];
    detail.height = { value: 44, unit: "mm" };
    const warnings = validateLocal(def).filter(
      (i) => i.code === "DETAIL_CONTAINER_REPEAT");
    expect(warnings).toHaveLength(1);
    expect(warnings[0].severity).toBe("warning");
  });
});

describe("sample semantics HR/Kho/26 columns", () => {
  it("decimal fields read in their own range", () => {
    expect(sampleNumber(F("he_so_luong", "Hệ số lương"), 0))
      .toBe(2.34);
    expect(sampleNumber(F("ngay_cong", "Ngày công"), 0)).toBe(22);
    expect(sampleNumber(F("ty_le_thue", "Tỷ lệ thuế"), 0)).toBe(10);
    expect(sampleNumber(F("tang_ca", "Tăng ca"), 0)).toBe(4);
    expect(sampleNumber(F("trong_luong", "Trọng lượng"), 0))
      .toBe(25.5);
    expect(sampleNumber(F("luong_co_ban", "Lương cơ bản"), 0))
      .toBeGreaterThan(5_000_000);
    expect(sampleNumber(F("phu_cap", "Phụ cấp"), 0))
      .toBeLessThan(2_000_000);
  });

  it("stock columns and unknown decimals vary per field", () => {
    const seq = (f: DatasetField) =>
      [0, 1, 2].map((r) => sampleNumber(f, r));
    expect(seq(F("ton_kho", "Tồn kho")))
      .not.toEqual(seq(F("nhap_kho", "Nhập kho")));
    expect(seq(F("chi_so_a", "Chỉ số A")))
      .not.toEqual(seq(F("chi_so_b", "Chỉ số B")));
    expect(seq(F("chi_so_a", "Chỉ số A"))
      .some((v) => !Number.isInteger(v))).toBe(true);
    expect(seq(F("so_luong", "Số lượng"))).toEqual([2, 5, 3]);
  });
});

describe("minors TOC anchor + search synonyms", () => {
  it("TOC entries without anchor warn, anchored do not", () => {
    const def = createEmptyReport("r8e", "R8E");
    const toc = defaultElement("TOC", def);
    const summary = def.bands.find((b) => b.type === "SUMMARY")!;
    summary.elements = [toc];
    summary.height = { value: 52, unit: "mm" };
    expect(validateLocal(def).map((i) => i.code))
      .toContain("TOC_ANCHOR");
    toc.toc!.entries = toc.toc!.entries!.map(
      (e) => ({ ...e, anchorKey: "titleText" }));
    expect(validateLocal(def).map((i) => i.code))
      .not.toContain("TOC_ANCHOR");
  });

  it("search synonyms Nen/Chu thich find product labels", () => {
    expect(propSearchMatches("Màu nền", "Nền")).toBe(true);
    expect(propSearchMatches("Màu nền", "background")).toBe(true);
    expect(propSearchMatches("Chú giải", "Chú thích")).toBe(true);
    expect(propSearchMatches("Chú giải", "legend")).toBe(true);
    expect(propSearchMatches("Chú giải", "xyz")).toBe(false);
    const designer = read("./ReportDesigner.tsx");
    expect(designer).toContain("chu thich ghi chu legend");
    expect(designer).toContain("nen background mau nen");
  });
});
