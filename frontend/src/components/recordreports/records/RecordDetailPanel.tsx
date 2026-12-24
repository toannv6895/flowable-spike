import { useCallback, useEffect, useState } from 'react';
import { formatDateTime, useLocale } from '../../../i18n';
import {
  localizedLabel,
  recordReportsApi,
  type RecordTypeDef,
  type RecordView,
} from '../../../api/recordReports';
import type { Identity } from '../../../api/types';
import type {
  RecordBindingField, RecordDetailMode,
} from '../../../formspike/schema';
import { resolveLabel } from '../../../formspike/schema';
import { Btn, IconBtn } from '../../../ui';
import { CanonicalIcon } from '../../../icons';
import { RecordActionButtons } from '../../recordactions/RecordActionButtons';
import { useRecordReportStrings } from '../strings';
import {
  Notice,
  PanelTitle,
  StateBox,
  StatusChip,
  cardStyle,
  panelStyle,
  tableStyle,
  tableWrapStyle,
  tdStyle,
  thStyle,
  toolbarStyle,
} from '../shared';
import {
  detailFields,
  displayValue,
  isSystemMaintained,
  recordLabel,
  sortedFields,
} from '../reportLogic';
import { RecordFormPanel } from './RecordFormPanel';

/**
 * Chi tiết bản ghi (gd6-design §3.2): trường mặt nạ theo hàng,
 * dòng con, nút chuyển trạng thái theo cạnh đã khai, nút hành
 * động khai báo, sửa/xoá/in. Tham chiếu ngoài phạm vi hiện cờ ẩn.
 */
export function RecordDetailPanel({ identity, typeKey, recordId,
  onBack, onPrint, fields: configuredFields, mode, reloadKey,
  onSaved }: {
  identity: Identity;
  typeKey: string;
  recordId: string;
  onBack?: () => void;
  onPrint?: (typeKey: string, recordId: string) => void;
  /** recordBinding.fields: chỉ hiện các trường này theo thứ tự. */
  fields?: RecordBindingField[];
  /** recordBinding.mode: view chỉ xem; edit sửa được; create tạo mới. */
  mode?: RecordDetailMode;
  /** Tăng để tải lại (events reload từ element kề bên). */
  reloadKey?: number;
  /** Lưu xong (sửa/tạo) để element kề bên làm mới. */
  onSaved?: (recordId: string) => void;
}) {
  const readOnly = mode === 'view';
  const s = useRecordReportStrings();
  const locale = useLocale();
  const [definition, setDefinition] = useState<RecordTypeDef | null>(
    null);
  const [allTypes, setAllTypes] = useState<RecordTypeDef[]>([]);
  const [record, setRecord] = useState<RecordView | null>(null);
  const [children, setChildren] = useState<
    Record<string, RecordView[]>>({});
  const [referenceLabels, setReferenceLabels] = useState<
    Record<string, string>>({});
  const [editing, setEditing] = useState(false);
  const [loading, setLoading] = useState(true);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const [types, loaded] = await Promise.all([
        recordReportsApi.definitions(identity),
        recordId
          ? recordReportsApi.get(identity, typeKey, recordId)
          : Promise.resolve(null),
      ]);
      const def = types.find((type) => type.typeKey === typeKey)
        ?? null;
      setDefinition(def);
      setAllTypes(types);
      setRecord(loaded);
      if (def && loaded) {
        const childEntries: Record<string, RecordView[]> = {};
        await Promise.all(sortedFields(def)
          .filter((field) => field.kind === 'CHILD_COLLECTION')
          .map(async (field) => {
            try {
              const page = await recordReportsApi.children(identity,
                typeKey, recordId, field.name);
              childEntries[field.name] = page.items;
            } catch {
              childEntries[field.name] = [];
            }
          }));
        setChildren(childEntries);
        const labels: Record<string, string> = {};
        await Promise.all(def.fields
          .filter((field) => field.kind === 'REFERENCE'
            && field.reference?.targetTypeKey
            && typeof loaded.data[field.name] === 'string')
          .map(async (field) => {
            const targetId = String(loaded.data[field.name]);
            try {
              const target = await recordReportsApi.get(identity,
                field.reference!.targetTypeKey, targetId);
              labels[targetId] = recordLabel(target);
            } catch {
              labels[targetId] = '—';
            }
          }));
        setReferenceLabels(labels);
      }
    } catch (e) {
      setError(e instanceof Error ? e.message : s('loadFailed'));
    } finally {
      setLoading(false);
    }
  }, [identity, typeKey, recordId, s]);

  useEffect(() => { void load(); }, [load, reloadKey]);

  const act = async (fn: () => Promise<void>) => {
    setBusy(true);
    setError(null);
    setNotice(null);
    try {
      await fn();
    } catch (e) {
      setError(e instanceof Error ? e.message : s('loadFailed'));
    } finally {
      setBusy(false);
    }
  };

  if (loading) return <div style={panelStyle}><StateBox kind="loading" /></div>;
  if (mode === 'create' && !recordId && definition) {
    return (
      <RecordFormPanel identity={identity} definition={definition}
        record={null}
        onSaved={(saved) => { onSaved?.(saved.id); }}
        onCancel={() => onBack?.()} />
    );
  }
  if (!record || !definition) {
    return (
      <div style={panelStyle}>
        {onBack && <Btn variant="ghost" onClick={onBack}>
          {s('back')}</Btn>}
        <StateBox kind="error" message={error ?? s('loadFailed')}
          onRetry={() => void load()} />
      </div>
    );
  }
  if (editing) {
    return (
      <RecordFormPanel identity={identity} definition={definition}
        record={record} configuredFields={configuredFields}
        onSaved={(saved) => {
          setEditing(false);
          onSaved?.(saved.id);
          void load();
        }}
        onCancel={() => setEditing(false)} />
    );
  }

  const transitions = readOnly || configuredFields?.length ? [] : definition.transitions.filter(
    (transition) => record.status != null
      && transition.fromStatuses.includes(record.status));
  const allDetailFields = detailFields(definition, record);
  const configured = configuredFields?.length
    ? configuredFields : null;
  const fields = configured
    ? configured.flatMap((configuredField) => {
      const field = allDetailFields.find(
        (item) => item.name === configuredField.name);
      return field ? [{ field, configuredField }] : [];
    })
    : allDetailFields.map((field) => ({ field, configuredField: null }));
  const visibleChildren = Object.entries(children).filter(
    ([childField]) => !configured
      || configured.some((item) => item.name === childField));

  return (
    <div style={panelStyle}>
      <PanelTitle actions={(
        <span style={toolbarStyle}>
          {onBack && (
            <Btn variant="ghost" onClick={onBack}>{s('back')}</Btn>
          )}
          <IconBtn label={s('refresh')} dataIcon="refresh"
            icon={<CanonicalIcon action="refresh" />}
            onClick={() => void load()} />
          {onPrint && (
            <Btn variant="secondary"
              onClick={() => onPrint(typeKey, recordId)}>
              {s('print')}
            </Btn>
          )}
          {!readOnly && (
            <Btn variant="secondary" onClick={() => setEditing(true)}>
              {s('edit')}
            </Btn>
          )}
          {!readOnly && !configuredFields?.length && (
          <Btn variant="danger" loading={busy}
            onClick={() => {
              if (!window.confirm(s('confirmDelete'))) return;
              void act(async () => {
                await recordReportsApi.remove(identity, typeKey,
                  recordId, record.rowVersion);
                setNotice(s('deleted'));
                onBack?.();
              });
            }}>{s('delete')}</Btn>
          )}
        </span>
      )}>
        {record.businessKey ?? recordLabel(record)}
        {' · '}
        {localizedLabel(definition.labels, locale, typeKey)}
      </PanelTitle>

      {error && <Notice kind="error">{error}</Notice>}
      {notice && <Notice kind="ok">{notice}</Notice>}

      <div style={toolbarStyle}>
        <StatusChip status={record.status} />
        <span style={{ fontSize: 12,
          color: 'var(--ds-text-muted, #52616c)' }}>
          {s('createdBy')}: {record.createdBy}
          {' · '}{s('updatedAt')}: {formatDateTime(record.updatedAt)}
        </span>
      </div>

      {(transitions.length > 0) && (
        <div style={toolbarStyle} aria-label={s('actions')}>
          {transitions.map((transition, index) => (
            <Btn key={transition.name}
              variant={index === 0 ? 'primary' : 'secondary'}
              loading={busy}
              onClick={() => void act(async () => {
                const updated = await recordReportsApi.transition(
                  identity, typeKey, recordId, transition.name,
                  record.rowVersion);
                setRecord(updated);
                setNotice(s('saved'));
              })}>
              {localizedLabel(transition.labels, locale,
                transition.name)}
            </Btn>
          ))}
        </div>
      )}

      {!readOnly && !configuredFields?.length && (
        <RecordActionButtons identity={identity} targetTypeKey={typeKey}
          targetId={recordId} rowVersion={record.rowVersion}
          onDone={() => void load()} />
      )}

      <div style={cardStyle}>
        <dl style={{ display: 'grid', gap: '10px 24px', margin: 0,
          gridTemplateColumns:
            'repeat(auto-fit, minmax(220px, 1fr))' }}>
          {fields.map(({ field, configuredField }) => (
            <div key={field.name}>
              <dt style={{ fontSize: 12,
                color: 'var(--ds-text-muted, #52616c)' }}>
                {resolveLabel(configuredField?.label, locale)
                  || localizedLabel(field.labels, locale, field.name)}
                {(configuredField?.readOnly
                  || isSystemMaintained(field)) && (
                  <span>{' · '}{isSystemMaintained(field)
                    ? s('computed') : s('readOnly')}</span>
                )}
              </dt>
              <dd style={{
                margin: '4px 0 0', fontWeight: 600,
                border: '1px solid var(--ds-border, #d7dee3)',
                borderRadius: 6, padding: '7px 10px',
                background: 'var(--ds-surface-muted, #f4f7f8)',
                minHeight: 20,
              }}>
                {displayValue(record.data[field.name], locale,
                  field.kind === 'REFERENCE'
                    ? referenceLabels[
                      String(record.data[field.name] ?? '')]
                    : undefined)}
              </dd>
            </div>
          ))}
        </dl>
        {fields.length === 0 && <StateBox kind="empty" />}
      </div>

      {visibleChildren.map(([childField, rows]) => {
        const fieldDef = definition.fields.find(
          (field) => field.name === childField);
        const childDef = allTypes.find(
          (type) => type.typeKey === fieldDef?.child?.childTypeKey);
        const columns = rows.length > 0
          ? Object.keys(rows[0].data).slice(0, 6) : [];
        return (
          <section key={childField}
            style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
            <h3 style={{ margin: 0, fontSize: 14 }}>
              {localizedLabel(fieldDef?.labels, locale, childField)}
              {' ('}{rows.length}{')'}
            </h3>
            {rows.length === 0
              ? <StateBox kind="empty" />
              : (
                <div style={tableWrapStyle}>
                  <table style={tableStyle}>
                    <thead><tr>
                      <th style={thStyle}>{s('businessKey')}</th>
                      {columns.map((column) => (
                        <th key={column} style={thStyle}>
                          {localizedLabel(
                            childDef?.fields.find(
                              (field) => field.name === column)
                              ?.labels, locale, column)}
                        </th>
                      ))}
                      <th style={thStyle}>{s('status')}</th>
                    </tr></thead>
                    <tbody>
                      {rows.map((row) => (
                        <tr key={row.id}>
                          <td style={tdStyle}>
                            {row.businessKey ?? recordLabel(row)}</td>
                          {columns.map((column) => (
                            <td key={column} style={tdStyle}>
                              {displayValue(row.data[column], locale)}
                            </td>
                          ))}
                          <td style={tdStyle}>
                            <StatusChip status={row.status} /></td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              )}
          </section>
        );
      })}
    </div>
  );
}
