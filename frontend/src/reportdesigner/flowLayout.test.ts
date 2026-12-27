import { describe, expect, it } from "vitest";
import {
  contentProfileFromRows, solveTableLayout,
} from "./columnLayout";
import {
  applyTableWizard, bandFlowRows, createEmptyReport,
  migrateFlowLayout,
} from "./designerModel";
import { mm, type ReportDefinition, type ReportElement } from "./reportTypes";

const fields = [
  { key: "item", label: "Tên hàng", type: "STRING" as const },
  { key: "qty", label: "Số lượng", type: "NUMBER" as const },
  { key: "amount", label: "Thành tiền", type: "MONEY" as const },
];

function tableElement(widthMode?: "CONTENT" | "AUTHORED"): ReportElement {
  return {
    key: "t", type: "TABLE", x: mm(0), y: mm(0),
    width: mm(186), height: mm(30),
    table: {
      repeatHeader: true, widthMode,
      overflowPolicy: "SHRINK_PROPORTIONAL",
      columns: [
        { key: "item", label: "Tên hàng", width: mm(70),
          expression: { kind: "FIELD", ref: "item" } },
        { key: "qty", label: "Số lượng", width: mm(30),
          expression: { kind: "FIELD", ref: "qty" } },
        { key: "amount", label: "Thành tiền", width: mm(30),
          format: "#,##0",
          expression: { kind: "FIELD", ref: "amount" },
          footerExpression: { kind: "AGGREGATE", ref: "amount",
            aggregate: "SUM" } },
      ],
    },
  } as ReportElement;
}

describe("flow layout IR (designer mirror)", () => {
  it("band rows stack by authored order, wrapping grows height", () => {
    const flow = bandFlowRows({
      key: "b", type: "GROUP_HEADER", height: mm(10),
      elements: [
        { key: "a", type: "TEXT", x: mm(0), y: mm(0),
          width: mm(80), height: mm(6), text: "Khách" },
        { key: "b2", type: "TEXT", x: mm(0), y: mm(8),
          width: mm(80), height: mm(6), text: "Ghi chú dài" },
      ],
    } as never);
    expect(flow.yByElementKey.get("a")).toBe(0);
    expect(flow.yByElementKey.get("b2")).toBeGreaterThanOrEqual(6);
    expect(flow.heightMm).toBeGreaterThan(10);
  });

  it("migration is idempotent and stamps layout v2", () => {
    const def = {
      bands: [], groups: [{ key: "g", field: "code",
        pageBreakPolicy: "CONTINUOUS" }],
    } as unknown as ReportDefinition;
    const once = migrateFlowLayout(def);
    const twice = migrateFlowLayout(once);
    expect(once.layout).toEqual({ version: 2, mode: "FLOW" });
    expect(JSON.stringify(twice)).toBe(JSON.stringify(once));
  });
});

describe("content-aware redistribution (designer mirror)", () => {
  const rows = Array.from({ length: 40 }, (_, i) => ({
    item: `ROW-${i} Thiết bị công nghiệp dài kiểm tra wrap`,
    qty: i % 9 + 1,
    amount: 987_654_321_000 + i,
  }));

  it("quantity releases, money and text expand, total fits", () => {
    const element = tableElement();
    const profile = contentProfileFromRows(element, fields, rows);
    const layout = solveTableLayout(element, fields, 273, 0, profile);
    const byKey = new Map(layout.leaves.map((l) => [l.key, l]));
    expect(byKey.get("qty")!.widthMm).toBeLessThan(30);
    expect(byKey.get("amount")!.widthMm).toBeGreaterThan(30);
    expect(byKey.get("item")!.widthMm).toBeGreaterThan(70);
    expect(layout.totalMm).toBeLessThanOrEqual(186.01);
    expect(layout.ok).toBe(true);
  });

  it("AUTHORED width mode keeps geometry, still profiles", () => {
    const element = tableElement("AUTHORED");
    const profile = contentProfileFromRows(element, fields, rows);
    // Profile feeds the CONTENT_UNDERFUNDED warning even when
    // authored geometry stands still (BE mirror).
    expect(profile.size).toBeGreaterThan(0);
    const layout = solveTableLayout(element, fields, 273, 0, profile);
    const byKey = new Map(layout.leaves.map((l) => [l.key, l]));
    expect(byKey.get("qty")!.widthMm).toBeGreaterThanOrEqual(29);
  });
});

describe("wizard re-run preserves authored policy (slice B)", () => {
  function authoredDef() {
    const def = createEmptyReport("inv", "Hoá đơn");
    def.dataset = {
      sourceType: "RECORD_TYPE", sourceKey: "sales_invoice_line",
      maxRows: 10000,
      fields: fields.map((f) => ({ ...f })),
    };
    const detail = def.bands.find((b) => b.type === "DETAIL")!;
    detail.elements.push({
      key: "t", type: "TABLE", x: mm(0), y: mm(0),
      width: mm(186), height: mm(30),
      table: {
        repeatHeader: false, headerMode: "NONE",
        widthMode: "AUTHORED",
        overflowPolicy: "SHRINK_PROPORTIONAL",
        footerMode: "PAGE",
        columns: [
          { key: "item", label: "Tên hàng", width: mm(90),
            shrinkPriority: 2, minWidth: mm(40), maxWidth: mm(120),
            expression: { kind: "FIELD", ref: "item" } },
          { key: "qty", label: "Số lượng", width: mm(30),
            shrinkPriority: 0, fixed: true,
            expression: { kind: "FIELD", ref: "qty" } },
          { key: "amount", label: "Thành tiền", width: mm(66),
            shrinkPriority: 0, format: "#,##0",
            expression: { kind: "FIELD", ref: "amount" } },
        ],
      },
    } as never);
    return def;
  }

  it("widthMode/headerMode NONE/shrinkPriority survive", () => {
    const { def: next } = applyTableWizard(authoredDef(), {
      fieldKeys: ["item", "qty", "amount"], groupFieldKeys: [],
      totals: [], repeatHeader: false,
    });
    const table = next.bands.find((b) => b.type === "DETAIL")!
      .elements.find((e) => e.type === "TABLE")!.table!;
    expect(table.widthMode).toBe("AUTHORED");
    expect(table.headerMode).toBe("NONE");
    expect(table.repeatHeader).toBe(false);
    expect(table.overflowPolicy).toBe("SHRINK_PROPORTIONAL");
    expect(table.footerMode).toBe("PAGE");
    const item = table.columns.find((c) => c.key === "item")!;
    expect(item.shrinkPriority).toBe(2);
    expect(item.minWidth?.value).toBe(40);
    expect(item.maxWidth?.value).toBe(120);
    expect(item.width.value).toBe(90);
    expect(table.columns.find((c) => c.key === "qty")!.fixed)
      .toBe(true);
  });

  it("toggling repeat on restores REPEAT, off gives FIRST", () => {
    const on = applyTableWizard(authoredDef(), {
      fieldKeys: ["item", "amount"], groupFieldKeys: [],
      totals: [], repeatHeader: true,
    }).def;
    const tableOn = on.bands.find((b) => b.type === "DETAIL")!
      .elements.find((e) => e.type === "TABLE")!.table!;
    expect(tableOn.headerMode).toBe("REPEAT");
    expect(tableOn.columns.map((c) => c.key))
      .toEqual(["item", "amount"]);
  });
});

describe("tiered shrink order (designer mirror)", () => {
  it("wrapping text shrinks before money under content overflow", () => {
    const element = tableElement();
    // Narrow usable width forces the content-aware tiered shrink.
    const rows = Array.from({ length: 30 }, (_, i) => ({
      item: `Thiết bị công nghiệp số ${i} mô tả dài để xuống dòng`,
      qty: 9,
      amount: 987_654_321_000,
    }));
    const profile = contentProfileFromRows(element, fields, rows);
    const layout = solveTableLayout(element, fields, 273, 120, profile);
    const byKey = new Map(layout.leaves.map((l) => [l.key, l]));
    expect(layout.totalMm).toBeLessThanOrEqual(120.01);
    // Money (priority 0) keeps its measured width; text absorbs.
    expect(byKey.get("amount")!.widthMm)
      .toBeGreaterThan(byKey.get("item")!.widthMm * 0.5);
    expect(byKey.get("qty")!.widthMm).toBeLessThanOrEqual(30);
  });
});

describe("integrator mirror (slice D/E/A)", () => {
  it("unknown layout is preserved, never downgraded", () => {
    const def = createEmptyReport("x", "X") as ReportDefinition;
    (def as { layout?: unknown }).layout =
      { version: 3, mode: "FLOW" };
    const migrated = migrateFlowLayout(def);
    expect((migrated as { layout?: unknown }).layout)
      .toEqual({ version: 3, mode: "FLOW" });
  });

  it("migration stamps widthMode CONTENT, keeps AUTHORED", () => {
    const def = createEmptyReport("x", "X");
    const detail = def.bands.find((b) => b.type === "DETAIL")!;
    detail.elements.push(tableElement(undefined));
    const migrated = migrateFlowLayout(def);
    const table = migrated.bands.find((b) => b.type === "DETAIL")!
      .elements.find((e) => e.type === "TABLE")!.table!;
    expect(table.widthMode).toBe("CONTENT");
    const authored = createEmptyReport("y", "Y");
    authored.bands.find((b) => b.type === "DETAIL")!
      .elements.push(tableElement("AUTHORED"));
    expect(migrateFlowLayout(authored).bands
      .find((b) => b.type === "DETAIL")!.elements
      .find((e) => e.type === "TABLE")!.table!.widthMode)
      .toBe("AUTHORED");
  });

  it("subtotal label substitutes {group}, appends multi-level", async () => {
    const { subtotalLabelText } = await import("./designerModel");
    expect(subtotalLabelText("Cộng {group}", "HD-001", false))
      .toBe("Cộng HD-001");
    expect(subtotalLabelText("Cộng", "2026-12", true))
      .toBe("Cộng 2026-12");
    expect(subtotalLabelText("Cộng", "Bút bi", false))
      .toBe("Cộng Bút bi");
    expect(subtotalLabelText("Cộng chứng từ", "HD-001", false))
      .toBe("Cộng chứng từ");
  });

  it("intrinsic segments break SKU, never money/date", async () => {
    const { intrinsicSegments } = await import("./columnLayout");
    expect(intrinsicSegments("HD-2026/001-A"))
      .toEqual(["HD-", "2026/001-", "A"]);
    expect(intrinsicSegments("987.654.321.000"))
      .toEqual(["987.654.321.000"]);
    expect(intrinsicSegments("31/12/2026")).toEqual(["31/12/2026"]);
  });

  it("solver warns FLOOR_OVERFLOW when floors exceed usable", () => {
    const element = tableElement();
    const rows = Array.from({ length: 20 }, () => ({
      item: "HD-2026/001-A màn hình cong siêu rộng",
      qty: 9, amount: 987_654_321_000,
    }));
    const profile = contentProfileFromRows(element, fields, rows);
    const layout = solveTableLayout(element, fields, 273, 25, profile);
    expect(layout.diagnostics.some(
      (d) => d.code === "FLOOR_OVERFLOW" && !d.error)).toBe(true);
  });
});
