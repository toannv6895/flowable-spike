import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import {
  addBand, createEmptyReport, defaultElement, updateElement,
} from "./designerModel";
import {
  REPORT_LIMITS, barcodeLiteralMaxLength, bookmarkApplies, canAdd,
  canAddDatasetFilter, canAddSecondary, canRemove,
  clampContainerChildGeometry, clampFormat, clampGaugeMax,
  clampGaugeMin, clampLength, detailFieldSeed, excludeUsedOptions,
  firstFieldKeyOfTypes, groupBandAvailable, isValidParameterDefault,
  mergeBag, uniqueBookmarkAnchor,
} from "./reportLimits";
import {
  mm, type CrosstabProps, type ReportDefinition,
} from "./reportTypes";

const at = (n: number) => "x".repeat(n);

describe("Robert-1c reportLimits cap boundaries (A1-A40)", () => {
  it("clampLength: at-cap passes, over-cap cannot be authored", () => {
    const caps = [
      REPORT_LIMITS.tableRowNumberLabelMaxLength,
      REPORT_LIMITS.tableFooterLabelMaxLength,
      REPORT_LIMITS.chartTitleMaxLength,
      REPORT_LIMITS.chartAxisTitleMaxLength,
      REPORT_LIMITS.qrValueMaxLength,
      REPORT_LIMITS.imageAltTextMaxLength,
      REPORT_LIMITS.formatMaxLength,
      REPORT_LIMITS.checkboxLabelMaxLength,
      REPORT_LIMITS.containerChildTextMaxLength,
      REPORT_LIMITS.crosstabRowLabelMaxLength,
      REPORT_LIMITS.gaugeLabelMaxLength,
      REPORT_LIMITS.textMaxLength,
      REPORT_LIMITS.hyperlinkTextMaxLength,
      REPORT_LIMITS.bookmarkLabelMaxLength,
      REPORT_LIMITS.hyperlinkUrlMaxLength,
      REPORT_LIMITS.tocLabelMaxLength,
      REPORT_LIMITS.datasetFieldLabelMaxLength,
      REPORT_LIMITS.parameterLabelMaxLength,
      REPORT_LIMITS.parameterOptionLabelMaxLength,
      REPORT_LIMITS.watermarkMaxLength,
    ];
    for (const cap of caps) {
      expect(clampLength(at(cap), cap)).toHaveLength(cap);
      expect(clampLength(at(cap + 1), cap)).toHaveLength(cap);
    }
    // Ledger spot values (stricter of validator/schema).
    expect(REPORT_LIMITS.tableRowMinHeightMm).toEqual({ min: 3, max: 40 });
    expect(REPORT_LIMITS.hyperlinkUrlMaxLength).toBe(2000);
    expect(REPORT_LIMITS.bandHeightMm.max).toBe(2000);
    expect(REPORT_LIMITS.fontSizePt).toEqual({ min: 6, max: 72 });
    expect(REPORT_LIMITS.marginMm).toEqual({ min: 0, max: 50 });
  });

  it("barcode literal cap follows symbology (A4/A5)", () => {
    for (const symbology of ["CODE128", "CODE39", "EAN13", "EAN8",
      "UPCA", "UPCE", "ITF"] as const) {
      expect(barcodeLiteralMaxLength(symbology)).toBe(80);
    }
    expect(barcodeLiteralMaxLength("DATAMATRIX")).toBe(1000);
    expect(barcodeLiteralMaxLength("QR")).toBe(2000);
    expect(clampLength(at(81), barcodeLiteralMaxLength("EAN13")))
      .toHaveLength(80);
  });

  it("format clamp follows bound type (A8/A9)", () => {
    expect(clampFormat(at(65), "NUMBER")).toHaveLength(64);
    expect(clampFormat(at(64), "MONEY")).toHaveLength(64);
    expect(clampFormat(at(33), "DATETIME")).toHaveLength(32);
    expect(clampFormat(at(101), "STRING")).toHaveLength(100);
  });

  it("disable-add/delete boundaries for every capped list", () => {
    const lists: [number, number][] = [
      [REPORT_LIMITS.containerChildren.min,
        REPORT_LIMITS.containerChildren.max],
      [REPORT_LIMITS.tocEntries.min, REPORT_LIMITS.tocEntries.max],
      [1, REPORT_LIMITS.subreportParametersMax],
      [1, REPORT_LIMITS.datasetFieldsMax],
      [0, REPORT_LIMITS.secondaryDatasetsMax],
      [0, REPORT_LIMITS.datasetFiltersMax],
      [1, REPORT_LIMITS.parameterOptionsMax],
    ];
    for (const [min, max] of lists) {
      expect(canAdd(max - 1, max)).toBe(true);
      expect(canAdd(max, max)).toBe(false);
      expect(canRemove(min, min)).toBe(false);
      expect(canRemove(min + 1, min)).toBe(true);
    }
  });

  it("selects exclude used axis/key but keep current (A17/A26/A37)", () => {
    const options = ["a", "b", "c"].map((value) => ({ value }));
    expect(excludeUsedOptions(options, ["b"], "a")
      .map((o) => o.value)).toEqual(["a", "c"]);
    expect(excludeUsedOptions(options, ["a", "b"], "a")
      .map((o) => o.value)).toEqual(["a", "c"]);
  });

  it("gauge min<max and container geometry stay in frame (A13/A19)", () => {
    expect(clampGaugeMin(100, 100)).toBeLessThan(100);
    expect(clampGaugeMin(99, 100)).toBe(99);
    expect(clampGaugeMax(0, 0)).toBeGreaterThan(0);
    const child = { x: 100, y: 30, width: 80, height: 8 };
    const frame = { width: 140, height: 40 };
    expect(clampContainerChildGeometry("x", 999, child, frame)).toBe(60);
    expect(clampContainerChildGeometry("width", 999, child, frame))
      .toBe(40);
    expect(clampContainerChildGeometry("y", -5, child, frame)).toBe(0);
    expect(clampContainerChildGeometry("height", 999, child, frame))
      .toBe(10);
  });

  it("seeds are valid or blocked (A7/A10/A14/A27/A28/A29/A35)", () => {
    const fields = [
      { key: "amount", type: "MONEY" },
      { key: "logo", type: "IMAGE_REF" },
      { key: "when", type: "DATETIME" },
    ];
    expect(firstFieldKeyOfTypes(fields, ["IMAGE_REF"])).toBe("logo");
    expect(firstFieldKeyOfTypes(fields, ["DATE"])).toBeUndefined();
    expect(detailFieldSeed("detailField1").label).not.toBe("");
    expect(canAddSecondary(0, 0)).toBe(false);
    expect(canAddSecondary(0, 1)).toBe(true);
    expect(canAddSecondary(REPORT_LIMITS.secondaryDatasetsMax, 1))
      .toBe(false);
    expect(canAddDatasetFilter(0, 1, 0)).toBe(false);
    expect(canAddDatasetFilter(0, 0, 1)).toBe(false);
    expect(canAddDatasetFilter(0, 1, 1)).toBe(true);
    expect(groupBandAvailable([], [], "GROUP_HEADER")).toBe(false);
    expect(groupBandAvailable([{ key: "g1" }],
      [{ type: "GROUP_HEADER", groupKey: "g1" }],
      "GROUP_HEADER")).toBe(false);
    expect(groupBandAvailable([{ key: "g1" }],
      [{ type: "GROUP_HEADER", groupKey: "g1" }],
      "GROUP_FOOTER")).toBe(true);
  });

  it("parameter default must match type/options (A32)", () => {
    const options = [{ value: "a" }, { value: "b" }];
    expect(isValidParameterDefault("ENUM", "a", options)).toBe(true);
    expect(isValidParameterDefault("ENUM", "c", options)).toBe(false);
    expect(isValidParameterDefault("NUMBER", "12.5")).toBe(true);
    expect(isValidParameterDefault("NUMBER", "abc")).toBe(false);
    expect(isValidParameterDefault("BOOLEAN", true)).toBe(true);
    expect(isValidParameterDefault("BOOLEAN", "yes")).toBe(false);
    expect(isValidParameterDefault("DATE", "2026-12-30")).toBe(true);
    expect(isValidParameterDefault("DATE", "30/12/2026")).toBe(false);
    expect(isValidParameterDefault("ENUM", undefined, options)).toBe(true);
  });

  it("bookmark only on validator six types; anchor unique (A25/B16)", () => {
    for (const type of ["TEXT", "FIELD", "HYPERLINK", "DATE_TIME",
      "RICH_TEXT", "SIGNATURE"] as const) {
      expect(bookmarkApplies(type)).toBe(true);
    }
    for (const type of ["TOC", "PAGE_NUMBER", "CHECKBOX", "GAUGE",
      "SPI", "TABLE", "IMAGE"] as const) {
      expect(bookmarkApplies(type)).toBe(false);
    }
    expect(uniqueBookmarkAnchor("a", ["a", "a_2"])).toBe("a_3");
    expect(uniqueBookmarkAnchor("b", ["a"])).toBe("b");
  });

  it("bag patch spreads old bag: order/elements survive (B9/B10)", () => {
    const matrix = { rowField: "r", colField: "c",
      aggregation: "SUM" as const, rowOrder: ["x"], colOrder: ["y"] };
    expect(mergeBag(matrix, { rowField: "r2" })).toEqual({
      ...matrix, rowField: "r2",
    });
    const crosstab: CrosstabProps = { rowField: "r", columnField: "c",
      measureField: "m", aggregation: "SUM" as const,
      rowOrder: ["x"], columnOrder: ["y"] };
    expect(mergeBag(crosstab, { rowLabel: at(200) }).columnOrder)
      .toEqual(["y"]);
    const child = { key: "c1", type: "TEXT" as const,
      x: mm(0), y: mm(0), width: mm(10), height: mm(5) };
    const container = { children: [child], elements: [child] };
    expect(mergeBag(container, { children: [] }).elements)
      .toEqual([child]);
  });

  it("duplicate controls are gone: one altText, one SPI field (B5/B6)", () => {
    const source = readFileSync(
      new URL("./ReportDesigner.tsx", import.meta.url), "utf8");
    // One control = label + aria-label references only.
    expect(source.match(/amountWordsField/g)).toHaveLength(3);
    expect(source).not.toContain(
      'key: "amount-words-vi", version: 1');
    expect(source.match(/primary\.image\?\.altText/g)).toHaveLength(1);
    expect(source).toContain(
      "maxLength={REPORT_LIMITS.imageAltTextMaxLength}");
    expect(source).not.toContain("max={60}");
  });

  it("addBand never seeds group band without a free group (A35)", () => {
    const def = createEmptyReport("r", "R");
    expect(addBand(def, "GROUP_HEADER")).toBe(def);
    const grouped: ReportDefinition = {
      ...def,
      groups: [{ key: "g1", field: "f" }, { key: "g2", field: "h" }],
    };
    const one = addBand(grouped, "GROUP_HEADER");
    expect(one.bands.find((b) => b.type === "GROUP_HEADER")?.groupKey)
      .toBe("g1");
    const two = addBand(one, "GROUP_HEADER");
    expect(two.bands.filter((b) => b.type === "GROUP_HEADER")
      .map((b) => b.groupKey)).toEqual(["g1", "g2"]);
    expect(addBand(two, "GROUP_HEADER")).toBe(two);
  });
});

describe("Robert-1c round-trip save/reload model (touched elements)", () => {
  it("at-cap patched elements survive JSON save/reload unchanged", () => {
    let def = createEmptyReport("r", "R");
    def = {
      ...def,
      dataset: {
        sourceType: "RECORD_TYPE", sourceKey: "orders",
        maxRows: 10000,
        fields: [
          { key: "name", label: "Name", type: "STRING" },
          { key: "region", label: "Region", type: "STRING" },
          { key: "amount", label: "Amount", type: "MONEY" },
          { key: "logo", label: "Logo", type: "IMAGE_REF" },
          { key: "when", label: "When", type: "DATETIME" },
        ],
      },
      page: { ...def.page,
        watermark: at(REPORT_LIMITS.watermarkMaxLength) },
      parameters: [{
        key: "p1", label: at(REPORT_LIMITS.parameterLabelMaxLength),
        type: "ENUM", required: false, defaultValue: "a",
        options: [{ value: "a", label: "A" }],
      }],
    };
    const detail = def.bands.find((b) => b.type === "DETAIL")!;
    const add = (type: Parameters<typeof defaultElement>[0]) => {
      const element = defaultElement(type, def);
      def = updateElement(
        { ...def, bands: def.bands.map((b) => b.key === detail.key
          ? { ...b, elements: [...b.elements, element] } : b) },
        detail.key, element.key, {});
      return element.key;
    };
    const patch = (key: string, value: object) => {
      def = updateElement(def, detail.key, key, value);
    };

    const text = add("TEXT");
    patch(text, { text: at(REPORT_LIMITS.textMaxLength),
      bookmark: { anchor: "a1",
        label: at(REPORT_LIMITS.bookmarkLabelMaxLength), level: 1 } });
    const chart = add("CHART");
    patch(chart, { chart: mergeBag(
      def.bands.flatMap((b) => b.elements)
        .find((e) => e.key === chart)?.chart, {
        title: at(REPORT_LIMITS.chartTitleMaxLength),
        categoryAxisTitle: at(REPORT_LIMITS.chartAxisTitleMaxLength),
        valueAxisTitle: at(REPORT_LIMITS.chartAxisTitleMaxLength),
      }) });
    const barcode = add("BARCODE");
    patch(barcode, { expression: { kind: "LITERAL",
      value: at(barcodeLiteralMaxLength("CODE128")) } });
    const qr = add("QR_CODE");
    patch(qr, { expression: { kind: "LITERAL",
      value: at(REPORT_LIMITS.qrValueMaxLength) } });
    const image = add("IMAGE");
    patch(image, { image: mergeBag(
      def.bands.flatMap((b) => b.elements)
        .find((e) => e.key === image)?.image, {
        altText: at(REPORT_LIMITS.imageAltTextMaxLength) }) });
    const checkbox = add("CHECKBOX");
    patch(checkbox, { checkbox: {
      label: at(REPORT_LIMITS.checkboxLabelMaxLength) },
      text: undefined });
    const gauge = add("GAUGE");
    patch(gauge, { gauge: { min: 0, max: 100,
      label: at(REPORT_LIMITS.gaugeLabelMaxLength) } });
    const matrix = add("MATRIX");
    patch(matrix, { matrix: mergeBag(
      def.bands.flatMap((b) => b.elements)
        .find((e) => e.key === matrix)?.matrix, {
        rowOrder: ["x"], colOrder: ["y"] }) });
    const crosstab = add("CROSSTAB");
    patch(crosstab, { crosstab: mergeBag(
      def.bands.flatMap((b) => b.elements)
        .find((e) => e.key === crosstab)?.crosstab, {
        rowLabel: at(REPORT_LIMITS.crosstabRowLabelMaxLength),
        rowOrder: ["x"], columnOrder: ["y"] }) });
    const container = add("CONTAINER");
    const containerEl = def.bands.flatMap((b) => b.elements)
      .find((e) => e.key === container)!;
    patch(container, { container: mergeBag(containerEl.container, {
      elements: containerEl.container?.children ?? [],
    }) });
    const toc = add("TOC");
    patch(toc, { toc: mergeBag(
      def.bands.flatMap((b) => b.elements)
        .find((e) => e.key === toc)?.toc, {
        entries: [{ label: at(REPORT_LIMITS.tocLabelMaxLength),
          level: 1 }] }) });
    const subreport = add("SUBREPORT");
    patch(subreport, { subreport: mergeBag(
      def.bands.flatMap((b) => b.elements)
        .find((e) => e.key === subreport)?.subreport, {
        parameters: [{ key: "p1",
          expression: { kind: "LITERAL", value: "a" } }] }) });
    const spi = add("SPI");
    patch(spi, { spi: { key: "amount-words-vi", version: 3,
      properties: { field: "amount" } } });
    const hyperlink = add("HYPERLINK");
    patch(hyperlink, {
      text: at(REPORT_LIMITS.hyperlinkTextMaxLength),
      hyperlink: { url: `https://example.com/${at(
        REPORT_LIMITS.hyperlinkUrlMaxLength - 20)}` },
    });
    const table = add("TABLE");
    const tableEl = def.bands.flatMap((b) => b.elements)
      .find((e) => e.key === table)!;
    const row = { minHeightMm: REPORT_LIMITS.tableRowMinHeightMm.max };
    patch(table, { table: mergeBag(tableEl.table, {
      rows: { detail: row, header: row, groupHeader: row,
        groupFooter: row, footer: row },
    }) });

    const reloaded = JSON.parse(JSON.stringify(def)) as ReportDefinition;
    expect(reloaded).toEqual(def);
    const byKey = new Map(reloaded.bands.flatMap((b) => b.elements)
      .map((e) => [e.key, e]));
    expect(byKey.get(matrix)?.matrix?.rowOrder).toEqual(["x"]);
    expect(byKey.get(crosstab)?.crosstab?.columnOrder).toEqual(["y"]);
    expect(byKey.get(container)?.container?.elements).toHaveLength(1);
    expect(byKey.get(spi)?.spi).toEqual({ key: "amount-words-vi",
      version: 3, properties: { field: "amount" } });
    expect(byKey.get(table)?.table?.rows?.header?.minHeightMm).toBe(40);
    expect(byKey.get(image)?.image?.altText)
      .toHaveLength(REPORT_LIMITS.imageAltTextMaxLength);
  });
});
