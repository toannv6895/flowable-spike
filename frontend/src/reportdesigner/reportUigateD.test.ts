import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import {
  amountWordsVi, applyTemplate, createEmptyReport,
} from "./designerModel";
import { pivotRows, aggregateValues } from "./elementRender";
import { mm } from "./reportTypes";

describe("UI Gate D: amount in words (hoá đơn/phiếu thu)", () => {
  it("reads VN amounts like the printed forms", () => {
    expect(amountWordsVi(0)).toBe("Không");
    expect(amountWordsVi(15)).toBe("Mười lăm");
    expect(amountWordsVi(21)).toBe("Hai mươi mốt");
    expect(amountWordsVi(105)).toBe("Một trăm lẻ năm");
    expect(amountWordsVi(3_000_000)).toBe("Ba triệu");
    expect(amountWordsVi(4_016_200))
      .toBe("Bốn triệu không trăm mười sáu nghìn hai trăm");
    expect(amountWordsVi(50_000_000)).toBe("Năm mươi triệu");
    expect(amountWordsVi(27_500_000))
      .toBe("Hai mươi bảy triệu năm trăm nghìn");
    expect(amountWordsVi(-1500)).toBe("Âm một nghìn năm trăm");
    expect(amountWordsVi(1.5)).toBe("Một phẩy năm");
    expect(amountWordsVi(1e15)).toBe("Một triệu tỷ");
    expect(amountWordsVi(1e18)).toBeNull();
    expect(amountWordsVi(Number.NaN)).toBeNull();
  });
});

describe("UI Gate D: dashboard/KPI template", () => {
  it("builds KPI cards + chart + crosstab from current fields", () => {
    const def = createEmptyReport("dash", "Tổng quan");
    def.dataset.fields = [
      { key: "region", label: "Khu vực", type: "STRING" },
      { key: "channel", label: "Kênh", type: "STRING" },
      { key: "amount", label: "Doanh thu", type: "MONEY" },
      { key: "cost", label: "Chi phí", type: "MONEY" },
      { key: "salary", label: "Lương", type: "MONEY", sensitive: true },
    ];
    const next = applyTemplate(def, "dashboard");
    const detail = next.bands.find((b) => b.type === "DETAIL")!;
    // Aggregates live in Summary (validator placement contract);
    // KPI cards stay in Detail.
    const summary = next.bands.find((b) => b.type === "SUMMARY")!;
    const types = summary.elements.map((e) => e.type);
    expect(types).toContain("CHART");
    expect(types).toContain("CROSSTAB");
    const kpis = detail.elements.filter((e) => e.type === "CONTAINER");
    expect(kpis).toHaveLength(2);
    const refs = kpis.flatMap((k) => (k.container?.children ?? [])
      .map((c) => c.expression?.ref));
    expect(refs).toEqual(expect.arrayContaining(["amount", "cost"]));
    expect(refs).not.toContain("salary");
    // KPI cards sit side by side without overlap
    const [a, b] = kpis;
    expect(a.x.value + a.width.value).toBeLessThanOrEqual(b.x.value);
  });

  it("no money field -> definition unchanged", () => {
    const def = createEmptyReport("dash", "Tổng quan");
    def.dataset.fields = [
      { key: "region", label: "Khu vực", type: "STRING" }];
    expect(applyTemplate(def, "dashboard")).toBe(def);
  });
});

describe("UI Gate D: pivot totals + large", () => {
  const rows = Array.from({ length: 10_000 }, (_, i) => ({
    r: "R" + (i % 50), c: "C" + (i % 20), v: i % 7,
  }));
  it("average totals recompute over raw values, fast at 10k rows", () => {
    const started = Date.now();
    const pivot = pivotRows(rows, "r", "c", "v", "AVERAGE",
      (v) => typeof v === "number" ? v : null, String);
    const grand = pivot.grand;
    const rowTotal = pivot.rowTotal("R1");
    expect(Date.now() - started).toBeLessThan(1000);
    const expected = rows.reduce((a, r) => a + r.v, 0) / rows.length;
    expect(grand).toBeCloseTo(expected, 10);
    const r1 = rows.filter((r) => r.r === "R1");
    expect(rowTotal).toBeCloseTo(
      r1.reduce((a, r) => a + r.v, 0) / r1.length, 10);
  });
  it("min/max over large arrays do not spread", () => {
    const big = Array.from({ length: 200_000 }, (_, i) => i);
    expect(aggregateValues(big, "MAX")).toBe(199_999);
    expect(aggregateValues(big, "MIN")).toBe(0);
  });
});

describe("UI Gate D: no duplicate properties (TOC/SUBREPORT)", () => {
  it("designer source has one TOC maxLevel and one subreport picker", () => {
    const src = readFileSync(
      new URL("./ReportDesigner.tsx", import.meta.url), "utf8");
    expect(src.match(/reportDesigner\.maxLevel/g)).toHaveLength(1);
    expect(src).not.toContain("toc: { maxLevel: v ?? 3 },");
    expect(src.match(/reportDesigner\.subreportLabel/g)).toHaveLength(1);
    void mm;
  });
});

describe("Integrator carry-over 2026-12-26", () => {
  it("group header reads empty group as (Không có giá trị)", async () => {
    const { applyTableWizard } = await import("./designerModel");
    const def = createEmptyReport("grp", "Nhóm");
    def.dataset.sourceKey = "sale";
    def.dataset.fields = [
      { key: "customer", label: "Khách hàng", type: "STRING" },
      { key: "amount", label: "Tiền", type: "MONEY" },
    ];
    const { def: next } = applyTableWizard(def, {
      fieldKeys: ["customer", "amount"],
      groupFieldKeys: ["customer"],
      totals: [],
    });
    const header = next.bands.find((b) => b.type === "GROUP_HEADER");
    const field = header?.elements.find((e) => e.type === "FIELD");
    expect(field?.expression?.function).toBe("COALESCE");
    expect(field?.expression?.args?.[1]).toEqual({
      kind: "LITERAL", value: "(Không có giá trị)",
    });
  });

  it("table wizard defaults all columns, system toggle stays", () => {
    // R7 BLIND-08 superseded slice(0,5): every column defaults
    // on except declared sensitive; system toggle still hides
    // unselected system fields from the picker list.
    const src = readFileSync(
      new URL("./TableWizard.tsx", import.meta.url), "utf8");
    expect(src).toContain("SYSTEM_FIELD_KEYS");
    expect(src).toContain("tableShowSystemFields");
    expect(src).toContain("wizardDefaultColumns");
    expect(src).not.toContain("slice(0, 5)");
  });
});

describe("Integrator Pageless group header", () => {
  it("evaluates COALESCE empty-group label like PDF", () => {
    const src = readFileSync(
      new URL("./PagelessViewer.tsx", import.meta.url), "utf8");
    expect(src).toContain("COALESCE");
    expect(src).toContain("args?.[1]?.value");
  });
});
