import { describe, expect, it } from "vitest";
import {
  aclEntriesFromPermissions,
  createEmptyReport,
  mergeAclEntries,
  patchVariable,
  permissionsFromAclEntries,
  setDynamicColumn,
  setPermissionGroups,
  validateLocal,
} from "./designerModel";
import { parseReportDefinition } from "./reportApi";
import {
  mm, reportFontCss, REPORT_FONT_FAMILIES,
  type ReportDefinition, type TableColumn,
} from "./reportTypes";

/** Slice C: schema fields the designer could not author before
 *  (permissions/style/variable/band/dataset detail+filters/
 *  dynamic column/parameter options) — model, validator mirror
 *  and save/reload round-trip. */

function base(): ReportDefinition {
  const def = createEmptyReport("invoice", "Hoá đơn");
  def.dataset = {
    sourceType: "RECORD_TYPE",
    sourceKey: "sales_invoice",
    maxRows: 10000,
    fields: [
      { key: "customer", label: "Khách hàng", type: "STRING" },
      { key: "amount", label: "Thành tiền", type: "MONEY" },
    ],
  };
  return def;
}

const codes = (def: ReportDefinition) =>
  validateLocal(def).map((i) => i.code);

describe("permissions", () => {
  it("set/normalize/clear groups per action", () => {
    let def = setPermissionGroups(base(), "export",
      [" ke-toan ", "ke-toan", "quan-ly"]);
    expect(def.permissions).toEqual({
      exportGroups: ["ke-toan", "quan-ly"],
    });
    def = setPermissionGroups(def, "export", []);
    expect(def.permissions).toBeUndefined();
  });

  it("acl round-trip preserves deny and per-user entries", () => {
    const permissions = {
      viewGroups: ["ke-toan"], exportGroups: ["quan-ly"],
    };
    const entries = aclEntriesFromPermissions(permissions);
    expect(entries).toContainEqual({
      subjectType: "group", subjectId: "quan-ly",
      action: "export", effect: "allow",
    });
    expect(permissionsFromAclEntries(entries)).toEqual(permissions);
    const existing = [
      ...entries,
      { subjectType: "group", subjectId: "thuc-tap",
        action: "export", effect: "deny" },
      { subjectType: "user", subjectId: "u1",
        action: "view", effect: "allow" },
    ];
    const merged = mergeAclEntries(existing, {
      viewGroups: ["kiem-toan"],
    });
    expect(merged).toContainEqual(existing[2]);
    expect(merged).toContainEqual(existing[3]);
    expect(merged).not.toContainEqual(entries[0]);
    expect(permissionsFromAclEntries(merged)).toEqual({
      viewGroups: ["kiem-toan"],
    });
  });

  it("validator refuses blank/duplicate/oversized groups", () => {
    const def = base();
    def.permissions = { viewGroups: ["ke-toan", "ke-toan"] };
    expect(codes(def)).toContain("PERMISSIONS");
    def.permissions = { viewGroups: [" "] };
    expect(codes(def)).toContain("PERMISSIONS");
    def.permissions = {
      viewGroups: Array.from({ length: 101 }, (_, i) => `g${i}`),
    };
    expect(codes(def)).toContain("PERMISSIONS");
    def.permissions = { viewGroups: ["ke-toan"] };
    expect(codes(def)).not.toContain("PERMISSIONS");
  });
});

describe("style fontFamily", () => {
  it("allowlist only", () => {
    const def = base();
    def.styles = [{ key: "s1", fontFamily: "Comic Sans MS" }];
    expect(codes(def)).toContain("STYLE_FONT_FAMILY");
    def.styles = [{ key: "s1", fontFamily: "DejaVu Sans",
      fontSizePt: 100, color: "red" }];
    expect(codes(def)).toContain("STYLE_FONT_SIZE");
    expect(codes(def)).toContain("STYLE_COLOR");
    def.styles = [{ key: "s1", fontFamily: "Noto Emoji",
      fontSizePt: 11, color: "#112233", align: "JUSTIFY" }];
    expect(codes(def)).not.toContain("STYLE_FONT_FAMILY");
  });

  // S16: Mono lacks 22/57 VI glyphs, Noto Emoji none; the
  // screen stack must carry the same DejaVu Sans fallback the
  // print font sets (Report Mono / Report Sans) declare.
  it("every family stack carries a Vietnamese fallback", () => {
    for (const family of REPORT_FONT_FAMILIES) {
      expect(reportFontCss(family), family)
        .toContain("'DejaVu Sans'");
    }
    expect(reportFontCss("DejaVu Sans Mono"))
      .toMatch(/^'DejaVu Sans Mono', 'DejaVu Sans',/);
    expect(reportFontCss("Noto Emoji"))
      .toMatch(/^'DejaVu Sans', 'Noto Sans CJK SC', 'Noto Emoji',/);
    expect(reportFontCss("Report Sans")).toContain("'Noto Emoji'");
    // Unregistered family never reaches the stack as-is.
    expect(reportFontCss("Comic Sans MS"))
      .not.toContain("Comic Sans");
  });
});

describe("variable increment/reset", () => {
  it("patch drops stale group refs", () => {
    const def = base();
    def.groups = [{ key: "g1", field: "customer" }];
    def.variables = [{
      key: "total", calculation: "SUM", resetScope: "GROUP",
      resetGroup: "g1", incrementScope: "GROUP",
      incrementGroup: "g1", evaluationTime: "GROUP",
      expression: { kind: "FIELD", ref: "amount" },
    }];
    const next = patchVariable(def, "total", {
      resetScope: "REPORT", incrementScope: undefined,
    });
    expect(next.variables?.[0].resetGroup).toBeUndefined();
    expect(next.variables?.[0].incrementGroup).toBeUndefined();
    expect(next.variables?.[0].incrementScope).toBeUndefined();
  });

  it("validator refuses unknown scope and missing group", () => {
    const def = base();
    def.variables = [{
      key: "total", calculation: "MEDIAN", resetScope: "GROUP",
      evaluationTime: "LATER",
      expression: { kind: "FIELD", ref: "amount" },
    }];
    expect(codes(def)).toContain("VARIABLE_SCOPE");
    expect(codes(def)).toContain("VARIABLE_GROUP");
    def.groups = [{ key: "g1", field: "customer" }];
    def.variables = [{
      key: "total", calculation: "SUM", resetScope: "GROUP",
      resetGroup: "g1", incrementScope: "PAGE",
      evaluationTime: "GROUP",
      expression: { kind: "FIELD", ref: "amount" },
    }];
    expect(codes(def)).not.toContain("VARIABLE_SCOPE");
    expect(codes(def)).not.toContain("VARIABLE_GROUP");
  });
});

describe("parameter options", () => {
  it("ENUM needs unique labelled options and default inside", () => {
    const def = base();
    def.parameters = [{
      key: "status", label: "Trạng thái", type: "ENUM",
      required: true, options: [],
    }];
    expect(codes(def)).toContain("PARAM_OPTIONS");
    def.parameters[0].options = [
      { value: "open", label: "Mở" },
      { value: "open", label: "Mở 2" },
    ];
    expect(codes(def)).toContain("PARAM_OPTIONS");
    def.parameters[0].options = [{ value: "open", label: "Mở" }];
    def.parameters[0].defaultValue = "closed";
    expect(codes(def)).toContain("PARAM_DEFAULT_OPTION");
    def.parameters[0].defaultValue = "open";
    expect(codes(def)).not.toContain("PARAM_OPTIONS");
    expect(codes(def)).not.toContain("PARAM_DEFAULT_OPTION");
  });

  it("legacy SELECT/MONEY parameter types are refused", () => {
    const def = base();
    def.parameters = [{
      key: "p1", label: "P1", type: "SELECT", required: false,
    }];
    expect(codes(def)).toContain("PARAM_TYPE");
  });

  it("filter must point at a declared field/operator", () => {
    const def = base();
    def.parameters = [{
      key: "cust", label: "Khách", type: "STRING", required: false,
      filter: { field: "nope", op: "EQ" },
    }];
    expect(codes(def)).toContain("PARAM_FILTER");
    def.parameters[0].filter = { field: "customer", op: "CONTAINS" };
    expect(codes(def)).not.toContain("PARAM_FILTER");
  });
});

describe("dataset detail and filters", () => {
  it("detail needs a valid childField and fields", () => {
    const def = base();
    def.dataset.detail = { childField: "9bad", fields: [] };
    expect(codes(def)).toContain("DATASET_DETAIL");
    def.dataset.detail = {
      childField: "lines",
      fields: [{ key: "item", label: "Hàng", type: "STRING" }],
    };
    expect(codes(def)).not.toContain("DATASET_DETAIL");
  });

  it("fixed filter needs field, operator and parameter", () => {
    const def = base();
    def.parameters = [{
      key: "cust", label: "Khách", type: "STRING", required: false,
    }];
    def.dataset.filters = [{
      field: "customer", operator: "EQ", parameter: "missing",
    }];
    expect(codes(def)).toContain("DATASET_FILTER");
    def.dataset.filters[0].parameter = "cust";
    expect(codes(def)).not.toContain("DATASET_FILTER");
  });
});

describe("dynamic column", () => {
  const column = (): TableColumn => ({
    key: "c1", label: "C1", width: mm(30),
    expression: { kind: "FIELD", ref: "amount" },
    footerExpression: {
      kind: "FUNCTION", function: "SUM",
      args: [{ kind: "FIELD", ref: "amount" }],
    },
  });

  it("enabling normalises, disabling rebinds", () => {
    const dynamic = setDynamicColumn(column(), true, "customer");
    expect(dynamic.dynamic).toBe(true);
    expect(dynamic.expression).toEqual({ kind: "FIELD", ref: "*" });
    expect(dynamic.footerExpression).toBeUndefined();
    expect(dynamic.visible).toBe(true);
    const back = setDynamicColumn(dynamic, false, "customer");
    expect(back.dynamic).toBeUndefined();
    expect(back.expression).toEqual(
      { kind: "FIELD", ref: "customer" });
  });

  it("validator refuses two dynamic columns", () => {
    const def = base();
    const table = {
      columns: [
        setDynamicColumn(column(), true, "customer"),
        { ...setDynamicColumn(column(), true, "customer"),
          key: "c2" },
      ],
      repeatHeader: true,
    };
    def.bands = def.bands.map((band) => band.type === "DETAIL"
      ? { ...band, elements: [{
          key: "t1", type: "TABLE" as const,
          x: mm(0), y: mm(0), width: mm(100), height: mm(20),
          table,
        }] }
      : band);
    expect(codes(def)).toContain("DYNAMIC_COLUMN");
  });
});

describe("save/reload round-trip", () => {
  it("every authored field survives JSON save and parse", () => {
    const def = base();
    def.permissions = {
      viewGroups: ["ke-toan"], exportGroups: ["quan-ly"],
    };
    def.styles = [{ key: "s1", fontFamily: "DejaVu Sans",
      align: "JUSTIFY", bold: true }];
    def.groups = [{ key: "g1", field: "customer" }];
    def.variables = [{
      key: "total", calculation: "SUM", resetScope: "GROUP",
      resetGroup: "g1", incrementScope: "GROUP",
      incrementGroup: "g1", evaluationTime: "GROUP",
      expression: { kind: "FIELD", ref: "amount" },
    }];
    def.parameters = [{
      key: "status", label: "Trạng thái", type: "ENUM",
      required: true, sensitive: true,
      options: [{ value: "open", label: "Mở" }],
      defaultValue: "open",
      filter: { field: "customer", op: "CONTAINS" },
    }];
    def.dataset.detail = {
      childField: "lines",
      fields: [{ key: "item", label: "Hàng", type: "STRING",
        sensitive: true, source: "itemName" }],
    };
    def.dataset.filters = [{
      field: "customer", operator: "EQ", parameter: "status",
    }];
    def.bands = def.bands.map((band) => band.type === "DETAIL"
      ? { ...band, keepWithNext: false, keepWithPrevious: true }
      : band);
    const parsed = parseReportDefinition(
      JSON.stringify(def), def.key, def.name);
    expect(parsed).toEqual(def);
    expect(codes(def)).not.toContain("PERMISSIONS");
    expect(codes(def)).not.toContain("VARIABLE_GROUP");
  });
});
