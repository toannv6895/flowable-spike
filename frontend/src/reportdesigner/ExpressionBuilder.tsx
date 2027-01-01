import { useEffect, useMemo, useState } from "react";
import { Button, Input, Modal, Segmented, Select, Switch, Tooltip } from "antd";
import {
  CalculatorOutlined, DatabaseOutlined, DeleteOutlined,
  FunctionOutlined, SearchOutlined, SlidersOutlined,
} from "@ant-design/icons";
import {
  AGGREGATES, FUNCTION_CATALOG, OPERATOR_CATALOG, allDatasetFields,
  expressionLabel, normalizeSearch, previewExpression,
} from "./designerModel";
import type { Expression, ReportDefinition } from "./reportTypes";
import { useModalFocusTrap } from "./modalFocusTrap";
import { expressionCompletions, type ExprCompletion } from "./designerUx";
import { t, useLocale } from "../i18n";
import { SCALAR_FUNCTIONS } from "./messages/scalarFunctions";
import { compileCheckExpression } from "./expressionCompile";
import { parseAuthoredNumber } from "./decimal";
import {
  AMOUNT_WORDS_SUFFIX, EXPR_MESSAGES,
} from "./messages/expressionMessages";
export { SCALAR_FUNCTIONS } from "./messages/scalarFunctions";
export type { ScalarFunction } from "./messages/scalarFunctions";

/**
 * Expression builder over the allowlisted AST only (fields, parameters,
 * variables, catalog functions, operators, condition). No free code/SQL;
 * aggregates are offered only where the scope allows them (table footer /
 * variable), mirroring the server validator.
 */

type Mode = "field" | "parameter" | "variable" | "function" | "binary"
  | "conditional" | "literal";

const MODES: { value: Mode; labelKey: string }[] = [
  { value: "field", labelKey: "exprModeField" },
  { value: "parameter", labelKey: "exprModeParameter" },
  { value: "variable", labelKey: "exprModeVariable" },
  { value: "function", labelKey: "exprModeFunction" },
  { value: "binary", labelKey: "exprModeBinary" },
  { value: "conditional", labelKey: "exprModeConditional" },
  { value: "literal", labelKey: "exprModeLiteral" },
];


/** DEV-F C3: a fresh binary expression starts from two numeric
 * fields (quantity x price when recognisable) instead of
 * first-field + literal 0, which silently produced so_luong*0
 * when the right operand kind was left on "literal". */
export function defaultBinaryExpression(
  def: ReportDefinition,
): Expression {
  const numeric = allDatasetFields(def).filter((f) =>
    !f.sensitive && (f.type === "NUMBER" || f.type === "MONEY"));
  const qty = numeric.find((f) =>
    /(so_?luong|quantity|qty)/i.test(`${f.key} ${f.label}`));
  const price = numeric.find((f) => f !== qty
    && /(don_?gia|gia|price)/i.test(`${f.key} ${f.label}`));
  if (qty && price) {
    return { kind: "BINARY", operator: "MULTIPLY", args: [
      { kind: "FIELD", ref: qty.key },
      { kind: "FIELD", ref: price.key }] };
  }
  if (numeric.length >= 2) {
    return { kind: "BINARY", operator: "ADD", args: [
      { kind: "FIELD", ref: numeric[0].key },
      { kind: "FIELD", ref: numeric[1].key }] };
  }
  return { kind: "BINARY", operator: "ADD", args: [
    { kind: "FIELD", ref: def.dataset.fields[0]?.key ?? "" },
    { kind: "LITERAL", value: 0 }] };
}

function modeOf(expr?: Expression | null): Mode {
  switch (expr?.kind) {
    case "PARAMETER": return "parameter";
    case "VARIABLE": return "variable";
    case "FUNCTION": return "function";
    case "BINARY": return "binary";
    case "CONDITIONAL": return "conditional";
    case "LITERAL": return "literal";
    default: return "field";
  }
}


export function functionArity(key?: string):
    { min: number; max: number } | undefined {
  const scalar = SCALAR_FUNCTIONS.find((f) => f.key === key);
  if (scalar) return { min: scalar.minArgs, max: scalar.maxArgs };
  switch (key) {
    case "ROUND": return { min: 1, max: 2 };
    case "COALESCE": return { min: 2, max: 10 };
    default:
      return FUNCTION_CATALOG.some((f) => f.key === key)
        ? { min: 1, max: 1 } : undefined;
  }
}

function firstFieldExpr(def: ReportDefinition): Expression {
  return { kind: "FIELD", ref: def.dataset.fields[0]?.key ?? "" };
}

/** First aggregate (grand/group total) variable, if the designer
 * already created one — amount-words binds to it by default (S14c:
 * "số tiền bằng chữ" reads the total, not a detail row). */
export function totalVariable(def: ReportDefinition) {
  return (def.variables ?? []).find(
    (v) => v.calculation && v.calculation !== "NONE");
}

export function amountWordsTotalExpression(
    def: ReportDefinition): Expression | undefined {
  const total = totalVariable(def);
  if (!total) return undefined;
  return { kind: "FUNCTION", function: "CONCAT", args: [
    { kind: "FUNCTION", function: "AMOUNT_WORDS_VI",
      args: [{ kind: "VARIABLE", ref: total.key }] },
    { kind: "LITERAL", value: AMOUNT_WORDS_SUFFIX },
  ] };
}

export function defaultFunctionArgs(
    def: ReportDefinition, key: string): Expression[] {
  const field = firstFieldExpr(def);
  switch (key) {
    case "CONCAT": return [field, { kind: "LITERAL", value: " " }];
    case "COALESCE": return [field, { kind: "LITERAL", value: "" }];
    case "ROUND": return [field, { kind: "LITERAL", value: 0 }];
    case "MOD": return [field, { kind: "LITERAL", value: 1 }];
    case "COUNTIF":
      return [{ kind: "BINARY", operator: "EQ",
        args: [field, { kind: "LITERAL", value: "" }] }];
    case "AMOUNT_WORDS_VI": {
      const total = totalVariable(def);
      return [total ? { kind: "VARIABLE", ref: total.key } : field];
    }
    default: return [field];
  }
}

/** Inline validation mirroring the BE analyzer, with the arg path
 * (args[1].args[0]) so the designer sees exactly which nested node
 * is wrong. Returns null when valid. */
export function validateExpressionPath(
    def: ReportDefinition, expr: Expression | undefined,
    allowAggregate = false, locale: "vi" | "en" = "vi",
    allowCountIf = false): string | null {
  const msg = (key: keyof typeof EXPR_MESSAGES,
      ...args: string[]) => {
    let text: string = EXPR_MESSAGES[key][locale];
    args.forEach((arg, i) => {
      text = text.replace(`{${i}}`, arg);
    });
    return text;
  };
  const walk = (node: Expression | undefined, path: string,
      insideAggregate: boolean, depth: number): string | null => {
    if (!node || depth > 32) {
      return `${path}: ${msg("emptyOrDeep")}`;
    }
    const at = (text: string) => path === "expression"
      ? text : `${path}: ${text}`;
    switch (node.kind) {
      case "FIELD":
        return allDatasetFields(def).some((f) => f.key === node.ref)
          ? null : at(msg("unknownField", node.ref ?? ""));
      case "PARAMETER":
        return (def.parameters ?? []).some((p) => p.key === node.ref)
          ? null : at(msg("unknownParameter", node.ref ?? ""));
      case "VARIABLE": {
        const variable = (def.variables ?? [])
          .find((v) => v.key === node.ref);
        if (!variable) {
          return at(msg("unknownVariable", node.ref ?? ""));
        }
        if (insideAggregate && variable.calculation !== "NONE") {
          return at(msg("aggregateVariable"));
        }
        return null;
      }
      case "LITERAL": return null;
      case "FUNCTION": {
        const arity = functionArity(node.function);
        if (!arity) {
          return at(msg("functionNotAllowed",
            node.function ?? ""));
        }
        const countIf = node.function === "COUNTIF";
        const aggregate = (AGGREGATES as readonly string[])
          .includes(node.function ?? "") || countIf;
        if (countIf && !allowCountIf && !insideAggregate) {
          return at(msg("aggregateScope"));
        }
        if (!countIf && aggregate && !allowAggregate
            && !insideAggregate) {
          return at(msg("aggregateScope"));
        }
        if (aggregate && insideAggregate) {
          return at(msg("aggregateNest"));
        }
        const args = node.args ?? [];
        if (args.length < arity.min || args.length > arity.max) {
          return at(msg("arity", node.function ?? "",
            `${arity.min}`
              + (arity.max > arity.min ? `–${arity.max}` : "")));
        }
        for (let i = 0; i < args.length; i++) {
          const error = walk(args[i], `${path}.args[${i}]`,
            insideAggregate || aggregate, depth + 1);
          if (error) return error;
        }
        return null;
      }
      case "BINARY": {
        const args = node.args ?? [];
        const needed = node.operator === "NOT" ? 1 : 2;
        if (!OPERATOR_CATALOG.some((o) => o.key === node.operator)
            || args.length !== needed) {
          return at(msg("operator"));
        }
        for (let i = 0; i < args.length; i++) {
          const error = walk(args[i], `${path}.args[${i}]`,
            insideAggregate, depth + 1);
          if (error) return error;
        }
        return null;
      }
      case "CONDITIONAL": {
        const args = node.args ?? [];
        if (args.length !== 3) {
          return at(msg("conditional"));
        }
        for (let i = 0; i < args.length; i++) {
          const error = walk(args[i], `${path}.args[${i}]`,
            insideAggregate, depth + 1);
          if (error) return error;
        }
        return null;
      }
      default:
        return at(msg("kindNotAllowed"));
    }
  };
  return walk(expr, "expression", false, 0);
}

/** Completion over fields/parameters/total variables/functions,
 * including the S15 scalars and a one-click amount-words-on-total
 * binding when a total variable exists (S14c/S15c). */
export function completionItems(def: ReportDefinition, query: string,
    allowAggregate = false, locale: "vi" | "en" = "vi",
    allowCountIf = false): ExprCompletion[] {
  const q = normalizeSearch(query);
  if (!q) return [];
  const base = expressionCompletions(def, query, allowAggregate, 50,
    allowCountIf)
    .filter((item) => item.kind !== "variable");
  const variables: ExprCompletion[] = (def.variables ?? []).map((v) => ({
    kind: "variable" as const, key: v.key, label: v.key,
    detail: expressionLabel(def, { kind: "VARIABLE", ref: v.key }),
    expression: { kind: "VARIABLE" as const, ref: v.key },
  }));
  const scalars: ExprCompletion[] = SCALAR_FUNCTIONS.map((f) => ({
    kind: "function" as const, key: f.key, label: f.label[locale],
    detail: f.description[locale],
    expression: { kind: "FUNCTION" as const, function: f.key,
      args: defaultFunctionArgs(def, f.key) },
  }));
  const totalWords = amountWordsTotalExpression(def);
  const wordsItem: ExprCompletion[] = totalWords ? [{
    kind: "function" as const, key: "AMOUNT_WORDS_VI_TOTAL",
    label: EXPR_MESSAGES.amountWordsTotal[locale],
    detail: expressionLabel(def, totalWords),
    expression: totalWords,
  }] : [];
  const seen = new Set<string>();
  return [...wordsItem, ...variables, ...scalars, ...base]
    .filter((item) => {
      const hay = normalizeSearch(
        `${item.label} ${item.key} ${item.detail ?? ""}`);
      if (!hay.includes(q)) return false;
      const id = `${item.kind}-${item.key}`;
      if (seen.has(id)) return false;
      seen.add(id);
      return true;
    })
    .slice(0, 12);
}

/** Recursive operand editor (S15): a field, parameter, variable,
 * literal, function, binary or conditional nested to a readable
 * depth. Aggregates and aggregated variables are hidden inside an
 * aggregate, mirroring the BE analyzer. */
const MAX_UI_DEPTH = 4;
type OperandKind = Expression["kind"];
function OperandPicker({ def, value, onChange, label,
  allowAggregateField, allowAggregate = false, insideAggregate = false,
  allowCountIf = false, depth = 0 }: {
  def: ReportDefinition;
  value?: Expression;
  onChange: (next: Expression) => void;
  label: string;
  allowAggregateField?: boolean;
  allowAggregate?: boolean;
  insideAggregate?: boolean;
  allowCountIf?: boolean;
  depth?: number;
}) {
  const locale = useLocale();
  const kind: OperandKind = value?.kind ?? "FIELD";
  const hideVariable = allowAggregateField || insideAggregate;
  const options = kind === "FIELD"
    ? allDatasetFields(def).map((f) => ({ value: f.key, label: f.label }))
    : kind === "PARAMETER"
      ? (def.parameters ?? []).map((p) => ({ value: p.key, label: p.label }))
      : (def.variables ?? []).map((v) => ({
        value: v.key, label: expressionLabel(def, { kind: "VARIABLE", ref: v.key }),
      }));
  const catalog = [
    ...FUNCTION_CATALOG.filter((f) =>
      (!f.aggregate || (allowAggregate && !insideAggregate)
        || (allowCountIf && !insideAggregate
          && f.key === "COUNTIF"))),
    ...SCALAR_FUNCTIONS.map((f) => ({
      key: f.key, label: f.label[locale],
      description: f.description[locale], type: f.type[locale],
      aggregate: false,
    })),
  ];
  const switchKind = (next: OperandKind) => {
    switch (next) {
      case "LITERAL": onChange({ kind: "LITERAL", value: "" }); break;
      case "FUNCTION":
        onChange({ kind: "FUNCTION", function: "ROUND",
          args: defaultFunctionArgs(def, "ROUND") });
        break;
      case "BINARY":
        onChange(defaultBinaryExpression(def));
        break;
      case "CONDITIONAL":
        onChange({ kind: "CONDITIONAL", args: [
          { kind: "BINARY", operator: "GT",
            args: [firstFieldExpr(def), { kind: "LITERAL", value: 0 }] },
          { kind: "LITERAL", value: "" },
          { kind: "LITERAL", value: "" }] });
        break;
      default: {
        const first = next === "FIELD" ? def.dataset.fields[0]?.key
          : next === "PARAMETER" ? def.parameters?.[0]?.key
            : def.variables?.[0]?.key;
        onChange({ kind: next, ref: first ?? "" });
      }
    }
  };
  const kindOptions = [
    { value: "FIELD", label: t('reportPanels.commonField') },
    { value: "PARAMETER", label: t('reportPanels.commonParameter') },
    ...(hideVariable ? []
      : [{ value: "VARIABLE", label: t('reportPanels.exprOperandVariable') }]),
    { value: "LITERAL", label: t('reportPanels.exprOperandLiteral') },
    ...(depth < MAX_UI_DEPTH ? [
      { value: "FUNCTION", label: t('reportPanels.exprModeFunction') },
      { value: "BINARY", label: t('reportPanels.exprModeBinary') },
      { value: "CONDITIONAL",
        label: t('reportPanels.exprModeConditional') },
    ] : []),
  ];
  const args = value?.args ?? [];
  const setArg = (index: number, arg: Expression) => {
    const next = [...args];
    next[index] = arg;
    onChange({ ...value, args: next } as Expression);
  };
  const arity = value?.kind === "FUNCTION"
    ? functionArity(value.function) : undefined;
  return (
    <div className="rd-expr-operand">
      <span className="rd-expr-operand-label">{label}</span>
      <Segmented size="small" value={kind} aria-label={t('reportPanels.valueKind')}
        onChange={(next) => switchKind(next as OperandKind)}
        options={kindOptions} />
      {kind === "LITERAL" && typeof value?.value === "boolean" ? (
        <span className="rd-expr-bool">
          <Switch size="small" aria-label={label} checked={value.value}
            onChange={(checked) => onChange(
              { kind: "LITERAL", value: checked })} />
          <span>{t(value.value
            ? 'reportDesigner.yes' : 'reportDesigner.no')}</span>
        </span>
      ) : kind === "LITERAL" ? (
        <Input size="small" aria-label={label} placeholder={t('reportPanels.exprEnterValue')}
          value={value?.value == null ? "" : String(value.value)}
          onChange={(e) => {
            const raw = e.target.value;
            const num = parseAuthoredNumber(raw);
            onChange({
              kind: "LITERAL",
              value: num !== null ? num : raw,
            });
          }} />
      ) : kind === "FUNCTION" ? (
        <>
          <Select size="small" showSearch className="rd-expr-select"
            aria-label={label} value={value?.function}
            options={catalog.map((f) => ({
              value: f.key, label: `${f.label} (${f.key})`,
            }))}
            onChange={(fn) => onChange({
              kind: "FUNCTION", function: fn,
              args: fn === "COUNTIF"
                ? defaultFunctionArgs(def, fn)
                : defaultFunctionArgs(def, fn).map(
                    (fallback, i) => args[i] ?? fallback),
            })} />
          {args.map((arg, i) => (
            <OperandPicker key={i} def={def}
              label={`${t('reportPanels.exprArgument')} ${i + 1}`}
              value={arg} depth={depth + 1}
              allowAggregate={allowAggregate}
              allowCountIf={allowCountIf}
              insideAggregate={insideAggregate
                || value?.function === "COUNTIF"
                || (AGGREGATES as readonly string[])
                  .includes(value?.function ?? "")}
              onChange={(next) => setArg(i, next)} />
          ))}
          {arity && arity.max > arity.min && (
            <span className="rd-expr-arg-actions">
              {args.length < arity.max && (
                <Button size="small" type="text"
                  onClick={() => onChange({ ...value, args: [...args,
                    { kind: "LITERAL", value: "" }] } as Expression)}>
                  {`+ ${t('reportPanels.exprArgument')}`}
                </Button>
              )}
              {args.length > arity.min && (
                <Button size="small" type="text"
                  onClick={() => onChange({ ...value,
                    args: args.slice(0, -1) } as Expression)}>
                  {`− ${t('reportPanels.exprArgument')}`}
                </Button>
              )}
            </span>
          )}
        </>
      ) : kind === "BINARY" ? (
        <>
          <Select size="small" className="rd-expr-select"
            aria-label={t('reportPanels.exprOperator')}
            value={value?.operator ?? "ADD"}
            options={OPERATOR_CATALOG.map((o) => ({
              value: o.key, label: `${o.symbol}  ${o.label}`,
            }))}
            onChange={(operator) => onChange({
              kind: "BINARY", operator,
              args: operator === "NOT" ? [args[0] ?? firstFieldExpr(def)]
                : [args[0] ?? firstFieldExpr(def),
                  args[1] ?? { kind: "LITERAL", value: 0 }],
            })} />
          {args.map((arg, i) => (
            <OperandPicker key={i} def={def}
              label={i === 0 ? t('reportPanels.exprLeftOperand')
                : t('reportPanels.exprRightOperand')}
              value={arg} depth={depth + 1}
              allowAggregate={allowAggregate}
              allowCountIf={allowCountIf}
              insideAggregate={insideAggregate}
              onChange={(next) => setArg(i, next)} />
          ))}
        </>
      ) : kind === "CONDITIONAL" ? (
        <>
          {args.map((arg, i) => (
            <OperandPicker key={i} def={def}
              label={[t('reportPanels.exprIfField'),
                t('reportPanels.exprThenShow'),
                t('reportPanels.exprElseShow')][i]}
              value={arg} depth={depth + 1}
              allowAggregate={allowAggregate}
              allowCountIf={allowCountIf}
              insideAggregate={insideAggregate}
              onChange={(next) => setArg(i, next)} />
          ))}
        </>
      ) : (
        <Select size="small" showSearch className="rd-expr-select"
          aria-label={label} placeholder={t('reportPanels.commonSelect')}
          value={value?.ref || undefined} options={options}
          onChange={(ref) => onChange({ kind, ref })} />
      )}
    </div>
  );
}

export function ExpressionBuilder({ open, def, initial, title,
  allowAggregate = false, allowCountIf = false, onCancel, onOk }: {
  open: boolean;
  def: ReportDefinition;
  initial?: Expression | null;
  title: string;
  allowAggregate?: boolean;
  allowCountIf?: boolean;
  onCancel: () => void;
  onOk: (expr: Expression | undefined) => void;
}) {
  const locale = useLocale();
  const [mode, setMode] = useState<Mode>("field");
  const [draft, setDraft] = useState<Expression>({ kind: "FIELD", ref: "" });
  const [query, setQuery] = useState("");
  const [completionQuery, setCompletionQuery] = useState("");
  const [completionIndex, setCompletionIndex] = useState(0);

  useEffect(() => {
    if (!open) return;
    setMode(modeOf(initial));
    setDraft(initial ? JSON.parse(JSON.stringify(initial)) as Expression
      : { kind: "FIELD", ref: def.dataset.fields[0]?.key ?? "" });
    setQuery("");
    setCompletionQuery("");
    setCompletionIndex(0);
  }, [open, initial, def.dataset.fields]);

  const switchMode = (next: Mode) => {
    setMode(next);
    const firstField: Expression = {
      kind: "FIELD", ref: def.dataset.fields[0]?.key ?? "",
    };
    switch (next) {
      case "field": setDraft(firstField); break;
      case "parameter":
        setDraft({ kind: "PARAMETER", ref: def.parameters?.[0]?.key ?? "" });
        break;
      case "variable":
        setDraft({ kind: "VARIABLE", ref: def.variables?.[0]?.key ?? "" });
        break;
      case "function": {
        const fn = allowAggregate ? "SUM" : "ROUND";
        setDraft({ kind: "FUNCTION", function: fn,
          args: defaultFunctionArgs(def, fn) });
        break;
      }
      case "binary":
        setDraft(defaultBinaryExpression(def));
        break;
      case "conditional":
        setDraft({
          kind: "CONDITIONAL",
          args: [
            { kind: "BINARY", operator: "GT",
              args: [firstField, { kind: "LITERAL", value: 0 }] },
            { kind: "LITERAL", value: t('reportPanels.exprDefaultPass') },
            { kind: "LITERAL", value: t('reportPanels.exprDefaultFail') },
          ],
        });
        break;
      case "literal": setDraft({ kind: "LITERAL", value: "" }); break;
    }
  };

  const functions = [
    ...FUNCTION_CATALOG.filter((f) => allowAggregate || !f.aggregate
      || (allowCountIf && f.key === "COUNTIF")),
    ...SCALAR_FUNCTIONS.map((f) => ({
      key: f.key, label: f.label[locale],
      description: f.description[locale], type: f.type[locale],
      aggregate: false,
    })),
  ].filter((f) => !query
    || normalizeSearch(`${f.label} ${f.key} ${f.description}`)
      .includes(normalizeSearch(query)));
  useModalFocusTrap(open);
  const preview = useMemo(() => previewExpression(def, draft), [def, draft]);
  // Local path validation is the gate: previewExpression (designerModel)
  // does not know the S15 scalars or aggregate scope yet, so its error
  // alone must not block a valid nested expression.
  const localError = validateExpressionPath(
    def, draft, allowAggregate, locale, allowCountIf)
    ?? compileCheckExpression(def, draft, locale);
  const valid = !localError;

  const completions = completionItems(
    def, completionQuery, allowAggregate, locale, allowCountIf);
  const applyCompletion = (item: ExprCompletion) => {
    setDraft(item.expression);
    setMode(item.kind === "function" ? "function"
      : item.kind === "parameter" ? "parameter"
        : item.kind === "variable" ? "variable" : "field");
    setCompletionQuery("");
    setCompletionIndex(0);
  };
  const completionBox = (
    <div className="rd-expr-completion">
      <Input size="small" allowClear
        prefix={<SearchOutlined aria-hidden />}
        placeholder={t('reportPanels.exprCompletion')}
        aria-label={t('reportPanels.exprCompletion')}
        role="combobox" aria-expanded={completionQuery.length > 0}
        aria-controls="rd-expr-completion-list"
        aria-activedescendant={completions[completionIndex]
          ? `rd-expr-completion-${completionIndex}` : undefined}
        value={completionQuery}
        onChange={(e) => {
          setCompletionQuery(e.target.value);
          setCompletionIndex(0);
        }}
        onKeyDown={(e) => {
          if (e.key === "ArrowDown") {
            e.preventDefault();
            setCompletionIndex((i) =>
              Math.min(i + 1, completions.length - 1));
          } else if (e.key === "ArrowUp") {
            e.preventDefault();
            setCompletionIndex((i) => Math.max(i - 1, 0));
          } else if (e.key === "Enter"
            && completions[completionIndex]) {
            e.preventDefault();
            applyCompletion(completions[completionIndex]);
          } else if (e.key === "Escape") {
            setCompletionQuery("");
          }
        }} />
      {completionQuery && (
        <div id="rd-expr-completion-list" role="listbox"
          aria-label={t('reportPanels.exprCompletionList')}
          className="rd-expr-completion-list">
          {completions.length === 0 && (
            <p className="rd-muted">
              {t('reportPanels.exprNoCompletion')}
            </p>
          )}
          {completions.map((item, i) => (
            <button key={`${item.kind}-${item.key}`} type="button"
              id={`rd-expr-completion-${i}`} role="option"
              aria-selected={i === completionIndex}
              className={`rd-expr-fn${i === completionIndex ? " active" : ""}`}
              onMouseEnter={() => setCompletionIndex(i)}
              onClick={() => applyCompletion(item)}>
              {item.kind === "function"
                ? <FunctionOutlined aria-hidden />
                : item.kind === "parameter"
                  ? <SlidersOutlined aria-hidden />
                  : <DatabaseOutlined aria-hidden />}
              <span className="rd-expr-fn-main">
                <strong>{item.label}</strong>
                {item.detail && <small>{item.detail}</small>}
              </span>
              <span className="rd-field-type">{item.kind}</span>
            </button>
          ))}
        </div>
      )}
    </div>
  );

  const catalog = (
    <div className="rd-expr-catalog">
      <Input size="small" allowClear prefix={<SearchOutlined aria-hidden />}
        placeholder={t('reportPanels.exprSearchFunction')} aria-label={t('reportPanels.exprSearchFunction')}
        value={query} onChange={(e) => setQuery(e.target.value)} />
      <div className="rd-expr-catalog-list" role="listbox" aria-label={t('reportPanels.exprFunctionList')}>
        {functions.length === 0 && (
          <p className="rd-muted">{t('reportPanels.exprNoFunction')}</p>
        )}
        {functions.map((fn) => (
          <button key={fn.key} type="button" role="option"
            aria-selected={draft.function === fn.key}
            className={`rd-expr-fn${draft.function === fn.key ? " active" : ""}`}
            onClick={() => setDraft({
              kind: "FUNCTION", function: fn.key,
              // COUNTIF's argument is a row condition; keeping a
              // previous scalar argument would author COUNTIF(field).
              args: fn.key === "COUNTIF"
                ? defaultFunctionArgs(def, fn.key)
                : defaultFunctionArgs(def, fn.key).map(
                    (fallback, i) => draft.args?.[i] ?? fallback),
            })}>
            <FunctionOutlined aria-hidden />
            <span className="rd-expr-fn-main">
              <strong>{fn.label}</strong>
              <small>{fn.description}</small>
            </span>
            <span className="rd-field-type">{fn.type}</span>
          </button>
        ))}
      </div>
    </div>
  );

  return (
    <Modal open={open} title={title} width={760} destroyOnHidden
      onCancel={onCancel}
      footer={[
        <Tooltip key="clear" title={t('reportPanels.exprClearBindingTip')}>
          <Button icon={<DeleteOutlined aria-hidden />}
            onClick={() => onOk(undefined)}>
            {t('reportPanels.exprClearBinding')}
          </Button>
        </Tooltip>,
        <Button key="cancel" onClick={onCancel}>{t('reportPanels.commonCancel')}</Button>,
        <Button key="ok" type="primary" disabled={!valid}
          onClick={() => onOk(draft)}>
          {t('reportPanels.exprApply')}
        </Button>,
      ]}>
      <div className="rd-expr">
        {completionBox}
        <Segmented block value={mode} aria-label={t('reportPanels.expressionKind')}
          onChange={(v) => switchMode(v as Mode)}
          options={MODES.filter((m) =>
            m.value !== "variable" || (def.variables ?? []).length > 0)
            .map((m) => ({ value: m.value,
              label: t(`reportPanels.${m.labelKey}` as never) }))} />
        <div className="rd-expr-body">
          {mode === "function" && catalog}
          <div className="rd-expr-main">
            {mode === "field" && (
              <OperandPicker def={def} label={t('reportPanels.exprDataField')} value={draft}
                onChange={setDraft} />
            )}
            {mode === "parameter" && (
              (def.parameters ?? []).length === 0
                ? <p className="rd-muted">{t('reportPanels.exprNoParameters')}</p>
                : <OperandPicker def={def} label={t('reportPanels.commonParameter')} value={draft}
                  onChange={setDraft} />
            )}
            {mode === "variable" && (
              <OperandPicker def={def} label={t('reportPanels.exprModeVariable')} value={draft}
                onChange={setDraft} />
            )}
            {mode === "literal" && (
              <OperandPicker def={def} label={t('reportPanels.exprModeLiteral')} value={draft}
                onChange={setDraft} />
            )}
            {mode === "function" && (
              <>
                {(draft.args ?? []).map((arg, i) => (
                  <OperandPicker key={i} def={def}
                    label={`${t('reportPanels.exprArgument')} ${i + 1}`}
                    value={arg} allowAggregate={allowAggregate}
                    allowCountIf={allowCountIf}
                    insideAggregate={draft.function === "COUNTIF"
                      || AGGREGATES.includes(
                        draft.function as typeof AGGREGATES[number])}
                    onChange={(next) => {
                      const args = [...(draft.args ?? [])];
                      args[i] = next;
                      setDraft({ ...draft, args });
                    }} />
                ))}
                {(() => {
                  const arity = functionArity(draft.function);
                  if (!arity || arity.max <= arity.min) return null;
                  const count = draft.args?.length ?? 0;
                  return (
                    <span className="rd-expr-arg-actions">
                      {count < arity.max && (
                        <Button size="small" type="text"
                          onClick={() => setDraft({ ...draft, args: [
                            ...(draft.args ?? []),
                            { kind: "LITERAL", value: "" }] })}>
                          {`+ ${t('reportPanels.exprArgument')}`}
                        </Button>
                      )}
                      {count > arity.min && (
                        <Button size="small" type="text"
                          onClick={() => setDraft({ ...draft,
                            args: (draft.args ?? []).slice(0, -1) })}>
                          {`− ${t('reportPanels.exprArgument')}`}
                        </Button>
                      )}
                    </span>
                  );
                })()}
              </>
            )}
            {mode === "binary" && (
              <>
                <OperandPicker def={def} allowAggregate={allowAggregate} allowCountIf={allowCountIf} label={t('reportPanels.exprLeftOperand')}
                  value={draft.args?.[0]}
                  onChange={(arg) => setDraft({
                    ...draft,
                    args: [arg, draft.args?.[1] ?? { kind: "LITERAL", value: 0 }],
                  })} />
                <label className="rd-row">
                  <span>{t('reportPanels.exprOperator')}</span>
                  <Select size="small" value={draft.operator ?? "ADD"}
                    aria-label={t('reportPanels.exprOperator')}
                    options={OPERATOR_CATALOG.map((o) => ({
                      value: o.key, label: `${o.symbol}  ${o.label}`,
                    }))}
                    onChange={(operator) => setDraft({
                      ...draft, operator,
                      args: operator === "NOT"
                        ? [draft.args?.[0] ?? { kind: "FIELD", ref: "" }]
                        : [draft.args?.[0] ?? { kind: "FIELD", ref: "" },
                          draft.args?.[1] ?? { kind: "LITERAL", value: 0 }],
                    })} />
                </label>
                {draft.operator !== "NOT" && (
                  <OperandPicker def={def} allowAggregate={allowAggregate} allowCountIf={allowCountIf} label={t('reportPanels.exprRightOperand')}
                    value={draft.args?.[1]}
                    onChange={(arg) => setDraft({
                      ...draft,
                      args: [draft.args?.[0]
                        ?? { kind: "FIELD", ref: "" }, arg],
                    })} />
                )}
              </>
            )}
            {mode === "conditional" && (
              <>
                <OperandPicker def={def} allowAggregate={allowAggregate} allowCountIf={allowCountIf} label={t('reportPanels.exprIfField')}
                  value={draft.args?.[0]?.args?.[0]}
                  onChange={(arg) => {
                    const cond = draft.args?.[0];
                    setDraft({
                      ...draft,
                      args: [
                        { kind: "BINARY", operator: cond?.operator ?? "GT",
                          args: [arg, cond?.args?.[1]
                            ?? { kind: "LITERAL", value: 0 }] },
                        draft.args?.[1] ?? { kind: "LITERAL", value: "" },
                        draft.args?.[2] ?? { kind: "LITERAL", value: "" },
                      ],
                    });
                  }} />
                <label className="rd-row">
                  <span>{t('reportPanels.exprCompare')}</span>
                  <Select size="small" aria-label={t('reportPanels.exprCompare')}
                    value={draft.args?.[0]?.operator ?? "GT"}
                    options={OPERATOR_CATALOG
                      .filter((o) => ["EQ", "NE", "GT", "GTE", "LT", "LTE"]
                        .includes(o.key))
                      .map((o) => ({
                        value: o.key, label: `${o.symbol}  ${o.label}`,
                      }))}
                    onChange={(operator) => {
                      const cond = draft.args?.[0];
                      setDraft({
                        ...draft,
                        args: [
                          { kind: "BINARY", operator,
                            args: cond?.args ?? [] },
                          draft.args?.[1] ?? { kind: "LITERAL", value: "" },
                          draft.args?.[2] ?? { kind: "LITERAL", value: "" },
                        ],
                      });
                    }} />
                </label>
                <OperandPicker def={def} allowAggregate={allowAggregate} allowCountIf={allowCountIf} label={t('reportPanels.exprWithValue')}
                  value={draft.args?.[0]?.args?.[1]}
                  onChange={(arg) => {
                    const cond = draft.args?.[0];
                    setDraft({
                      ...draft,
                      args: [
                        { kind: "BINARY", operator: cond?.operator ?? "GT",
                          args: [cond?.args?.[0]
                            ?? { kind: "FIELD", ref: "" }, arg] },
                        draft.args?.[1] ?? { kind: "LITERAL", value: "" },
                        draft.args?.[2] ?? { kind: "LITERAL", value: "" },
                      ],
                    });
                  }} />
                <OperandPicker def={def} allowAggregate={allowAggregate} allowCountIf={allowCountIf} label={t('reportPanels.exprThenShow')}
                  value={draft.args?.[1]}
                  onChange={(arg) => setDraft({
                    ...draft,
                    args: [draft.args?.[0] ?? { kind: "LITERAL", value: true },
                      arg, draft.args?.[2] ?? { kind: "LITERAL", value: "" }],
                  })} />
                <OperandPicker def={def} allowAggregate={allowAggregate} allowCountIf={allowCountIf} label={t('reportPanels.exprElseShow')}
                  value={draft.args?.[2]}
                  onChange={(arg) => setDraft({
                    ...draft,
                    args: [draft.args?.[0] ?? { kind: "LITERAL", value: true },
                      draft.args?.[1] ?? { kind: "LITERAL", value: "" }, arg],
                  })} />
              </>
            )}
            <div className={`rd-expr-preview${localError ? " error" : ""}`}
              aria-live="polite">
              <span className="rd-expr-preview-label">
                {mode === "function" ? <CalculatorOutlined aria-hidden />
                  : mode === "parameter" ? <SlidersOutlined aria-hidden />
                    : <DatabaseOutlined aria-hidden />}
                {expressionLabel(def, draft)}
              </span>
              <strong>{localError ?? (preview.error
                ? expressionLabel(def, draft)
                : t('reportPanels.exprSamplePreview', [preview.text]))}</strong>
            </div>
          </div>
        </div>
      </div>
    </Modal>
  );
}
