import { useEffect, useMemo, useState } from "react";
import { Button, Input, Modal, Segmented, Select, Tooltip } from "antd";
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
    ? allDatasetFields(def).map((f) => ({ value: f.key, label: f.label }))
    : kind === "PARAMETER"
      ? (def.parameters ?? []).map((p) => ({ value: p.key, label: p.label }))
      : (def.variables ?? []).map((v) => ({
        value: v.key, label: expressionLabel(def, { kind: "VARIABLE", ref: v.key }),
      }));
  return (
    <div className="rd-expr-operand">
      <span className="rd-expr-operand-label">{label}</span>
      <Segmented size="small" value={kind} aria-label={t('reportPanels.valueKind')}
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
          { value: "FIELD", label: t('reportPanels.commonField') },
          { value: "PARAMETER", label: t('reportPanels.commonParameter') },
          ...(allowAggregateField ? [] : [{ value: "VARIABLE", label: t('reportPanels.exprOperandVariable') }]),
          { value: "LITERAL", label: t('reportPanels.exprOperandLiteral') },
        ]} />
      {kind === "LITERAL" ? (
        <Input size="small" aria-label={label} placeholder={t('reportPanels.exprEnterValue')}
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
          aria-label={label} placeholder={t('reportPanels.commonSelect')}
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
            { kind: "LITERAL", value: t('reportPanels.exprDefaultPass') },
            { kind: "LITERAL", value: t('reportPanels.exprDefaultFail') },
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
  useModalFocusTrap(open);
  const preview = useMemo(() => previewExpression(def, draft), [def, draft]);
  const valid = !preview.error;

  const completions = expressionCompletions(
    def, completionQuery, allowAggregate);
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
                <OperandPicker def={def} label={t('reportPanels.exprArgument')}
                  value={draft.args?.[0]}
                  allowAggregateField={AGGREGATES.includes(
                    draft.function as typeof AGGREGATES[number])}
                  onChange={(arg) => setDraft({ ...draft, args: [arg] })} />
                {draft.function === "COALESCE" && (
                  <OperandPicker def={def} label={t('reportPanels.exprFallbackValue')}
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
                <OperandPicker def={def} label={t('reportPanels.exprLeftOperand')}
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
                  <OperandPicker def={def} label={t('reportPanels.exprRightOperand')}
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
                <OperandPicker def={def} label={t('reportPanels.exprIfField')}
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
                <OperandPicker def={def} label={t('reportPanels.exprWithValue')}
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
                <OperandPicker def={def} label={t('reportPanels.exprThenShow')}
                  value={draft.args?.[1]}
                  onChange={(arg) => setDraft({
                    ...draft,
                    args: [draft.args?.[0] ?? { kind: "LITERAL", value: true },
                      arg, draft.args?.[2] ?? { kind: "LITERAL", value: "" }],
                  })} />
                <OperandPicker def={def} label={t('reportPanels.exprElseShow')}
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
              <strong>{preview.error ?? t('reportPanels.exprSamplePreview', [preview.text])}</strong>
            </div>
          </div>
        </div>
      </div>
    </Modal>
  );
}
