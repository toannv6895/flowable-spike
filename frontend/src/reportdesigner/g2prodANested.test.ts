import { describe, expect, it } from "vitest";
import {
  defaultNestedConfig, displayModeOf, nestedConfigOf,
  validateGroupDisplay,
} from "./groupDisplay";
import { mm, type ReportDefinition } from "./reportTypes";
import {
  nativeUnsupportedReasons, resolveReportEngine, setGroups,
  setGroupDisplayMode,
} from "./designerModel";

const sum = (ref: string) => ({
  kind: "FUNCTION" as const, function: "SUM",
  args: [{ kind: "FIELD" as const, ref }],
});

function nestedDef(
  patch: Partial<ReportDefinition> = {},
): ReportDefinition {
  return {
    schemaVersion: 1, key: "r", name: "R", locale: "vi-VN",
    page: { size: "A4", orientation: "PORTRAIT",
      margins: { top: mm(12), right: mm(12), bottom: mm(12),
        left: mm(12) } },
    dataset: { sourceType: "SAMPLE", sourceKey: "s", maxRows: 100,
      fields: [
        { key: "ngay", label: "Ngày", type: "STRING" },
        { key: "mahd", label: "Mã hóa đơn", type: "STRING" },
        { key: "doanhthu", label: "Doanh thu", type: "MONEY" },
        { key: "secret", label: "Bí mật", type: "STRING",
          sensitive: true },
      ],
      sort: [{ field: "ngay", direction: "DESC" }] },
    groups: [{ key: "g", field: "ngay", label: "Ngày",
      displayMode: "NESTED_SUMMARY",
      nested: {
        summaryLabel: "Thời gian", summaryLabelWidthMm: 80,
        summaryColumns: [{ key: "doanhthu", widthMm: 50 }],
        detailColumns: [
          { key: "mahd", widthMm: 60 },
          { key: "doanhthu", widthMm: 50 }],
        detailIndentMm: 6, grandTotalPosition: "TOP",
        detailHeaderBackgroundColor: "#d9ead3",
      } }],
    bands: [
      { key: "title", type: "TITLE", height: mm(10), elements: [] },
      { key: "detail", type: "DETAIL", height: mm(30),
        elements: [{ key: "t", type: "TABLE", x: mm(0), y: mm(0),
          width: mm(186), height: mm(30),
          table: { repeatHeader: true, columns: [
            { key: "mahd", label: "Mã hóa đơn", width: mm(60),
              expression: { kind: "FIELD", ref: "mahd" } },
            { key: "doanhthu", label: "Doanh thu", width: mm(50),
              align: "RIGHT", format: "#,##0",
              expression: { kind: "FIELD", ref: "doanhthu" },
              groupFooterExpression: sum("doanhthu"),
              footerExpression: sum("doanhthu") },
            { key: "secret", label: "Bí mật", width: mm(30),
              expression: { kind: "FIELD", ref: "secret" } },
          ] } }] },
    ],
    ...patch,
  };
}

describe("NESTED_SUMMARY group display", () => {
  it("valid nested config passes", () => {
    const def = nestedDef();
    expect(displayModeOf(def.groups?.[0])).toBe("NESTED_SUMMARY");
    expect(nestedConfigOf(def.groups?.[0])?.summaryLabel)
      .toBe("Thời gian");
    expect(validateGroupDisplay(def)).toEqual([]);
  });

  it("multilevel nested fails closed", () => {
    const def = nestedDef();
    def.groups = [...(def.groups ?? []),
      { key: "g2", field: "mahd" }];
    expect(validateGroupDisplay(def).map((i) => i.code))
      .toContain("GROUP_NESTED");
  });

  it("summary column without aggregates fails closed", () => {
    const def = nestedDef();
    def.groups![0].nested!.summaryColumns = [
      { key: "mahd", widthMm: 50 }];
    expect(validateGroupDisplay(def).map((i) => i.code))
      .toContain("GROUP_NESTED");
  });

  it("sensitive detail column and overflow widths fail", () => {
    const def = nestedDef();
    def.groups![0].nested!.detailColumns = [
      { key: "secret", widthMm: 60 }];
    expect(validateGroupDisplay(def).map((i) => i.code))
      .toContain("GROUP_NESTED");
    const wide = nestedDef();
    wide.groups![0].nested!.summaryLabelWidthMm = 180;
    expect(validateGroupDisplay(wide).map((i) => i.code))
      .toContain("GROUP_NESTED");
  });

  it("authored group band and stale nested fail closed", () => {
    const def = nestedDef();
    def.bands = [...def.bands, {
      key: "gh", type: "GROUP_HEADER", groupKey: "g",
      height: mm(8),
      elements: [{ key: "x", type: "TEXT", text: "Ngày:",
        x: mm(0), y: mm(0), width: mm(20), height: mm(6) }],
    }];
    expect(validateGroupDisplay(def).map((i) => i.code))
      .toContain("GROUP_NESTED");
    const stale = nestedDef();
    stale.groups![0].displayMode = "MASTER_DETAIL";
    expect(validateGroupDisplay(stale).map((i) => i.code))
      .toContain("GROUP_NESTED");
  });

  it("setGroupDisplayMode seeds config and drops group bands", () => {
    const def = nestedDef();
    def.groups = [{ key: "g", field: "ngay", label: "Ngày" }];
    def.bands = [...def.bands,
      { key: "gh", type: "GROUP_HEADER", groupKey: "g",
        height: mm(8), elements: [] },
      { key: "gf", type: "GROUP_FOOTER", groupKey: "g",
        height: mm(8), elements: [] }];
    const nested = setGroupDisplayMode(def, "g", "NESTED_SUMMARY");
    expect(nested.groups?.[0].nested?.summaryColumns
      .map((c) => c.key)).toEqual(["doanhthu"]);
    expect(nested.groups?.[0].nested?.detailColumns
      .map((c) => c.key)).toContain("mahd");
    expect(nested.bands.some((b) => b.type === "GROUP_HEADER"
      || b.type === "GROUP_FOOTER")).toBe(false);
    const back = setGroupDisplayMode(nested, "g", "MASTER_DETAIL");
    expect(back.groups?.[0].nested).toBeUndefined();
    expect(back.bands.some((b) => b.type === "GROUP_HEADER"))
      .toBe(true);
  });

  it("defaultNestedConfig is generic over columns", () => {
    const def = nestedDef();
    const columns = def.bands[1].elements[0].table!.columns;
    const config = defaultNestedConfig(
      { key: "g", field: "ngay" }, columns, 186);
    expect(config.summaryColumns.map((c) => c.key))
      .toEqual(["doanhthu"]);
    expect(config.detailIndentMm).toBeGreaterThan(0);
    expect(config.summaryLabelWidthMm
      + config.summaryColumns[0].widthMm).toBeLessThanOrEqual(186);
  });

  it("nested stamps FLATTEN and blocks the native gate", () => {
    // Regression: wizard tables carry explicit NATIVE; switching
    // to nested without re-stamping made the server refuse the
    // save and the panel edit was silently lost on reload.
    const def = nestedDef();
    def.groups = [{ key: "g", field: "ngay", label: "Ngày" }];
    def.bands[1].elements[0].table!.engine = "NATIVE";
    const nested = setGroupDisplayMode(def, "g", "NESTED_SUMMARY");
    expect(nested.bands[1].elements[0].table?.engine)
      .toBe("FLATTEN");
    expect(nativeUnsupportedReasons(nested))
      .toContain("NESTED_SUMMARY_GROUP");
    expect(resolveReportEngine(nested)).toBe("FLATTEN");
    const regrouped = setGroups(nested, ["mahd"]);
    expect(regrouped.groups?.[0].displayMode)
      .toBe("NESTED_SUMMARY");
    expect(regrouped.groups?.[0].nested).toBeDefined();
  });
});
