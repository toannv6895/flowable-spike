import { allDatasetFields } from "./designerModel";
import type { Expression, ReportDefinition } from "./reportTypes";
import { EXPR_MESSAGES } from "./messages/expressionMessages";

/** Instant compile-check for the nested expression builder:
 * type inference over the allowlisted AST only. Errors carry the
 * arg path (args[1].args[0]) and expected/actual types — never raw
 * values, SQL or code. Unknown types pass (server stays oracle). */
export type ExprType = "NUMBER" | "STRING" | "BOOLEAN" | "DATE"
  | "UNKNOWN";

const NUMERIC_FNS = new Set(["ROUND", "FLOOR", "CEIL", "MOD", "ABS",
  "AMOUNT_WORDS_VI", "SUM", "AVERAGE", "MIN", "MAX",
  "STDDEV", "VARIANCE"]);
const TEXT_FNS = new Set(["UPPER", "LOWER", "TRIM", "LENGTH"]);
const DATE_FNS = new Set(["YEAR", "MONTH", "DAY"]);
const RETURN_TYPE: Record<string, ExprType> = {
  CONCAT: "STRING", UPPER: "STRING", LOWER: "STRING",
  TRIM: "STRING", AMOUNT_WORDS_VI: "STRING",
  LENGTH: "NUMBER", YEAR: "NUMBER", MONTH: "NUMBER", DAY: "NUMBER",
  ROUND: "NUMBER", FLOOR: "NUMBER", CEIL: "NUMBER", MOD: "NUMBER",
  ABS: "NUMBER", SUM: "NUMBER", COUNT: "NUMBER", COUNTIF: "NUMBER",
  AVERAGE: "NUMBER",
  MIN: "NUMBER", MAX: "NUMBER", DISTINCT_COUNT: "NUMBER",
  STDDEV: "NUMBER", VARIANCE: "NUMBER", IS_NULL: "BOOLEAN",
};
const ARITHMETIC = new Set(["ADD", "SUBTRACT", "MULTIPLY", "DIVIDE"]);
const LOGIC = new Set(["AND", "OR", "NOT"]);
const COMPARE = new Set(["EQ", "NE", "GT", "GTE", "LT", "LTE"]);

function fieldType(raw?: string): ExprType {
  switch (raw) {
    case "NUMBER": case "MONEY": return "NUMBER";
    case "STRING": case "ENUM": case "RECORD_REF": return "STRING";
    case "BOOLEAN": return "BOOLEAN";
    case "DATE": case "DATETIME": return "DATE";
    default: return "UNKNOWN";
  }
}

export function inferExpressionType(
    def: ReportDefinition, expr?: Expression,
    depth = 0): ExprType {
  if (!expr || depth > 32) return "UNKNOWN";
  switch (expr.kind) {
    case "FIELD":
      return fieldType(allDatasetFields(def)
        .find((f) => f.key === expr.ref)?.type);
    case "PARAMETER":
      return fieldType((def.parameters ?? [])
        .find((p) => p.key === expr.ref)?.type);
    case "VARIABLE": {
      const variable = (def.variables ?? [])
        .find((v) => v.key === expr.ref);
      if (!variable) return "UNKNOWN";
      if (variable.calculation && variable.calculation !== "NONE"
          && variable.calculation !== "COUNT") return "NUMBER";
      if (variable.calculation === "COUNT") return "NUMBER";
      return inferExpressionType(def, variable.expression, depth + 1);
    }
    case "LITERAL":
      return typeof expr.value === "number" ? "NUMBER"
        : typeof expr.value === "boolean" ? "BOOLEAN"
        : typeof expr.value === "string" ? "STRING" : "UNKNOWN";
    case "FUNCTION":
      if (expr.function === "COALESCE") {
        return inferExpressionType(def, expr.args?.[0], depth + 1);
      }
      return RETURN_TYPE[expr.function ?? ""] ?? "UNKNOWN";
    case "BINARY":
      if (ARITHMETIC.has(expr.operator ?? "")) return "NUMBER";
      if (LOGIC.has(expr.operator ?? "")
          || COMPARE.has(expr.operator ?? "")) return "BOOLEAN";
      return "UNKNOWN";
    case "CONDITIONAL":
      return inferExpressionType(def, expr.args?.[1], depth + 1);
    default:
      return "UNKNOWN";
  }
}

export function compileCheckExpression(
    def: ReportDefinition, expr: Expression | undefined,
    locale: "vi" | "en" = "vi"): string | null {
  const typeName = (type: ExprType) =>
    EXPR_MESSAGES[`type${type}` as keyof typeof EXPR_MESSAGES]
      ?.[locale] ?? type;
  const mismatch = (path: string, fn: string, expected: ExprType,
      actual: ExprType) => {
    let text: string = EXPR_MESSAGES.typeMismatch[locale];
    text = text.replace("{0}", fn)
      .replace("{1}", typeName(expected))
      .replace("{2}", typeName(actual));
    return path === "expression" ? text : `${path}: ${text}`;
  };
  const walk = (node: Expression | undefined,
      path: string, depth: number): string | null => {
    if (!node || depth > 32) return null;
    const args = node.args ?? [];
    if (node.kind === "FUNCTION") {
      const fn = node.function ?? "";
      const expected: ExprType | null = fn === "COUNTIF"
        ? "BOOLEAN" : NUMERIC_FNS.has(fn)
        ? "NUMBER" : TEXT_FNS.has(fn) ? "STRING"
        : DATE_FNS.has(fn) ? "DATE" : null;
      if (expected) {
        for (let i = 0; i < args.length; i++) {
          if (fn === "ROUND" && i > 0) continue;
          const actual = inferExpressionType(def, args[i]);
          if (actual !== "UNKNOWN" && actual !== expected) {
            return mismatch(`${path}.args[${i}]`, fn,
              expected, actual);
          }
        }
      }
    }
    if (node.kind === "BINARY"
        && ARITHMETIC.has(node.operator ?? "")) {
      for (let i = 0; i < args.length; i++) {
        const actual = inferExpressionType(def, args[i]);
        if (actual !== "UNKNOWN" && actual !== "NUMBER") {
          return mismatch(`${path}.args[${i}]`,
            node.operator ?? "", "NUMBER", actual);
        }
      }
    }
    if (node.kind === "CONDITIONAL" && args.length === 3) {
      const cond = inferExpressionType(def, args[0]);
      if (cond !== "UNKNOWN" && cond !== "BOOLEAN") {
        return mismatch(`${path}.args[0]`, "IF", "BOOLEAN", cond);
      }
    }
    for (let i = 0; i < args.length; i++) {
      const error = walk(args[i], `${path}.args[${i}]`, depth + 1);
      if (error) return error;
    }
    return null;
  };
  return walk(expr, "expression", 0);
}
