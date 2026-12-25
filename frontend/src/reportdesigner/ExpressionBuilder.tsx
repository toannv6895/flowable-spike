import { useEffect, useMemo, useState } from "react";
import { Button, Input, Modal, Segmented, Select, Tooltip } from "antd";
import {
  CalculatorOutlined, DatabaseOutlined, DeleteOutlined,
  FunctionOutlined, SearchOutlined, SlidersOutlined,
} from "@ant-design/icons";
import {
  AGGREGATES, FUNCTION_CATALOG, OPERATOR_CATALOG, expressionLabel,
  normalizeSearch, previewExpression,
} from "./designerModel";
import type { Expression, ReportDefinition } from "./reportTypes";
import { t, useLocale } from "../i18n";

/**
 * Expression builder over the allowlisted AST only (fields, parameters,
 * variables, catalog functions, operators, condition). No free code/SQL;
 * aggregates are offered only where the scope allows them (table footer /
 * variable), mirroring the server validator.
 */

type Mode = "field" | "parameter" | "variable" | "function" | "binary"
  | "conditional" | "literal";

const MODES: { value: Mode; labelKey: string }[] = [
  { value: "field", labelKey: "expr.modeField" },
  { value: "parameter", labelKey: "expr.modeParameter" },
  { value: "variable", labelKey: "expr.modeVariable" },
  { value: "function", labelKey: "expr.modeFunction" },
  { value: "binary", labelKey: "expr.modeBinary" },
  { value: "conditional", labelKey: "expr.modeConditional" },
  { value: "literal", labelKey: "expr.modeLiteral" },
];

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

/** Operand picker: a field, parameter, variable or literal — one level,
 * so the AST a user can build stays readable and validatable. */
function OperandPicker({ def, value, onChange, label, allowAggregateField }: {
  def: ReportDefinition;
  value?: Expression;
  onChange: (next: Expression) => void;
  label: string;
  allowAggregateField?: boolean;
}) {
  const kind = value?.kind === "PARAMETER" || value?.kind === "VARIABLE"
    || value?.kind === "LITERAL" ? value.kind : "FIELD";
  const options = kind === "FIELD"
    ? def.dataset.fields.map((f) => ({ value: f.key, label: f.label }))
    : kind === "PARAMETER"
      ? (def.parameters ?? []).map((p) => ({ value: p.key, label: p.label }))
      : (def.variables ?? []).map((v) => ({
        value: v.key, label: expressionLabel(def, { kind: "VARIABLE", ref: v.key }),
      }));
  return (
    <div className="rd-expr-operand">
      <span className="rd-expr-operand-label">{label}</span>
      <Segmented size="small" value={kind}
        onChange={(next) => {
          const k = next as Expression["kind"];
          if (k === "LITERAL") onChange({ kind: "LITERAL", value: "" });
          else {
            const first = k === "FIELD" ? def.dataset.fields[0]?.key
              : k === "PARAMETER" ? def.parameters?.[0]?.key
                : def.variables?.[0]?.key;
            onChange({ kind: k, ref: first ?? "" });
          }
        }}
        options={[
          { value: "FIELD", label: t('reportDesigner.panels.common.field' as never) },
          { value: "PARAMETER", label: t('reportDesigner.panels.common.parameter' as never) },
          ...(allowAggregateField ? [] : [{ value: "VARIABLE", label: t('reportDesigner.panels.expr.operandVariable' as never) }]),
          { value: "LITERAL", label: t('reportDesigner.panels.expr.operandLiteral' as never) },
        ]} />
      {kind === "LITERAL" ? (
        <Input size="small" aria-label={label} placeholder={t('reportDesigner.panels.expr.enterValue' as never)}
          value={value?.value == null ? "" : String(value.value)}
          onChange={(e) => {
            const raw = e.target.value;
            const num = Number(raw.replace(/\./g, "").replace(",", "."));
            onChange({
              kind: "LITERAL",
              value: raw !== "" && Number.isFinite(num)
                && /^[\d.,-]+$/.test(raw) ? num : raw,
            });
          }} />
      ) : (
        <Select size="small" showSearch className="rd-expr-select"
          aria-label={label} placeholder={t('reportDesigner.panels.common.select' as never)}
          value={value?.ref || undefined} options={options}
          onChange={(ref) => onChange({ kind, ref })} />
      )}
    </div>
  );
}

export function ExpressionBuilder({ open, def, initial, title,
  allowAggregate = false, onCancel, onOk }: {
  open: boolean;
  def: ReportDefinition;
  initial?: Expression | null;
  title: string;
  allowAggregate?: boolean;
  onCancel: () => void;
  onOk: (expr: Expression | undefined) => void;
}) {
  useLocale();
  const [mode, setMode] = useState<Mode>("field");
  const [draft, setDraft] = useState<Expression>({ kind: "FIELD", ref: "" });
  const [query, setQuery] = useState("");

  useEffect(() => {
    if (!open) return;
    setMode(modeOf(initial));
    setDraft(initial ? JSON.parse(JSON.stringify(initial)) as Expression
      : { kind: "FIELD", ref: def.dataset.fields[0]?.key ?? "" });
    setQuery("");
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
      case "function":
        setDraft({
          kind: "FUNCTION",
          function: allowAggregate ? "SUM" : "ROUND",
          args: [firstField],
        });
        break;
      case "binary":
        setDraft({
          kind: "BINARY", operator: "ADD",
          args: [firstField, { kind: "LITERAL", value: 0 }],
        });
        break;
      case "conditional":
        setDraft({
          kind: "CONDITIONAL",
          args: [
            { kind: "BINARY", operator: "GT",
              args: [firstField, { kind: "LITERAL", value: 0 }] },
            { kind: "LITERAL", value: t('reportDesigner.panels.expr.defaultPass' as never) },
            { kind: "LITERAL", value: t('reportDesigner.panels.expr.defaultFail' as never) },
          ],
        });
        break;
      case "literal": setDraft({ kind: "LITERAL", value: "" }); break;
    }
  };

  const functions = FUNCTION_CATALOG.filter((f) =>
    (allowAggregate || !f.aggregate)
    && (!query || normalizeSearch(`${f.label} ${f.description}`)
      .includes(normalizeSearch(query))));
  const preview = useMemo(() => previewExpression(def, draft), [def, draft]);
  const valid = !preview.error;

  const catalog = (
    <div className="rd-expr-catalog">
      <Input size="small" allowClear prefix={<SearchOutlined aria-hidden />}
        placeholder={t('reportDesigner.panels.expr.searchFunction' as never)} aria-label={t('reportDesigner.panels.expr.searchFunction' as never)}
        value={query} onChange={(e) => setQuery(e.target.value)} />
      <div className="rd-expr-catalog-list" role="listbox" aria-label={t('reportDesigner.panels.expr.functionList' as never)}>
        {functions.length === 0 && (
          <p className="rd-muted">{t('reportDesigner.panels.expr.noFunction' as never)}</p>
        )}
        {functions.map((fn) => (
          <button key={fn.key} type="button" role="option"
            aria-selected={draft.function === fn.key}
            className={`rd-expr-fn${draft.function === fn.key ? " active" : ""}`}
            onClick={() => setDraft({
              kind: "FUNCTION", function: fn.key,
              args: draft.args?.length ? draft.args
                : [{ kind: "FIELD", ref: def.dataset.fields[0]?.key ?? "" }],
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
        <Tooltip key="clear" title={t('reportDesigner.panels.expr.clearBindingTip' as never)}>
          <Button icon={<DeleteOutlined aria-hidden />}
            onClick={() => onOk(undefined)}>
            {t('reportDesigner.panels.expr.clearBinding' as never)}
          </Button>
        </Tooltip>,
        <Button key="cancel" onClick={onCancel}>{t('reportDesigner.panels.common.cancel' as never)}</Button>,
        <Button key="ok" type="primary" disabled={!valid}
          onClick={() => onOk(draft)}>
          {t('reportDesigner.panels.expr.apply' as never)}
        </Button>,
      ]}>
      <div className="rd-expr">
        <Segmented block value={mode}
          onChange={(v) => switchMode(v as Mode)}
          options={MODES.filter((m) =>
            m.value !== "variable" || (def.variables ?? []).length > 0)
            .map((m) => ({ value: m.value,
              label: t(`reportDesigner.panels.${m.labelKey}` as never) }))} />
        <div className="rd-expr-body">
          {mode === "function" && catalog}
          <div className="rd-expr-main">
            {mode === "field" && (
              <OperandPicker def={def} label={t('reportDesigner.panels.expr.dataField' as never)} value={draft}
                onChange={setDraft} />
            )}
            {mode === "parameter" && (
              (def.parameters ?? []).length === 0
                ? <p className="rd-muted">{t('reportDesigner.panels.expr.noParameters' as never)}</p>
                : <OperandPicker def={def} label={t('reportDesigner.panels.common.parameter' as never)} value={draft}
                  onChange={setDraft} />
            )}
            {mode === "variable" && (
              <OperandPicker def={def} label={t('reportDesigner.panels.expr.modeVariable' as never)} value={draft}
                onChange={setDraft} />
            )}
            {mode === "literal" && (
              <OperandPicker def={def} label={t('reportDesigner.panels.expr.modeLiteral' as never)} value={draft}
                onChange={setDraft} />
            )}
            {mode === "function" && (
              <>
                <OperandPicker def={def} label={t('reportDesigner.panels.expr.argument' as never)}
                  value={draft.args?.[0]}
                  allowAggregateField={AGGREGATES.includes(
                    draft.function as typeof AGGREGATES[number])}
                  onChange={(arg) => setDraft({ ...draft, args: [arg] })} />
                {draft.function === "COALESCE" && (
                  <OperandPicker def={def} label={t('reportDesigner.panels.expr.fallbackValue' as never)}
                    value={draft.args?.[1]}
                    onChange={(arg) => setDraft({
                      ...draft,
                      args: [draft.args?.[0]
                        ?? { kind: "FIELD", ref: "" }, arg],
                    })} />
                )}
              </>
            )}
            {mode === "binary" && (
              <>
                <OperandPicker def={def} label={t('reportDesigner.panels.expr.leftOperand' as never)}
                  value={draft.args?.[0]}
                  onChange={(arg) => setDraft({
                    ...draft,
                    args: [arg, draft.args?.[1] ?? { kind: "LITERAL", value: 0 }],
                  })} />
                <label className="rd-row">
                  <span>{t('reportDesigner.panels.expr.operator' as never)}</span>
                  <Select size="small" value={draft.operator ?? "ADD"}
                    aria-label={t('reportDesigner.panels.expr.operator' as never)}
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
                  <OperandPicker def={def} label={t('reportDesigner.panels.expr.rightOperand' as never)}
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
                <OperandPicker def={def} label={t('reportDesigner.panels.expr.ifField' as never)}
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
                  <span>{t('reportDesigner.panels.expr.compare' as never)}</span>
                  <Select size="small" aria-label={t('reportDesigner.panels.expr.compare' as never)}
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
                <OperandPicker def={def} label={t('reportDesigner.panels.expr.withValue' as never)}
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
                <OperandPicker def={def} label={t('reportDesigner.panels.expr.thenShow' as never)}
                  value={draft.args?.[1]}
                  onChange={(arg) => setDraft({
                    ...draft,
                    args: [draft.args?.[0] ?? { kind: "LITERAL", value: true },
                      arg, draft.args?.[2] ?? { kind: "LITERAL", value: "" }],
                  })} />
                <OperandPicker def={def} label={t('reportDesigner.panels.expr.elseShow' as never)}
                  value={draft.args?.[2]}
                  onChange={(arg) => setDraft({
                    ...draft,
                    args: [draft.args?.[0] ?? { kind: "LITERAL", value: true },
                      draft.args?.[1] ?? { kind: "LITERAL", value: "" }, arg],
                  })} />
              </>
            )}
            <div className={`rd-expr-preview${preview.error ? " error" : ""}`}
              aria-live="polite">
              <span className="rd-expr-preview-label">
                {mode === "function" ? <CalculatorOutlined aria-hidden />
                  : mode === "parameter" ? <SlidersOutlined aria-hidden />
                    : <DatabaseOutlined aria-hidden />}
                {expressionLabel(def, draft)}
              </span>
              <strong>{preview.error ?? t('reportDesigner.panels.expr.samplePreview' as never, [preview.text])}</strong>
            </div>
          </div>
        </div>
      </div>
    </Modal>
  );
}
