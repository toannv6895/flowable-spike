import { useState } from "react";
import { Button, Input, InputNumber, Select, Switch } from "antd";
import { setGroupDisplayMode, updateElement }
  from "./designerModel";
import type {
  ConditionalStyle, ReportDefinition, ReportElement,
  ReportGroup, TableProps, TokenPolicy,
} from "./reportTypes";
import { conditionalStylesOf } from "./reportTypes";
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
const COND_COLORS = [
  { value: "#FCE8E6|#B3261E", labelKey: "reportPanels.condColorRed" },
  { value: "#FEF7E0|#B06000", labelKey: "reportPanels.condColorYellow" },
  { value: "#E6F4EA|#137333", labelKey: "reportPanels.condColorGreen" },
  { value: "#E8F0FE|#1A56DB", labelKey: "reportPanels.condColorBlue" },
] as const;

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
  const [columnKey, setColumnKey] = useState<string>(
    columns[columns.length - 1]?.key ?? "");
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
  const condRules = conditionalStylesOf(column);
  const writeRules = (rules: ConditionalStyle[]) =>
    patchColumn({
      conditionalStyles: rules.length ? rules : undefined,
      conditionalStyle: rules[0],
    });
  const makeRule = (field: string, op: string,
    raw: string | number | null,
    colorPair: string): ConditionalStyle => {
    const fieldDef = fields.find((f) => f.key === field);
    const numeric = fieldDef?.type === "NUMBER"
      || fieldDef?.type === "MONEY";
    const literal = numeric ? Number(raw ?? 0)
      : String(raw ?? "");
    const [backgroundColor, color] = colorPair.split("|");
    return {
      expression: {
        kind: "BINARY", operator: op as never,
        args: [
          { kind: "FIELD", ref: field },
          { kind: "LITERAL", value: literal },
        ],
      },
      style: { backgroundColor, color, bold: true },
    };
  };
  const setRule = (index: number, field: string, op: string,
    raw: string | number | null, colorPair: string) =>
    writeRules(condRules.map((rule, i) => i === index
      ? makeRule(field, op, raw, colorPair) : rule));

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
        <p className="rd-muted">
          {t("reportPanels.mergeNeedsGroup")}
        </p>
      )}
      {mergeGroup && (
        <>
          <div className="rd-row">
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
          <p className="rd-muted" role="note">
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
        <div className="rd-row">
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
      <div className="rd-row">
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
          <div className="rd-row">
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
          <label className="rd-switch-row">
            <span>{t("reportPanels.conditionalStyle")}</span>
            <Switch size="small" disabled={locked}
              aria-label={t("reportPanels.conditionalStyle")}
              checked={condRules.length > 0}
              onChange={(on) => on
                ? writeRules([makeRule(column.key, "GT", 0,
                    COND_COLORS[0].value)])
                : writeRules([])} />
          </label>
          {condRules.map((cond, index) => {
            const condExpr = cond.expression;
            const condField = condExpr?.args?.[0]?.ref
              ?? column.key;
            const condOp = condExpr?.operator ?? "GT";
            const condValue = condExpr?.args?.[1]?.value;
            const colorPair =
              `${cond.style.backgroundColor ?? "#FCE8E6"}|${cond.style.color ?? "#B3261E"}`;
            const numeric = typeof condValue === "number"
              || fields.find((f) => f.key === condField)
                  ?.type === "MONEY"
              || fields.find((f) => f.key === condField)
                  ?.type === "NUMBER";
            return (
              <div className="rd-row" key={index}
                data-conditional-rule={index}>
                <Select size="small" className="rd-grow"
                  disabled={locked}
                  aria-label={t("reportPanels.conditionalField")}
                  value={condField}
                  options={fields.map((f) => ({
                    value: f.key, label: f.label }))}
                  onChange={(field) => setRule(index, field,
                    condOp, condValue as number, colorPair)} />
                <Select size="small" disabled={locked}
                  aria-label={t("reportPanels.conditionalOp")}
                  value={condOp}
                  options={OPERATORS.map((op) => ({
                    value: op, label: OPERATOR_LABEL[op] }))}
                  onChange={(op) => setRule(index,
                    condField ?? column.key, op,
                    condValue as number, colorPair)} />
                {numeric ? (
                  <InputNumber size="small" disabled={locked}
                    aria-label={t("reportPanels.conditionalValue")}
                    value={typeof condValue === "number"
                      ? condValue : 0}
                    onChange={(v) => setRule(index,
                      condField ?? column.key, condOp, v ?? 0,
                      colorPair)} />
                ) : (
                  <Input size="small" disabled={locked}
                    aria-label={t("reportPanels.conditionalValue")}
                    value={String(condValue ?? "")}
                    onChange={(e) => setRule(index,
                      condField ?? column.key, condOp,
                      e.target.value, colorPair)} />
                )}
                <Select size="small" disabled={locked}
                  aria-label={t("reportPanels.conditionalColor")}
                  value={colorPair}
                  options={COND_COLORS.map((c) => ({
                    value: c.value, label: t(c.labelKey) }))}
                  onChange={(pair) => setRule(index,
                    condField ?? column.key, condOp,
                    condValue as number, pair)} />
                <Button size="small" type="text" danger
                  disabled={locked}
                  aria-label={t("reportPanels.conditionalRemove")}
                  onClick={() => writeRules(condRules.filter(
                    (_, i) => i !== index))}>×</Button>
              </div>
            );
          })}
          {condRules.length > 0 && condRules.length < 12 && (
            <Button size="small" type="dashed" disabled={locked}
              onClick={() => writeRules([...condRules,
                makeRule(column.key, "EQ", "",
                  COND_COLORS[2].value)])}>
              + {t("reportPanels.conditionalAdd")}
            </Button>
          )}
        </>
      )}
    </div>
  );
}
