import { useCallback, useEffect, useMemo, useState } from 'react';
import { formatDateTime, useLocale } from '../../../i18n';
import {
  localizedLabel,
  recordReportsApi,
  type RecordTypeDef,
  type RecordView,
} from '../../../api/recordReports';
import { ApiError, type Identity } from '../../../api/types';
import type { RecordListConfig } from '../../../formspike/recordBinding';
import { resolveLabel } from '../../../formspike/schema';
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
  columnValueFilters,
  combineFilters,
  displayValue,
  listColumns,
  recordLabel,
  searchFilterForFields,
  sortableFields,
  statusFilter,
  visibleConfiguredColumns,
  type ConfiguredListColumn,
} from '../reportLogic';
import { RecordFormPanel } from './RecordFormPanel';

const DEFAULT_PAGE_SIZE = 20;

/** Kiểu ô lọc theo cột: chữ tìm chứa, số/ngày lọc đúng giá trị. */
function filterInputType(typeRef?: string | null): string {
  const ref = (typeRef ?? '').toLowerCase();
  if (ref === 'date') return 'date';
  if (['datetime', 'timestamp', 'instant', 'date-time'].includes(ref)) {
    return 'datetime-local';
  }
  if (['decimal', 'integer', 'long', 'double', 'float', 'number',
    'money', 'quantity'].includes(ref)) {
    return 'number';
  }
  return 'search';
}

/**
 * Danh sách bản ghi một loại (gd6-design §3.2/§4.7): tìm kiếm rõ
 * phạm vi, lọc trạng thái, sắp xếp, tổng + pager dính, trạng thái
 * rỗng/một mục/nhiều mục/lỗi. Cột chỉ trường có mặt trong dữ liệu
 * mặt nạ, không chào trường nhạy cảm.
 *
 * Khi gắn qua recordBinding (config), cột/tìm kiếm/chọn dòng/trang/
 * tổng lấy từ cấu hình khai trong binding: chọn dòng ghi id ra
 * biến qua onSelectionChange để chi tiết/nút kề bên tự nạp, cột
 * sortable bấm tiêu đề để sắp xếp, cột filterable có ô lọc riêng.
 * Không config thì hành vi cũ nguyên trạng (bấm dòng mở chi tiết).
 */
export function RecordListPanel({ identity, initialTypeKey,
  onOpenRecord, config, selectedIds, onSelectionChange, reloadKey,
  fixedType }: {
  identity: Identity;
  initialTypeKey?: string;
  onOpenRecord?: (typeKey: string, recordId: string) => void;
  /** Cấu hình bảng từ recordBinding; vắng = danh sách mặc định. */
  config?: RecordListConfig;
  selectedIds?: string[];
  onSelectionChange?: (ids: string[]) => void;
  /** Tăng để tải lại (events reload từ element kề bên). */
  reloadKey?: number;
  /** Loại cố định theo binding: ẩn ô chọn loại. */
  fixedType?: boolean;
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
  const [columnFilters, setColumnFilters] = useState<
    Record<string, string>>({});
  const [creating, setCreating] = useState(false);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [referenceLabels, setReferenceLabels] = useState<
    Record<string, string>>({});
  const [operations, setOperations] = useState<string[]>([]);
  useEffect(() => {
    if (!typeKey) return;
    let cancelled = false;
    recordReportsApi.myAccess(identity, typeKey)
      .then((access) => { if (!cancelled) setOperations(access.operations); })
      .catch(() => { if (!cancelled) setOperations([]); });
    return () => { cancelled = true; };
  }, [identity, typeKey]);

  const pageSize = Math.max(1, Math.min(200,
    config?.pageSize ?? DEFAULT_PAGE_SIZE));
  const selectable = config?.selectable ?? 'none';
  const selecting = selectable !== 'none' && onSelectionChange != null;
  const selected = useMemo(
    () => new Set(selectedIds ?? []), [selectedIds]);

  const definition = useMemo(
    () => types.find((type) => type.typeKey === typeKey),
    [types, typeKey]);

  useEffect(() => {
    if (fixedType && initialTypeKey) setTypeKey(initialTypeKey);
  }, [fixedType, initialTypeKey]);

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

  const columnFilterKey = JSON.stringify(columnFilters);
  const load = useCallback(async () => {
    if (!definition) return;
    setLoading(true);
    setError(null);
    try {
      // Tìm kèm trường nhạy cảm searchable (phone/email): server
      // cổng quyền quyết. Thiếu quyền đọc trường đó thì thử lại
      // một lần không kèm trường nhạy cảm để tìm theo tên vẫn
      // chạy — lỗi không-queryable không phụ thuộc từ khoá nên
      // không phải oracle dò giá trị.
      const queryWith = (includeSensitive: boolean) => {
        const filter = combineFilters(
          searchFilterForFields(definition, config?.searchFields,
            appliedKeyword, includeSensitive),
          statusFilter(status),
          config?.fixedFilter
            ? { op: 'eq', field: config.fixedFilter.field,
                value: config.fixedFilter.value }
            : null,
          columnValueFilters(definition,
            JSON.parse(columnFilterKey) as Record<string, string>,
            includeSensitive));
        return recordReportsApi.query(identity, typeKey, {
          filter,
          sort: sortField
            ? [{ field: sortField, ascending }] : undefined,
          limit: pageSize,
          offset: (page - 1) * pageSize,
        });
      };
      let result;
      try {
        result = await queryWith(true);
      } catch (e) {
        if (e instanceof ApiError
          && (e.errorCode === 'DATA_FIELD_NOT_QUERYABLE'
            || e.errorCode === 'RECORD_FIELD_NOT_QUERYABLE')) {
          result = await queryWith(false);
        } else {
          throw e;
        }
      }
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
    sortField, ascending, page, pageSize, config?.searchFields,
    columnFilterKey, config?.fixedFilter?.field,
    config?.fixedFilter?.value, s]);

  useEffect(() => { void load(); }, [load, reloadKey]);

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
          if (selecting) onSelectionChange?.([saved.id]);
          else if (onOpenRecord) onOpenRecord(typeKey, saved.id);
          else void load();
        }}
        onCancel={() => setCreating(false)} />
    );
  }

  const configuredColumns = definition
    ? visibleConfiguredColumns(definition, config?.columns) : [];
  const columns = definition ? listColumns(definition, rows) : [];
  const fieldOf = (name: string) => definition?.fields.find(
    (field) => field.name === name);

  const toggleRow = (row: RecordView) => {
    if (!selecting) {
      onOpenRecord?.(typeKey, row.id);
      return;
    }
    if (selectable === 'multiple') {
      const next = new Set(selected);
      if (next.has(row.id)) next.delete(row.id);
      else next.add(row.id);
      onSelectionChange?.([...next]);
    } else {
      onSelectionChange?.(selected.has(row.id) ? [] : [row.id]);
    }
  };

  const statusLabel = (value: string | null) =>
    value ? resolveLabel(config?.statusLabels?.[value], locale) || value : value;
  const cellValue = (row: RecordView, column: ConfiguredListColumn) => {
    if (column.name === 'status') {
      return <StatusChip status={statusLabel(row.status)} />;
    }
    const field = fieldOf(column.name);
    const raw = row.data[column.name];
    const text = displayValue(raw, locale,
      field?.kind === 'REFERENCE'
        ? referenceLabels[String(raw ?? '')] : undefined);
    if (column.cellType === 'badge') {
      return <StatusChip status={text === '—' ? null : text} />;
    }
    if (column.cellType === 'currency' && text !== '—') {
      return `${text} ₫`;
    }
    return text;
  };

  const headerLabel = (column: ConfiguredListColumn) =>
    resolveLabel(column.label, locale)
    || localizedLabel(fieldOf(column.name)?.labels, locale, column.name);

  const sortBy = (column: ConfiguredListColumn) => {
    if (!column.sortable || column.name === 'status') return;
    if (sortField === column.name) setAscending((value) => !value);
    else {
      setSortField(column.name);
      setAscending(true);
    }
    setPage(1);
  };

  return (
    <div style={panelStyle}>
      <PanelTitle actions={(
        <span style={toolbarStyle}>
          <IconBtn label={s('refresh')} dataIcon="refresh"
            icon={<CanonicalIcon action="refresh" />}
            onClick={() => void load()} />
          {operations.includes('CREATE') && (
          <Btn variant="primary" dataIcon="plus" disabled={!definition}
            icon={<CanonicalIcon action="plus" context="primary" />}
            onClick={() => setCreating(true)}>{s('newRecord')}</Btn>
          )}
        </span>
      )}>{s('records')}</PanelTitle>

      <div style={toolbarStyle}>
        {!fixedType && (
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
                setColumnFilters({});
              }} />
          </div>
        )}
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
        {definition && configuredColumns.length === 0
          && sortableFields(definition).length > 0 && (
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
              {statusLabel(value)}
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
              {configuredColumns.length > 0 ? (
                <>
                  <thead>
                    <tr>
                      {selectable === 'multiple' && (
                        <th style={thStyle} aria-label={s('select')} />
                      )}
                      {configuredColumns.map((column) => (
                        <th key={column.name} style={thStyle}
                          aria-sort={sortField === column.name
                            ? (ascending ? 'ascending' : 'descending')
                            : undefined}>
                          {column.sortable && column.name !== 'status' ? (
                            <button type="button"
                              onClick={() => sortBy(column)}
                              style={{
                                background: 'none', border: 'none',
                                padding: 0, font: 'inherit',
                                fontWeight: 600, cursor: 'pointer',
                                color: 'inherit',
                                textTransform: 'inherit',
                                letterSpacing: 'inherit',
                              }}>
                              {headerLabel(column)}
                              {sortField === column.name
                                ? (ascending ? ' ↑' : ' ↓') : ''}
                            </button>
                          ) : headerLabel(column)}
                        </th>
                      ))}
                    </tr>
                    {configuredColumns.some(
                      (column) => column.filterable) && (
                      <tr>
                        {selectable === 'multiple' && <th style={thStyle} />}
                        {configuredColumns.map((column) => (
                          <th key={column.name} style={thStyle}>
                            {column.filterable && column.name === 'status' && (
                              <select aria-label={`${s('filter')} ${headerLabel(column)}`}
                                value={status}
                                onChange={(e) => {
                                  setStatus(e.target.value);
                                  setPage(1);
                                }}
                                style={{
                                  width: '100%', minWidth: 96,
                                  font: 'inherit', fontWeight: 400,
                                }}>
                                <option value="">{s('all')}</option>
                                {statuses.map((value) => (
                                  <option key={value} value={value}>
                                    {statusLabel(value)}
                                  </option>
                                ))}
                              </select>
                            )}
                            {column.filterable && column.name !== 'status' && (
                              <input
                                type={filterInputType(
                                  fieldOf(column.name)?.typeRef)}
                                placeholder={s('filter')}
                                aria-label={`${s('filter')} ${headerLabel(column)}`}
                                defaultValue={columnFilters[column.name] ?? ''}
                                onKeyDown={(e) => {
                                  if (e.key !== 'Enter') return;
                                  const value = e.currentTarget.value;
                                  setColumnFilters((prev) => ({
                                    ...prev, [column.name]: value,
                                  }));
                                  setPage(1);
                                }}
                                onBlur={(e) => {
                                  const value = e.currentTarget.value;
                                  if ((columnFilters[column.name] ?? '')
                                    === value) return;
                                  setColumnFilters((prev) => ({
                                    ...prev, [column.name]: value,
                                  }));
                                  setPage(1);
                                }}
                                style={{
                                  width: '100%', minWidth: 72,
                                  font: 'inherit', fontWeight: 400,
                                }} />
                            )}
                          </th>
                        ))}
                      </tr>
                    )}
                  </thead>
                  <tbody>
                    {rows.map((row) => (
                      <tr key={row.id}
                        data-selected={selected.has(row.id) || undefined}
                        aria-selected={selecting
                          ? selected.has(row.id) : undefined}
                        onClick={() => toggleRow(row)}
                        style={{
                          cursor: selecting || onOpenRecord
                            ? 'pointer' : 'default',
                          background: selected.has(row.id)
                            ? 'var(--ds-selected-bg, #e6f4f1)'
                            : undefined,
                        }}>
                        {selectable === 'multiple' && (
                          <td style={tdStyle}>
                            <input type="checkbox"
                              aria-label={recordLabel(row)}
                              checked={selected.has(row.id)}
                              onChange={() => toggleRow(row)}
                              onClick={(e) => e.stopPropagation()} />
                          </td>
                        )}
                        {configuredColumns.map((column, index) => (
                          <td key={column.name} style={{
                            ...tdStyle,
                            fontWeight: index === 0 ? 600 : undefined,
                          }}>
                            {cellValue(row, column)}
                          </td>
                        ))}
                      </tr>
                    ))}
                  </tbody>
                </>
              ) : (
                <>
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
                        data-selected={selected.has(row.id) || undefined}
                        aria-selected={selecting
                          ? selected.has(row.id) : undefined}
                        onClick={() => toggleRow(row)}
                        style={{
                          cursor: selecting || onOpenRecord
                            ? 'pointer' : 'default',
                          background: selected.has(row.id)
                            ? 'var(--ds-selected-bg, #e6f4f1)'
                            : undefined,
                        }}>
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
                          <StatusChip status={statusLabel(row.status)} /></td>
                        <td style={tdStyle}>
                          {formatDateTime(row.updatedAt)}</td>
                      </tr>
                    ))}
                  </tbody>
                </>
              )}
            </table>
          </div>
          <StickyPager total={total} page={page} pageSize={pageSize}
            showTotal={config?.showTotal !== false}
            onPage={setPage} />
        </>
      )}
    </div>
  );
}
