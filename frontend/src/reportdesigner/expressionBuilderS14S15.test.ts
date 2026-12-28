import { describe, expect, it } from "vitest";
import {
  amountWordsTotalExpression, completionItems, defaultFunctionArgs,
  validateExpressionPath,
} from "./ExpressionBuilder";
import type { Expression, ReportDefinition } from "./reportTypes";

/** S14/S15 designer binding: nested/multi-arg expressions, total
 * variable completion, amount-words on the grand total, inline
 * errors with the arg path. */
const def = {
  dataset: { fields: [
    { key: "item", label: "Tên hàng", type: "STRING" },
    { key: "amount", label: "Thành tiền", type: "MONEY" },
    { key: "issued", label: "Ngày lập", type: "DATE" },
  ] },
  parameters: [{ key: "fromDate", label: "Từ ngày", type: "DATE" }],
  variables: [{
    key: "grandTotal", calculation: "SUM", resetScope: "REPORT",
    evaluationTime: "REPORT",
    expression: { kind: "FIELD", ref: "amount" },
  }],
} as unknown as ReportDefinition;

const field = (ref: string): Expression => ({ kind: "FIELD", ref });
const fn = (name: string, ...args: Expression[]): Expression =>
  ({ kind: "FUNCTION", function: name, args });

describe("expression builder S14/S15", () => {
  it("validates nested multi-arg scalar expressions", () => {
    const expr = fn("CONCAT",
      fn("UPPER", fn("TRIM", field("item"))),
      { kind: "LITERAL", value: " - " },
      fn("FORMAT_NUMBER", field("amount")),
      fn("YEAR", field("issued")));
    expect(validateExpressionPath(def, expr)).toBeNull();
    const cond: Expression = { kind: "CONDITIONAL", args: [
      { kind: "BINARY", operator: "GT",
        args: [field("amount"), { kind: "LITERAL", value: 0 }] },
      fn("CONCAT", { kind: "LITERAL", value: "Nợ: " },
        fn("FORMAT_NUMBER", field("amount"))),
      { kind: "LITERAL", value: "Đã trả" }] };
    expect(validateExpressionPath(def, cond)).toBeNull();
  });

  it("inline error carries the nested arg path", () => {
    const bad = fn("CONCAT", { kind: "LITERAL", value: "x" },
      fn("EVAL", field("amount")));
    expect(validateExpressionPath(def, bad))
      .toContain("expression.args[1]");
    expect(validateExpressionPath(def, fn("CONCAT", field("item"))))
      .toContain("2–10");
    expect(validateExpressionPath(def, field("gone")))
      .toContain("gone");
    expect(validateExpressionPath(def,
      fn("SUM", { kind: "VARIABLE", ref: "grandTotal" }), true))
      .toContain("args[0]");
  });

  it("amount-words binds the grand-total variable by default", () => {
    expect(defaultFunctionArgs(def, "AMOUNT_WORDS_VI"))
      .toEqual([{ kind: "VARIABLE", ref: "grandTotal" }]);
    const words = amountWordsTotalExpression(def);
    expect(words).toEqual(fn("CONCAT",
      fn("AMOUNT_WORDS_VI", { kind: "VARIABLE", ref: "grandTotal" }),
      { kind: "LITERAL", value: " đồng" }));
    expect(validateExpressionPath(def, words)).toBeNull();
  });

  it("completion finds total variable, scalars and words-on-total", () => {
    const total = completionItems(def, "tong");
    expect(total.some((i) => i.kind === "variable"
      && i.key === "grandTotal")).toBe(true);
    const words = completionItems(def, "bang chu");
    expect(words[0]?.key).toBe("AMOUNT_WORDS_VI_TOTAL");
    expect(words[0]?.expression).toEqual(
      amountWordsTotalExpression(def));
    expect(completionItems(def, "noi chu")
      .some((i) => i.key === "CONCAT")).toBe(true);
    expect(completionItems(def, "tu ngay")
      .some((i) => i.kind === "parameter")).toBe(true);
    // Aggregates stay hidden outside aggregate scope.
    expect(completionItems(def, "tong")
      .some((i) => i.key === "SUM")).toBe(false);
    expect(completionItems(def, "tong", true)
      .some((i) => i.key === "SUM")).toBe(true);
  });
});
