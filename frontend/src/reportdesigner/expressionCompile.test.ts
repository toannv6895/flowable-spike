import { describe, expect, it } from "vitest";
import { compileCheckExpression, inferExpressionType }
  from "./expressionCompile";
import type { ReportDefinition } from "./reportTypes";

const def = {
  dataset: { fields: [
    { key: "amount", label: "Tiền", type: "MONEY" },
    { key: "name", label: "Tên", type: "STRING" },
    { key: "day", label: "Ngày", type: "DATE" },
  ] },
  parameters: [{ key: "rate", label: "Tỷ lệ", type: "NUMBER",
    required: false }],
  variables: [{ key: "grandTotal", calculation: "SUM",
    expression: { kind: "FIELD", ref: "amount" } }],
  bands: [],
} as unknown as ReportDefinition;

describe("expressionCompile", () => {
  it("nested amount-words on total variable compiles", () => {
    const expr = { kind: "FUNCTION", function: "CONCAT", args: [
      { kind: "FUNCTION", function: "AMOUNT_WORDS_VI",
        args: [{ kind: "VARIABLE", ref: "grandTotal" }] },
      { kind: "LITERAL", value: " đồng" },
    ] } as const;
    expect(compileCheckExpression(def, expr as never)).toBeNull();
    expect(inferExpressionType(def, expr as never)).toBe("STRING");
  });
  it("type error carries nested path, no raw value", () => {
    const expr = { kind: "FUNCTION", function: "ROUND", args: [
      { kind: "FUNCTION", function: "UPPER",
        args: [{ kind: "FIELD", ref: "name" }] },
    ] } as const;
    const error = compileCheckExpression(def, expr as never);
    expect(error).toContain("expression.args[0]");
    expect(error).toContain("ROUND");
  });
  it("arithmetic on text and date fn on number fail", () => {
    expect(compileCheckExpression(def, { kind: "BINARY",
      operator: "ADD", args: [{ kind: "FIELD", ref: "name" },
        { kind: "LITERAL", value: 1 }] } as never)).not.toBeNull();
    expect(compileCheckExpression(def, { kind: "FUNCTION",
      function: "YEAR",
      args: [{ kind: "PARAMETER", ref: "rate" }] } as never))
      .not.toBeNull();
    expect(compileCheckExpression(def, { kind: "FUNCTION",
      function: "YEAR",
      args: [{ kind: "FIELD", ref: "day" }] } as never)).toBeNull();
  });
});
