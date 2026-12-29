import { useState } from "react";
import { Button, Input, InputNumber, Select, Switch } from "antd";
import {
  conditionalDefault, conditionalRulesOf, isMoneyLikeField,
  setGroupDisplayMode,
  updateElement,
} from "./designerModel";
import type {
  ConditionalStyle, ReportDefinition, ReportElement,
  ReportGroup, TableProps, TokenPolicy,
} from "./reportTypes";
import { t, useLocale } from "../i18n";
import { propSearchMatches } from "./propertiesRegistry";

/**
 * PARITY28-B table semantics panel: merge-by-group
 * (MERGE_ROWS, FLATTEN stamp), carry-forward (Cong cuoi
 * trang / Mang sang), per-column token policy and
 * conditional style. Mounted once in the table properties;
 * writes only IR fields the validator allowlists.
 */

const OPERATORS = ["GT", "GTE", "LT", "LTE", "EQ", "NE"] as const;
const OPERATOR_LABEL: Record<string, string> = {
  GT: ">", GTE: "≥", LT: "<", LTE: "≤", EQ: "=", NE: "≠",
};
// Preset = background|text|bold; empty side = not painted,
// so red-text-only / grey-text / pink-fill compose (C6).
const COND_COLORS = [
  { value: "|#C00000|1", labelKey: "reportPanels.condColorRedText" },
  { value: "|#808080|0", labelKey: "reportPanels.condColorGray" },
  { value: "#FCE4E4||0", labelKey: "reportPanels.condColorPink" },
  { value: "#FCE8E6|#B3261E|1", labelKey: "reportPanels.condColorRed" },
  { value: "#FEF7E0|#B06000|1", labelKey: "reportPanels.condColorYellow" },
  { value: "#E6F4EA|#137333|1", labelKey: "reportPanels.condColorGreen" },
  { value: "#E8F0FE|#1A56DB|1", labelKey: "reportPanels.condColorBlue" },
] as const;
const HEX = /^#[0-9A-Fa-f]{6}$/;
const presetOf = (rule: ConditionalStyle) =>
  `${rule.style.backgroundColor ?? ""}|${rule.style.color ?? ""}|${rule.style.bold ? 1 : 0}`;

export function TableSemanticsPanel({ value, bandKey, element,
  locked, emit, propQuery = "" }: {
  value: ReportDefinition;
  bandKey: string;
  element: ReportElement;
  locked: boolean;
  emit: (next: ReportDefinition) => void;
  propQuery?: string;
}) {
  const show = (label: string) =>
    propSearchMatches(label, propQuery);
  useLocale();
  const table = element.table!;
  const columns = table.columns;
  // Vòng7: default to a numeric column, not the trailing text
  // note column, so conditional/carry controls start meaningful.
  const [columnKey, setColumnKey] = useState<string>(
    columns.find((c) => {
      const f = (table.dataset?.fields ?? value.dataset.fields)
        .find((x) => x.key === c.key);
      // R7: same money-like definition as conditionalDefault
      // (doanh_thu/cong_no columns win over STT/quantity).
      return isMoneyLikeField(f ?? { key: c.key });
    })?.key ?? columns[0]?.key ?? "");
  const column = columns.find((c) => c.key === columnKey)
    ?? columns[0];
  const fields = table.dataset?.fields ?? value.dataset.fields;
  const groups: ReportGroup[] = table.groups ?? value.groups ?? [];
  const tableCount = value.bands.flatMap((b) => b.elements)
    .filter((e) => e.type === "TABLE").length;
  const ownGroups = table.groups != null || tableCount > 1;

  const patchTable = (patch: Partial<TableProps>) => emit(
    updateElement(value, bandKey, element.key,
      { table: { ...table, ...patch } }));
  const patchGroups = (next: ReportGroup[]) => {
    if (ownGroups) {
      patchTable({ groups: next });
    } else {
      emit({ ...value, groups: next });
    }
  };
  const patchColumn = (patch: Partial<typeof column>) => {
    if (!column) return;
    patchTable({ columns: columns.map((c) =>
      c.key === column.key ? { ...c, ...patch } : c) });
  };

  const mergeGroup = groups.find(
    (g) => g.displayMode === "MERGE_ROWS");
  const carry = table.carryForward ?? {};
  const moneyColumns = columns.slice(1);
  // I4-06 multi-rule: legacy single rule migrates into the
  // list on first edit; conditionalStyles is the only writer.
  const rules = conditionalRulesOf(column);
  const setRules = (next: ConditionalStyle[]) =>
    patchColumn({
      conditionalStyles: next.length ? next : undefined,
      conditionalStyle: undefined,
    });
  const patchRule = (index: number,
    patch: Partial<ConditionalStyle>) =>
    setRules(rules.map((rule, i) => i === index
      ? { ...rule, ...patch } : rule));
  const ruleExpr = (field: string, op: string,
    raw: string | number | null) => {
    const fieldDef = fields.find((f) => f.key === field);
    const numeric = fieldDef?.type === "NUMBER"
      || fieldDef?.type === "MONEY";
    return {
      kind: "BINARY" as const, operator: op as never,
      args: [
        { kind: "FIELD" as const, ref: field },
        { kind: "LITERAL" as const,
          value: numeric ? Number(raw ?? 0)
            : String(raw ?? "") },
      ],
    };
  };
  // R6 T4: one-click preset chip creates the first rule
  // (default field/operator/value/scope + preset style), so
  // table -> CẤU TRÚC -> chip = 3 clicks, no switch+select.
  const styleFromPreset = (pair: string) => {
    const [bg, fg, bold] = pair.split("|");
    // R4-01: omit the empty side instead of authoring
    // explicit undefined keys.
    return {
      ...(bg ? { backgroundColor: bg } : {}),
      ...(fg ? { color: fg } : {}),
      bold: bold === "1",
    };
  };
  const addRule = (preset?: string) => {
    if (!column || rules.length >= 6) return;
    const dflt = conditionalDefault(fields, column.key);
    setRules([...rules, {
      expression: ruleExpr(dflt.field, dflt.operator,
        dflt.value),
      style: preset ? styleFromPreset(preset)
        : { color: "#C00000", bold: true },
      scope: "CELL" as const,
    }]);
  };
  const showAny = (...labels: string[]) =>
    labels.some((label) => show(label));
  const hideUnless = (...labels: string[]) =>
    showAny(...labels) ? "" : " rd-search-hidden";

  return (
    <div data-parity28b="table-semantics">
      <div className="rd-prop-subhead">
        {t("reportPanels.semanticsTitle")}
      </div>
      {table.dataset && (
        <div className="rd-row">
          <span>{t("reportPanels.tableSource")}</span>
          <span className="rd-field-type">
            {table.dataset.sourceKey}
          </span>
        </div>
      )}
      {/* Merge by group */}
      <label className={`rd-switch-row${show(t("reportPanels.mergeByGroup")) ? "" : " rd-search-hidden"}`}>
        <span>{t("reportPanels.mergeByGroup")}</span>
        <Switch size="small" disabled={locked || groups.length === 0}
          aria-label={t("reportPanels.mergeByGroup")}
          checked={mergeGroup != null}
          onChange={(on) => {
            if (!ownGroups && groups[0]) {
              // Root group: band contract (merge drops the
              // GROUP_HEADER band) lives in the model.
              const next = setGroupDisplayMode(
                value, groups[0].key,
                on ? "MERGE_ROWS" : "MASTER_DETAIL");
              // Merge lowers FLATTEN (stamp): author it on the
              // table so the engine gate agrees, never silent.
              emit(on ? updateElement(next, bandKey,
                element.key, { table: { ...table,
                  engine: "FLATTEN" as const } }) : next);
              return;
            }
            if (on && table.engine !== "FLATTEN") {
              patchTable({ engine: "FLATTEN" });
            }
            patchGroups(groups.map((g, i) => {
              if (i !== 0) return g;
              if (!on) {
                const { mergeColumnKeys: _drop, ...rest } = g;
                return { ...rest,
                  displayMode: "MASTER_DETAIL" as const };
              }
              const mergeColumn = columns.find(
                (c) => c.key === g.field)?.key
                ?? columns[0]?.key;
              return { ...g, displayMode: "MERGE_ROWS" as const,
                mergeColumnKeys: mergeColumn
                  ? [mergeColumn] : [] };
            }));
          }} />
      </label>
      {groups.length === 0 && (
        <p className={`rd-muted${hideUnless(
          t("reportPanels.mergeByGroup"))}`}>
          {t("reportPanels.mergeNeedsGroup")}
        </p>
      )}
      {mergeGroup && (
        <>
          <div className={`rd-row${hideUnless(
            t("reportPanels.mergeByGroup"),
            t("reportPanels.mergeColumn"))}`}>
            <span>{t("reportPanels.mergeColumn")}</span>
            <Select size="small" className="rd-grow"
              disabled={locked} mode="multiple"
              aria-label={t("reportPanels.mergeColumn")}
              value={mergeGroup.mergeColumnKeys ?? []}
              options={columns
                .filter((c) => c.key === mergeGroup.field)
                .map((c) => ({ value: c.key, label: c.label }))}
              onChange={(keys) => patchGroups(groups.map((g) =>
                g.key === mergeGroup.key
                  ? { ...g, mergeColumnKeys: keys } : g))} />
          </div>
          <p className={`rd-muted${hideUnless(
            t("reportPanels.mergeByGroup"))}`} role="note">
            {t("reportPanels.mergeFlattenStamp")}
          </p>
        </>
      )}
      {/* Carry-forward */}
      <label className={`rd-switch-row${show(t("reportPanels.carryPageTotal")) ? "" : " rd-search-hidden"}`}>
        <span>{t("reportPanels.carryPageTotal")}</span>
        <Switch size="small" disabled={locked}
          aria-label={t("reportPanels.carryPageTotal")}
          checked={carry.pageTotal === true
            || table.footerMode === "PAGE"}
          onChange={(on) => patchTable({
            carryForward: { ...carry, pageTotal: on,
              columnKeys: carry.columnKeys?.length
                ? carry.columnKeys
                : moneyColumns.filter((c) =>
                    c.footerExpression).map((c) => c.key) },
            ...(on && table.footerMode === "NONE"
              ? { footerMode: "SUMMARY" as const } : {}),
          })} />
      </label>
      <label className={`rd-switch-row${show(t("reportPanels.carryBrought")) ? "" : " rd-search-hidden"}`}>
        <span>{t("reportPanels.carryBrought")}</span>
        <Switch size="small" disabled={locked}
          aria-label={t("reportPanels.carryBrought")}
          checked={carry.broughtForward === true}
          onChange={(on) => patchTable({
            carryForward: { ...carry, broughtForward: on,
              columnKeys: carry.columnKeys?.length
                ? carry.columnKeys
                : moneyColumns.filter((c) =>
                    c.footerExpression).map((c) => c.key) },
            ...(on ? { headerMode: "REPEAT" as const,
              repeatHeader: true } : {}),
          })} />
      </label>
      {(carry.pageTotal || carry.broughtForward) && (
        <div className={`rd-row${hideUnless(
          t("reportPanels.carryPageTotal"),
          t("reportPanels.carryBrought"),
          t("reportPanels.carryColumns"))}`}>
          <span>{t("reportPanels.carryColumns")}</span>
          <Select size="small" className="rd-grow" mode="multiple"
            disabled={locked}
            aria-label={t("reportPanels.carryColumns")}
            value={carry.columnKeys ?? []}
            options={moneyColumns.map((c) => ({
              value: c.key, label: c.label }))}
            onChange={(keys) => patchTable({
              carryForward: { ...carry, columnKeys: keys } })} />
        </div>
      )}
      {/* Per-column token + conditional */}
      <div className={`rd-row${hideUnless(
        t("reportPanels.semanticsColumn"),
        t("reportPanels.conditionalStyle"),
        t("reportPanels.tokenPolicy"))}`}>
        <span>{t("reportPanels.semanticsColumn")}</span>
        <Select size="small" className="rd-grow" disabled={locked}
          aria-label={t("reportPanels.semanticsColumn")}
          value={column?.key}
          options={columns.map((c) => ({
            value: c.key, label: c.label }))}
          onChange={setColumnKey} />
      </div>
      {column && (
        <>
          <div className={`rd-row${hideUnless(
            t("reportPanels.tokenPolicy"))}`}>
            <span>{t("reportPanels.tokenPolicy")}</span>
            <Select size="small" className="rd-grow"
              disabled={locked} allowClear
              aria-label={t("reportPanels.tokenPolicy")}
              placeholder={t("reportPanels.tokenAuto")}
              value={column.tokenPolicy}
              options={[
                { value: "EXPAND_COLUMN",
                  label: t("reportPanels.tokenExpand") },
                { value: "SCALE_FONT",
                  label: t("reportPanels.tokenScale") },
                { value: "BREAK_TOKEN",
                  label: t("reportPanels.tokenBreak") },
              ]}
              onChange={(tokenPolicy?: TokenPolicy) =>
                patchColumn({ tokenPolicy })} />
          </div>
          <label className={`rd-switch-row${hideUnless(
            t("reportPanels.conditionalStyle"))}`}>
            <span>{t("reportPanels.conditionalStyle")}</span>
            <Switch size="small" disabled={locked}
              aria-label={t("reportPanels.conditionalStyle")}
              checked={rules.length > 0}
              onChange={(on) => on ? addRule() : setRules([])} />
          </label>
          {rules.length === 0 && (
            <div className={`rd-cond-presets${hideUnless(
              t("reportPanels.conditionalStyle"))}`}
              role="group"
              aria-label={t("reportPanels.conditionalStyle")}>
              {COND_COLORS.slice(0, 3).map((preset) => (
                <button key={preset.value} type="button"
                  className="rd-cond-preset" disabled={locked}
                  aria-label={t(preset.labelKey)}
                  onClick={() => addRule(preset.value)}>
                  <span className="rd-cond-swatch" style={{
                    background: preset.value.split("|")[0]
                      || preset.value.split("|")[1] }} />
                  {t(preset.labelKey)}
                </button>
              ))}
            </div>
          )}
          {rules.map((rule, index) => {
            const expr = rule.expression;
            const field = expr.args?.[0]?.ref ?? column.key;
            const op = expr.operator ?? "GT";
            const rawValue = expr.args?.[1]?.value;
            const numeric = typeof rawValue === "number"
              || ["NUMBER", "MONEY"].includes(
                fields.find((f) => f.key === field)?.type ?? "");
            const setStyle = (style: ConditionalStyle["style"]) =>
              patchRule(index, { style });
            return (
              <div key={index} className={`rd-cond-rule${
                hideUnless(t("reportPanels.conditionalStyle"))}`}>
                <div className="rd-cond-rule-head">
                  <span>{t("reportPanels.conditionalRuleN",
                    [index + 1])}</span>
                  <Select size="small" disabled={locked}
                    aria-label={t("reportPanels.conditionalScope")}
                    value={rule.scope ?? "CELL"}
                    options={[
                      { value: "CELL", label: t(
                        "reportPanels.conditionalScopeCell") },
                      { value: "ROW", label: t(
                        "reportPanels.conditionalScopeRow") },
                    ]}
                    onChange={(scope) => patchRule(index,
                      { scope })} />
                  <Button size="small" type="text" danger
                    disabled={locked}
                    aria-label={t(
                      "reportPanels.conditionalRemoveRule",
                      [index + 1])}
                    onClick={() => setRules(
                      rules.filter((_, i) => i !== index))}>
                    ×
                  </Button>
                </div>
                <div className="rd-row">
                  <Select size="small" className="rd-grow"
                    disabled={locked} showSearch
                    aria-label={t("reportPanels.conditionalField")}
                    value={field}
                    options={fields.map((f) => ({
                      value: f.key, label: f.label }))}
                    onChange={(next) => patchRule(index, {
                      expression: ruleExpr(next, op,
                        rawValue as number) })} />
                  <Select size="small" disabled={locked}
                    aria-label={t("reportPanels.conditionalOp")}
                    value={op}
                    options={OPERATORS.map((value) => ({
                      value, label: OPERATOR_LABEL[value] }))}
                    onChange={(next) => patchRule(index, {
                      expression: ruleExpr(field, next,
                        rawValue as number) })} />
                  {numeric ? (
                    <InputNumber size="small" disabled={locked}
                      aria-label={t("reportPanels.conditionalValue")}
                      value={typeof rawValue === "number"
                        ? rawValue : 0}
                      onChange={(v) => patchRule(index, {
                        expression: ruleExpr(field, op, v ?? 0) })} />
                  ) : (
                    <Input size="small" disabled={locked}
                      aria-label={t("reportPanels.conditionalValue")}
                      value={String(rawValue ?? "")}
                      onChange={(e) => patchRule(index, {
                        expression: ruleExpr(field, op,
                          e.target.value) })} />
                  )}
                </div>
                <div className="rd-row">
                  <Select size="small" className="rd-grow"
                    disabled={locked}
                    aria-label={t("reportPanels.conditionalColor")}
                    value={COND_COLORS.some(
                      (c) => c.value === presetOf(rule))
                      ? presetOf(rule) : undefined}
                    placeholder={t("reportPanels.conditionalColor")}
                    options={COND_COLORS.map((c) => ({
                      value: c.value, label: t(c.labelKey) }))}
                    onChange={(pair) =>
                      setStyle(styleFromPreset(pair))} />
                  <label className="rd-switch-row">
                    <span>{t("reportPanels.conditionalBold")}</span>
                    <Switch size="small" disabled={locked}
                      aria-label={t("reportPanels.conditionalBold")}
                      checked={rule.style.bold === true}
                      onChange={(bold) => setStyle(
                        { ...rule.style, bold })} />
                  </label>
                </div>
                <div className="rd-row">
                  <span>
                    <span className="rd-cond-swatch" style={{
                      background: rule.style.color
                        ?? "transparent" }} />
                    {t("reportPanels.conditionalTextColor")}
                  </span>
                  <Input size="small" className="rd-cond-hex"
                    disabled={locked}
                    aria-label={t(
                      "reportPanels.conditionalTextColor")}
                    placeholder="#C00000"
                    key={`fg-${index}-${rule.style.color ?? ""}`}
                    defaultValue={rule.style.color ?? ""}
                    onBlur={(e) => {
                      const v = e.target.value.trim();
                      if (v === "" || HEX.test(v)) {
                        setStyle({ ...rule.style,
                          color: v ? v.toUpperCase()
                            : undefined });
                      }
                    }} />
                  <span>
                    <span className="rd-cond-swatch" style={{
                      background: rule.style.backgroundColor
                        ?? "transparent" }} />
                    {t("reportPanels.conditionalBgColor")}
                  </span>
                  <Input size="small" className="rd-cond-hex"
                    disabled={locked}
                    aria-label={t(
                      "reportPanels.conditionalBgColor")}
                    placeholder="#FCE4E4"
                    key={`bg-${index}-${rule.style.backgroundColor ?? ""}`}
                    defaultValue={rule.style.backgroundColor ?? ""}
                    onBlur={(e) => {
                      const v = e.target.value.trim();
                      if (v === "" || HEX.test(v)) {
                        setStyle({ ...rule.style,
                          backgroundColor: v
                            ? v.toUpperCase() : undefined });
                      }
                    }} />
                </div>
              </div>
            );
          })}
          {rules.length > 0 && rules.length < 6 && (
            <Button size="small" disabled={locked}
              className={hideUnless(
                t("reportPanels.conditionalStyle")).trim()
                || undefined}
              onClick={() => addRule()}>
              {t("reportPanels.conditionalAddRule")}
            </Button>
          )}
          {rules.length > 0 && (
            <p className={`rd-muted${hideUnless(
              t("reportPanels.conditionalStyle"))}`} role="note">
              {t("reportPanels.conditionalHint", [
                fields.find((f) => f.key
                  === rules[0].expression.args?.[0]?.ref)?.label
                  ?? rules[0].expression.args?.[0]?.ref ?? "",
                OPERATOR_LABEL[rules[0].expression.operator
                  ?? "GT"] ?? "",
                String(rules[0].expression.args?.[1]?.value
                  ?? ""),
              ])}
            </p>
          )}
        </>
      )}
    </div>
  );
}
