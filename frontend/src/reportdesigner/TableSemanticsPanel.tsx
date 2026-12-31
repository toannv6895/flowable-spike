import { useContext, useState } from "react";
import { Input, InputNumber, Select, Switch } from "antd";
import { setGroupDisplayMode, updateElement }
  from "./designerModel";
import type {
  ReportDefinition, ReportElement, ReportGroup, TableProps,
  TokenPolicy,
} from "./reportTypes";
import { t, useLocale } from "../i18n";
import { propRowMatchesSearch } from "./propertiesRegistry";
import { PropSectionContext } from "./PropSection";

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
  { value: "#FCE4E4|#C00000", labelKey: "reportPanels.condColorPink" },
  { value: "#FFFFFF|#808080", labelKey: "reportPanels.condColorGray" },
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
  const sectionCtx = useContext(PropSectionContext);
  // S1: section-title search lists this panel's rows too.
  const show = (label: string) => propRowMatchesSearch(
    label, undefined, sectionCtx?.titleText, propQuery);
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
  const cond = column?.conditionalStyle;
  const condExpr = cond?.expression;
  const condField = condExpr?.args?.[0]?.ref ?? column?.key;
  const condOp = condExpr?.operator ?? "GT";
  const condValue = condExpr?.args?.[1]?.value;

  const setConditional = (field: string, op: string,
    raw: string | number | null, colorPair: string) => {
    const fieldDef = fields.find((f) => f.key === field);
    const numeric = fieldDef?.type === "NUMBER"
      || fieldDef?.type === "MONEY";
    // Changing the conditional field text->number used to feed
    // Number("Đỏ") = NaN into the definition: the rule vanished
    // from the panel and save stayed disabled (C7 F4R-F1).
    const parsed = Number(raw ?? 0);
    const literal = numeric
      ? (Number.isFinite(parsed) ? parsed : 0)
      : String(raw ?? "");
    const [backgroundColor, color] = colorPair.split("|");
    patchColumn({ conditionalStyle: {
      expression: {
        kind: "BINARY", operator: op as never,
        args: [
          { kind: "FIELD", ref: field },
          { kind: "LITERAL", value: literal },
        ],
      },
      // Preserve authored style props (bold/font) across a
      // colour-only edit; preset and custom hex share this path.
      style: { ...cond?.style, backgroundColor, color,
        bold: cond?.style.bold ?? true },
    } });
  };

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
              checked={cond != null}
              onChange={(on) => on
                ? setConditional(column.key, "GT", 0,
                    COND_COLORS[0].value)
                : patchColumn({ conditionalStyle: undefined })} />
          </label>
          {cond && (
            <div className="rd-row">
              <Select size="small" className="rd-grow"
                disabled={locked}
                aria-label={t("reportPanels.conditionalField")}
                value={condField}
                options={fields.map((f) => ({
                  value: f.key, label: f.label }))}
                onChange={(field) => setConditional(field,
                  condOp, condValue as number,
                  `${cond.style.backgroundColor ?? "#FCE8E6"}|${cond.style.color ?? "#B3261E"}`)} />
              <Select size="small" disabled={locked}
                aria-label={t("reportPanels.conditionalOp")}
                value={condOp}
                options={OPERATORS.map((op) => ({
                  value: op, label: OPERATOR_LABEL[op] }))}
                onChange={(op) => setConditional(
                  condField ?? column.key, op,
                  condValue as number,
                  `${cond.style.backgroundColor ?? "#FCE8E6"}|${cond.style.color ?? "#B3261E"}`)} />
              {typeof condValue === "number"
                || fields.find((f) => f.key === condField)
                    ?.type === "MONEY"
                || fields.find((f) => f.key === condField)
                    ?.type === "NUMBER" ? (
                <InputNumber size="small" disabled={locked}
                  aria-label={t("reportPanels.conditionalValue")}
                  value={typeof condValue === "number"
                    ? condValue : 0}
                  onChange={(v) => setConditional(
                    condField ?? column.key, condOp, v ?? 0,
                    `${cond.style.backgroundColor ?? "#FCE8E6"}|${cond.style.color ?? "#B3261E"}`)} />
              ) : (
                <Input size="small" disabled={locked}
                  aria-label={t("reportPanels.conditionalValue")}
                  value={String(condValue ?? "")}
                  onChange={(e) => setConditional(
                    condField ?? column.key, condOp,
                    e.target.value,
                    `${cond.style.backgroundColor ?? "#FCE8E6"}|${cond.style.color ?? "#B3261E"}`)} />
              )}
              <Select size="small" disabled={locked}
                aria-label={t("reportPanels.conditionalColor")}
                value={`${cond.style.backgroundColor ?? "#FCE8E6"}|${cond.style.color ?? "#B3261E"}`}
                options={[
                  ...COND_COLORS.map((c) => ({
                    value: c.value, label: t(c.labelKey) })),
                  ...(COND_COLORS.some((c) => c.value
                      === `${cond.style.backgroundColor ?? "#FCE8E6"}|${cond.style.color ?? "#B3261E"}`)
                    ? []
                    : [{ value: `${cond.style.backgroundColor ?? "#FCE8E6"}|${cond.style.color ?? "#B3261E"}`,
                        label: t("reportPanels.conditionalColorCustom") }]),
                ]}
                onChange={(pair) => setConditional(
                  condField ?? column.key, condOp,
                  condValue as number, pair)} />
            </div>
          )}
          {cond && (
            <div className="rd-row">
              {([
                ["conditionalTextColor",
                  cond.style.color ?? "#B3261E", true],
                ["conditionalBgColor",
                  cond.style.backgroundColor ?? "#FCE8E6", false],
              ] as const).map(([labelKey, hex, isText]) => {
                const apply = (raw: string) => {
                  const normalized = raw.trim().startsWith("#")
                    ? raw.trim() : `#${raw.trim()}`;
                  if (!/^#[0-9A-Fa-f]{6}$/.test(normalized)) return;
                  const next = normalized.toUpperCase();
                  setConditional(condField ?? column.key, condOp,
                    condValue as number,
                    isText
                      ? `${cond.style.backgroundColor ?? "#FCE8E6"}|${next}`
                      : `${next}|${cond.style.color ?? "#B3261E"}`);
                };
                return (
                  <span key={labelKey} className="rd-color-field"
                    title={`${t(`reportPanels.${labelKey}`)}: ${hex.toUpperCase()}`}>
                    <input type="color" className="rd-color"
                      disabled={locked}
                      aria-label={t(`reportPanels.${labelKey}`)}
                      value={hex.toLowerCase()}
                      onChange={(e) => apply(e.target.value)} />
                    <Input size="small" disabled={locked}
                      key={hex}
                      aria-label={`${t(`reportPanels.${labelKey}`)} hex`}
                      defaultValue={hex.toUpperCase()}
                      onPressEnter={(e) => apply(
                        (e.target as HTMLInputElement).value)}
                      onBlur={(e) => apply(e.target.value)} />
                  </span>
                );
              })}
            </div>
          )}
        </>
      )}
    </div>
  );
}
