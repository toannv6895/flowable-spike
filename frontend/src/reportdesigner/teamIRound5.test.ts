import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import {
  conditionalDefault, resolveConditionalCellStyle,
} from "./designerModel";
import { evalRowValue } from "./columnLayout";
import type {
  Expression, TableColumn,
} from "./reportTypes";

/** Team I round5 seeded regression: R4-01 pageless pink
 *  7/10 (pink∩grey lost), F3-09 locked/readOnly disabled,
 *  T4 conditional defaults. Chromium/PDF oracle round5 QA:
 *  reader tiles 25/25 disabled, Chỉ xem label; pageless
 *  KH-11 inline style had grey color, no background. */
const read = (p: string) =>
  readFileSync(new URL(p, import.meta.url), "utf8");
const designer = read("./ReportDesigner.tsx");
const panel = read("./TableSemanticsPanel.tsx");
const model = read("./designerModel.ts");

const eq = (field: string, value: string): Expression => ({
  kind: "BINARY", operator: "EQ",
  args: [{ kind: "FIELD", ref: field },
    { kind: "LITERAL", value }],
});
const gt = (field: string, value: number): Expression => ({
  kind: "BINARY", operator: "GT",
  args: [{ kind: "FIELD", ref: field },
    { kind: "LITERAL", value }],
});
const col = (key: string, extra: Partial<TableColumn> = {}):
  TableColumn => ({
    key, label: key, width: { value: 30, unit: "mm" },
    expression: { kind: "FIELD", ref: key }, ...extra,
  });

describe("R4-01 explicit undefined style keys must not erase", () => {
  // Panel preset writes {backgroundColor: undefined,
  // color: "#808080", bold: false} for grey text; the old
  // spread merge erased the pink CELL background, while the
  // red rule (authored default, no background key) kept it.
  const columns: TableColumn[] = [
    col("khach_hang"),
    col("so_tien", { conditionalStyles: [{
      expression: gt("so_tien", 50_000_000),
      style: { backgroundColor: "#FCE4E4", color: undefined,
        bold: false },
      scope: "CELL",
    }] }),
    col("trang_thai", { conditionalStyles: [
      { expression: eq("trang_thai", "Quá hạn"),
        style: { color: "#C00000", bold: true }, scope: "ROW" },
      { expression: eq("trang_thai", "Đã trả"),
        style: { backgroundColor: undefined,
          color: "#808080", bold: false },
        scope: "ROW" },
    ] }),
  ];
  it("pink 10 = pinkRed 3 + pinkGrey 3 + pinkPlain 4", () => {
    let pink = 0, pinkRed = 0, pinkGrey = 0, pinkPlain = 0;
    for (let n = 1; n <= 40; n++) {
      const row = {
        khach_hang: `KH-${n}`,
        so_tien: n % 4 === 3 ? 60_000_000
          : n % 4 === 0 ? 50_000_000 : 10_000_000,
        trang_thai: n % 3 === 1 ? "Quá hạn"
          : n % 3 === 2 ? "Đã trả" : "Chưa đến hạn",
      };
      const money = resolveConditionalCellStyle(
        columns, "so_tien", (e) => evalRowValue(e, row));
      if (money?.backgroundColor === "#FCE4E4") {
        pink++;
        if (money.color === "#C00000") pinkRed++;
        else if (money.color === "#808080") pinkGrey++;
        else pinkPlain++;
      }
    }
    expect([pink, pinkRed, pinkGrey, pinkPlain])
      .toEqual([10, 3, 3, 4]);
  });
  it("merge skips undefined; preset omits empty side", () => {
    expect(model).toContain("R4-01: skip undefined");
    expect(panel).toContain("R4-01: omit the empty side");
    expect(panel).not.toContain(
      "backgroundColor: bg || undefined");
  });
});

describe("F3-09 locked/readOnly disabled thật", () => {
  it("reader: tiles, save/publish, prop menu items disabled", () => {
    expect(designer).toContain("draggable={!locked} "
      + "disabled={locked}");
    expect(designer).toContain(
      "disabled={locked || saving}");
    // expression/reset menu items disabled; only the
    // advanced-mode navigation item stays enabled (view).
    expect(designer).toContain("disabled: locked,\n"
      + "                onClick: gate?.menu?.onExpression");
    expect(designer).toContain("disabled: locked,\n"
      + "                onClick: gate?.menu?.onReset");
    expect(designer).toContain("readOnly ? "
      + "t('reportDesigner.readOnly')");
    expect(panel).toContain("disabled={locked}");
  });
});

describe("T4 conditional defaults (click reduction)", () => {
  it("so_tien is money-like for column + field default", () => {
    const fields = [
      { key: "khach_hang", type: "STRING" },
      { key: "so_tien", type: "NUMBER" },
      { key: "trang_thai", type: "STRING" },
    ];
    expect(conditionalDefault(fields, "khach_hang").field)
      .toBe("so_tien");
    // R7: panel shares isMoneyLikeField, regex lives in model.
    expect(panel).toContain("isMoneyLikeField");
    expect(model).toContain("so_tien|thanh_tien");
  });
});
