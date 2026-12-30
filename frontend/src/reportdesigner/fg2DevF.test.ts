import { describe, expect, it } from "vitest";
import { defaultBinaryExpression } from "./ExpressionBuilder";
import {
  amountWordsTotalColumns, amountWordsTotalExpression,
  createEmptyReport,
} from "./designerModel";
import { mm, type ReportDefinition } from "./reportTypes";

/** DEV-F C3 seeded: expression modal binary default and
 * amount-words total source for a computed column without footer. */
function definition(): ReportDefinition {
  const def = createEmptyReport("c3", "FG2F-C3");
  def.dataset = {
    sourceType: "RECORD_TYPE", sourceKey: "fg2f20261230_c3_lines",
    maxRows: 10000,
    fields: [
      { key: "ten_hang", label: "Tên hàng", type: "STRING" },
      { key: "dvt", label: "ĐVT", type: "STRING" },
      { key: "so_luong", label: "Số lượng", type: "NUMBER" },
      { key: "don_gia", label: "Đơn giá", type: "NUMBER" },
      { key: "externalId", label: "externalId", type: "STRING" },
    ],
  };
  const detail = def.bands.find((b) => b.type === "DETAIL")!;
  detail.elements = [{
    key: "table1", type: "TABLE", x: mm(0), y: mm(0),
    width: mm(186), height: mm(30),
    table: {
      repeatHeader: true,
      columns: [
        { key: "ten_hang", label: "Tên hàng", width: mm(76),
          align: "LEFT",
          expression: { kind: "FIELD", ref: "ten_hang" } },
        { key: "externalId", label: "Thành tiền", width: mm(30),
          align: "RIGHT", format: "#,##0",
          expression: {
            kind: "BINARY", operator: "MULTIPLY",
            args: [
              { kind: "FIELD", ref: "so_luong" },
              { kind: "FIELD", ref: "don_gia" },
            ],
          } },
      ],
    },
  }];
  return def;
}

describe("DEV-F C3 computed column + amount-words", () => {
  it("binary default is so_luong x don_gia, not field + 0", () => {
    expect(defaultBinaryExpression(definition())).toEqual({
      kind: "BINARY", operator: "MULTIPLY",
      args: [
        { kind: "FIELD", ref: "so_luong" },
        { kind: "FIELD", ref: "don_gia" },
      ],
    });
  });

  it("computed column without footer is an amount-words total", () => {
    const cols = amountWordsTotalColumns(definition());
    expect(cols.map((c) => c.key)).toEqual(["externalId"]);
    expect(amountWordsTotalExpression(cols[0])).toEqual({
      kind: "FUNCTION", function: "SUM",
      args: [{
        kind: "BINARY", operator: "MULTIPLY",
        args: [
          { kind: "FIELD", ref: "so_luong" },
          { kind: "FIELD", ref: "don_gia" },
        ],
      }],
    });
  });
});
