import { useCallback, useEffect, useState } from 'react';
import { formatDateTime, useLocale } from '../../../i18n';
import {
  localizedLabel,
  recordReportsApi,
  type RecordTypeDef,
  type RecordView,
} from '../../../api/recordReports';
import type { Identity } from '../../../api/types';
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
  onBack, onPrint }: {
  identity: Identity;
  typeKey: string;
  recordId: string;
  onBack?: () => void;
  onPrint?: (typeKey: string, recordId: string) => void;
}) {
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
        recordReportsApi.get(identity, typeKey, recordId),
      ]);
      const def = types.find((type) => type.typeKey === typeKey)
        ?? null;
      setDefinition(def);
      setAllTypes(types);
      setRecord(loaded);
      if (def) {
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

  useEffect(() => { void load(); }, [load]);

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
        record={record}
        onSaved={() => { setEditing(false); void load(); }}
        onCancel={() => setEditing(false)} />
    );
  }

  const transitions = definition.transitions.filter(
    (transition) => record.status != null
      && transition.fromStatuses.includes(record.status));
  const fields = detailFields(definition, record);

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
          <Btn variant="secondary" onClick={() => setEditing(true)}>
            {s('edit')}
          </Btn>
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

      <RecordActionButtons identity={identity} targetTypeKey={typeKey}
        targetId={recordId} rowVersion={record.rowVersion}
        onDone={() => void load()} />

      <div style={cardStyle}>
        <dl style={{ display: 'grid', gap: '10px 24px', margin: 0,
          gridTemplateColumns:
            'repeat(auto-fit, minmax(220px, 1fr))' }}>
          {fields.map((field) => (
            <div key={field.name}>
              <dt style={{ fontSize: 12,
                color: 'var(--ds-text-muted, #52616c)' }}>
                {localizedLabel(field.labels, locale, field.name)}
              </dt>
              <dd style={{ margin: '2px 0 0', fontWeight: 600 }}>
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

      {Object.entries(children).map(([childField, rows]) => {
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
