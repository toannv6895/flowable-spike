import { useEffect, useMemo, useState } from "react";
import {
  Button, Checkbox, Modal, Segmented, Select, Steps, Switch, Tooltip,
} from "antd";
import {
  ArrowDownOutlined, ArrowUpOutlined, CalculatorOutlined,
  DeleteOutlined, HolderOutlined, LockOutlined, PlusOutlined,
} from "@ant-design/icons";
import {
  AGGREGATES, AGGREGATE_LABEL, applyTableWizard, fieldLabel,
  type Aggregate, type ElementRef, type TableWizardConfig,
  type TotalSpec,
} from "./designerModel";
import { FIELD_TYPE_LABEL } from "./designerUi";
import type { ReportDefinition } from "./reportTypes";
import { t, useLocale } from "../i18n";

/**
 * Table wizard: columns -> group/sort -> totals. Produces the table,
 * group bands and total variables through the pure model in one edit,
 * so undo restores the previous layout in one step.
 */

export function TableWizard({ open, def, onCancel, onOk }: {
  open: boolean;
  def: ReportDefinition;
  onCancel: () => void;
  onOk: (next: ReportDefinition, ref: ElementRef | null) => void;
}) {
  useLocale();
  const [step, setStep] = useState(0);
  const [columns, setColumns] = useState<string[]>([]);
  const [groups, setGroups] = useState<string[]>([]);
  const [sortField, setSortField] = useState<string | undefined>();
  const [sortDir, setSortDir] = useState<"ASC" | "DESC">("ASC");
  const [totals, setTotals] = useState<TotalSpec[]>([]);
  const [repeatHeader, setRepeatHeader] = useState(true);

  useEffect(() => {
    if (!open) return;
    setStep(0);
    const existing = def.bands.find((b) => b.type === "DETAIL")
      ?.elements.find((e) => e.type === "TABLE");
    setColumns(existing?.table?.columns.map((c) => c.key)
      ?? def.dataset.fields.filter((f) => !f.sensitive)
        .slice(0, 5).map((f) => f.key));
    setGroups((def.groups ?? []).map((g) => g.field));
    const sort = (def.dataset.sort ?? [])
      .find((s) => !(def.groups ?? []).some((g) => g.field === s.field));
    setSortField(sort?.field);
    setSortDir(sort?.direction ?? "ASC");
    setRepeatHeader(existing?.table?.repeatHeader ?? true);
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
    const field = def.dataset.fields.find((f) => f.key === key);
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

  const finish = () => {
    const config: TableWizardConfig = {
      fieldKeys: columns,
      groupFieldKeys: groups,
      sortField,
      sortDirection: sortDir,
      totals: totals.filter((t) => columns.includes(t.fieldKey)
        && (t.scope === "GRAND" || groups.length > 0)),
      repeatHeader,
    };
    const { def: next, ref } = applyTableWizard(def, config);
    onOk(next, ref);
  };

  const fieldRow = (fieldKey: string, index?: number) => {
    const field = def.dataset.fields.find((f) => f.key === fieldKey);
    if (!field) return null;
    return (
      <div key={fieldKey} className="rd-wizard-row">
        <HolderOutlined aria-hidden className="rd-grip" />
        <span className="rd-field-name">{field.label}</span>
        {field.sensitive && (
          <LockOutlined aria-label={t('reportDesigner.panels.table.sensitiveField' as never)} className="rd-sensitive" />
        )}
        <span className="rd-field-type">
          {FIELD_TYPE_LABEL[field.type] ?? field.type}
        </span>
        {index != null && (
          <>
            <Tooltip title={t('reportDesigner.panels.table.moveUpTip' as never)}>
              <Button type="text" size="small" aria-label={t('reportDesigner.panels.table.moveUp' as never)}
                icon={<ArrowUpOutlined aria-hidden />}
                disabled={index === 0}
                onClick={() => moveColumn(index, -1)} />
            </Tooltip>
            <Tooltip title={t('reportDesigner.panels.table.moveDownTip' as never)}>
              <Button type="text" size="small" aria-label={t('reportDesigner.panels.table.moveDown' as never)}
                icon={<ArrowDownOutlined aria-hidden />}
                disabled={index === columns.length - 1}
                onClick={() => moveColumn(index, 1)} />
            </Tooltip>
            <Tooltip title={t('reportDesigner.panels.table.removeColumn' as never)}>
              <Button type="text" size="small" danger aria-label={t('reportDesigner.panels.table.removeColumn' as never)}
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
    <Modal open={open} title={t('reportDesigner.panels.table.title' as never)} width={720} destroyOnHidden
      onCancel={onCancel}
      footer={[
        <Button key="cancel" onClick={onCancel}>{t('reportDesigner.panels.common.cancel' as never)}</Button>,
        step > 0 && (
          <Button key="back" onClick={() => setStep(step - 1)}>
            {t('reportDesigner.panels.table.back' as never)}
          </Button>
        ),
        step < 2 ? (
          <Button key="next" type="primary" disabled={columns.length === 0}
            onClick={() => setStep(step + 1)}>
            {t('reportDesigner.panels.table.next' as never)}
          </Button>
        ) : (
          <Button key="ok" type="primary" disabled={columns.length === 0}
            onClick={finish}>
            {t('reportDesigner.panels.table.create' as never)}
          </Button>
        ),
      ]}>
      <Steps size="small" current={step} className="rd-wizard-steps"
        items={[
          { title: t('reportDesigner.panels.table.stepColumns' as never) }, { title: t('reportDesigner.panels.table.stepGroupSort' as never) },
          { title: t('reportDesigner.panels.table.stepTotals' as never) },
        ]} />
      {step === 0 && (
        <div className="rd-wizard">
          <div className="rd-wizard-col">
            <div className="rd-wizard-head">{t('reportDesigner.panels.table.dataFields' as never)}</div>
            <div className="rd-wizard-list">
              {def.dataset.fields.length === 0 && (
                <p className="rd-muted">{t('reportDesigner.panels.table.noSource' as never)}</p>
              )}
              {def.dataset.fields.map((field) => (
                <label key={field.key} className="rd-wizard-check">
                  <Checkbox
                    checked={columns.includes(field.key)}
                    onChange={(e) => setColumns(e.target.checked
                      ? [...columns, field.key]
                      : columns.filter((k) => k !== field.key))} />
                  <span className="rd-field-name">{field.label}</span>
                  {field.sensitive && (
                    <LockOutlined aria-label={t('reportDesigner.panels.table.sensitiveField' as never)}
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
              {t('reportDesigner.panels.table.columnsInTable' as never, [columns.length])}
            </div>
            <div className="rd-wizard-list">
              {columns.length === 0
                ? <p className="rd-muted">{t('reportDesigner.panels.table.selectAtLeastOne' as never)}</p>
                : columns.map((key, i) => fieldRow(key, i))}
            </div>
            <label className="rd-switch-row">
              <span>{t('reportDesigner.panels.table.repeatHeader' as never)}</span>
              <Switch size="small" checked={repeatHeader} aria-label={t('reportDesigner.panels.table.repeatHeader' as never)}
                onChange={setRepeatHeader} />
            </label>
          </div>
        </div>
      )}
      {step === 1 && (
        <div className="rd-wizard-single">
          {[0, 1].map((level) => (
            <label key={level} className="rd-row">
              <span>{t('reportDesigner.panels.table.groupLevel' as never, [level + 1])}</span>
              <Select size="small" allowClear showSearch
                aria-label={t('reportDesigner.panels.table.groupLevel' as never, [level + 1])}
                placeholder={t('reportDesigner.panels.table.noGroup' as never)}
                value={groups[level]}
                options={def.dataset.fields
                  .filter((f) => !groups.includes(f.key)
                    || groups[level] === f.key)
                  .map((f) => ({ value: f.key, label: f.label }))}
                onChange={(fieldKey) => {
                  const next = [...groups];
                  if (fieldKey) next[level] = fieldKey;
                  else next.splice(level, 1);
                  setGroups(next.filter(Boolean).slice(0, 2));
                }} />
            </label>
          ))}
          <label className="rd-row">
            <span>{t('reportDesigner.panels.table.sortBy' as never)}</span>
            <span className="rd-inline">
              <Select size="small" allowClear showSearch
                aria-label={t('reportDesigner.panels.table.sortBy' as never)} placeholder={t('reportDesigner.panels.table.originalOrder' as never)}
                className="rd-grow" value={sortField}
                options={def.dataset.fields
                  .filter((f) => !groups.includes(f.key))
                  .map((f) => ({ value: f.key, label: f.label }))}
                onChange={setSortField} />
              <Segmented size="small" value={sortDir}
                onChange={(v) => setSortDir(v as "ASC" | "DESC")}
                options={[
                  { value: "ASC", label: t('reportDesigner.panels.table.asc' as never) },
                  { value: "DESC", label: t('reportDesigner.panels.table.desc' as never) },
                ]} />
            </span>
          </label>
          {groups.length > 0 && (
            <p className="rd-muted">{t('reportDesigner.panels.table.groupSortNote' as never, [groups.map((g) => fieldLabel(def, g)).join(t('reportDesigner.panels.table.groupJoiner' as never))])}</p>
          )}
        </div>
      )}
      {step === 2 && (
        <div className="rd-wizard-single">
          {numericColumns.length === 0 && (
            <p className="rd-muted">{t('reportDesigner.panels.table.noNumeric' as never)}</p>
          )}
          {numericColumns.map((fieldKey) => (
            <div key={fieldKey} className="rd-total-row">
              <span className="rd-total-name">
                <CalculatorOutlined aria-hidden />
                {fieldLabel(def, fieldKey)}
              </span>
              {(["GROUP", "GRAND"] as const).map((scope) => {
                const current = totals.find(
                  (t) => t.fieldKey === fieldKey && t.scope === scope);
                const disabled = scope === "GROUP" && groups.length === 0;
                return (
                  <label key={scope} className="rd-total-scope">
                    <span>{scope === "GROUP" ? t('reportDesigner.panels.table.groupTotal' as never) : t('reportDesigner.panels.table.grandTotal' as never)}</span>
                    <Select size="small" allowClear disabled={disabled}
                      aria-label={t('reportDesigner.panels.table.totalForField' as never, [scope === "GROUP" ? t('reportDesigner.panels.table.groupTotal' as never) : t('reportDesigner.panels.table.grandTotal' as never), fieldLabel(def, fieldKey)])}
                      placeholder={disabled ? t('reportDesigner.panels.table.notGrouped' as never) : t('reportDesigner.panels.table.noTotal' as never)}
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
            <PlusOutlined aria-hidden /> {t('reportDesigner.panels.table.addTotalLater' as never)}
          </p>
        </div>
      )}
    </Modal>
  );
}
