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
import {
  formatDateValue, formatNumericValue,
} from '../../../formspike/columnFormat';
import { Btn, Chip, SelectField } from '../../../ui';
import { CanonicalIcon } from '../../../icons';
import { GridControl, type GridControlColumn }
  from '../../elements/GridControl';
import { useRecordReportStrings } from '../strings';
import {
  Notice,
  PanelTitle,
  StateBox,
  StatusChip,
  panelStyle,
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

/** R132: kiểu dữ liệu cột cho popup lọc typed của GridControl. */
function gridDataType(typeRef?: string | null, cellType?: string) {
  const ref = (typeRef ?? '').toLowerCase();
  if (ref === 'date') return 'date' as const;
  if (['datetime', 'timestamp', 'instant', 'date-time'].includes(ref)) {
    return 'datetime' as const;
  }
  if (cellType === 'currency' || ['decimal', 'integer', 'long',
    'double', 'float', 'number', 'money', 'quantity'].includes(ref)) {
    return 'number' as const;
  }
  if (['boolean', 'bool'].includes(ref)) return 'boolean' as const;
  if (ref === 'enum' || cellType === 'badge') return 'select' as const;
  return 'text' as const;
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
  fixedType, onChanged, externalKeyword }: {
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
  /** R112: tạo/sửa/xoá xong — Page cha refresh element kề bên. */
  onChanged?: () => void;
  /** R119: từ khoá do Toolbar Page sở hữu (searchVariable). */
  externalKeyword?: string;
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
  const [editing, setEditing] = useState<RecordView | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [deletingId, setDeletingId] = useState<string | null>(null);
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

  const embedded = config?.chrome === 'embedded';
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

  // R119: Toolbar Page gõ search -> grid lọc theo, về trang 1.
  useEffect(() => {
    if (externalKeyword === undefined) return;
    setAppliedKeyword(externalKeyword);
    setPage(1);
  }, [externalKeyword]);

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
          setNotice(s('saved'));
          if (selecting) onSelectionChange?.([saved.id]);
          // R112: luôn tải lại để dòng mới hiện ngay (trước đây khi
          // selecting chỉ chọn id, bảng không refresh).
          void load();
          onChanged?.();
        }}
        onCancel={() => setCreating(false)} />
    );
  }

  if (editing && definition) {
    return (
      <RecordFormPanel identity={identity} definition={definition}
        record={editing}
        onSaved={() => {
          setEditing(null);
          setNotice(s('saved'));
          void load();
          onChanged?.();
        }}
        onCancel={() => setEditing(null)} />
    );
  }

  const canEdit = operations.includes('UPDATE');
  const canDelete = operations.includes('DELETE');
  const showRowActions = !config?.hideRowActions && (canEdit || canDelete);
  const deleteRow = async (row: RecordView) => {
    if (!window.confirm(s('confirmDelete'))) return;
    setDeletingId(row.id);
    setError(null);
    try {
      await recordReportsApi.remove(
        identity, typeKey, row.id, row.rowVersion);
      setNotice(s('deleted'));
      if (selected.has(row.id)) {
        onSelectionChange?.(
          [...selected].filter((id) => id !== row.id));
      }
      await load();
      onChanged?.();
    } catch (e) {
      setError(e instanceof Error ? e.message : s('loadFailed'));
    } finally {
      setDeletingId(null);
    }
  };
  const rowActions = (row: RecordView) => (
      <span style={{ display: 'inline-flex', gap: 4 }}>
        {canEdit && (
          <Btn variant="ghost" dataIcon="edit"
            aria-label={`${s('edit')} ${recordLabel(row)}`}
            icon={<CanonicalIcon action="edit" />}
            onClick={() => setEditing(row)}>{embedded ? '' : s('edit')}</Btn>
        )}
        {canDelete && (
          <Btn variant="ghost" dataIcon="trash"
            aria-label={`${s('delete')} ${recordLabel(row)}`}
            disabled={deletingId === row.id}
            icon={<CanonicalIcon action="trash" />}
            onClick={() => void deleteRow(row)}>{embedded ? '' : s('delete')}</Btn>
        )}
      </span>
  );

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
      return <StatusChip status={statusLabel(row.status)}
        badgeStyle={column.badgeStyles?.[row.status ?? '']} />;
    }
    const field = fieldOf(column.name);
    const raw = row.data[column.name];
    const text = displayValue(raw, locale,
      field?.kind === 'REFERENCE'
        ? referenceLabels[String(raw ?? '')] : undefined);
    if (column.cellType === 'badge') {
      return <StatusChip status={text === '—' ? null : text}
        badgeStyle={column.badgeStyles?.[String(raw ?? '')]} />;
    }
    // R138 cột date/số theo properties (format dd/MM/yyyy,
    // kind/decimals/rounding) thay vì text thô.
    if (column.cellType === 'localDate' && raw != null && raw !== '') {
      return formatDateValue(raw, column.date, column.format);
    }
    if ((column.cellType === 'number' || column.cellType === 'currency'
      || column.cellType === 'percent') && raw != null && raw !== '') {
      return formatNumericValue(raw, column.numeric, {
        legacyFormat: column.format,
        legacyKind: column.cellType === 'currency' ? 'currency'
          : column.cellType === 'percent' ? 'percent' : 'float',
        locale,
      });
    }
    return text;
  };

  const headerLabel = (column: ConfiguredListColumn) =>
    resolveLabel(column.label, locale)
    || localizedLabel(fieldOf(column.name)?.labels, locale, column.name);

  // R119: master/detail dùng GridControl thật (header phễu lọc +
  // sort asc/desc kiểu DevExpress), không còn <table> HTML trần +
  // hàng ô lọc. Sort/filter/search/pager vẫn server-side qua query.
  const sortBy = (key: string) => {
    if (key === 'status') return;
    if (sortField !== key) {
      setSortField(key);
      setAscending(true);
    } else if (ascending) {
      setAscending(false);
    } else {
      setSortField('');
      setAscending(true);
    }
    setPage(1);
  };

  const filterBy = (key: string, value: string) => {
    if (key === 'status') {
      setStatus(value);
    } else {
      setColumnFilters((prev) => ({ ...prev, [key]: value }));
    }
    setPage(1);
  };

  const numericAlign = (name: string) => {
    const ref = (fieldOf(name)?.typeRef ?? '').toLowerCase();
    return ['decimal', 'integer', 'long', 'double', 'float',
      'number', 'money', 'quantity'].includes(ref)
      ? 'right' as const : 'left' as const;
  };

  const statusFilterOptions = statuses.map((value) => ({
    value, label: statusLabel(value) ?? value,
  }));

  const gridColumns: GridControlColumn<RecordView>[] =
    configuredColumns.length > 0
      ? configuredColumns.map((column) => ({
        key: column.name,
        label: headerLabel(column),
        labelText: headerLabel(column),
        sortable: Boolean(column.sortable) && column.name !== 'status',
        filterable: Boolean(column.filterable),
        dataType: column.name === 'status' ? 'select' as const
          : gridDataType(fieldOf(column.name)?.typeRef,
            column.cellType),
        value: (row: RecordView) => column.name === 'status'
          ? row.status : row.data[column.name],
        filterInputType: filterInputType(fieldOf(column.name)?.typeRef),
        filterOptions: column.name === 'status'
          ? statusFilterOptions : undefined,
        align: column.cellType === 'currency'
          ? 'right' as const : numericAlign(column.name),
        headerIcon: column.headerIcon,
        render: (row: RecordView) => cellValue(row, column),
      }))
      : [
        {
          key: 'businessKey', label: s('businessKey'),
          labelText: s('businessKey'),
          render: (row: RecordView) => row.businessKey
            ?? recordLabel(row),
        },
        ...columns.map((field) => ({
          key: field.name,
          label: localizedLabel(field.labels, locale, field.name),
          labelText: localizedLabel(field.labels, locale, field.name),
          sortable: definition
            ? sortableFields(definition).some(
              (candidate) => candidate.name === field.name)
            : false,
          filterable: !field.sensitive
            && field.kind !== 'CHILD_COLLECTION'
            && field.kind !== 'RELATION',
          dataType: gridDataType(field.typeRef),
          value: (row: RecordView) => row.data[field.name],
          filterInputType: filterInputType(field.typeRef),
          align: numericAlign(field.name),
          render: (row: RecordView) => displayValue(
            row.data[field.name], locale,
            field.kind === 'REFERENCE'
              ? referenceLabels[String(row.data[field.name] ?? '')]
              : undefined),
        })),
        {
          key: 'status', label: s('status'), labelText: s('status'),
          dataType: 'select' as const,
          value: (row: RecordView) => row.status,
          filterable: statuses.length > 0,
          filterOptions: statusFilterOptions,
          render: (row: RecordView) => (
            <StatusChip status={statusLabel(row.status)} />),
        },
        {
          key: 'updatedAt', label: s('updatedAt'),
          labelText: s('updatedAt'),
          dataType: 'datetime' as const,
          value: (row: RecordView) => row.updatedAt,
          render: (row: RecordView) => formatDateTime(row.updatedAt),
        },
      ];

  const hasStatusColumn = gridColumns.some(
    (column) => column.key === 'status');
  const gridFilters = { ...columnFilters, status };

  return (
    <div style={embedded
      ? { ...panelStyle, gap: 8, padding: 0 }
      : panelStyle} data-record-list-chrome={embedded ? 'embedded' : 'full'}>
      {!embedded && (
      <PanelTitle actions={(
        <span style={toolbarStyle}>
          {operations.includes('CREATE') && (
          <Btn variant="primary" dataIcon="plus" disabled={!definition}
            icon={<CanonicalIcon action="plus" context="primary" />}
            onClick={() => setCreating(true)}>{s('newRecord')}</Btn>
          )}
        </span>
      )}>{s('records')}</PanelTitle>
      )}

      {/* Chip trạng thái chỉ khi grid không có cột trạng thái để
          gắn phễu lọc — tránh hai chỗ lọc cùng một thứ. */}
      {!hasStatusColumn && statuses.length > 1 && (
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

      {notice && !error && <Notice kind="ok">{notice}</Notice>}
      {error && (
        <div style={toolbarStyle}>
          <Notice kind="error">{error}</Notice>
          <Btn variant="secondary" onClick={() => void load()}>
            {s('retry')}
          </Btn>
        </div>
      )}
      {loading && !definition && <StateBox kind="loading" />}
      {!loading && types.length === 0 && (
        <StateBox kind="empty" message={s('noTypes')} />
      )}

      {definition && !error && (
        <GridControl
          columns={gridColumns}
          rows={rows}
          rowKey={(row) => row.id}
          rowLabel={(row) => recordLabel(row)}
          labels={{
            search: s('search'),
            searchPlaceholder: s('searchPlaceholder'),
            filter: s('filter'),
            clearFilter: s('clearFilter'),
            clearAllFilters: s('clearAllFilters'),
            activeFilters: s('activeFilters'),
            all: s('all'),
            select: s('select'),
            actions: s('actions'),
            total: s('total'),
            page: s('page'),
            previousPage: s('previousPage'),
            nextPage: s('nextPage'),
            loading: s('loading'),
            columns: s('columns'),
            chooseColumn: s('chooseColumn'),
            sortAscending: s('sortAscending'),
            sortDescending: s('sortDescending'),
            columnMenu: s('columnMenu'),
            selectAll: s('selectAll'),
            ok: s('ok'),
            cancel: s('cancel'),
            operator: s('operator'),
          }}
          selectable={selecting ? selectable : 'none'}
          selectedKeys={selected}
          onRowClick={toggleRow}
          sort={sortField
            ? { key: sortField, ascending } : null}
          onSortChange={sortBy}
          onSortDirection={(key, asc) => {
            if (key === 'status') return;
            setSortField(key);
            setAscending(asc);
            setPage(1);
          }}
          headerIconMode={config?.headerIconMode}
          filters={gridFilters}
          onFilterChange={filterBy}
          search={config?.hideSearch || externalKeyword !== undefined
            ? undefined : {
              value: keyword,
              onChange: setKeyword,
              onSubmit: () => {
                setAppliedKeyword(keyword);
                setPage(1);
              },
            }}
          pager={{
            total, page, pageSize,
            showTotal: config?.showTotal !== false,
            onPage: setPage,
          }}
          renderRowActions={showRowActions ? rowActions : undefined}
          loading={loading}
          emptyMessage={appliedKeyword || status
            || Object.values(columnFilters).some((value) => value.trim())
            ? s('noResults') : s('empty')}
          toolbarStart={!fixedType ? (
            <div style={{ minWidth: 200, flex: '0 1 240px' }}>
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
          ) : undefined}
        />
      )}
    </div>
  );
}
