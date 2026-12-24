import { useCallback, useEffect, useState } from 'react';
import { useLocale } from '../../i18n';
import { Btn, IconBtn, SelectField, TextField } from '../../ui';
import { CanonicalIcon } from '../../icons';
import {
  recordBuilderApi,
  type RecordTypeDefinition,
  type RecordView,
} from '../../api/recordBuilder';
import type { Identity } from '../../api/types';
import { builderLabel, localizedLabel } from './labels';
import './recordbuilder.css';

/**
 * Danh sách bản ghi (§3.2): query qua cổng READ, bộ lọc chào
 * trường thường + sensitive searchable (cổng quyền quyết), tổng + pager dính viewport,
 * trạng thái một mục/rỗng/lỗi rõ ràng.
 */
export interface RecordListPanelProps {
  identity: Identity;
  typeKey: string;
  definition?: RecordTypeDefinition;
  onSelect?: (record: RecordView) => void;
}

const PAGE_SIZE = 20;

export function RecordListPanel({
  identity, typeKey, definition, onSelect,
}: RecordListPanelProps) {
  const locale = useLocale();
  const t = (key: Parameters<typeof builderLabel>[1]) =>
    builderLabel(locale, key);
  const [items, setItems] = useState<RecordView[]>([]);
  const [total, setTotal] = useState(0);
  const [page, setPage] = useState(0);
  const [filterField, setFilterField] = useState('');
  const [filterValue, setFilterValue] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [loading, setLoading] = useState(true);
  const [creating, setCreating] = useState(false);
  const [draftData, setDraftData] = useState<Record<string, string>>({});

  const filterable = (definition?.fields ?? []).filter(
    (field) => field.kind === 'SCALAR'
      && (!field.sensitive || field.searchable));
  const columns = (definition?.fields ?? []).filter(
    (field) => field.kind === 'SCALAR' && !field.sensitive).slice(0, 5);

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const filter = filterField && filterValue
        ? {
          field: filterField, op: 'contains', value: filterValue,
        }
        : undefined;
      const result = await recordBuilderApi.queryRecords(
        identity, typeKey, {
          filter,
          limit: PAGE_SIZE,
          offset: page * PAGE_SIZE,
        });
      setItems(result.items);
      setTotal(result.totalCount);
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
      setItems([]);
    } finally {
      setLoading(false);
    }
  }, [identity, typeKey, page, filterField, filterValue]);

  useEffect(() => { void load(); }, [load]);

  const create = async () => {
    setError(null);
    try {
      const data: Record<string, unknown> = {};
      for (const field of definition?.fields ?? []) {
        if (field.kind !== 'SCALAR' || field.computedExpression
            || field.movement || field.rollup) continue;
        const value = draftData[field.name];
        if (value === undefined || value === '') continue;
        data[field.name] = field.typeRef === 'boolean'
          ? value === 'true' : value;
      }
      await recordBuilderApi.createRecord(identity, typeKey, { data });
      setCreating(false);
      setDraftData({});
      await load();
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    }
  };

  return (
    <section className="rb-panel" aria-label={t('records')}>
      <div className="rb-row">
        <div className="rb-grow">
          <SelectField
            label={t('field')} value={filterField}
            placeholder={t('field')}
            options={filterable.map((field) => ({
              value: field.name,
              label: localizedLabel(field.labels, locale, field.name),
            }))}
            onChange={(event) => {
              setFilterField(event.target.value);
              setPage(0);
            }}
          />
        </div>
        <div className="rb-grow">
          <TextField
            label={`${t('search')} — ${t('value')}`} type="search"
            value={filterValue}
            onChange={(event) => {
              setFilterValue(event.target.value);
              setPage(0);
            }}
          />
        </div>
        <IconBtn
          label={t('refresh')} dataIcon="refresh"
          icon={<CanonicalIcon action="refresh" />}
          onClick={() => void load()}
        />
        <Btn
          variant="primary" dataIcon="plus"
          icon={<CanonicalIcon action="plus" context="primary" />}
          onClick={() => setCreating(!creating)}
        >
          {t('createRecord')}
        </Btn>
      </div>
      {creating && definition && (
        <div className="rb-card">
          <div className="rb-grid">
            {definition.fields
              .filter((field) => field.kind === 'SCALAR'
                && !field.computedExpression && !field.movement
                && !field.rollup)
              .map((field) => (
                <TextField
                  key={field.name}
                  label={localizedLabel(field.labels, locale, field.name)}
                  required={field.required}
                  type={field.typeRef === 'date' ? 'date' : 'text'}
                  value={draftData[field.name] ?? ''}
                  onChange={(event) => setDraftData({
                    ...draftData, [field.name]: event.target.value,
                  })}
                />
              ))}
          </div>
          <div className="rb-row">
            <Btn variant="primary" onClick={() => void create()}>
              {t('create')}
            </Btn>
            <Btn variant="ghost" onClick={() => setCreating(false)}>
              {t('cancel')}
            </Btn>
          </div>
        </div>
      )}
      {error && <p className="rb-error" role="alert">{error}</p>}
      {loading && <p className="rb-muted">{t('loading')}</p>}
      {!loading && items.length === 0 && !error && (
        <p className="rb-muted">{t('empty')}</p>
      )}
      {items.length > 0 && (
        <div className="rb-table-wrap">
          <table className="rb-table">
            <thead>
              <tr>
                <th>{t('status')}</th>
                {columns.map((field) => (
                  <th key={field.name}>
                    {localizedLabel(field.labels, locale, field.name)}
                  </th>
                ))}
                <th aria-label={t('detail')} />
              </tr>
            </thead>
            <tbody>
              {items.map((record) => (
                <tr key={record.id}>
                  <td>{record.status}</td>
                  {columns.map((field) => (
                    <td key={field.name}>
                      {String(record.data[field.name] ?? '')}
                    </td>
                  ))}
                  <td>
                    <Btn
                      variant="secondary"
                      onClick={() => onSelect?.(record)}
                    >
                      {t('detail')}
                    </Btn>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
      <div className="rb-pager">
        <span>
          {t('total')}: {total} · {t('page')} {page + 1}
        </span>
        <span className="rb-row">
          <Btn
            variant="secondary" disabled={page === 0}
            onClick={() => setPage(page - 1)}
          >
            {t('prev')}
          </Btn>
          <Btn
            variant="secondary"
            disabled={(page + 1) * PAGE_SIZE >= total}
            onClick={() => setPage(page + 1)}
          >
            {t('next')}
          </Btn>
        </span>
      </div>
    </section>
  );
}
