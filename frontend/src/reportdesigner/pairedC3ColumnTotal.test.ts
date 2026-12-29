import { describe, expect, it } from "vitest";
import {
  addTotal, columnTotalExpression, createEmptyReport,
  defaultElement, normalizedFooterExpression,
  withColumnExpression,
} from "./designerModel";
import { mm, type ReportDefinition, type TableColumn }
  from "./reportTypes";
import { pagelessFooterValue } from "./pagelessWindow";

/** PAIRED28-C3 seeded: computed Thành tiền column parked on the
 * borrowed rowVersion key; footer must total SL x Đơn giá. */
const lineAmount = {
  kind: "BINARY" as const, operator: "MULTIPLY" as const,
  args: [
    { kind: "FIELD" as const, ref: "so_luong" },
    { kind: "FIELD" as const, ref: "don_gia" },
  ],
};

function column(): TableColumn {
  return {
    key: "rowVersion", label: "Thành tiền", width: mm(50),
    align: "RIGHT", format: "#,##0", expression: lineAmount,
    footerExpression: {
      kind: "FUNCTION", function: "SUM",
      args: [{ kind: "FIELD", ref: "rowVersion" }],
    },
  };
}

function definition(): ReportDefinition {
  const def = createEmptyReport("c3", "PAIRED28-C3");
  def.dataset = {
    sourceType: "RECORD_TYPE", sourceKey: "PAIRED28_DS_C3_LINES",
    maxRows: 10000,
    fields: [
      { key: "so_luong", label: "Số lượng", type: "NUMBER" },
      { key: "don_gia", label: "Đơn giá", type: "NUMBER" },
      { key: "rowVersion", label: "rowVersion", type: "NUMBER" },
    ],
  };
  const detail = def.bands.find((b) => b.type === "DETAIL")!;
  detail.elements = [{
    key: "table1", type: "TABLE", x: mm(0), y: mm(0),
    width: mm(186), height: mm(30),
    table: { repeatHeader: true, columns: [column()] },
  }];
  return def;
}

describe("PAIRED28-C3 column total over computed column", () => {
  it("addTotal aggregates the detail expression, not rowVersion", () => {
    const def = addTotal(definition(), "detail", "table1", {
      fieldKey: "rowVersion", aggregate: "SUM", scope: "GRAND",
    });
    const col = def.bands.flatMap((b) => b.elements)
      .flatMap((e) => e.table?.columns ?? [])[0];
    expect(col.footerExpression).toEqual({
      kind: "FUNCTION", function: "SUM", args: [lineAmount],
    });
  });

  it("legacy SUM(FIELD key) normalises to computed argument", () => {
    expect(normalizedFooterExpression(column())).toEqual({
      kind: "FUNCTION", function: "SUM", args: [lineAmount],
    });
    expect(columnTotalExpression(column(), "SUM").args?.[0])
      .toEqual(lineAmount);
  });

  it("fx edit retotals existing footer/group footer", () => {
    const next = {
      kind: "BINARY" as const, operator: "MULTIPLY" as const,
      args: [
        { kind: "FIELD" as const, ref: "so_luong" },
        { kind: "LITERAL" as const, value: 2 },
      ],
    };
    const patch = withColumnExpression(column(), next);
    expect(patch.footerExpression?.args?.[0]).toEqual(next);
  });

  it("amount-words default binds the grand total expression", () => {
    const element = defaultElement("SPI", definition());
    expect(element.spi?.properties?.field).toBe("rowVersion");
    expect(element.spi?.properties?.expression).toEqual({
      kind: "FUNCTION", function: "SUM", args: [lineAmount],
    });
  });

  it("pageless sample footer sums computed values", () => {
    const def = definition();
    const samples: Record<string, string[]> = {
      so_luong: ["2", "1"], don_gia: ["4.500.000", "8.500.000"],
      rowVersion: ["1", "1"],
    };
    const text = pagelessFooterValue(
      def.dataset.fields, column().footerExpression, [0, 1],
      (f, row) => samples[f.key][row], "vi-VN", lineAmount);
    expect(text).toBe("17.500.000");
  });
});
