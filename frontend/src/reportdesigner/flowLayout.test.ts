import { describe, expect, it } from "vitest";
import {
  contentProfileFromRows, solveTableLayout,
} from "./columnLayout";
import { setLocale } from "../i18n";
import {
  applyTableWizard, bandFlowRows, buildTableElement,
  createEmptyReport, migrateFlowLayout, nativeUnsupportedReasons,
  validateLocal,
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

  it("canvas stacks two tables by authored height, print by row", () => {
    // PARITY28-B finding: wizard authors table 2 at y=34
    // (below table 1 height 30 + gap 4) but canvas flow
    // stacked by one detail row, drawing table 2 over
    // table 1's preview. Canvas geometry must keep order.
    const band = {
      key: "detail", type: "DETAIL", height: mm(68),
      elements: [
        { key: "t1", type: "TABLE", x: mm(0), y: mm(0),
          width: mm(186), height: mm(30) },
        { key: "t2", type: "TABLE", x: mm(0), y: mm(34),
          width: mm(186), height: mm(30) },
      ],
    } as never;
    const canvas = bandFlowRows(band, { canvasTableHeight: true });
    expect(canvas.yByElementKey.get("t1")).toBe(0);
    expect(canvas.yByElementKey.get("t2"))
      .toBeGreaterThanOrEqual(30);
    expect(canvas.heightMm).toBeGreaterThanOrEqual(60);
    const print = bandFlowRows(band);
    expect(print.yByElementKey.get("t2")).toBeLessThan(20);
  });

  it("empty seeded closing bands print zero height (C2)", () => {
    for (const type of ["SUMMARY", "GROUP_FOOTER"] as const) {
      const flow = bandFlowRows({
        key: "b", type, height: mm(12), elements: [],
      } as never);
      expect(flow.heightMm).toBe(0);
    }
    const authored = bandFlowRows({
      key: "b", type: "SUMMARY", height: mm(12),
      elements: [{ key: "a", type: "TEXT", x: mm(0), y: mm(0),
        width: mm(80), height: mm(6), text: "Ghi chú" }],
    } as never);
    expect(authored.heightMm).toBe(12);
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
    expect(table.engine).toBe("NATIVE");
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

describe("native capability gate (designer mirror)", () => {
  const el = (key: string, type: string,
    extra: Record<string, unknown> = {}): ReportElement => ({
    key, type, x: mm(0), y: mm(0), width: mm(60), height: mm(6),
    ...extra,
  } as ReportElement);

  function gateDef(): ReportDefinition {
    const def = createEmptyReport("gate", "Gate");
    def.dataset.sourceKey = "sale_line";
    def.dataset.fields = fields;
    def.bands.find((b) => b.type === "DETAIL")!
      .elements.push(tableElement(undefined));
    return def;
  }

  const engineOf = (def: ReportDefinition) => def.bands
    .flatMap((b) => b.elements)
    .find((e) => e.type === "TABLE")!.table!.engine;

  it("supported sole-detail table has no reasons, stamps NATIVE", () => {
    const def = gateDef();
    expect(nativeUnsupportedReasons(def)).toEqual([]);
    expect(engineOf(migrateFlowLayout(def))).toBe("NATIVE");
  });

  // IR->native slice A: every shape below is now lowered
  // natively (own generated subDataset per table), so none of
  // them is a gate reason any more and an absent engine stamps
  // NATIVE, not FLATTEN.
  it("slice A shapes native except detail span (S4)", () => {
    const cases: [string, (def: ReportDefinition) => void][] = [
      ["MULTIPLE_TABLES", (def) => {
        const second = tableElement(undefined);
        second.key = "t2";
        def.bands.find((b) => b.type === "SUMMARY")!
          .elements.push(second);
      }],
      ["TABLE_NOT_SOLE_DETAIL_ELEMENT", (def) => {
        def.bands.find((b) => b.type === "DETAIL")!
          .elements.push(el("note", "TEXT", { text: "x" }));
      }],
      ["MATRIX_BESIDE_TABLE", (def) => {
        def.bands.find((b) => b.type === "SUMMARY")!
          .elements.push(el("m", "MATRIX"));
      }],
      ["CROSSTAB_BESIDE_TABLE", (def) => {
        def.bands.find((b) => b.type === "SUMMARY")!
          .elements.push(el("c", "CROSSTAB"));
      }],
      ["SUBREPORT_BESIDE_TABLE", (def) => {
        def.bands.find((b) => b.type === "SUMMARY")!
          .elements.push(el("s", "SUBREPORT"));
      }],
      ["DETAIL_COL_SPAN", (def) => {
        def.bands.find((b) => b.type === "DETAIL")!
          .elements[0].table!.columns[0].colSpan = 2;
      }],
      ["DETAIL_ROW_SPAN", (def) => {
        def.bands.find((b) => b.type === "DETAIL")!
          .elements[0].table!.columns[0].rowSpan = 2;
      }],
      ["GROUP_BAND_ELEMENT", (def) => {
        def.bands.push({ key: "gh", type: "GROUP_HEADER",
          groupKey: "g", height: mm(8),
          elements: [el("img", "IMAGE")] });
      }],
      ["TABLE_PRINT_WHEN", (def) => {
        def.bands.find((b) => b.type === "DETAIL")!
          .elements[0].printWhen =
            { kind: "LITERAL", value: true } as never;
      }],
      ["GROUP_BAND_PRINT_WHEN", (def) => {
        def.bands.push({ key: "gf", type: "GROUP_FOOTER",
          groupKey: "g", height: mm(8), elements: [],
          printWhen: { kind: "LITERAL", value: true } as never });
      }],
    ];
    for (const [shape, mutate] of cases) {
      const def = gateDef();
      mutate(def);
      // S4: detail span is outside the gate and stamps
      // FLATTEN (validator then refuses the span itself).
      if (shape.startsWith("DETAIL_")) {
        expect(nativeUnsupportedReasons(def), shape)
          .toEqual([shape]);
        expect(engineOf(migrateFlowLayout(def)), shape)
          .toBe("FLATTEN");
      } else {
        expect(nativeUnsupportedReasons(def), shape)
          .toEqual([]);
        expect(engineOf(migrateFlowLayout(def)), shape)
          .toBe("NATIVE");
      }
    }
  });

  it("MERGE_ROWS_GROUP is the one remaining gate reason", () => {
    const def = gateDef();
    def.groups = [{ key: "g", field: "item",
      displayMode: "MERGE_ROWS" } as never];
    expect(nativeUnsupportedReasons(def))
      .toEqual(["MERGE_ROWS_GROUP"]);
    // Absent engine outside the gate stamps explicit FLATTEN.
    expect(engineOf(migrateFlowLayout(def))).toBe("FLATTEN");
    // No table: no native question, even with a merge group.
    const noTable = createEmptyReport("merge-only", "Merge");
    noTable.groups = def.groups;
    expect(nativeUnsupportedReasons(noTable)).toEqual([]);
  });

  it("explicit engines are never rewritten by migration", () => {
    for (const engine of ["FLATTEN", "NATIVE",
      "DYNAMICJASPER"] as const) {
      const def = gateDef();
      def.bands.find((b) => b.type === "DETAIL")!
        .elements[0].table!.engine = engine;
      def.bands.find((b) => b.type === "SUMMARY")!
        .elements.push(el("m", "MATRIX"));
      expect(engineOf(migrateFlowLayout(def))).toBe(engine);
    }
  });

  it("validateLocal refuses explicit NATIVE outside the gate", () => {
    const gateIssues = (def: ReportDefinition) =>
      validateLocal(def)
        .filter((i) => i.code === "REPORT_TABLE_ENGINE");

    const explicit = gateDef();
    explicit.bands.find((b) => b.type === "DETAIL")!
      .elements[0].table!.engine = "NATIVE";
    explicit.groups = [{ key: "g", field: "item",
      displayMode: "MERGE_ROWS" } as never];
    const issues = gateIssues(explicit);
    expect(issues).toHaveLength(1);
    expect(issues[0].severity).toBe("error");
    expect(issues[0].message).toContain("nhóm gom dòng");
    expect(issues[0].message).toContain("Dự phòng");

    // Absent (migration's call), explicit FLATTEN and supported
    // explicit NATIVE are not gate errors.
    const absent = gateDef();
    absent.groups = [{ key: "g", field: "item",
      displayMode: "MERGE_ROWS" } as never];
    expect(gateIssues(absent)).toEqual([]);
    const flatten = gateDef();
    flatten.bands.find((b) => b.type === "DETAIL")!
      .elements[0].table!.engine = "FLATTEN";
    flatten.groups = absent.groups;
    expect(gateIssues(flatten)).toEqual([]);
    // Slice A: explicit NATIVE beside a matrix is supported now.
    const beside = gateDef();
    beside.bands.find((b) => b.type === "DETAIL")!
      .elements[0].table!.engine = "NATIVE";
    beside.bands.find((b) => b.type === "SUMMARY")!
      .elements.push(el("m", "MATRIX"));
    expect(gateIssues(beside)).toEqual([]);
    const supported = gateDef();
    supported.bands.find((b) => b.type === "DETAIL")!
      .elements[0].table!.engine = "NATIVE";
    expect(gateIssues(supported)).toEqual([]);
  });
});

describe("native default at birth + wizard (FE QA 2026-12-27)", () => {
  const wizardConfig = {
    fieldKeys: ["item", "qty", "amount"], groupFieldKeys: [],
    totals: [], repeatHeader: true,
  };
  function wizardDef(engine?: string): ReportDefinition {
    const def = createEmptyReport("wiz", "Wizard");
    def.dataset.sourceKey = "sale_line";
    def.dataset.fields = fields.map((f) => ({ ...f }));
    if (engine !== "NONE") {
      const table = tableElement(undefined);
      if (engine) {
        table.table!.engine = engine as never;
      }
      def.bands.find((b) => b.type === "DETAIL")!
        .elements.push(table);
    }
    return def;
  }
  const wizardEngine = (def: ReportDefinition) =>
    applyTableWizard(def, wizardConfig).def.bands
      .flatMap((b) => b.elements)
      .find((e) => e.type === "TABLE")!.table!.engine;

  it("a newly built table is born NATIVE, never absent/FLATTEN", () => {
    const def = wizardDef("NONE");
    expect(buildTableElement(def, ["item", "amount"])
      .table!.engine).toBe("NATIVE");
  });

  it("fresh wizard table defaults NATIVE", () => {
    expect(wizardEngine(wizardDef("NONE"))).toBe("NATIVE");
  });

  it("wizard re-run keeps explicit engine, absent becomes NATIVE", () => {
    expect(wizardEngine(wizardDef("FLATTEN"))).toBe("FLATTEN");
    expect(wizardEngine(wizardDef("DYNAMICJASPER")))
      .toBe("DYNAMICJASPER");
    expect(wizardEngine(wizardDef("NATIVE"))).toBe("NATIVE");
    // Legacy absent engine: re-running the wizard must not
    // resurrect the old FLATTEN default.
    expect(wizardEngine(wizardDef(undefined))).toBe("NATIVE");
  });
});

describe("native gate order/dedup/fallback-all (FE QA 2026-12-27)", () => {
  const el = (key: string, type: string,
    extra: Record<string, unknown> = {}): ReportElement => ({
    key, type, x: mm(0), y: mm(0), width: mm(60), height: mm(6),
    ...extra,
  } as ReportElement);

  function gateDef(): ReportDefinition {
    const def = createEmptyReport("gate2", "Gate 2");
    def.dataset.sourceKey = "sale_line";
    def.dataset.fields = fields;
    def.bands.find((b) => b.type === "DETAIL")!
      .elements.push(tableElement(undefined));
    return def;
  }
  const enginesOf = (def: ReportDefinition) => def.bands
    .flatMap((b) => b.elements)
    .filter((e) => e.type === "TABLE")
    .map((e) => e.table!.engine);

  it("combined slice A shapes + merge: only MERGE_ROWS_GROUP", () => {
    const def = gateDef();
    const detail = def.bands.find((b) => b.type === "DETAIL")!;
    detail.elements[0].table!.columns[0].colSpan = 2;
    detail.elements[0].table!.columns[1].rowSpan = 2;
    detail.elements[0].printWhen =
      { kind: "LITERAL", value: true } as never;
    const second = tableElement(undefined);
    second.key = "t2";
    const summary = def.bands.find((b) => b.type === "SUMMARY")!;
    summary.elements.push(second, el("m1", "MATRIX"),
      el("m2", "MATRIX"), el("c", "CROSSTAB"));
    def.groups = [{ key: "g", field: "item",
      displayMode: "MERGE_ROWS" } as never];
    def.bands.push({ key: "gh", type: "GROUP_HEADER",
      groupKey: "g", height: mm(8),
      elements: [el("img", "IMAGE")],
      printWhen: { kind: "LITERAL", value: true } as never });
    // S4/S7: spans + merge group refuse; the rest is native.
    expect(nativeUnsupportedReasons(def))
      .toEqual(["DETAIL_COL_SPAN", "DETAIL_ROW_SPAN",
        "MERGE_ROWS_GROUP"]);
    // Without the merge group the spans still stamp FLATTEN.
    def.groups = [];
    expect(nativeUnsupportedReasons(def))
      .toEqual(["DETAIL_COL_SPAN", "DETAIL_ROW_SPAN"]);
    expect(enginesOf(migrateFlowLayout(def)))
      .toEqual(["FLATTEN", "FLATTEN"]);
  });

  it("matrix nested in a container beside table is native", () => {
    const def = gateDef();
    def.bands.find((b) => b.type === "SUMMARY")!.elements.push(
      el("box", "CONTAINER", { container: {
        children: [el("m", "MATRIX")],
      } }));
    expect(nativeUnsupportedReasons(def)).toEqual([]);
    expect(enginesOf(migrateFlowLayout(def))).toEqual(["NATIVE"]);
  });

  it("group bands of TEXT/FIELD/PAGE_NUMBER stay native", () => {
    const def = gateDef();
    def.groups = [{ key: "g", field: "item" } as never];
    def.bands.push(
      { key: "gh", type: "GROUP_HEADER", groupKey: "g",
        height: mm(8), elements: [
          el("label", "TEXT", { text: "Nhóm" }),
          el("value", "FIELD"),
        ] },
      { key: "gf", type: "GROUP_FOOTER", groupKey: "g",
        height: mm(8), elements: [el("page", "PAGE_NUMBER")] });
    expect(nativeUnsupportedReasons(def)).toEqual([]);
    expect(enginesOf(migrateFlowLayout(def))).toEqual(["NATIVE"]);
  });

  it("migration stamps EVERY absent table NATIVE (slice A),"
    + " idempotent, input untouched", () => {
    const def = gateDef();
    const second = tableElement(undefined);
    second.key = "t2";
    def.bands.find((b) => b.type === "SUMMARY")!
      .elements.push(second);
    const once = migrateFlowLayout(def);
    expect(enginesOf(once)).toEqual(["NATIVE", "NATIVE"]);
    expect(enginesOf(migrateFlowLayout(once)))
      .toEqual(["NATIVE", "NATIVE"]);
    // With a merge group the same two tables stamp FLATTEN.
    const merged = gateDef();
    const mergedSecond = tableElement(undefined);
    mergedSecond.key = "t2";
    merged.bands.find((b) => b.type === "SUMMARY")!
      .elements.push(mergedSecond);
    merged.groups = [{ key: "g", field: "item",
      displayMode: "MERGE_ROWS" } as never];
    expect(enginesOf(migrateFlowLayout(merged)))
      .toEqual(["FLATTEN", "FLATTEN"]);
    // Migration clones: the authored definition keeps absent
    // engines until the migrated copy is saved.
    expect(enginesOf(def)).toEqual([undefined, undefined]);
  });

  it("no table: no reasons, migration invents no engine", () => {
    const def = createEmptyReport("empty", "Empty");
    expect(nativeUnsupportedReasons(def)).toEqual([]);
    expect(enginesOf(migrateFlowLayout(def))).toEqual([]);
  });

  it("validateLocal: unknown engine fails closed, "
    + "Dynamic+merge warns (S12 FLATTEN resolution)",
    () => {
      const unknown = gateDef();
      unknown.bands.find((b) => b.type === "DETAIL")!
        .elements[0].table!.engine = "BOGUS" as never;
      expect(validateLocal(unknown)
        .filter((i) => i.code === "TABLE_ENGINE"))
        .toHaveLength(1);

      const dynamic = gateDef();
      dynamic.bands.find((b) => b.type === "DETAIL")!
        .elements[0].table!.engine = "DYNAMICJASPER";
      dynamic.groups = [{ key: "g", field: "item",
        displayMode: "MERGE_ROWS" } as never];
      const mergeIssues = validateLocal(dynamic)
        .filter((i) => i.code === "REPORT_ENGINE_MERGE_FLATTEN");
      expect(mergeIssues).toHaveLength(1);
      expect(mergeIssues[0].severity).toBe("warning");
      expect(mergeIssues[0].message).toContain("Dự phòng");
    });

  it("explicit NATIVE x2 tables + merge: one gate issue, EN"
    + " message resolved", () => {
    const def = gateDef();
    def.bands.find((b) => b.type === "DETAIL")!
      .elements[0].table!.engine = "NATIVE";
    const second = tableElement(undefined);
    second.key = "t2";
    second.table!.engine = "NATIVE";
    def.bands.find((b) => b.type === "SUMMARY")!
      .elements.push(second);
    def.groups = [{ key: "g", field: "item",
      displayMode: "MERGE_ROWS" } as never];
    try {
      setLocale("en");
      const issues = validateLocal(def)
        .filter((i) => i.code === "REPORT_TABLE_ENGINE");
      expect(issues).toHaveLength(1);
      expect(issues[0].message)
        .toContain("a merged-rows group");
      expect(issues[0].message).toContain("Fallback");
      expect(issues[0].message).not.toContain("{0}");
    } finally {
      setLocale("vi");
    }
  });
});
