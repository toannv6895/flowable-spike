import { useCallback, useEffect, useState } from 'react';
import { useLocale } from '../../i18n';
import { Btn, TextField } from '../../ui';
import {
  recordBuilderApi,
  type RecordActionDraft,
  type RecordTypeDefinition,
  type RecordView,
} from '../../api/recordBuilder';
import type { Identity } from '../../api/types';
import { builderLabel, localizedLabel } from './labels';
import './recordbuilder.css';

/**
 * Chi tiết bản ghi (§3.2): mặt nạ theo hàng phía server, sửa qua
 * cổng UPDATE, chuyển trạng thái theo cạnh đã khai, nút hành động
 * từ available + execute, dòng con/quan hệ/lịch sử/số dư.
 * Reference đích ngoài phạm vi hiện cờ ẩn, không nhãn.
 */
export interface RecordDetailPanelProps {
  identity: Identity;
  typeKey: string;
  recordId: string;
  definition?: RecordTypeDefinition;
  onChanged?: (record: RecordView) => void;
}

export function RecordDetailPanel({
  identity, typeKey, recordId, definition, onChanged,
}: RecordDetailPanelProps) {
  const locale = useLocale();
  const t = (key: Parameters<typeof builderLabel>[1]) =>
    builderLabel(locale, key);
  const [record, setRecord] = useState<RecordView | null>(null);
  const [actions, setActions] = useState<RecordActionDraft[]>([]);
  const [children, setChildren] = useState<Record<string, RecordView[]>>({});
  const [relations, setRelations] = useState<Record<string, string[]>>({});
  const [history, setHistory] = useState<Record<string, unknown>[]>([]);
  const [balances, setBalances] = useState<Record<string, unknown>[]>([]);
  const [editData, setEditData] = useState<Record<string, string>>({});
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);

  const load = useCallback(async () => {
    setError(null);
    try {
      const current = await recordBuilderApi.getRecord(
        identity, typeKey, recordId);
      setRecord(current);
      setEditData(Object.fromEntries(
        Object.entries(current.data).map(([key, value]) =>
          [key, value === null || value === undefined ? '' : String(value)])));
      const [available, historyRows, balanceRows] = await Promise.all([
        recordBuilderApi.availableActions(identity, typeKey)
          .catch(() => []),
        recordBuilderApi.recordHistory(identity, typeKey, recordId)
          .catch(() => []),
        recordBuilderApi.recordBalances(identity, typeKey, recordId)
          .catch(() => []),
      ]);
      setActions(available);
      setHistory(historyRows);
      setBalances(balanceRows);
      if (definition) {
        const childEntries: Record<string, RecordView[]> = {};
        for (const field of definition.fields.filter(
          (f) => f.kind === 'CHILD_COLLECTION')) {
          const page = await recordBuilderApi.recordChildren(
            identity, typeKey, recordId, field.name).catch(() => null);
          if (page) childEntries[field.name] = page.items;
        }
        setChildren(childEntries);
        const relationEntries: Record<string, string[]> = {};
        for (const field of definition.fields.filter(
          (f) => f.kind === 'RELATION')) {
          relationEntries[field.name] = await recordBuilderApi
            .recordRelations(identity, typeKey, recordId, field.name)
            .catch(() => []);
        }
        setRelations(relationEntries);
      }
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    }
  }, [identity, typeKey, recordId, definition]);

  useEffect(() => { void load(); }, [load]);

  if (!record) {
    return (
      <section className="rb-panel">
        {error
          ? <p className="rb-error" role="alert">{error}</p>
          : <p className="rb-muted">{t('loading')}</p>}
      </section>
    );
  }

  const editable = (definition?.fields ?? []).filter(
    (field) => field.kind === 'SCALAR' && !field.computedExpression
      && !field.movement && !field.rollup
      && field.name in record.data);
  const transitions = (definition?.transitions ?? []).filter(
    (transition) => transition.fromStatuses.includes(record.status));

  const save = async () => {
    setError(null);
    try {
      const data: Record<string, unknown> = {};
      for (const field of editable) {
        const value = editData[field.name] ?? '';
        data[field.name] = field.typeRef === 'boolean'
          ? value === 'true' : value === '' ? null : value;
      }
      const updated = await recordBuilderApi.updateRecord(
        identity, typeKey, recordId,
        { rowVersion: record.rowVersion, data });
      setRecord(updated);
      setNotice(t('saved'));
      onChanged?.(updated);
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    }
  };

  return (
    <section className="rb-panel" aria-label={t('detail')}>
      <div className="rb-row">
        <h3 className="rb-grow">
          {definition
            ? localizedLabel(definition.labels, locale, typeKey) : typeKey}
          <span className="rb-muted"> · {record.status}</span>
        </h3>
        {transitions.map((transition) => (
          <Btn
            key={transition.name} variant="secondary"
            onClick={async () => {
              try {
                const updated = await recordBuilderApi.transitionRecord(
                  identity, typeKey, recordId, transition.name,
                  record.rowVersion);
                setRecord(updated);
                onChanged?.(updated);
              } catch (e) {
                setError(e instanceof Error ? e.message : String(e));
              }
            }}
          >
            {localizedLabel(transition.labels, locale, transition.name)}
          </Btn>
        ))}
        {actions.map((action) => (
          <Btn
            key={action.actionKey} variant="secondary"
            onClick={async () => {
              try {
                await recordBuilderApi.executeAction(
                  identity, action.actionKey, {
                    targetId: recordId,
                    expectedRowVersion: record.rowVersion,
                    input: {},
                  });
                await load();
              } catch (e) {
                setError(e instanceof Error ? e.message : String(e));
              }
            }}
          >
            {localizedLabel(action.labels, locale, action.actionKey)}
          </Btn>
        ))}
      </div>
      {notice && <p className="rb-ok">{notice}</p>}
      {error && <p className="rb-error" role="alert">{error}</p>}
      <div className="rb-grid">
        {editable.map((field) => (
          <TextField
            key={field.name}
            label={localizedLabel(field.labels, locale, field.name)}
            required={field.required}
            type={field.typeRef === 'date' ? 'date' : 'text'}
            value={editData[field.name] ?? ''}
            onChange={(event) => setEditData({
              ...editData, [field.name]: event.target.value,
            })}
          />
        ))}
        {(definition?.fields ?? [])
          .filter((field) => field.kind === 'REFERENCE')
          .map((field) => (
            <div key={field.name}>
              <p className="rb-muted">
                {localizedLabel(field.labels, locale, field.name)}
              </p>
              <p>
                {record.data[field.name]
                  ? t('hiddenReference') : '—'}
              </p>
            </div>
          ))}
      </div>
      <div className="rb-row">
        <Btn variant="primary" onClick={() => void save()}>
          {t('saveDraft')}
        </Btn>
        <Btn
          variant="ghost"
          onClick={async () => {
            try {
              await recordBuilderApi.deleteRecord(
                identity, typeKey, recordId, record.rowVersion);
              setNotice(t('retired'));
            } catch (e) {
              setError(e instanceof Error ? e.message : String(e));
            }
          }}
        >
          {t('remove')}
        </Btn>
      </div>
      {Object.entries(children).map(([field, rows]) => (
        <div key={field} className="rb-card">
          <h4>{t('children')}: {field} ({rows.length})</h4>
          {rows.map((row) => (
            <p key={row.id} className="rb-muted">
              {Object.values(row.data).map(String).join(' · ')}
            </p>
          ))}
        </div>
      ))}
      {Object.entries(relations).map(([field, ids]) => (
        <div key={field} className="rb-card">
          <h4>{t('relations')}: {field} ({ids.length})</h4>
          {ids.length > 0 && <p className="rb-muted">{t('hiddenReference')}</p>}
        </div>
      ))}
      {balances.length > 0 && (
        <div className="rb-card">
          <h4>{t('balances')}</h4>
          {balances.map((balance, index) => (
            <p key={index}>
              {String(balance.field ?? '')}: {String(balance.balance ?? '')}
            </p>
          ))}
        </div>
      )}
      {history.length > 0 && (
        <div className="rb-card">
          <h4>{t('history')}</h4>
          {history.map((entry, index) => (
            <p key={index} className="rb-muted">
              {String(entry.action ?? entry.kind ?? '')}
              {' · '}{String(entry.createdAt ?? entry.at ?? '')}
              {' · '}{String(entry.createdBy ?? entry.actor ?? '')}
            </p>
          ))}
        </div>
      )}
    </section>
  );
}
