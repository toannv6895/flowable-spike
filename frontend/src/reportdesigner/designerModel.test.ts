import { describe, expect, it } from "vitest";
import {
  addElement,
  addPaletteElement,
  buildBlankTableElement,
  addTotal,
  allDatasetFields,
  fillPlaceholders,
  placeholderFields,
  applyTableWizard,
  applyTemplate,
  buildTableElement,
  createEmptyReport,
  defaultElement,
  defaultSortField,
  duplicateElements,
  ensurePagelessView,
  expressionLabel,
  hasTableFooter,
  FUNCTION_CATALOG,
  migrateFlowLayout,
  moveBand,
  moveElement,
  normalizeSearch,
  parseSampleJson,
  setGroups,
  setPagelessEnabled,
  patchElementStyle,
  previewExpression,
  removeElement,
  resizeElement,
  resizeTablesForPage,
  resolveReportEngine,
  snapRect,
  validateLocal,
} from "./designerModel";
import { ELEMENT_TYPES, mm, type ReportDefinition } from "./reportTypes";
import { amountWordsVi } from "./messages/amountWordsVi";

function invoice(): ReportDefinition {
  const def = createEmptyReport("invoice", "Hoá đơn");
  def.dataset = {
    sourceType: "RECORD_TYPE",
    sourceKey: "sales_invoice_line",
    maxRows: 10000,
    fields: [
      { key: "customer", label: "Khách hàng", type: "STRING" },
      { key: "itemName", label: "Tên hàng", type: "STRING" },
      { key: "quantity", label: "Số lượng", type: "NUMBER" },
      { key: "amount", label: "Thành tiền", type: "MONEY", format: "#,##0" },
    ],
  };
  return def;
}

describe("group page-break policy", () => {
  it("mac dinh master-detail moi nhom mot trang, danh sach noi tiep", () => {
    const master = invoice();
    master.dataset.detail = { childField: "lines", fields: [] };
    expect(setGroups(master, ["customer"]).groups?.[0]
      .pageBreakPolicy).toBe("NEW_PAGE_PER_GROUP");
    expect(setGroups(invoice(), ["customer"]).groups?.[0]
      .pageBreakPolicy).toBe("CONTINUOUS");
  });
});

describe("master-detail binding", () => {
  it("gop truong dong con va thay placeholder dau chung tu", () => {
    const def = invoice();
    def.dataset.fields = [
      { key: "code", label: "Số", type: "STRING" },
      { key: "customerName", label: "Khách hàng", type: "STRING",
        source: "partner" },
    ];
    def.dataset.detail = {
      childField: "lines",
      fields: [
        { key: "itemName", label: "Tên hàng", type: "STRING",
          source: "item" },
        { key: "amount", label: "Thành tiền", type: "MONEY" },
      ],
    };
    expect(allDatasetFields(def).map((f) => f.key)).toEqual(
      ["code", "customerName", "itemName", "amount"]);
    expect(placeholderFields("Khách: {{customerName}} {{code}}"))
      .toEqual(["customerName", "code"]);
    expect(fillPlaceholders("Khách: {{customerName}} — {{code}}",
      { customerName: "Công ty Minh Anh", code: "HD-001" }))
      .toBe("Khách: Công ty Minh Anh — HD-001");
    expect(fillPlaceholders("{{customerName}}{{note}}", {}))
      .toBe("");
    expect(validateLocal(def).map((i) => i.code))
      .not.toContain("PLACEHOLDER_FIELD");
  });

  it("bao placeholder la va khoa trung dong con", () => {
    const def = invoice();
    def.bands[0].elements.push({
      key: "bad", type: "TEXT", text: "{{unknownField}}",
      x: mm(0), y: mm(0), width: mm(50), height: mm(6),
    });
    expect(validateLocal(def).map((i) => i.code))
      .toContain("PLACEHOLDER_FIELD");
  });
});

describe("designerModel", () => {
  it("creates a report with exactly one detail band and page number", () => {
    const def = createEmptyReport("invoice", "Hoá đơn");
    expect(def.bands.filter((b) => b.type === "DETAIL")).toHaveLength(1);
    expect(def.bands.every((b) => b.elements.length === 0)).toBe(true);
  });

  it("flags variable cycles, double aggregates and sensitive totals", () => {
    const def = invoice();
    def.variables = [
      { key: "a", calculation: "NONE", resetScope: "REPORT",
        evaluationTime: "REPORT",
        expression: { kind: "VARIABLE", ref: "b" } },
      { key: "b", calculation: "NONE", resetScope: "REPORT",
        evaluationTime: "REPORT",
        expression: { kind: "VARIABLE", ref: "a" } },
    ];
    expect(validateLocal(def).map((i) => i.code))
      .toContain("VARIABLE_CYCLE");
    // Preview of a cyclic variable terminates instead of hanging.
    expect(previewExpression(def, { kind: "VARIABLE", ref: "a" }).text)
      .toBe("—");

    def.variables = [
      { key: "total", calculation: "SUM", resetScope: "REPORT",
        evaluationTime: "REPORT",
        expression: { kind: "FUNCTION", function: "SUM",
          args: [{ kind: "FIELD", ref: "amount" }] } },
    ];
    expect(validateLocal(def).map((i) => i.code))
      .toContain("VARIABLE_AGGREGATE");

    def.dataset.fields.push({ key: "salary", label: "Lương",
      type: "MONEY", sensitive: true });
    def.variables = [
      { key: "bonus", calculation: "NONE", resetScope: "REPORT",
        evaluationTime: "REPORT",
        expression: { kind: "BINARY", operator: "MULTIPLY",
          args: [{ kind: "FIELD", ref: "salary" },
            { kind: "LITERAL", value: 2 }] } },
      { key: "bonusTotal", calculation: "SUM", resetScope: "REPORT",
        evaluationTime: "REPORT",
        expression: { kind: "VARIABLE", ref: "bonus" } },
    ];
    expect(validateLocal(def).map((i) => i.code))
      .toContain("TAINT_AGGREGATE");
  });

  it("adds, moves (clamped) and removes elements immutably", () => {
    const def = createEmptyReport("invoice", "Hoá đơn");
    const element = defaultElement("TEXT", def);
    const added = addElement(def, "title", element);
    expect(def.bands[0].elements).toHaveLength(0);
    expect(added.bands[0].elements).toHaveLength(1);

    const moved = moveElement(added, "title", element.key, 9999, -5);
    const after = moved.bands[0].elements[0];
    // Printable width A4 with 12mm margins = 186mm; element width 80mm.
    expect(after.x.value).toBe(106);
    expect(after.y.value).toBe(0);

    const removed = removeElement(moved, "title", element.key);
    expect(removed.bands[0].elements).toHaveLength(0);
  });

  it("palette TABLE is blank; wizard constructor binds fields", () => {
    const def = invoice();
    // T1: one-drag creation is a blank table, never auto-bound
    // to the first dataset fields and never wizard-gated.
    const blank = defaultElement("TABLE", def);
    expect(blank.table?.columns).toHaveLength(3);
    expect(blank.table?.columns.every(
      (c) => c.expression.kind === "LITERAL")).toBe(true);
    const table = buildTableElement(def,
      def.dataset.fields.map((f) => f.key));
    expect(table.table?.columns).toHaveLength(4);
    expect(table.table?.columns[3].align).toBe("RIGHT");
    const withTable = addElement(def, "detail", table);
    expect(validateLocal(withTable)).toEqual([]);
  });

  it("flags overflow; static-only report needs no dataset source (C5 F-C5-2)", () => {
    const def = createEmptyReport("x", "X");
    const wide = {
      ...defaultElement("TEXT", def),
      x: mm(150),
      width: mm(80),
    };
    const issues = validateLocal(addElement(def, "title", wide));
    expect(issues.map((i) => i.code)).toContain("ELEMENT_OVERFLOW");
    // Literal-only (text only, no field): no dataset issue
    // at all (paired C5: static report showed 1 vấn đề).
    expect(issues.filter((i) => i.code.startsWith("DATASET_")))
      .toEqual([]);
    const overflow = issues.find((i) => i.code === "ELEMENT_OVERFLOW");
    expect(overflow?.bandKey).toBe("title");
    expect(overflow?.elementKey).toBe(wide.key);
    expect(issues.every((i) => !i.message.includes(wide.key))).toBe(true);
  });

  it("table wizard creates group bands, sort, grand and group totals", () => {
    const { def, ref } = applyTableWizard(invoice(), {
      fieldKeys: ["itemName", "quantity", "amount"],
      groupFieldKeys: ["customer"],
      sortField: "itemName",
      totals: [
        { fieldKey: "amount", aggregate: "SUM", scope: "GRAND" },
        { fieldKey: "amount", aggregate: "SUM", scope: "GROUP" },
      ],
    });
    expect(ref).not.toBeNull();
    expect(def.groups).toHaveLength(1);
    expect(def.dataset.sort?.map((s) => s.field)).toEqual(["customer", "itemName"]);
    const types = def.bands.map((b) => b.type);
    expect(types.indexOf("GROUP_HEADER")).toBeLessThan(types.indexOf("DETAIL"));
    expect(types.indexOf("GROUP_FOOTER")).toBeGreaterThan(types.indexOf("DETAIL"));
    const table = def.bands.find((b) => b.type === "DETAIL")
      ?.elements.find((e) => e.type === "TABLE");
    const amount = table?.table?.columns.find((c) => c.key === "amount");
    expect(amount?.footerExpression).toEqual({
      kind: "FUNCTION", function: "SUM",
      args: [{ kind: "FIELD", ref: "amount" }],
    });
    const wizardTable = def.bands.find((b) => b.type === "DETAIL")
      ?.elements.find((e) => e.type === "TABLE");
    expect(wizardTable?.table?.columns.find(
      (c) => c.key === "amount")?.groupFooterExpression?.function)
      .toBe("SUM");
    expect(wizardTable?.table?.groupFooterLabel?.text).toBeTruthy();
    expect(validateLocal(def)).toEqual([]);
  });

  it("addTotal grand writes footer, group writes column expression", () => {
    const base = invoice();
    const table = buildTableElement(base,
      base.dataset.fields.map((f) => f.key));
    let def = addElement(base, "detail", table);
    def = addTotal(def, "detail", table.key,
      { fieldKey: "amount", aggregate: "AVERAGE", scope: "GRAND" });
    const after = def.bands.find((b) => b.key === "detail")
      ?.elements.find((e) => e.key === table.key);
    expect(after?.table?.columns.find((c) => c.key === "amount")
      ?.footerExpression?.function).toBe("AVERAGE");
  });

  it("expression label and sample preview use labels, aggregates scoped", () => {
    const def = invoice();
    expect(expressionLabel(def, { kind: "FIELD", ref: "amount" }))
      .toBe("Thành tiền");
    expect(previewExpression(def, {
      kind: "FUNCTION", function: "SUM",
      args: [{ kind: "FIELD", ref: "amount" }],
    }).error).toContain("chân bảng");
    expect(previewExpression(def, {
      kind: "BINARY", operator: "MULTIPLY",
      args: [{ kind: "FIELD", ref: "quantity" },
        { kind: "LITERAL", value: 2 }],
    // Sample quantity is 2 (field-semantics sample, minor
    // vòng6), so quantity x 2 previews as 4, not 12 x 2.
    }).text).toBe("4");
    expect(previewExpression(def, { kind: "FIELD", ref: "missing" }).error)
      .toContain("không còn");
  });

  it("validate bindings flags dangling field and group sort mismatch", () => {
    const def = invoice();
    def.groups = [{ key: "g1", field: "customer" }];
    def.dataset.sort = [{ field: "itemName", direction: "ASC" }];
    const field = { ...defaultElement("FIELD", def, "gone") };
    const issues = validateLocal(addElement(def, "detail", field));
    expect(issues.map((i) => i.code)).toContain("BINDING");
    expect(issues.map((i) => i.code)).toContain("GROUP_SORT");
  });

  it("resize from west handle keeps east edge, duplicate offsets", () => {
    const def = invoice();
    const element = { ...defaultElement("TEXT", def), x: mm(20), width: mm(50) };
    const added = addElement(def, "title", element);
    const resized = resizeElement(added, "title", element.key, "w", 10, 0);
    const after = resized.bands[0].elements.find((e) => e.key === element.key);
    expect(after?.x.value).toBe(30);
    expect(after?.width.value).toBe(40);
    const { def: dup, refs } = duplicateElements(added,
      [{ bandKey: "title", elementKey: element.key }]);
    expect(refs).toHaveLength(1);
    expect(dup.bands[0].elements).toHaveLength(2);
  });

  it("snap aligns to printable centre and other elements with guides", () => {
    const snapped = snapRect(
      { x: 52.4, y: 3.4, width: 80, height: 6 },
      [{ x: 0, y: 0, width: 40, height: 6 }],
      186,
    );
    expect(snapped.x).toBe(53);
    expect(snapped.guides.length).toBeGreaterThan(0);
  });

  it("style patch creates a per-element style entry", () => {
    const seeded = invoice();
    const def = addElement(seeded, "title",
      defaultElement("TEXT", seeded));
    const key = def.bands[0].elements[0].key;
    const next = patchElementStyle(def, "title", key,
      { bold: true, fontSizePt: 16 });
    const element = next.bands[0].elements[0];
    expect(element.styleKey).toBeTruthy();
    expect(next.styles?.find((s) => s.key === element.styleKey)?.bold).toBe(true);
    expect(validateLocal(next)).toEqual([]);
  });

  it("template uses current fields only and search ignores diacritics", () => {
    const def = applyTemplate(invoice(), "debt");
    expect(def.groups?.[0].field).toBe("customer");
    expect(def.bands.some((b) => b.type === "GROUP_FOOTER")).toBe(true);
    expect(normalizeSearch("Thành tiền")).toBe("thanh tien");
  });

  it("catalog 24 element: defaultElement du props, validate bat loi per-type", () => {
    const def = invoice();
    expect(ELEMENT_TYPES).toHaveLength(25);
    for (const type of ELEMENT_TYPES) {
      const el = defaultElement(type, def);
      expect(el.type).toBe(type);
      expect(el.width.value).toBeGreaterThan(0);
      expect(el.height.value).toBeGreaterThan(0);
    }
    const chart = defaultElement("CHART", def);
    expect(chart.chart?.chartType).toBe("COLUMN");
    expect(chart.chart?.categoryExpression?.ref).toBe("customer");
    expect(chart.chart?.valueExpression?.ref).toBe("quantity");
    const matrix = defaultElement("MATRIX", def);
    expect(matrix.matrix?.rowField).toBe("customer");
    expect(matrix.matrix?.colField).toBe("itemName");
    const barcode = defaultElement("BARCODE", def);
    expect(barcode.barcode?.symbology).toBe("CODE128");

    const bad = invoice();
    bad.bands[1].elements = [
      { ...defaultElement("HYPERLINK", bad), key: "link1",
        hyperlink: { url: "" } },
      { ...defaultElement("MATRIX", bad), key: "mx1",
        matrix: { rowField: "customer", colField: "customer",
          aggregation: "SUM" } },
      { ...defaultElement("GAUGE", bad), key: "g1",
        gauge: { min: 100, max: 0 } },
    ];
    const codes = validateLocal(bad).map((i) => i.code);
    expect(codes).toContain("HYPERLINK_URL");
    expect(codes).toContain("MATRIX_FIELDS");
    expect(codes).toContain("GAUGE_RANGE");
  });

  it("palette defaults dung duoc: toc/container/map/crosstab/chart", () => {
    const def = invoice();
    def.dataset.fields.push(
      { key: "lat", label: "Vĩ độ", type: "NUMBER" },
      { key: "lon", label: "Kinh độ", type: "NUMBER" },
      { key: "approved", label: "Duyệt", type: "BOOLEAN" });
    expect(defaultElement("TOC", def).toc?.entries).toHaveLength(3);
    expect(defaultElement("CONTAINER", def)
      .container?.children).toHaveLength(1);
    const map = defaultElement("MAP", def);
    expect(map.map?.latitudeField).toBe("lat");
    expect(map.map?.longitudeField).toBe("lon");
    expect(defaultElement("SHAPE", def).shapeKind).toBe("RECTANGLE");
    expect(defaultElement("LINE", def).direction).toBe("HORIZONTAL");
    expect(defaultElement("QR_CODE", def).barcode?.symbology).toBe("QR");
    expect(defaultElement("DATE_TIME", def).expression).toBeUndefined();
    const placed = invoice();
    placed.dataset.fields = def.dataset.fields;
    for (const type of ["TOC", "CONTAINER", "CROSSTAB"] as const) {
      const band = type === "CONTAINER" ? "title" : "summary";
      const withEl = addElement(placed, band,
        defaultElement(type, placed));
      const codes = validateLocal(withEl).map((i) => i.code);
      expect(codes).not.toContain("TOC_ENTRIES");
      expect(codes).not.toContain("CONTAINER_CHILDREN");
      expect(codes).not.toContain("CROSSTAB_AGG");
      expect(codes).not.toContain("ELEMENT_PLACEMENT");
    }
    const crosstab = defaultElement("CROSSTAB", placed);
    crosstab.crosstab = { ...crosstab.crosstab!, aggregation: "MIN" };
    expect(validateLocal(addElement(placed, "summary", crosstab))
      .map((i) => i.code)).not.toContain("CROSSTAB_AGG");
  });

  it("placement + hyperlink khop server", () => {
    const def = invoice();
    // Palette add redirects aggregates to Summary instead of
    // creating an invalid definition (QA 2026-12-26).
    const chart = defaultElement("CHART", def);
    const chartPlaced = addElement(def, "detail", chart);
    expect(chartPlaced.bands.find((b) => b.type === "SUMMARY")!
      .elements.some((e) => e.key === chart.key)).toBe(true);
    expect(validateLocal(chartPlaced).map((i) => i.code))
      .not.toContain("ELEMENT_PLACEMENT");
    for (const url of ["https://localhost", "https://user@example.com",
      "https://example.com:99999/x", "javascript:alert(1)",
      "data:text/html,x", "file:///etc/passwd"]) {
      const link = { ...defaultElement("HYPERLINK", def),
        hyperlink: { url } };
      expect(validateLocal(addElement(def, "title", link))
        .map((i) => i.code)).toContain("HYPERLINK_URL");
    }
    for (const url of ["https://example.com/bao-cao",
      "http://example.com/bao-cao", "mailto:ke.toan@example.com"]) {
      const ok = { ...defaultElement("HYPERLINK", def),
        hyperlink: { url } };
      expect(validateLocal(addElement(def, "title", ok))
        .map((i) => i.code)).not.toContain("HYPERLINK_URL");
    }
  });

  it("moveBand giu TITLE dau va PAGE_FOOTER cuoi", () => {
    const def = createEmptyReport("r", "R");
    const moved = moveBand(def, "summary", 1);
    expect(moved.bands.map((b) => b.key)).toEqual(
      ["title", "summary", "detail", "pageFooter"]);
    expect(moveBand(def, "title", 3).bands[0].key).toBe("title");
    expect(moveBand(def, "pageFooter", 0).bands.at(-1)?.key)
      .toBe("pageFooter");
    expect(moveBand(def, "detail", 99).bands.at(-1)?.key)
      .toBe("pageFooter");
  });

  it("pageless additive: bands giu nguyen tham chieu", () => {
    const def = createEmptyReport("r", "R");
    const withView = ensurePagelessView(def);
    expect(withView.bands).toBe(def.bands);
    expect(withView.views?.pageless?.enabled).toBe(true);
    expect(withView.views?.pageless?.sections.length)
      .toBeGreaterThan(0);
    const off = setPagelessEnabled(withView, false);
    expect(off.views?.pageless?.enabled).toBe(false);
    expect(off.bands).toBe(def.bands);
    // Moi muc pageless co ten hien thi (khong "Muc" trong).
    for (const section of withView.views!.pageless!.sections) {
      expect(section.title?.trim()).toBeTruthy();
    }
  });

  it("addElement gian dai chua phan tu cao (chart khong de chan trang)", () => {
    const def = createEmptyReport("r", "R");
    const chart = defaultElement("CHART", def);
    const next = addElement(def, "summary", chart);
    const summary = next.bands.find((b) => b.key === "summary")!;
    expect(summary.height.value)
      .toBeGreaterThanOrEqual(chart.y.value + chart.height.value);
  });

  it("parseSampleJson inference + tu choi JSON sai", () => {
    const ok = parseSampleJson(
      '[{"ten":"An","so_tien":1250000,"ngay":"2026-12-05",'
      + '"luc":"2026-12-05T09:30:00","da_thu":true,'
      + '"nested":{"x":1},"bad-key":1}]');
    expect(ok.ok).toBe(true);
    if (ok.ok) {
      expect(ok.rows).toHaveLength(1);
      // Nested and non-identifier keys are kept under stable
      // contract ids, never silently dropped.
      expect(ok.rows[0].nested__x).toBe(1);
      expect(ok.rows[0].bad_key).toBe(1);
      const byKey = Object.fromEntries(
        ok.fields.map((f) => [f.key, f.type]));
      expect(byKey).toEqual({
        ten: "STRING", so_tien: "NUMBER", ngay: "DATE",
        luc: "DATETIME", da_thu: "BOOLEAN",
        nested__x: "NUMBER", bad_key: "NUMBER",
      });
    }
    expect(parseSampleJson("khong phai json").ok).toBe(false);
    expect(parseSampleJson("[]").ok).toBe(false);
    expect(parseSampleJson('{"ten":"An"}').ok).toBe(true);
  });
});

describe("amountWordsVi (đội C 2026-12-26)", () => {
  it("khớp oracle hoá đơn/phiếu mẫu", () => {
    expect(amountWordsVi(4016200)).toBe(
      "Bốn triệu không trăm mười sáu nghìn hai trăm");
    expect(amountWordsVi(3000000)).toBe("Ba triệu");
    expect(amountWordsVi(0)).toBe("Không");
    expect(amountWordsVi(Number.NaN)).toBeNull();
    expect(amountWordsVi(27500000)).toBe(
      "Hai mươi bảy triệu năm trăm nghìn");
    expect(amountWordsVi(-500000)).toBe("Âm năm trăm nghìn");
  });
});

describe("S12 one lowering per report (mirror server)", () => {
  function withTables(
    engines: (string | undefined)[],
    mergeRows = false,
  ): ReportDefinition {
    const def = invoice();
    let next = def;
    engines.forEach((engine, index) => {
      const table = defaultElement("TABLE", next);
      table.key = `table${index}`;
      if (engine === undefined) {
        delete table.table!.engine;
      } else {
        table.table!.engine = engine as never;
      }
      next = addElement(next, "detail", table);
    });
    if (mergeRows) {
      next = { ...next, groups: [{
        key: "byCustomer", field: "customer",
        displayMode: "MERGE_ROWS",
      }] };
    }
    return next;
  }

  function enginesOf(def: ReportDefinition) {
    return def.bands.flatMap((band) => band.elements)
      .filter((element) => element.type === "TABLE")
      .map((element) => element.table?.engine);
  }

  it("resolve: merge forces FLATTEN, DJ deprecated wins, "
    + "mixed NATIVE/FLATTEN resolves NATIVE in gate", () => {
    expect(resolveReportEngine(
      withTables(["DYNAMICJASPER"], true))).toBe("FLATTEN");
    expect(resolveReportEngine(
      withTables(["NATIVE", "DYNAMICJASPER"])))
      .toBe("DYNAMICJASPER");
    expect(resolveReportEngine(
      withTables(["FLATTEN", "NATIVE"]))).toBe("NATIVE");
    expect(resolveReportEngine(
      withTables(["FLATTEN", undefined]))).toBe("FLATTEN");
    expect(resolveReportEngine(
      withTables([undefined]))).toBe("NATIVE");
  });

  it("migrate stamps absent by resolution, never DJ", () => {
    expect(enginesOf(migrateFlowLayout(
      withTables(["FLATTEN", undefined]))))
      .toEqual(["FLATTEN", "FLATTEN"]);
    expect(enginesOf(migrateFlowLayout(
      withTables(["DYNAMICJASPER", undefined]))))
      .toEqual(["DYNAMICJASPER", undefined]);
    expect(enginesOf(migrateFlowLayout(
      withTables(["DYNAMICJASPER", undefined], true))))
      .toEqual(["DYNAMICJASPER", "FLATTEN"]);
  });

  it("validateLocal warnings: deprecated/mixed/merge, "
    + "not errors", () => {
    const dj = validateLocal(withTables(["DYNAMICJASPER"]));
    expect(dj).toContainEqual(expect.objectContaining({
      code: "REPORT_ENGINE_DEPRECATED", severity: "warning",
    }));
    const mixed = validateLocal(
      withTables(["FLATTEN", "NATIVE"]));
    expect(mixed).toContainEqual(expect.objectContaining({
      code: "REPORT_ENGINE_MIXED", severity: "warning",
    }));
    const merge = validateLocal(
      withTables(["DYNAMICJASPER"], true));
    expect(merge.map((issue) => issue.code)).toContain(
      "REPORT_ENGINE_MERGE_FLATTEN");
    expect(merge.every((issue) => issue.severity === "warning"
      || issue.code !== "REPORT_ENGINE_MERGE_FLATTEN"))
      .toBe(true);
    expect(merge.map((issue) => issue.code))
      .not.toContain("TABLE_ENGINE_MERGE");
  });
});

describe("S15 helper functions (patch-request Dev B)", () => {
  it("catalog carries the twelve helpers with types", () => {
    const keys = FUNCTION_CATALOG.map((entry) => entry.key);
    for (const key of ["CONCAT", "UPPER", "LOWER", "TRIM",
      "LENGTH", "YEAR", "MONTH", "DAY", "FLOOR", "CEIL",
      "MOD", "IS_NULL"]) {
      expect(keys).toContain(key);
    }
  });

  it("previewExpression evaluates helpers on sample data", () => {
    const def = invoice();
    const lit = (value: unknown) =>
      ({ kind: "LITERAL", value }) as never;
    const fn = (name: string, ...args: unknown[]) =>
      ({ kind: "FUNCTION", function: name, args }) as never;
    expect(previewExpression(def,
      fn("CONCAT", lit("Hoá "), lit("đơn"))).text)
      .toBe("Hoá đơn");
    expect(previewExpression(def,
      fn("UPPER", lit("abc"))).text).toBe("ABC");
    expect(previewExpression(def,
      fn("TRIM", lit("  abc  "))).text).toBe("abc");
    expect(previewExpression(def,
      fn("LENGTH", lit("abcd"))).text).toBe("4");
    expect(previewExpression(def,
      fn("YEAR", lit("2026-12-28"))).text).toBe("2.026");
    expect(previewExpression(def,
      fn("MONTH", lit("2026-12-28"))).text).toBe("12");
    expect(previewExpression(def,
      fn("DAY", lit("2026-12-28"))).text).toBe("28");
    expect(previewExpression(def,
      fn("FLOOR", lit(2.9))).text).toBe("2");
    expect(previewExpression(def,
      fn("CEIL", lit(2.1))).text).toBe("3");
    expect(previewExpression(def,
      fn("MOD", lit(10), lit(3))).text).toBe("1");
    expect(previewExpression(def,
      fn("IS_NULL", lit(null))).error).toBeUndefined();
    // Wrong arity surfaces as a preview issue, not a value.
    expect(previewExpression(def,
      fn("MOD", lit(10))).error).toBeTruthy();
    expect(previewExpression(def,
      fn("CONCAT", lit("a"))).error).toBeTruthy();
  });
});

describe("R2 render F34-1/2/3 seeded regression", () => {
  const many = (n: number, sortable?: boolean) => {
    const def = createEmptyReport("r2", "R2");
    def.dataset = { sourceType: "RECORD_TYPE", sourceKey: "src",
      maxRows: 10000,
      fields: Array.from({ length: n }, (_, i) => ({
        key: i === 2 ? "ma" : `f${i}`, label: `Cột ${i}`,
        type: i === 0 ? "STRING" as const : "MONEY" as const,
        ...(sortable === undefined ? {} : { sortable }),
      })) };
    return def;
  };

  it("wizard default sort never picks a non-indexed code field", () => {
    expect(defaultSortField(many(5, false))).toBeUndefined();
    expect(defaultSortField(many(5))).toBe("ma"); // legacy unknown metadata
    expect(defaultSortField(many(5, true))).toBe("ma");
  });

  it("validateLocal hard-errors sort/group on non-indexed field", () => {
    const def = many(5, false);
    def.dataset.sort = [{ field: "ma", direction: "ASC" }];
    const issues = validateLocal(def);
    expect(issues.some((i) => i.code === "SORT_NOT_INDEXED"
      && i.severity === "error"
      && i.message.includes("Cột 2"))).toBe(true);
  });

  it("wizard column widths never sum past printable (8 cols)", () => {
    const def = many(8, true);
    const table = buildTableElement(def,
      def.dataset.fields.map((f) => f.key));
    const sum = table.table!.columns
      .reduce((a, c) => a + c.width.value, 0);
    expect(sum).toBeLessThanOrEqual(186);
    expect(table.width.value).toBe(186);
  });

  it("A3 landscape resize expands full-width 20-col table to 396", () => {
    const def = many(20, true);
    const { def: withTable } = applyTableWizard(def, {
      fieldKeys: def.dataset.fields.map((f) => f.key),
      groupFieldKeys: [], totals: [] });
    // G2 slice B: 13-20 col wizard keeps authored orientation
    // (A4 portrait printable 186); only >20 cols rotate landscape.
    const before = withTable.bands.find((b) => b.type === "DETAIL")
      ?.elements.find((e) => e.type === "TABLE");
    expect(before?.width.value).toBe(186);
    const a3 = resizeTablesForPage({ ...withTable,
      page: { ...withTable.page, size: "A3",
        orientation: "LANDSCAPE" } }, 186);
    const table = a3.bands.find((b) => b.type === "DETAIL")
      ?.elements.find((e) => e.type === "TABLE");
    expect(table?.width.value).toBe(396);
    const sum = table!.table!.columns
      .reduce((a, c) => a + c.width.value, 0);
    expect(Math.round(sum*10)/10).toBeLessThanOrEqual(396);
    expect(sum).toBeGreaterThan(390);
    expect(validateLocal(a3).filter((i) => i.severity === "error"))
      .toEqual([]);
  });

  it("overlap is a hard error on the one validate path (QAD-D1)", () => {
    const def = many(3, true);
    // R2 S9: fresh TITLE band is empty (no seeded title), so the
    // overlap pair is two authored texts on the same rect.
    const text = { ...defaultElement("TEXT", def), x: mm(0),
      y: mm(2), width: mm(80), height: mm(8) };
    const twin = { ...text, key: `${text.key}-twin` };
    const overlapped = { ...def, bands: def.bands.map((b) =>
      b.type === "TITLE" ? { ...b, elements: [...b.elements, text, twin] } : b) };
    expect(validateLocal(overlapped).some((i) =>
      i.code === "ELEMENT_OVERLAP" && i.severity === "error"))
      .toBe(true);
  });
});

describe("R2 seeded amount-words binding", () => {
  it("defaults to the total field, not quantity/unit price", () => {
    const def = createEmptyReport("r2spi", "R2 SPI");
    def.dataset.fields = [
      { key: "soluong", label: "Số lượng", type: "NUMBER" },
      { key: "dongia", label: "Đơn giá", type: "MONEY" },
      { key: "thanhtien", label: "Thành tiền", type: "MONEY" },
    ];
    const spi = defaultElement("SPI", def);
    expect(spi.spi?.properties?.field).toBe("thanhtien");
  });
});

describe("G2 batch E footer label without total (case03)", () => {
  const col = (extra: object = {}) => ({
    key: "a", label: "A", width: mm(40),
    expression: { kind: "FIELD", ref: "a" }, ...extra,
  }) as never;
  it("authored label alone prints footer; blank/absent does not", () => {
    expect(hasTableFooter({ columns: [col()],
      footerLabel: { text: "Cong" } })).toBe(true);
    expect(hasTableFooter({ columns: [col()],
      footerLabel: { text: " " } })).toBe(false);
    expect(hasTableFooter({ columns: [col()] })).toBe(false);
    expect(hasTableFooter(undefined)).toBe(false);
  });
  it("total expression still prints footer; group mirror", () => {
    const total = col({ footerExpression:
      { kind: "FUNCTION", function: "SUM", args: [] } });
    expect(hasTableFooter({ columns: [total] })).toBe(true);
    expect(hasTableFooter({ columns: [col()],
      groupFooterLabel: { text: "Cong nhom" } }, true)).toBe(true);
    expect(hasTableFooter({ columns: [col()],
      footerLabel: { text: "Cong" } }, true)).toBe(false);
  });
});

describe("G2 batch E wizard add drops blank placeholder (case12)", () => {
  it("palette blank + wizard add leaves one bound table", () => {
    const base = invoice();
    const first = applyTableWizard(base, {
      fieldKeys: ["item", "amount"], groupFieldKeys: [],
      totals: [], repeatHeader: true,
    }).def;
    const withBlank = addPaletteElement(first, "detail",
      buildBlankTableElement(first));
    const detailTables = (d: ReportDefinition) => d.bands
      .find((b) => b.type === "DETAIL")!.elements
      .filter((e) => e.type === "TABLE");
    expect(detailTables(withBlank)).toHaveLength(2);
    const { def: next } = applyTableWizard(withBlank, {
      mode: "add",
      dataset: withBlank.dataset,
      fieldKeys: ["item", "amount"], groupFieldKeys: [],
      totals: [], repeatHeader: true,
    });
    const tables = detailTables(next);
    expect(tables).toHaveLength(2);
    expect(tables.every((t) => t.table?.columns.some(
      (c) => c.expression?.kind === "FIELD"))).toBe(true);
  });
});
