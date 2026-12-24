import { useCallback, useEffect, useMemo, useState } from 'react';
import { formatDateTime, useLocale } from '../../../i18n';
import {
  localizedLabel,
  recordReportsApi,
  type RecordTypeDef,
  type RecordView,
} from '../../../api/recordReports';
import type { Identity } from '../../../api/types';
import { Btn, Chip, IconBtn, SelectField, TextField } from '../../../ui';
import { CanonicalIcon } from '../../../icons';
import { useRecordReportStrings } from '../strings';
import {
  Notice,
  PanelTitle,
  StateBox,
  StatusChip,
  StickyPager,
  panelStyle,
  tableStyle,
  tableWrapStyle,
  tdStyle,
  thStyle,
  toolbarStyle,
} from '../shared';
import {
  combineFilters,
  displayValue,
  listColumns,
  recordLabel,
  searchFilter,
  sortableFields,
  statusFilter,
} from '../reportLogic';
import { RecordFormPanel } from './RecordFormPanel';

const PAGE_SIZE = 20;

/**
 * Danh sách bản ghi một loại (gd6-design §3.2/§4.7): tìm kiếm rõ
 * phạm vi, lọc trạng thái, sắp xếp, tổng + pager dính, trạng thái
 * rỗng/một mục/nhiều mục/lỗi. Cột chỉ trường có mặt trong dữ liệu
 * mặt nạ, không chào trường nhạy cảm.
 */
export function RecordListPanel({ identity, initialTypeKey,
  onOpenRecord }: {
  identity: Identity;
  initialTypeKey?: string;
  onOpenRecord?: (typeKey: string, recordId: string) => void;
}) {
  const s = useRecordReportStrings();
  const locale = useLocale();
  const [types, setTypes] = useState<RecordTypeDef[]>([]);
  const [typeKey, setTypeKey] = useState(initialTypeKey ?? '');
  const [rows, setRows] = useState<RecordView[]>([]);
  const [total, setTotal] = useState(0);
  const [page, setPage] = useState(1);
  const [keyword, setKeyword] = useState('');
  const [appliedKeyword, setAppliedKeyword] = useState('');
  const [status, setStatus] = useState('');
  const [sortField, setSortField] = useState('');
  const [ascending, setAscending] = useState(true);
  const [creating, setCreating] = useState(false);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [referenceLabels, setReferenceLabels] = useState<
    Record<string, string>>({});

  const definition = useMemo(
    () => types.find((type) => type.typeKey === typeKey),
    [types, typeKey]);

  useEffect(() => {
    let cancelled = false;
    recordReportsApi.definitions(identity)
      .then((list) => {
        if (cancelled) return;
        const published = list.filter(
          (type) => type.status === 'PUBLISHED');
        setTypes(published);
        setTypeKey((current) => current
          || published[0]?.typeKey || '');
        if (published.length === 0) setLoading(false);
      })
      .catch((e: unknown) => {
        if (!cancelled) {
          setError(e instanceof Error ? e.message : s('loadFailed'));
          setLoading(false);
        }
      });
    return () => { cancelled = true; };
  }, [identity, s]);

  const load = useCallback(async () => {
    if (!definition) return;
    setLoading(true);
    setError(null);
    try {
      const filter = combineFilters(
        searchFilter(definition, appliedKeyword),
        statusFilter(status));
      const result = await recordReportsApi.query(identity, typeKey, {
        filter,
        sort: sortField
          ? [{ field: sortField, ascending }] : undefined,
        limit: PAGE_SIZE,
        offset: (page - 1) * PAGE_SIZE,
      });
      setRows(result.items);
      setTotal(result.totalCount);
      // Nhãn tham chiếu: đọc đích theo id có mặt, ngoài phạm vi
      // hiện cờ ẩn (—) qua displayValue, không UUID thô.
      const labels: Record<string, string> = {};
      const referenceFields = definition.fields.filter(
        (field) => field.kind === 'REFERENCE'
          && field.reference?.targetTypeKey);
      await Promise.all(referenceFields.flatMap((field) =>
        result.items
          .map((row) => row.data[field.name])
          .filter((value): value is string =>
            typeof value === 'string' && value.length > 0)
          .map(async (targetId) => {
            try {
              const target = await recordReportsApi.get(identity,
                field.reference!.targetTypeKey, targetId);
              labels[targetId] = recordLabel(target);
            } catch {
              labels[targetId] = '—';
            }
          })));
      setReferenceLabels(labels);
    } catch (e) {
      setError(e instanceof Error ? e.message : s('loadFailed'));
      setRows([]);
      setTotal(0);
    } finally {
      setLoading(false);
    }
  }, [identity, definition, typeKey, appliedKeyword, status,
    sortField, ascending, page, s]);

  useEffect(() => { void load(); }, [load]);

  const statuses = useMemo(() => {
    if (!definition) return [];
    const values = new Set<string>();
    if (definition.initialStatus) values.add(definition.initialStatus);
    definition.transitions.forEach((transition) => {
      transition.fromStatuses.forEach((value) => values.add(value));
      values.add(transition.toStatus);
    });
    return [...values];
  }, [definition]);

  if (creating && definition) {
    return (
      <RecordFormPanel identity={identity} definition={definition}
        record={null}
        onSaved={(saved) => {
          setCreating(false);
          if (onOpenRecord) onOpenRecord(typeKey, saved.id);
          else void load();
        }}
        onCancel={() => setCreating(false)} />
    );
  }

  const columns = definition ? listColumns(definition, rows) : [];

  return (
    <div style={panelStyle}>
      <PanelTitle actions={(
        <span style={toolbarStyle}>
          <IconBtn label={s('refresh')} dataIcon="refresh"
            icon={<CanonicalIcon action="refresh" />}
            onClick={() => void load()} />
          <Btn variant="primary" dataIcon="plus" disabled={!definition}
            icon={<CanonicalIcon action="plus" context="primary" />}
            onClick={() => setCreating(true)}>{s('newRecord')}</Btn>
        </span>
      )}>{s('records')}</PanelTitle>

      <div style={toolbarStyle}>
        <div style={{ minWidth: 200, flex: '1 1 200px' }}>
          <SelectField label={s('sourceType')} value={typeKey}
            placeholder={s('selectType')}
            options={types.map((type) => ({
              value: type.typeKey,
              label: localizedLabel(type.labels, locale, type.typeKey),
            }))}
            onChange={(e) => {
              setTypeKey(e.target.value);
              setPage(1); setStatus(''); setSortField('');
              setKeyword(''); setAppliedKeyword('');
            }} />
        </div>
        <form style={{ display: 'flex', gap: 6, alignItems: 'end',
          flex: '2 1 260px' }}
          onSubmit={(e) => {
            e.preventDefault();
            setAppliedKeyword(keyword);
            setPage(1);
          }}>
          <div style={{ flex: 1 }}>
            <TextField label={s('search')} type="search"
              placeholder={s('searchPlaceholder')} value={keyword}
              onChange={(e) => setKeyword(e.target.value)} />
          </div>
          <IconBtn label={s('search')} dataIcon="search" type="submit"
            icon={<CanonicalIcon action="search" />} />
        </form>
        {definition && sortableFields(definition).length > 0 && (
          <>
            <div style={{ minWidth: 160 }}>
              <SelectField label={s('sort')} value={sortField}
                placeholder={s('updatedAt')}
                options={sortableFields(definition).map((field) => ({
                  value: field.name,
                  label: localizedLabel(field.labels, locale, field.name),
                }))}
                onChange={(e) => {
                  setSortField(e.target.value);
                  setPage(1);
                }} />
            </div>
            <Btn variant="secondary" aria-pressed={ascending}
              onClick={() => setAscending((value) => !value)}>
              {ascending ? s('ascending') : s('descending')}
            </Btn>
          </>
        )}
      </div>

      {statuses.length > 0 && (
        <div style={toolbarStyle} role="group" aria-label={s('status')}>
          <Chip active={status === ''}
            onClick={() => { setStatus(''); setPage(1); }}>
            {s('all')}
          </Chip>
          {statuses.map((value) => (
            <Chip key={value} active={status === value}
              onClick={() => { setStatus(value); setPage(1); }}>
              {value}
            </Chip>
          ))}
        </div>
      )}

      {error && <Notice kind="error">{error}</Notice>}
      {loading && <StateBox kind="loading" />}
      {!loading && types.length === 0 && (
        <StateBox kind="empty" message={s('noTypes')} />
      )}
      {!loading && definition && rows.length === 0 && !error && (
        <StateBox kind="empty" message={appliedKeyword || status
          ? s('noResults') : s('empty')} />
      )}

      {!loading && rows.length > 0 && definition && (
        <>
          <div style={tableWrapStyle}>
            <table style={tableStyle}>
              <thead><tr>
                <th style={thStyle}>{s('businessKey')}</th>
                {columns.map((field) => (
                  <th key={field.name} style={thStyle}>
                    {localizedLabel(field.labels, locale, field.name)}
                  </th>
                ))}
                <th style={thStyle}>{s('status')}</th>
                <th style={thStyle}>{s('updatedAt')}</th>
              </tr></thead>
              <tbody>
                {rows.map((row) => (
                  <tr key={row.id}
                    onClick={() => onOpenRecord?.(typeKey, row.id)}
                    style={{ cursor: onOpenRecord
                      ? 'pointer' : 'default' }}>
                    <td style={{ ...tdStyle, fontWeight: 600 }}>
                      {row.businessKey ?? recordLabel(row)}
                    </td>
                    {columns.map((field) => (
                      <td key={field.name} style={tdStyle}>
                        {displayValue(row.data[field.name], locale,
                          field.kind === 'REFERENCE'
                            ? referenceLabels[
                              String(row.data[field.name] ?? '')]
                            : undefined)}
                      </td>
                    ))}
                    <td style={tdStyle}>
                      <StatusChip status={row.status} /></td>
                    <td style={tdStyle}>
                      {formatDateTime(row.updatedAt)}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          <StickyPager total={total} page={page} pageSize={PAGE_SIZE}
            onPage={setPage} />
        </>
      )}
    </div>
  );
}
