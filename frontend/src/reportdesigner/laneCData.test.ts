import { describe, expect, it } from "vitest";
import { aggregateDecimal } from "./decimal";
import {
  aggregateGroupDecimal, aggregateGroupValues,
} from "./groupDisplay";
import { aggregateValues } from "./elementRender";
import { pagelessFooterValue } from "./pagelessWindow";
import {
  applyParameterChange, initialParameterValues,
  isParameterMissing, parameterSubmitValues,
  visibleParameterOptions,
} from "./parameterLogic";
import type {
  DatasetField, Expression, ReportParameter,
} from "./reportTypes";

/**
 * Lane C oracle, hand-computed: [2,4,4,4,5,5,7,9] mean 5,
 * population variance 4, population stddev 2. Pageless footer
 * values must equal the PDF Jasper variable result.
 */
const classic = [2, 4, 4, 4, 5, 5, 7, 9];

describe("lane C aggregates", () => {
  it("decimal variance/stddev/distinct exact", () => {
    expect(aggregateDecimal(classic, "VARIANCE")).toBe("4");
    expect(aggregateDecimal(classic, "STDDEV")).toBe("2");
    expect(aggregateDecimal(["1.0", "1.00", "2", null],
      "DISTINCT_COUNT")).toBe("2");
    expect(aggregateDecimal([], "VARIANCE")).toBeNull();
    expect(aggregateDecimal([], "STDDEV")).toBeNull();
    expect(aggregateDecimal([10], "STDDEV")).toBe("0");
    // [0,1,2]: variance 2/3, stddev sqrt(2/3) to 10 digits.
    expect(aggregateDecimal([0, 1, 2], "VARIANCE"))
      .toBe("0.6666666667");
    expect(aggregateDecimal([0, 1, 2], "STDDEV"))
      .toBe("0.8164965809");
  });

  it("group + element aggregates agree", () => {
    expect(aggregateGroupValues(classic, "VARIANCE")).toBe(4);
    expect(aggregateGroupValues(classic, "STDDEV")).toBe(2);
    expect(aggregateGroupValues(["A", "A", "B"],
      "DISTINCT_COUNT")).toBe(2);
    expect(aggregateGroupDecimal(["A", "A", "B", null],
      "DISTINCT_COUNT")).toBe("2");
    expect(aggregateGroupDecimal(classic, "STDDEV")).toBe("2");
    expect(aggregateValues(classic, "VARIANCE")).toBe(4);
    expect(aggregateValues(classic, "STDDEV")).toBe(2);
    expect(aggregateValues([1, 1, 2, null],
      "DISTINCT_COUNT")).toBe(2);
  });

  it("pageless footer equals PDF oracle, sensitive masked", () => {
    const fields: DatasetField[] = [
      { key: "code", label: "Mã", type: "STRING" },
      { key: "amount", label: "Số", type: "NUMBER" },
      { key: "salary", label: "Lương", type: "NUMBER",
        sensitive: true },
    ];
    const codes = ["A", "A", "B", "B", "C", "D", "E", "E"];
    const valueOf = (field: DatasetField, row: number) =>
      field.key === "code" ? codes[row]
        : String(classic[row]);
    const rows = classic.map((_, i) => i);
    const footer = (fn: string, ref: string): Expression => ({
      kind: "FUNCTION", function: fn,
      args: [{ kind: "FIELD", ref }],
    });
    expect(pagelessFooterValue(fields,
      footer("DISTINCT_COUNT", "code"), rows, valueOf))
      .toBe("5");
    expect(pagelessFooterValue(fields,
      footer("VARIANCE", "amount"), rows, valueOf)).toBe("4");
    expect(pagelessFooterValue(fields,
      footer("STDDEV", "amount"), rows, valueOf)).toBe("2");
    expect(pagelessFooterValue(fields,
      footer("STDDEV", "salary"), rows, valueOf)).toBe("•••");
    expect(pagelessFooterValue(fields,
      footer("DISTINCT_COUNT", "salary"), rows, valueOf))
      .toBe("•••");
  });
});

const params: ReportParameter[] = [
  { key: "province", label: "Tỉnh", type: "ENUM",
    required: false,
    options: [{ value: "HN", label: "Hà Nội" },
      { value: "HCM", label: "TP.HCM" }] },
  { key: "district", label: "Quận", type: "ENUM",
    required: false, dependsOn: "province",
    options: [
      { value: "BD", label: "Ba Đình", parentValue: "HN" },
      { value: "Q1", label: "Quận 1", parentValue: "HCM" },
    ] },
  { key: "ward", label: "Phường", type: "ENUM",
    required: false, dependsOn: "district",
    options: [{ value: "P1", label: "P1", parentValue: "BD" }] },
  { key: "statuses", label: "Trạng thái", type: "ENUM",
    required: true, multiValue: true,
    options: [{ value: "A", label: "A" }] },
  { key: "period", label: "Kỳ", type: "DATE_RANGE",
    required: true },
];

describe("lane C parameters", () => {
  it("cascade options follow parent, change resets descendants",
    () => {
      expect(visibleParameterOptions(params[1],
        { province: "HN" }).map((o) => o.value)).toEqual(["BD"]);
      expect(visibleParameterOptions(params[1], {})).toEqual([]);
      const next = applyParameterChange(params,
        { province: "HN", district: "BD", ward: "P1",
          statuses: ["A"] },
        "province", "HCM");
      expect(next.province).toBe("HCM");
      expect(next.district).toBe("");
      expect(next.ward).toBe("");
      expect(next.statuses).toEqual(["A"]);
    });

  it("missing + submit shapes for multi and date range", () => {
    expect(isParameterMissing(params[3], [])).toBe(true);
    expect(isParameterMissing(params[3], ["A"])).toBe(false);
    expect(isParameterMissing(params[4], null)).toBe(true);
    expect(isParameterMissing(params[4],
      { from: "2026-01-01", to: null })).toBe(false);
    expect(parameterSubmitValues(params,
      { period: null, statuses: [] }))
      .toEqual({ statuses: [] });
    expect(parameterSubmitValues(params,
      { period: { from: "2026-01-01", to: "2026-01-31" } }))
      .toEqual({ period: { from: "2026-01-01",
        to: "2026-01-31" } });
    expect(initialParameterValues(params)).toEqual({
      province: "", district: "", ward: "",
      statuses: [], period: null,
    });
  });

  it("untouched cascade preview sends no empty string (F-02)", () => {
    // First preview open: nothing chosen yet. The submit shape
    // must omit province/district/ward instead of sending ""
    // (server refused "" as out-of-options for the child).
    expect(parameterSubmitValues(params,
      initialParameterValues(params)))
      .toEqual({ statuses: [] });
    // Parent chosen, child reset to "" by the cascade: child
    // omitted, parent kept.
    const afterParent = applyParameterChange(params,
      { ...initialParameterValues(params), district: "BD" },
      "province", "HN");
    expect(parameterSubmitValues(params, afterParent))
      .toEqual({ province: "HN", statuses: [] });
    // Chosen child passes through; explicit null is omitted.
    expect(parameterSubmitValues(params,
      { province: "HN", district: "BD", ward: null }))
      .toEqual({ province: "HN", district: "BD" });
  });
});
