import { useEffect, useMemo, useRef, useState } from "react";
import {
  Button, Checkbox, Input, Modal, Segmented, Select, Steps,
  Switch, Tooltip,
} from "antd";
import {
  ArrowDownOutlined, ArrowUpOutlined, CalculatorOutlined,
  DeleteOutlined, HolderOutlined, LockOutlined, PlusOutlined,
} from "@ant-design/icons";
import {
  AGGREGATES, AGGREGATE_LABEL, applyTableWizard,
  businessFieldLabel, isBlankTableElement, payrollWizardPreset,
  wizardDefaultColumns,
  type Aggregate, type ElementRef, type TableWizardConfig,
  type TotalSpec,
} from "./designerModel";
import { FIELD_TYPE_LABEL } from "./designerUi";
import type { DatasetField, ReportDefinition } from "./reportTypes";
import { useModalFocusTrap } from "./modalFocusTrap";
import type { TableStylePresetKey } from "./tableOps";
import { t, useLocale } from "../i18n";

/**
 * Table wizard: columns -> group/sort -> totals. Produces the table,
 * group bands and total variables through the pure model in one edit,
 * so undo restores the previous layout in one step.
 */

const SYSTEM_FIELD_KEYS = new Set([
  "id", "status", "businessKey", "externalId", "createdBy",
  "updatedBy", "createdAt", "updatedAt", "rowVersion", "lineNo",
]);

export function TableWizard({ open, def, onCancel, onOk,
  dataSources = [], onLoadSourceFields }: {
  open: boolean;
  def: ReportDefinition;
  onCancel: () => void;
  onOk: (next: ReportDefinition, ref: ElementRef | null) => void;
  /** PARITY28-B multi-table: sources for an added table. */
  dataSources?: { key: string; label: string }[];
  onLoadSourceFields?: (sourceKey: string)
    => Promise<DatasetField[]>;
}) {
  useModalFocusTrap(open);
  useLocale();
  const [step, setStep] = useState(0);
  const [columns, setColumns] = useState<string[]>([]);
  const [groups, setGroups] = useState<string[]>([]);
  const [sortField, setSortField] = useState<string | undefined>();
  // G2-next-C: fixed row filter for this table only.
  const [rowFilterField, setRowFilterField]
    = useState<string | undefined>();
  const [rowFilterOp, setRowFilterOp] = useState("EQ");
  const [rowFilterValue, setRowFilterValue] = useState("");
  const [sortDir, setSortDir] = useState<"ASC" | "DESC">("ASC");
  const [totals, setTotals] = useState<TotalSpec[]>([]);
  const [repeatHeader, setRepeatHeader] = useState(true);
  const [rowNumber, setRowNumber] = useState(false);
  const [showSystem, setShowSystem] = useState(false);
  const [stylePreset, setStylePreset] = useState<
    TableStylePresetKey | "keep">("grid");
  // PARITY28-B: add an independent table vs replace existing.
  const [mode, setMode] = useState<"add" | "replace">("replace");
  const [sourceKey, setSourceKey] = useState<string>("");
  const [ownFields, setOwnFields] = useState<DatasetField[]>([]);
  const existingTable = def.bands.find((b) => b.type === "DETAIL")
    ?.elements.find((e) => e.type === "TABLE");
  const hasTable = existingTable != null;
  // T1: a blank (unbound) table binds through this wizard in
  // replace mode; only a bound table defaults to add-another.
  const blankTable = isBlankTableElement(existingTable);
  const fields = mode === "add" ? ownFields
    : [...def.dataset.fields,
        ...(def.dataset.detail?.fields ?? [])];
  const labelOf = (key: string) =>
    businessFieldLabel(fields.find((f) => f.key === key)?.label ?? key);

  // F31 devA (verdict f31-c12 C2): seed wizard state once per
  // open, never on every def identity change. The parent
  // replaces the definition object on autosave/selection while
  // the wizard is open; re-seeding then silently reset the
  // repeat-header toggle (and columns/groups/totals) back to
  // the existing table, so the toggle never reached the
  // created table.
  const seededForOpen = useRef(false);
  useEffect(() => {
    if (!open) {
      seededForOpen.current = false;
      return;
    }
    if (seededForOpen.current) return;
    seededForOpen.current = true;
    setStep(0);
    const existing = def.bands.find((b) => b.type === "DETAIL")
      ?.elements.find((e) => e.type === "TABLE");
    setMode(existing && !isBlankTableElement(existing)
      ? "add" : "replace");
    setSourceKey(def.dataset.sourceKey);
    setOwnFields(def.dataset.fields);
    setShowSystem(false);
    // Blank placeholder keys (col1..) are not dataset fields:
    // seeding the wizard with them left Next enabled and
    // finish a silent no-op. Seed from the bound source.
    const knownKeys = new Set([...def.dataset.fields,
      ...(def.dataset.detail?.fields ?? [])].map((f) => f.key));
    const existingColumns = existing
        && !isBlankTableElement(existing)
      ? existing.table?.columns.map((c) => c.key)
          .filter((key) => knownKeys.has(key)) ?? []
      : [];
    const initialColumns = existingColumns.length > 0
      ? existingColumns
      : wizardDefaultColumns([...def.dataset.fields,
          ...(def.dataset.detail?.fields ?? [])]).columns;
    setColumns(initialColumns);
    setGroups((def.groups ?? []).map((g) => g.field));
    const sort = (def.dataset.sort ?? [])
      .find((s) => !(def.groups ?? []).some((g) => g.field === s.field));
    // R7 BLIND-07: unset sort = original order, never implicit.
    setSortField(sort?.field);
    setSortDir(sort?.direction ?? "ASC");
    setRowFilterField(undefined);
    setRowFilterOp("EQ");
    setRowFilterValue("");
    setRepeatHeader(existing?.table?.repeatHeader ?? true);
    setRowNumber(existing?.table?.rowNumber?.enabled ?? false);
    setStylePreset(existing ? "keep" : "grid");
    const grand: TotalSpec[] = (existing?.table?.columns ?? [])
      .filter((c) => c.footerExpression?.function)
      .map((c) => ({
        fieldKey: c.key, scope: "GRAND" as const,
        aggregate: c.footerExpression!.function as Aggregate,
      }));
    const groupTotals: TotalSpec[] = (def.variables ?? [])
      .filter((v) => v.resetScope === "GROUP" && v.expression?.ref)
      .map((v) => ({
        fieldKey: v.expression.ref!, scope: "GROUP" as const,
        aggregate: v.calculation as Aggregate, groupKey: v.resetGroup,
      }));
    setTotals([...grand, ...groupTotals]);
  }, [open, def]);

  const numericColumns = useMemo(() => columns.filter((key) => {
    const field = fields.find((f) => f.key === key);
    return field?.type === "NUMBER" || field?.type === "MONEY";
  }), [columns, def.dataset.fields]);

  const moveColumn = (index: number, delta: number) => {
    const next = [...columns];
    const target = index + delta;
    if (target < 0 || target >= next.length) return;
    [next[index], next[target]] = [next[target], next[index]];
    setColumns(next);
  };

  const toggleTotal = (fieldKey: string, scope: "GROUP" | "GRAND",
    aggregate: Aggregate | null) => {
    setTotals((current) => {
      const rest = current.filter(
        (t) => !(t.fieldKey === fieldKey && t.scope === scope));
      return aggregate ? [...rest, { fieldKey, scope, aggregate }] : rest;
    });
  };

  const pickSource = async (key: string) => {
    setSourceKey(key);
    const loaded = key === def.dataset.sourceKey
      ? def.dataset.fields
      : await onLoadSourceFields?.(key).catch(() => [])
        ?? [];
    setOwnFields(loaded);
    setColumns(wizardDefaultColumns(loaded).columns);
    setGroups([]);
    setTotals([]);
    setSortField(undefined);
    setRowFilterField(undefined);
    setRowFilterValue("");
  };

  const finish = () => {
    const config: TableWizardConfig = {
      mode,
      ...(mode === "add" ? {
        dataset: {
          sourceType: def.dataset.sourceType,
          sourceKey: sourceKey || def.dataset.sourceKey,
          maxRows: def.dataset.maxRows,
          fields: ownFields,
        },
      } : {}),
      fieldKeys: columns,
      groupFieldKeys: groups,
      sortField,
      sortDirection: sortDir,
      totals: totals.filter((t) => columns.includes(t.fieldKey)
        && (t.scope === "GRAND" || groups.length > 0)),
      repeatHeader,
      rowNumber,
      stylePreset: stylePreset === "keep" ? undefined : stylePreset,
      ...(rowFilterField && rowFilterValue.trim() !== "" ? {
        rowFilter: {
          field: rowFilterField,
          operator: rowFilterOp,
          value: (() => {
            const field = fields.find(
              (f) => f.key === rowFilterField);
            const numeric = field?.type === "NUMBER"
              || field?.type === "MONEY";
            const parsed = Number(rowFilterValue.trim()
              .replace(",", "."));
            return numeric && Number.isFinite(parsed)
              ? parsed : rowFilterValue.trim();
          })(),
        },
      } : {}),
    };
    const { def: next, ref } = applyTableWizard(def, config);
    onOk(next, ref);
  };

  const fieldRow = (fieldKey: string, index?: number) => {
    const field = fields.find((f) => f.key === fieldKey);
    if (!field) return null;
    return (
      <div key={fieldKey} className="rd-wizard-row">
        <HolderOutlined aria-hidden className="rd-grip" />
        <span className="rd-field-name">{businessFieldLabel(field.label)}</span>
        {field.sensitive && (
          <LockOutlined aria-label={t('reportPanels.tableSensitiveField')} className="rd-sensitive" />
        )}
        <span className="rd-field-type">
          {FIELD_TYPE_LABEL[field.type] ?? field.type}
        </span>
        {index != null && (
          <>
            <Tooltip title={t('reportPanels.tableMoveUpTip')}>
              <Button type="text" size="small" aria-label={t('reportPanels.tableMoveUp')}
                icon={<ArrowUpOutlined aria-hidden />}
                disabled={index === 0}
                onClick={() => moveColumn(index, -1)} />
            </Tooltip>
            <Tooltip title={t('reportPanels.tableMoveDownTip')}>
              <Button type="text" size="small" aria-label={t('reportPanels.tableMoveDown')}
                icon={<ArrowDownOutlined aria-hidden />}
                disabled={index === columns.length - 1}
                onClick={() => moveColumn(index, 1)} />
            </Tooltip>
            <Tooltip title={t('reportPanels.tableRemoveColumn')}>
              <Button type="text" size="small" danger aria-label={t('reportPanels.tableRemoveColumn')}
                icon={<DeleteOutlined aria-hidden />}
                onClick={() => setColumns(
                  columns.filter((k) => k !== fieldKey))} />
            </Tooltip>
          </>
        )}
      </div>
    );
  };

  return (
    <Modal open={open} title={t('reportPanels.tableTitle')} width={720} destroyOnHidden
      onCancel={onCancel}
      footer={[
        <Button key="cancel" onClick={onCancel}>{t('reportPanels.commonCancel')}</Button>,
        step > 0 && (
          <Button key="back" onClick={() => setStep(step - 1)}>
            {t('reportPanels.tableBack')}
          </Button>
        ),
        step < 3 ? (
          <Button key="next" type="primary" disabled={columns.length === 0}
            onClick={() => setStep(step + 1)}>
            {t('reportPanels.tableNext')}
          </Button>
        ) : (
          <Button key="ok" type="primary" disabled={columns.length === 0}
            onClick={finish}>
            {mode === "add"
              ? t('reportPanels.tableAdd')
              : hasTable && !blankTable
                ? t('reportPanels.tableReplace')
                : t('reportPanels.tableCreate')}
          </Button>
        ),
      ]}>
      {hasTable && (
        <div className="rd-row">
          <Segmented size="small" value={mode}
            aria-label={t('reportPanels.tableAddMode')}
            onChange={(v) => {
              const next = v as "add" | "replace";
              setMode(next);
              if (next === "add") {
                setColumns(wizardDefaultColumns(ownFields).columns);
                setGroups([]);
                setTotals([]);
              }
            }}
            options={[
              { value: "add",
                label: t('reportPanels.tableAddMode') },
              { value: "replace",
                label: t('reportPanels.tableReplaceMode') },
            ]} />
          {mode === "add" && dataSources.length > 0 && (
            <Select size="small" showSearch optionFilterProp="label" className="rd-grow"
              aria-label={t('reportPanels.tableSource')}
              value={sourceKey || undefined}
              options={dataSources.map((source) => ({
                value: source.key, label: source.label }))}
              onChange={(key) => void pickSource(key)} />
          )}
        </div>
      )}
      {hasTable && !blankTable && mode === "replace" && (
        <p role="alert" className="rd-muted">
          {t('reportPanels.tableReplaceWarning')}
        </p>
      )}
      <Steps size="small" current={step} className="rd-wizard-steps"
        items={[
          { title: t('reportPanels.tableStepColumns') }, { title: t('reportPanels.tableStepGroupSort') },
          { title: t('reportPanels.tableStepTotals') },
          { title: t('reportPanels.tableStepStyle') },
        ]} />
      {step === 0 && fields.some((f) => f.sensitive
          && !columns.includes(f.key)) && (
        <p role="alert" className="rd-muted">
          {t('reportPanels.tableSensitiveExcluded', [
            fields.filter((f) => f.sensitive
              && !columns.includes(f.key))
              .map((f) => businessFieldLabel(f.label)).join(", ")])}{" "}
          <Button size="small" type="link"
            onClick={() => {
              const order = fields.map((f) => f.key);
              setColumns([...new Set([...columns,
                ...fields.filter((f) => f.sensitive)
                  .map((f) => f.key)])]
                .sort((a, b) => order.indexOf(a)
                  - order.indexOf(b)));
            }}>
            {t('reportPanels.tableEnableSensitive')}
          </Button>
        </p>
      )}
      {step === 0 && payrollWizardPreset(fields) && (
        <p className="rd-muted">
          <Button size="small"
            onClick={() => {
              const preset = payrollWizardPreset(fields)!;
              const order = fields.map((f) => f.key);
              setColumns([...new Set([...columns,
                preset.groupKey, preset.totalKey])]
                .sort((a, b) => order.indexOf(a)
                  - order.indexOf(b)));
              setGroups([preset.groupKey]);
              setTotals([
                { fieldKey: preset.totalKey, scope: "GROUP",
                  aggregate: "SUM" as Aggregate },
                { fieldKey: preset.totalKey, scope: "GRAND",
                  aggregate: "SUM" as Aggregate },
              ]);
              setStep(2);
            }}>
            {t('reportPanels.tablePayrollPreset', [
              labelOf(payrollWizardPreset(fields)!.groupKey),
              labelOf(payrollWizardPreset(fields)!.totalKey)])}
          </Button>
        </p>
      )}
      {step === 0 && columns.length > 8 && (
        <p role="alert" className="rd-muted">
          {t('reportPanels.tableWideSplit', [columns.length])}
        </p>
      )}
      {step === 0 && (
        <div className="rd-wizard">
          <div className="rd-wizard-col">
            <div className="rd-wizard-head">{t('reportPanels.tableDataFields')}</div>
            <div className="rd-wizard-list">
              {fields.length === 0 && (
                <p className="rd-muted">{t('reportPanels.tableNoSource')}</p>
              )}
              {fields
                .filter((field) => showSystem
                  || !SYSTEM_FIELD_KEYS.has(field.key)
                  || columns.includes(field.key))
                .map((field) => (
                <label key={field.key} className="rd-wizard-check">
                  <Checkbox
                    checked={columns.includes(field.key)}
                    onChange={(e) => {
                      if (!e.target.checked) {
                        setColumns(columns.filter(
                          (k) => k !== field.key));
                        return;
                      }
                      // R7 BLIND-08: re-enabling returns the
                      // column to its original field position.
                      const order = fields.map((f) => f.key);
                      const next = [...columns, field.key].sort(
                        (a, b) => order.indexOf(a)
                          - order.indexOf(b));
                      setColumns(next);
                    }} />
                  <span className="rd-field-name">{businessFieldLabel(field.label)}</span>
                  {field.sensitive && (
                    <LockOutlined aria-label={t('reportPanels.tableSensitiveField')}
                      className="rd-sensitive" />
                  )}
                  <span className="rd-field-type">
                    {FIELD_TYPE_LABEL[field.type] ?? field.type}
                  </span>
                </label>
              ))}
            </div>
          </div>
          <div className="rd-wizard-col">
            <div className="rd-wizard-head">
              {t('reportPanels.tableColumnsInTable', [columns.length])}
            </div>
            <div className="rd-wizard-list">
              {columns.length === 0
                ? <p className="rd-muted">{t('reportPanels.tableSelectAtLeastOne')}</p>
                : columns.map((key, i) => fieldRow(key, i))}
            </div>
            <label className="rd-switch-row">
              <span>{t('reportPanels.tableShowSystemFields')}</span>
              <Switch size="small" checked={showSystem}
                aria-label={t('reportPanels.tableShowSystemFields')}
                onChange={setShowSystem} />
            </label>
            <label className="rd-switch-row">
              <span>{t('reportPanels.tableRepeatHeader')}</span>
              <Switch size="small" checked={repeatHeader} aria-label={t('reportPanels.tableRepeatHeader')}
                onChange={setRepeatHeader} />
            </label>
            <label className="rd-switch-row">
              <span>{t("reportTable.rowNumber")}</span>
              <Switch size="small" checked={rowNumber}
                aria-label={t("reportTable.rowNumber")}
                onChange={setRowNumber} />
            </label>
          </div>
        </div>
      )}
      {step === 1 && (
        <div className="rd-wizard-single">
          {[0, 1, 2].map((level) => (
            <label key={level} className="rd-row">
              <span>{t('reportPanels.tableGroupLevel', [level + 1])}</span>
              <Select size="small" allowClear showSearch
                aria-label={t('reportPanels.tableGroupLevel', [level + 1])}
                placeholder={t('reportPanels.tableNoGroup')}
                value={groups[level]}
                options={fields
                  .filter((f) => !groups.includes(f.key)
                    || groups[level] === f.key)
                  .map((f) => ({ value: f.key,
                    label: businessFieldLabel(f.label),
                    disabled: f.sortable === false }))}
                onChange={(fieldKey) => {
                  const next = [...groups];
                  if (fieldKey) next[level] = fieldKey;
                  else next.splice(level, 1);
                  setGroups(next.filter(Boolean).slice(0, 3));
                }} />
            </label>
          ))}
          <label className="rd-row">
            <span>{t('reportPanels.tableSortBy')}</span>
            <span className="rd-inline">
              <Select size="small" allowClear showSearch
                aria-label={t('reportPanels.tableSortBy')} placeholder={t('reportPanels.tableOriginalOrder')}
                className="rd-grow" value={sortField}
                options={fields
                  .filter((f) => !groups.includes(f.key))
                  .map((f) => ({ value: f.key,
                    label: businessFieldLabel(f.label),
                    disabled: f.sortable === false }))}
                onChange={setSortField} />
              {/* ELE-08: direction without a sort field was a
                  silent no-op (Giảm clicked, order unchanged).
                  Disable it until a field is chosen. */}
              <Segmented size="small" value={sortDir} disabled={!sortField}
                aria-label={t('reportPanels.sortDirection')}
                onChange={(v) => setSortDir(v as "ASC" | "DESC")}
                options={[
                  { value: "ASC", label: t('reportPanels.tableAsc') },
                  { value: "DESC", label: t('reportPanels.tableDesc') },
                ]} />
            </span>
          </label>
          <label className="rd-row">
            <span>{t('reportPanels.tableRowFilter')}</span>
            <span className="rd-inline">
              <Select size="small" allowClear showSearch
                aria-label={t('reportPanels.tableRowFilterField')}
                placeholder={t('reportPanels.tableRowFilterNone')}
                className="rd-grow" value={rowFilterField}
                options={fields
                  .filter((f) => !f.sensitive)
                  .map((f) => ({ value: f.key,
                    label: businessFieldLabel(f.label) }))}
                onChange={setRowFilterField} />
              <Select size="small" disabled={!rowFilterField}
                aria-label={t('reportPanels.tableRowFilterOp')}
                value={rowFilterOp} onChange={setRowFilterOp}
                options={[
                  { value: "EQ", label: "=" },
                  { value: "NE", label: "\u2260" },
                  { value: "GT", label: ">" },
                  { value: "GTE", label: "\u2265" },
                  { value: "LT", label: "<" },
                  { value: "LTE", label: "\u2264" },
                  { value: "CONTAINS",
                    label: t('reportPanels.tableRowFilterContains') },
                ]} />
              <Input size="small" disabled={!rowFilterField}
                aria-label={t('reportPanels.tableRowFilterValue')}
                placeholder={t('reportPanels.tableRowFilterValue')}
                value={rowFilterValue}
                onChange={(e) => setRowFilterValue(e.target.value)} />
            </span>
          </label>
          {!sortField && (
            <p className="rd-muted">{t('reportPanels.tableSortNeedField')}</p>
          )}
          {groups.length > 0 && (
            <p className="rd-muted">{t('reportPanels.tableGroupSortNote', [groups.map((g) => labelOf(g)).join(t('reportPanels.tableGroupJoiner'))])}</p>
          )}
        </div>
      )}
      {step === 3 && (
        <div className="rd-wizard-presets" role="radiogroup"
          aria-label={t('reportPanels.tableStepStyle')}>
          {([
            ["keep", t('reportPanels.tableStyleKeep')],
            ["grid", t('reportPanels.tableStyleGrid')],
            ["zebra", t('reportPanels.tableStyleZebra')],
            ["horizontal", t('reportPanels.tableStyleHorizontal')],
            ["minimal", t('reportPanels.tableStyleMinimal')],
          ] as const).map(([key, label]) => (
            <button key={key} type="button" role="radio"
              aria-checked={stylePreset === key}
              className={`rd-wizard-preset${stylePreset === key ? " active" : ""}`}
              onClick={() => setStylePreset(key)}>
              <span className={`rd-mini-table ${key === "minimal" ? "none" : key === "zebra" || key === "horizontal" ? "horizontal" : "grid"}`}
                aria-hidden>
                <i /><i /><i /><i /><i /><i />
              </span>
              {label}
            </button>
          ))}
        </div>
      )}
      {step === 2 && (
        <div className="rd-wizard-single">
          {numericColumns.length === 0 && (
            <p className="rd-muted">{t('reportPanels.tableNoNumeric')}</p>
          )}
          {numericColumns.map((fieldKey) => (
            <div key={fieldKey} className="rd-total-row">
              <span className="rd-total-name">
                <CalculatorOutlined aria-hidden />
                {labelOf(fieldKey)}
              </span>
              {(["GROUP", "GRAND"] as const).map((scope) => {
                const current = totals.find(
                  (t) => t.fieldKey === fieldKey && t.scope === scope);
                const disabled = scope === "GROUP" && groups.length === 0;
                return (
                  <label key={scope} className="rd-total-scope">
                    <span>{scope === "GROUP" ? t('reportPanels.tableGroupTotal') : t('reportPanels.tableGrandTotal')}</span>
                    <Select size="small" allowClear disabled={disabled}
                      aria-label={t('reportPanels.tableTotalForField', [scope === "GROUP" ? t('reportPanels.tableGroupTotal') : t('reportPanels.tableGrandTotal'), labelOf(fieldKey)])}
                      placeholder={disabled ? t('reportPanels.tableNotGrouped') : t('reportPanels.tableNoTotal')}
                      value={current?.aggregate}
                      options={AGGREGATES.map((a) => ({
                        value: a, label: AGGREGATE_LABEL[a],
                      }))}
                      onChange={(aggregate) => toggleTotal(
                        fieldKey, scope, aggregate ?? null)} />
                  </label>
                );
              })}
            </div>
          ))}
          <p className="rd-muted">
            <PlusOutlined aria-hidden /> {t('reportPanels.tableAddTotalLater')}
          </p>
        </div>
      )}
    </Modal>
  );
}
