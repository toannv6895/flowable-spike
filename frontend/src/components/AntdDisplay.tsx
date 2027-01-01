import { fetchWithTimeout } from '../api/http';
import { t as tr } from '../i18n';
import {
  Suspense, lazy, useCallback, useEffect, useRef, useState,
} from 'react';
import { Alert, Button, Card, Checkbox, Col, ConfigProvider, Descriptions, Drawer, Empty, Image, Input, List, Modal, Pagination, Popover, Row as AntRow, Skeleton, Space, Spin, Statistic, Tag, Tooltip, Typography, theme } from 'antd';
import {
  ArrowDownOutlined, ArrowUpOutlined, DeleteOutlined, FileImageOutlined,
  FileOutlined, FilePdfOutlined, ReloadOutlined,
  SettingOutlined, StarOutlined,
} from '@ant-design/icons';
import viVN from 'antd/locale/vi_VN';
import enUS from 'antd/locale/en_US';
import { ProTable } from '@ant-design/pro-components';
import type { ActionType, ProColumns } from '@ant-design/pro-components';
import { Identity } from '../api/types';
import { queryDataSource } from '../api/dataSources';
import { DS_ANTD_THEME, DS_TOKENS } from '../designSystem';
import { documentsApi, downloadFile, identityHeaders, requestJson, workApi } from '../formspike/api';
import {
  clampHeight, clampMaxRows, clampPollingSeconds, effectiveDatasource,
  fileDisplayName, formatDisplayValue, isDatasourceComplete, isDisabled,
  neutralLoadError, pageSortsParam, safeHref,
  safeImageSrc,
} from '../formspike/antdAdapter';
import {
  DATA_OBJECT_DATASOURCE_URL, formDefinitionUrl, IDENTITY_USERS_URL,
  QUERY_TABLE_URL,
  SERVICE_REGISTRY_DATASOURCE_URL,
  WORK_CASE_INSTANCES_URL, WORK_PROCESS_INSTANCES_URL,
  fileDownloadUrl, masterDataDatasourceUrl, pageDataUrl, pageExportCsvUrl,
  tablePreferenceUrl, workTasksUrl,
} from '../formspike/constants';
import {
  ColumnConfig, TableFavorite, TablePreference, applyColumnConfig, badgeColor,
  conditionalStyle, defaultColumnConfig, expandableVisible, formatLocalDate,
  formatNumberCell, groupRows, renderCellTemplate, rowField, rowKeyOf,
} from '../formspike/datatable';
import { FormHandlers } from '../formspike/env';
import {
  formatStaleStamp, readSurfaceStale,
} from '../formspike/runtimeFeedback';
import {
  FileRef, isRecord, normalizeFormDefinition, toFileRef,
} from '../formspike/normalize';
import {
  Datasource, FormComponent, Locale, PageBlock, PageColumn, PageSchema, resolveLabel,
} from '../formspike/schema';
import {
  attachmentConfig, formatBytes, hasContentQuery, resolveGalleryQuery,
  type RuntimeScope,
} from '../formspike/attachment';
import {
  imageConfig, pdfViewerConfig, safePdfSrc,
} from '../formspike/media';

// PDF engine (react-pdf/pdfjs, pinned MIT/Apache-2.0) loads only when a
// pdfViewer actually renders; it stays out of the main bundle.
const PdfViewerAdapter = lazy(() => import('./pdf/PdfViewerAdapter'));
import { cachedBlobUrl } from './documents/blob';
import {
  normalizeDefinitions, previewSource, thumbnailSource,
} from './documents/logic';
import { chartPoints, effectiveBlocks } from '../formspike/pageBuilder';
import {
  headingLevelOf, resolveFieldWrapper, statusToneOf,
} from '../formspike/fieldWrapper';
import { Heading, StatusText } from '../ui';
import { modelTypesApi } from './modeltypes/api';
import { sampleKpiValue, sampleRows } from '../formspike/pageformResidual';

export type Row = Record<string, unknown>;

export function AntdLocale(props: { locale: Locale; children: React.ReactNode }) {
  return (
    <ConfigProvider
      locale={props.locale === 'vi' ? viVN : enUS}
      theme={{ algorithm: theme.defaultAlgorithm, ...DS_ANTD_THEME }}
    >
      {props.children}
    </ConfigProvider>
  );
}

export function formatCell(value: unknown): string {
  return formatDisplayValue(value);
}

/** Lỗi hiện cho người dùng: trung tính, không raw status/id/message kỹ thuật. */
function displayError(_error: unknown): string {
  return neutralLoadError();
}

/** rowKey không dùng tham số index đã deprecated của antd Table. */
const tableRowKey = (rows: Row[]) => (row: Row) =>
  rowKeyOf(row, rows.indexOf(row));

function CenteredSpin() {
  return (
    <div style={{
      display: 'flex', justifyContent: 'center', padding: 24, width: '100%',
    }}>
      <Spin />
    </div>
  );
}

function linkFromTemplate(template: string, row: Row): string {
  return template.replace(/\$\{(\w+)\}|\{(\w+)\}/g, (_m, a, b) =>
    encodeURIComponent(formatCell(row[a ?? b])));
}

/** Tên người từ directory cho cell userId (cache theo identity user). */
const userNameCache = new Map<string, Promise<Record<string, string>>>();
function useUserNames(identity: Identity, enabled: boolean) {
  const [users, setUsers] = useState<Record<string, string>>({});
  useEffect(() => {
    if (!enabled) return;
    const cacheKey = `${identity.tenant}:${identity.user}`;
    let promise = userNameCache.get(cacheKey);
    if (!promise) {
      promise = requestJson<unknown>(identity, IDENTITY_USERS_URL)
        .then((payload) => {
          const map: Record<string, string> = {};
          const items = Array.isArray(payload) ? payload
            : isRecord(payload) && Array.isArray(payload.items) ? payload.items : [];
          for (const item of items) {
            if (isRecord(item)) {
              const id = formatCell(item.id ?? item.userId ?? item.username);
              const name = formatCell(
                item.displayName ?? item.name ?? item.fullName);
              if (id && name) map[id] = name;
            }
          }
          return map;
        })
        .catch(() => ({}));
      userNameCache.set(cacheKey, promise);
    }
    let alive = true;
    void promise.then((map) => { if (alive) setUsers(map); });
    return () => { alive = false; };
  }, [identity, enabled]);
  return users;
}

export function renderCell(
  column: PageColumn, row: Row, locale: Locale,
  users: Record<string, string> = {},
  rules?: FormComponent['conditionalRules'],
): React.ReactNode {
  const value = rowField(row, column.name);
  const style = conditionalStyle(rules, row, column.name);
  const wrap = (node: React.ReactNode) => (
    <span style={{ color: style.color, background: style.background,
      padding: style.background ? '1px 6px' : undefined,
      borderRadius: style.background ? 4 : undefined }}>{node}</span>
  );
  switch (column.cellType) {
    case 'badge':
      return <Tag color={style.badgeColor ?? badgeColor(column, value)}>
        {column.valueLabels?.[formatCell(value)]
          ? resolveLabel(column.valueLabels[formatCell(value)], locale)
          : formatCell(value)}</Tag>;
    case 'custom': {
      const text = column.template
        ? renderCellTemplate(column.template, row) : formatCell(value);
      return style.badgeColor || column.badgeColors
        ? <Tag color={style.badgeColor ?? badgeColor(column, value)}>{text}</Tag>
        : wrap(text);
    }
    case 'link': {
      if (!column.linkTemplate) return wrap(formatCell(value));
      const href = safeHref(linkFromTemplate(column.linkTemplate, row), row);
      if (!href) return wrap(formatCell(value));
      const internal = href.startsWith('#/');
      return (
        <a href={href} {...(internal ? {} : { target: '_blank', rel: 'noreferrer' })}>
          {formatCell(value)}
        </a>
      );
    }
    case 'userId':
      return wrap(users[formatCell(value)]
        ?? (value ? tr('common.user') : ''));
    case 'localDate':
      return wrap(formatLocalDate(value, column.format));
    case 'number':
      return wrap(formatNumberCell(value, column.format, false, locale));
    case 'currency':
      return wrap(formatNumberCell(value, column.format, true, locale));
    case 'boolean':
      return wrap(value === true || value === 'true'
        ? (tr('form.yes'))
        : value === false || value === 'false'
          ? (tr('common.no')) : formatCell(value));
    default:
      return wrap(column.valueLabels?.[formatCell(value)]
        ? resolveLabel(column.valueLabels[formatCell(value)], locale)
        : formatCell(value));
  }
}

export function proColumns(
  columns: PageColumn[] | undefined, locale: Locale,
  options?: {
    users?: Record<string, string>;
    rules?: FormComponent['conditionalRules'];
    columnFilters?: Record<string, string>;
    onColumnFilter?: (field: string, value: string) => void;
  },
): ProColumns<Row>[] {
  return (columns ?? []).map((column, columnIndex) => ({
    title: resolveLabel(column.label, locale),
    dataIndex: column.name,
    key: column.name,
    sorter: column.sortable || undefined,
    search: false,
    width: column.width,
    align: column.align,
    ellipsis: column.maxWidth ? { showTitle: true } : undefined,
    onCell: () => ({
      style: {
        minWidth: column.minWidth, maxWidth: column.maxWidth,
      } as React.CSSProperties,
    }),
    ...(column.filterable && options?.onColumnFilter ? {
      filteredValue: options.columnFilters?.[column.name]
        ? [options.columnFilters[column.name]] : null,
      filterDropdown: ({ confirm, clearFilters }: {
        confirm: () => void; clearFilters?: () => void;
      }) => (
        <div style={{ padding: 8 }}>
          <Input
            aria-label={`Filter ${column.name}`}
            placeholder={tr('form.filter')}
            defaultValue={options.columnFilters?.[column.name] ?? ''}
            onPressEnter={(event) => {
              options.onColumnFilter?.(column.name,
                (event.target as HTMLInputElement).value);
              confirm();
            }}
            style={{ width: 180, marginBottom: 8, display: 'block' }}
          />
          <Space>
            <Button size="small" type="primary" onClick={(event) => {
              const input = (event.currentTarget.closest('div')
                ?.parentElement?.querySelector('input')) as HTMLInputElement | null;
              options.onColumnFilter?.(column.name, input?.value ?? '');
              confirm();
            }}>{tr('common.filter')}</Button>
            <Button size="small" onClick={() => {
              options.onColumnFilter?.(column.name, '');
              clearFilters?.();
              confirm();
            }}>{tr('form.clear')}</Button>
          </Space>
        </div>
      ),
    } : {}),
    render: (_dom, row) => (row.__groupHeader
      ? (columnIndex === 0
        ? `${formatCell(row.__groupLabel)} (${formatCell(row.__groupTotal)})`
        : null)
      : renderCell(column, row, locale, options?.users, options?.rules)),
  }));
}

function useRows(load: () => Promise<{ rows: Row[]; total: number }>, deps: unknown[]) {
  const [rows, setRows] = useState<Row[]>([]);
  const [total, setTotal] = useState(0);
  const [error, setError] = useState('');
  const [loading, setLoading] = useState(true);
  // P0-6 read-surface: giờ tải thành công gần nhất để đóng dấu stale
  // khi lần tải sau lỗi/đang chạy mà rows cũ vẫn đang hiện.
  const [loadedAt, setLoadedAt] = useState<number | null>(null);
  const loadRef = useRef(load);
  loadRef.current = load;
  const reload = useCallback(() => {
    setLoading(true);
    loadRef.current()
      .then((r) => {
        setRows(r.rows); setTotal(r.total); setError('');
        setLoadedAt(Date.now());
      })
      .catch((e) => setError(displayError(e)))
      .finally(() => setLoading(false));
  }, []);
  useEffect(reload, [reload, ...deps]);
  const stale = readSurfaceStale(
    { rowCount: rows.length, error, loading, loadedAt });
  return { rows, total, error, loading, reload, loadedAt, stale };
}

/** Dấu stale HH:mm + retry cho read-surface giữ dữ liệu cũ. */
function StaleStamp(props: {
  loadedAt: number | null; error: string; onRetry: () => void;
}) {
  if (props.loadedAt === null) return null;
  return (
    <div data-stale-stamp="true" role="status" style={{ marginBottom: 8 }}>
      <Alert type="warning" showIcon
        title={tr('form.staleDataAt', [formatStaleStamp(props.loadedAt)])}
        action={props.error ? (
          <Button size="small" onClick={props.onRetry}>
            {tr('common.retry')}
          </Button>
        ) : undefined} />
    </div>
  );
}

/** Lỗi tải lần đầu (chưa có rows cũ): lỗi rõ + retry, khác rỗng. */
function RowsError(props: { error: string; onRetry: () => void }) {
  return (
    <Alert type="error" showIcon title={props.error}
      action={(
        <Button size="small" onClick={props.onRetry}>
          {tr('common.retry')}
        </Button>
      )} />
  );
}

function rowsFromPayload(payload: unknown): { rows: Row[]; total: number } {
  if (Array.isArray(payload)) {
    const rows = payload.filter(isRecord);
    return { rows, total: rows.length };
  }
  if (isRecord(payload) && Array.isArray(payload.data)) {
    // Query model endpoint: {data,total,page,perPage}.
    const rows = payload.data.filter(isRecord);
    return { rows, total: typeof payload.total === 'number' ? payload.total : rows.length };
  }
  if (isRecord(payload) && Array.isArray(payload.items)) {
    const rows = payload.items.filter(isRecord);
    return { rows, total: typeof payload.total === 'number' ? payload.total : rows.length };
  }
  return { rows: [], total: 0 };
}

export function WorkListView(props: {
  identity: Identity; component: FormComponent; locale: Locale;
  handlers?: FormHandlers;
}) {
  const c = props.component;
  const kind = c.type === 'taskList' ? 'task' : c.type === 'processList' ? 'process' : 'case';
  const url = kind === 'task' ? workTasksUrl(Boolean(c.mineOnly))
    : kind === 'process' ? WORK_PROCESS_INSTANCES_URL : WORK_CASE_INSTANCES_URL;
  const [keyword, setKeyword] = useState('');
  const { rows, total, error, loading, reload, loadedAt, stale } =
    useRows(async () => {
    const payload = await requestJson<unknown>(props.identity, url);
    return rowsFromPayload(payload);
  }, [url, props.identity]);
  const max = clampMaxRows(c.maxRows, rows.length || 200);
  const filtered = keyword
    ? rows.filter((row) => Object.values(row).some(
      (value) => formatCell(value).toLowerCase()
        .includes(keyword.toLowerCase())))
    : rows;
  const shown = filtered.slice(0, max);
  const truncated = filtered.length > shown.length || total > rows.length;
  const idOf = (row: Row) => formatCell(
    row.taskId ?? row.processInstanceId ?? row.caseInstanceId ?? row.id);
  const defaultColumns = kind === 'task'
    ? [
      { name: 'name', get label() { return tr('common.name60f6'); } },
      { name: 'assignee', get label() { return tr('common.assignee'); } },
      { name: 'dueDate', get label() { return tr('form.due'); } },
    ]
    : [
      { name: 'name', get label() { return tr('common.name60f6'); } },
      { name: 'startTime', get label() { return tr('common.started'); } },
      { name: 'startedBy', get label() { return tr('common.user'); } },
    ];
  const columns: ProColumns<Row>[] = [
    ...proColumns(c.columns?.length ? c.columns : defaultColumns, props.locale),
    {
      title: '', key: 'open', search: false,
      render: (_dom, row) => (
        <Button
          size="small" type="link"
          onClick={() => {
            const id = idOf(row);
            // Không handler thì không mở JSON API thô: nút ẩn ở dưới.
            props.handlers?.onOpenWorkItem?.({ kind, id, row });
          }}
        >
          {tr('common.open')}
        </Button>
      ),
    },
  ];
  const visibleColumns = props.handlers?.onOpenWorkItem
    ? columns : columns.slice(0, -1);
  return (
    <AntdLocale locale={props.locale}>
    <Card size="small" title={resolveLabel(c.label, props.locale)}>
      {error && rows.length === 0
        ? <RowsError error={error} onRetry={reload} />
        : (
          <Space orientation="vertical" style={{ width: '100%' }}>
            {stale ? (
              <StaleStamp loadedAt={loadedAt} error={error}
                onRetry={reload} />
            ) : null}
            <Input.Search
              placeholder={tr('form.search')} allowClear
              style={{ maxWidth: 280 }}
              onSearch={setKeyword}
              onChange={(event) => {
                if (!event.target.value) setKeyword('');
              }}
            />
            <ProTable<Row>
              rowKey={(row) => idOf(row) || JSON.stringify(row)}
              columns={visibleColumns} dataSource={shown} loading={loading}
              search={false} options={false}
              pagination={{
                pageSize: 5, total: shown.length,
                showTotal: (count) => tr('form.total', [count]),
              }}
              scroll={{ x: 'max-content' }}
              locale={{ emptyText: tr('form.noData') }}
            />
            {truncated ? (
              <Typography.Text type="secondary">
                {tr('form.total', [Math.max(total, filtered.length)])}
              </Typography.Text>
            ) : null}
          </Space>
        )}
    </Card>
    </AntdLocale>
  );
}

export function QueryTableView(props: {
  identity: Identity; component: FormComponent; locale: Locale;
}) {
  const c = props.component;
  const [page, setPage] = useState(1);
  const [keyword, setKeyword] = useState('');
  const perPage = clampMaxRows(c.maxRows, 10);
  // dataObjectTable: query-table cố định source dataObject, definitionKey
  // lấy từ config chính, query hoặc datasource dataObject.
  const ds = effectiveDatasource(c);
  const definitionKey = c.definitionKey?.trim()
    || c.query?.definitionKey
    || (ds?.type === 'dataObject' ? ds.definitionKey : undefined);
  const source = c.type === 'dataObjectTable'
    ? 'dataObject' : (c.query?.source ?? 'dataObject');
  const notConfigured = source === 'dataObject' && !definitionKey;
  const { rows, total, error, loading, reload, loadedAt, stale } =
    useRows(async () => {
    if (notConfigured) {
      return { rows: [], total: 0 };
    }
    const payload = await requestJson<unknown>(props.identity, QUERY_TABLE_URL, {
      method: 'POST',
      body: JSON.stringify({
        source,
        ...(definitionKey ? { definitionKey } : {}),
        filters: c.query?.filters ?? [],
        ...(keyword ? { keyword } : {}),
        page, perPage,
      }),
    });
    return rowsFromPayload(payload);
  }, [page, props.identity, source, definitionKey, keyword,
    JSON.stringify(c.query?.filters ?? [])]);
  const shownRows = keyword
    ? rows.filter((row) => Object.values(row).some(
      (value) => formatCell(value).toLowerCase()
        .includes(keyword.toLowerCase())))
    : rows;
  return (
    <AntdLocale locale={props.locale}>
    <Card size="small" title={resolveLabel(c.label, props.locale)}>
      {notConfigured ? (
        <Alert type="warning" showIcon
          message={tr('form.thisButtonIsNotFullyConfigured')} />
      ) : error && rows.length === 0
        ? <RowsError error={error} onRetry={reload} />
        : (
          <Space orientation="vertical" style={{ width: '100%' }}>
            {stale ? (
              <StaleStamp loadedAt={loadedAt} error={error}
                onRetry={reload} />
            ) : null}
            <Input.Search
              placeholder={tr('form.search')} allowClear
              style={{ maxWidth: 280 }}
              onSearch={(value) => { setKeyword(value); setPage(1); }}
              onChange={(event) => {
                if (!event.target.value) { setKeyword(''); setPage(1); }
              }}
            />
            <ProTable<Row>
              rowKey={tableRowKey(shownRows)}
              columns={proColumns(derivedColumns(c.columns, rows), props.locale)}
              dataSource={shownRows} loading={loading}
              search={false} options={false}
              scroll={{ x: 'max-content' }}
              pagination={{
                current: page, pageSize: perPage, total, responsive: true,
                showTotal: (count) => tr('form.total', [count]),
                onChange: (next) => setPage(next),
              }}
            />
          </Space>
        )}
      <DisplayDescription component={c} locale={props.locale} />
    </Card>
    </AntdLocale>
  );
}

/** Detail của masterDetail: render component thật ở chế độ chỉ đọc
 *  (giá trị từ dòng master), nút hiện disabled rõ thay vì chết lặng. */
function MasterDetailField(props: {
  detail: FormComponent; row: Row; locale: Locale;
}) {
  const { detail, row, locale } = props;
  const value = detail.variable ? row[detail.variable] : undefined;
  const label = resolveLabel(detail.label, locale);
  switch (detail.type) {
    case 'heading':
      return (
        <Heading
          level={detail.headingLevel === undefined
            ? 5 : headingLevelOf(detail)}
          size={detail.headingLevel === undefined ? 'md' : undefined}
          accessibilityText={resolveFieldWrapper(detail, locale)
            .accessibilityText}
        >
          {label}
        </Heading>
      );
    case 'badge': {
      const tone = statusToneOf(detail.level);
      return (
        <StatusText tone={tone} toneLabel={tr(`field.tone_${tone}` as never)}>
          {detail.text !== undefined
            ? resolveLabel(detail.text, locale) : formatCell(value)}
        </StatusText>
      );
    }
    case 'alert':
      return <Alert type="info" showIcon
        message={detail.text !== undefined
          ? resolveLabel(detail.text, locale) : formatCell(value)} />;
    case 'image': {
      const src = safeImageSrc(
        typeof value === 'string' ? value : detail.src);
      const img = imageConfig(detail);
      return src
        ? <Image src={src} alt={label} preview={img.previewable}
            height={detail.height
              ? clampHeight(detail.height, 240) : undefined}
            style={{
              width: 'auto', maxWidth: '100%', objectFit: img.fit,
            }} />
        : <Empty image={Empty.PRESENTED_IMAGE_SIMPLE}
            description={tr('form.noImages')} />;
    }
    case 'link': {
      const href = safeHref(detail.href, row);
      return href
        ? <a href={href} target="_blank" rel="noreferrer">{label}</a>
        : <Typography.Text type="secondary">{label}</Typography.Text>;
    }
    case 'checkbox':
    case 'switch':
      return <Checkbox disabled checked={value === true}>{label}</Checkbox>;
    case 'button':
    case 'actionButton':
    case 'serviceButton':
    case 'expressionButton':
    case 'createInstanceButton':
    case 'userEventListenerButton':
    case 'work-action':
      return (
        <Button disabled title={tr('form.thisButtonIsNotFullyConfigured')}>
          {label}
        </Button>
      );
    case 'divider':
      return <span />;
    default:
      return (
        <Input disabled value={detail.text !== undefined
          ? resolveLabel(detail.text, locale) : formatCell(value)} />
      );
  }
}

export function MasterDetailView(props: {
  identity: Identity; component: FormComponent; locale: Locale;
  /**
   * adv-4: renderer action thật cho component nút trong detail (do
   * AntdFormView cấp để chạy đúng đường runtime: permission/confirm/
   * componentRef + scope dòng đang chọn). Trả null = ẩn mục (thiếu
   * quyền/visibleWhen sai); không cấp = nút disabled như cũ.
   */
  renderDetailAction?: (
    detail: FormComponent, row: Row,
  ) => React.ReactNode;
}) {
  const c = props.component;
  const [selected, setSelected] = useState<Row | null>(null);
  const [keyword, setKeyword] = useState('');
  const ds = effectiveDatasource(c);
  const notConfigured = !ds || !isDatasourceComplete(ds);
  const { rows, total, error, loading, reload, loadedAt, stale } =
    useRows(async () => {
    if (!ds || !isDatasourceComplete(ds)) return { rows: [], total: 0 };
    if (ds.type === 'static') {
      const staticRows = ds.options.map((o) => ({
        label: resolveLabel(o.label, props.locale), value: o.value,
      }));
      return { rows: staticRows, total: staticRows.length };
    }
    const url = ds.type === 'masterData'
      ? masterDataDatasourceUrl(ds.collectionKey)
      : ds.type === 'serviceRegistry'
        ? SERVICE_REGISTRY_DATASOURCE_URL
        : DATA_OBJECT_DATASOURCE_URL;
    const payload = await requestJson<unknown>(props.identity, url,
      ds.type === 'masterData' ? {} : { method: 'POST', body: JSON.stringify(ds) });
    return rowsFromPayload(payload);
  }, [props.identity, JSON.stringify(c.datasource ?? {}),
    c.serviceKey, c.operationKey]);
  const max = clampMaxRows(c.maxRows, rows.length || 200);
  const filtered = keyword
    ? rows.filter((row) => Object.values(row).some(
      (value) => formatCell(value).toLowerCase()
        .includes(keyword.toLowerCase())))
    : rows;
  const shown = filtered.slice(0, max);
  return (
    <AntdLocale locale={props.locale}>
    <Card size="small" title={resolveLabel(c.label, props.locale)}>
      {notConfigured ? (
        <Alert type="warning" showIcon
          message={tr('form.thisButtonIsNotFullyConfigured')} />
      ) : error && rows.length === 0
        ? <RowsError error={error} onRetry={reload} /> : (
        <Space orientation="vertical" style={{ width: '100%' }}>
          {stale ? (
            <StaleStamp loadedAt={loadedAt} error={error}
              onRetry={reload} />
          ) : null}
          <Input.Search
            placeholder={tr('form.search')} allowClear
            style={{ maxWidth: 280 }}
            onSearch={setKeyword}
            onChange={(event) => {
              if (!event.target.value) setKeyword('');
            }}
          />
          <ProTable<Row>
            rowKey={tableRowKey(shown)}
            columns={proColumns(c.columns?.length ? c.columns : [
              { name: 'label', label: tr('common.name60f6') },
              { name: 'value', label: tr('common.value') },
            ], props.locale)}
            dataSource={shown} loading={loading}
            search={false} options={false}
            pagination={{
              pageSize: 5, total: shown.length,
              showTotal: (count) => tr('form.total', [count]),
            }}
            scroll={{ x: 'max-content' }}
            locale={{ emptyText: tr('form.noData') }}
            onRow={(row) => ({ onClick: () => setSelected(row) })}
          />
          {filtered.length > shown.length || total > rows.length ? (
            <Typography.Text type="secondary">
              {tr('form.total', [Math.max(total, filtered.length)])}
            </Typography.Text>
          ) : null}
          {selected ? (
            (c.detailComponents ?? []).length > 0 ? (
              <Descriptions bordered size="small" column={1}>
                {(c.detailComponents ?? [])
                  .map((detail) => {
                    const actionNode = props.renderDetailAction
                      ? props.renderDetailAction(detail, selected)
                      : undefined;
                    return {
                      detail,
                      // undefined = không phải nút action -> field chỉ đọc;
                      // null = ẩn hẳn (thiếu quyền/visibleWhen sai).
                      node: actionNode === undefined
                        ? <MasterDetailField detail={detail} row={selected}
                            locale={props.locale} />
                        : actionNode,
                    };
                  })
                  .filter(({ node }) => node !== null && node !== undefined)
                  .map(({ detail, node }) => (
                  <Descriptions.Item
                    key={detail.id}
                    label={resolveLabel(detail.label, props.locale)}
                  >
                    {node}
                  </Descriptions.Item>
                ))}
              </Descriptions>
            ) : (
              <Descriptions bordered size="small" column={1}
                items={Object.entries(selected)
                  .filter(([key, value]) => !/id$/i.test(key)
                    && value !== null && value !== undefined
                    && typeof value !== 'object')
                  .map(([key, value]) => ({
                    key, label: key, children: formatCell(value),
                  }))} />
            )
          ) : rows.length > 0 ? (
            <Typography.Text type="secondary">
              {tr('form.selectARowToSeeDetails')}
            </Typography.Text>
          ) : null}
        </Space>
      )}
    </Card>
    </AntdLocale>
  );
}

function useBlobUrl(identity: Identity, url: string | undefined) {
  const [blobUrl, setBlobUrl] = useState('');
  const [error, setError] = useState('');
  useEffect(() => {
    if (!url) return undefined;
    let alive = true;
    let objectUrl = '';
    fetchWithTimeout(url, { headers: identityHeaders(identity) })
      .then(async (response) => {
        if (!response.ok) throw new Error('load failed');
        return response.blob();
      })
      .then((blob) => {
        if (!alive) return;
        objectUrl = URL.createObjectURL(blob);
        setBlobUrl(objectUrl);
      })
      .catch((e) => { if (alive) setError(displayError(e)); });
    return () => {
      alive = false;
      if (objectUrl) URL.revokeObjectURL(objectUrl);
    };
  }, [identity, url]);
  return { blobUrl, error };
}

function fileIdsOf(c: FormComponent, values: Record<string, unknown>): string[] {
  const ids = [...(c.fileIds ?? [])];
  if (c.variable) {
    const raw = values[c.variable];
    const list = Array.isArray(raw) ? raw : [raw];
    for (const item of list) {
      const ref = toFileRef(item);
      if (ref && !ids.includes(ref.fileId)) ids.push(ref.fileId);
    }
  }
  return ids;
}

type GalleryKind = 'pdf' | 'image' | 'file';

function galleryKind(ref: FileRef): GalleryKind {
  const mime = (ref.contentType ?? '').toLowerCase();
  const name = (ref.name ?? '').toLowerCase();
  if (mime === 'application/pdf' || name.endsWith('.pdf')) return 'pdf';
  if (mime.startsWith('image/') || /\.(png|jpe?g|gif|webp)$/.test(name)) {
    return 'image';
  }
  return 'file';
}

export function GalleryKindIcon({ fileRef, size = 28 }: {
  fileRef: FileRef; size?: number;
}) {
  const kind = galleryKind(fileRef);
  const style = { fontSize: size };
  if (kind === 'pdf') return <FilePdfOutlined style={style} aria-hidden />;
  if (kind === 'image') return <FileImageOutlined style={style} aria-hidden />;
  return <FileOutlined style={style} aria-hidden />;
}

/**
 * DOC-08 preview of a content item. Cards prefer the thumbnail
 * rendition, then the inline original, then the mime icon; the large
 * modal embeds previewUrl (docx/text -> PDF rendition).
 */
export function GalleryPreview(props: {
  identity: Identity; fileRef: FileRef; height: number; large?: boolean;
}) {
  const kind = galleryKind(props.fileRef);
  const rendition = {
    id: props.fileRef.fileId, name: props.fileRef.name,
    mimeType: props.fileRef.contentType,
    thumbnailUrl: props.fileRef.thumbnailUrl,
    previewUrl: props.fileRef.previewUrl,
  };
  const original = props.fileRef.fileId
    ? fileDownloadUrl(props.fileRef.fileId) : null;
  const candidates: { url: string; kind: 'image' | 'pdf' }[] = [];
  if (props.large) {
    const preview = previewSource(rendition);
    if (preview?.url) {
      candidates.push({ url: preview.url, kind: preview.kind });
    }
    // Lightbox PDF/ảnh không có rendition xem trước vẫn mở bản gốc,
    // không rơi về biểu tượng loại tệp.
    if (kind !== 'file' && original
      && !candidates.some((entry) => entry.url === original)) {
      candidates.push({ url: original, kind });
    }
  } else {
    const thumb = thumbnailSource(rendition);
    if (thumb) candidates.push({ url: thumb, kind: 'image' });
    if (kind !== 'file' && original) {
      candidates.push({ url: original, kind });
    }
  }
  const candidatesKey = candidates.map((entry) => entry.url).join('|');
  const [attempt, setAttempt] = useState(0);
  const [blobUrl, setBlobUrl] = useState('');
  useEffect(() => { setAttempt(0); setBlobUrl(''); }, [candidatesKey]);
  const candidate = candidates[attempt];
  useEffect(() => {
    if (!candidate) return undefined;
    let alive = true;
    setBlobUrl('');
    cachedBlobUrl(props.identity, candidate.url)
      .then((objectUrl) => { if (alive) setBlobUrl(objectUrl); })
      .catch(() => { if (alive) setAttempt((current) => current + 1); });
    return () => { alive = false; };
    // candidatesKey captures the candidate list; attempt picks within it.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [props.identity, candidatesKey, attempt]);
  if (!candidate) {
    return <GalleryKindIcon fileRef={props.fileRef}
      size={Math.min(40, props.height / 2)} />;
  }
  if (!blobUrl) return <CenteredSpin />;
  return candidate.kind === 'image' ? (
    <Image src={blobUrl} alt={fileDisplayName(props.fileRef.name)}
      preview={false}
      onError={() => setAttempt((current) => current + 1)}
      style={{
        width: '100%', height: props.height, objectFit: 'cover',
        borderRadius: 6, display: 'block',
      }} />
  ) : (
    <Suspense fallback={<CenteredSpin />}>
      <PdfViewerAdapter src={blobUrl} height={props.height}
        toolbar={Boolean(props.large)} initialPage={1}
        label={fileDisplayName(props.fileRef.name)} />
    </Suspense>
  );
}

/**
 * DOC-06 gallery items: contentQuery -> GET /api/forms/gallery with the
 * runtime scope substituted; otherwise static fileIds + variable refs.
 * Refetches when the resolved query or bound file ids change (e.g. an
 * upload in the same form landed in the same scope).
 */
export function useGalleryItems(
  identity: Identity,
  component: FormComponent,
  values: Record<string, unknown>,
  runtimeScope?: RuntimeScope,
): { items: FileRef[]; loading: boolean; error: string } {
  const queryMode = hasContentQuery(component);
  const resolved = resolveGalleryQuery(
    component.contentQuery, runtimeScope ?? {}, values);
  const queryKey = JSON.stringify(resolved);
  // Refetch when any file reference in the form values changes (an
  // upload in the same form may land in the gallery's scope).
  const valueFileIds: string[] = [];
  const collectIds = (node: unknown, depth: number): void => {
    if (depth > 5 || node === null || typeof node !== 'object') return;
    if (Array.isArray(node)) {
      node.forEach((item) => collectIds(item, depth + 1));
      return;
    }
    const record = node as Record<string, unknown>;
    if (typeof record.fileId === 'string' && record.fileId) {
      valueFileIds.push(record.fileId);
    }
    Object.values(record).forEach((item) => collectIds(item, depth + 1));
  };
  collectIds(values, 0);
  const staticKey = [...fileIdsOf(component, values), ...valueFileIds]
    .join(',');
  const [state, setState] = useState<{
    items: FileRef[]; loading: boolean; error: string;
  }>({ items: [], loading: queryMode, error: '' });
  useEffect(() => {
    if (!queryMode) {
      setState({
        items: fileRefsOf(component, values), loading: false, error: '',
      });
      return undefined;
    }
    let alive = true;
    setState((current) => ({ ...current, loading: true, error: '' }));
    workApi.gallery(identity, {
      ...JSON.parse(queryKey) as typeof resolved,
      maxRows: clampMaxRows(component.maxRows, 200),
    })
      .then((items) => {
        if (alive) setState({ items, loading: false, error: '' });
      })
      .catch((e: unknown) => {
        if (alive) {
          setState({
            items: [], loading: false,
            error: displayError(e),
          });
        }
      });
    return () => { alive = false; };
    // queryKey/staticKey capture the meaningful inputs.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [identity, queryMode, queryKey, staticKey, component.maxRows]);
  return state;
}

export function DocumentGalleryView(props: {
  identity: Identity; component: FormComponent; locale: Locale;
  values: Record<string, unknown>;
  runtimeScope?: RuntimeScope;
}) {
  const c = props.component;
  const previewType = attachmentConfig(c).previewType;
  const { items, loading, error } = useGalleryItems(
    props.identity, c, props.values, props.runtimeScope);
  const [openRef, setOpenRef] = useState<FileRef | null>(null);
  const [downloadError, setDownloadError] = useState('');
  const [keyword, setKeyword] = useState('');
  const [page, setPage] = useState(1);
  const filteredItems = keyword
    ? items.filter((ref) => fileDisplayName(ref.name).toLowerCase()
      .includes(keyword.toLowerCase()))
    : items;
  const pageSize = 12;
  const pagedItems = filteredItems.slice(
    (page - 1) * pageSize, page * pageSize);
  const [definitionNames, setDefinitionNames] = useState<
    Record<string, string>>({});
  useEffect(() => {
    if (!items.some((ref) => ref.definitionKey)) return undefined;
    let alive = true;
    documentsApi.definitions(props.identity)
      .then((raw) => {
        if (!alive) return;
        setDefinitionNames(Object.fromEntries(
          normalizeDefinitions(raw).map((def) => [def.key, def.name])));
      })
      .catch(() => undefined);
    return () => { alive = false; };
  }, [props.identity, items]);
  const openDocument = c.openDocument !== false;
  const download = (ref: FileRef) => {
    setDownloadError('');
    downloadFile(props.identity, ref)
      .catch((e: unknown) => setDownloadError(
        displayError(e)));
  };
  const itemMeta = (ref: FileRef) => (
    <Space size={4} wrap>
      {ref.size !== undefined ? (
        <Typography.Text type="secondary">
          {formatBytes(ref.size)}
        </Typography.Text>
      ) : null}
      {ref.definitionKey && definitionNames[ref.definitionKey]
        ? <Tag>{definitionNames[ref.definitionKey]}</Tag> : null}
    </Space>
  );
  return (
    <Card size="small" title={resolveLabel(c.label, props.locale)}
      data-testid="document-gallery">
      {error || downloadError ? (
        <Alert type="error" message={error || downloadError}
          style={{ marginBottom: 8 }} />
      ) : null}
      <Input.Search
        placeholder={tr('form.search')} allowClear
        style={{ maxWidth: 280, marginBottom: 8 }}
        onSearch={(value) => { setKeyword(value); setPage(1); }}
        onChange={(event) => {
          if (!event.target.value) { setKeyword(''); setPage(1); }
        }}
      />
      {loading ? <CenteredSpin /> : filteredItems.length === 0 ? (
        <Empty description={tr('form.noDocuments')} />
      ) : previewType === 'none' ? (
        <Space wrap size={[4, 4]}>
          {pagedItems.map((ref) => (
            <Tag key={ref.fileId} style={{ margin: 0 }}>
              {fileDisplayName(ref.name)}
            </Tag>
          ))}
        </Space>
      ) : previewType === 'list' || previewType === 'icon' ? (
        <List size="small" dataSource={pagedItems} renderItem={(ref) => (
          <List.Item actions={[
            openDocument ? (
              <Button key="open" size="small" type="link"
                onClick={() => setOpenRef(ref)}>
                {tr('common.open')}
              </Button>
            ) : null,
            <Button key="download" size="small" type="link"
              onClick={() => download(ref)}>
              {tr('common.download')}
            </Button>,
          ]}>
            <List.Item.Meta
              avatar={<GalleryKindIcon fileRef={ref} size={20} />}
              title={fileDisplayName(ref.name)}
              description={previewType === 'list' ? itemMeta(ref) : undefined}
            />
          </List.Item>
        )} />
      ) : (
        <div style={{
          display: 'grid', gap: 8,
          gridTemplateColumns: previewType === 'gallery'
            ? 'repeat(auto-fill,minmax(140px,1fr))'
            : 'repeat(auto-fill,minmax(104px,140px))',
        }}>
          {pagedItems.map((ref) => (
            <div key={ref.fileId} className="flw-attach-card">
              <button type="button" className="flw-attach-thumb"
                aria-label={fileDisplayName(ref.name)}
                onClick={() => (openDocument ? setOpenRef(ref) : download(ref))}>
                <GalleryPreview identity={props.identity} fileRef={ref}
                  height={clampHeight(c.height,
                    previewType === 'gallery' ? 104 : 80)} />
              </button>
              <Typography.Text ellipsis title={fileDisplayName(ref.name)}
                style={{ display: 'block', fontSize: 12 }}>
                {fileDisplayName(ref.name)}
              </Typography.Text>
              <div className="flw-attach-card-foot">
                {itemMeta(ref)}
                <Button size="small" type="link"
                  onClick={() => download(ref)}>
                  {tr('form.download')}
                </Button>
              </div>
            </div>
          ))}
        </div>
      )}
      {filteredItems.length > pageSize ? (
        <Pagination
          current={page} pageSize={pageSize} total={filteredItems.length}
          showTotal={(count) => tr('form.total', [count])}
          onChange={setPage} style={{ marginTop: 8 }}
        />
      ) : null}
      <Modal open={openRef !== null} footer={null}
        title={openRef ? fileDisplayName(openRef.name) : undefined}
        onCancel={() => setOpenRef(null)} width={760}
        style={{ maxWidth: '100vw' }}>
        {openRef ? (
          <Space orientation="vertical" style={{ width: '100%' }}>
            <GalleryPreview identity={props.identity} fileRef={openRef}
              height={500} large />
            <Button onClick={() => download(openRef)}>
              {tr('common.download')}
            </Button>
          </Space>
        ) : null}
      </Modal>
    </Card>
  );
}

export function PdfViewerView(props: {
  identity: Identity; component: FormComponent; locale: Locale;
  values: Record<string, unknown>;
  runtimeScope?: RuntimeScope;
}) {
  const c = props.component;
  // Content item source: contentQuery (first PDF) or fileIds/variable;
  // both resolve through the form-file download endpoint, which serves
  // content items by id.
  const { items, loading, error: galleryError } = useGalleryItems(
    props.identity, c, props.values, props.runtimeScope);
  const fileRef = items.find((ref) => galleryKind(ref) === 'pdf') ?? items[0];
  const { blobUrl, error } = useBlobUrl(
    props.identity,
    !c.src && fileRef ? fileDownloadUrl(fileRef.fileId) : undefined);
  const src = safePdfSrc(c.src) ?? safePdfSrc(blobUrl ?? undefined);
  const pdf = pdfViewerConfig(c);
  return (
    <AntdLocale locale={props.locale}>
    <Card size="small" title={resolveLabel(c.label, props.locale)}>
      {error || galleryError ? (
        <Alert type="error" message={error || galleryError} />
      ) : loading && !src ? <CenteredSpin />
        : src ? (
          <Space orientation="vertical" style={{ width: '100%' }}>
            <Suspense fallback={<CenteredSpin />}>
              <PdfViewerAdapter src={src}
                height={clampHeight(c.height, 480)}
                toolbar={pdf.toolbar} initialPage={pdf.initialPage}
                label={resolveLabel(c.label, props.locale)} />
            </Suspense>
            {fileRef ? (
              <Typography.Text type="secondary">
                {fileDisplayName(fileRef.name)}
              </Typography.Text>
            ) : null}
            <a href={src} target="_blank" rel="noreferrer">
              {tr('form.openDownloadPDF')}
            </a>
          </Space>
        ) : (
          <Empty description={tr('form.noPDFConfiguredSrcOrFile')} />
        )}
    </Card>
    </AntdLocale>
  );
}

export function ChartView(props: { component: FormComponent; locale: Locale }) {
  const c = props.component;
  const points = (c.data ?? []).map((point) => ({
    label: resolveLabel(point.label, props.locale),
    value: Number.isFinite(point.value) ? point.value : 0,
  }));
  const width = 520;
  const height = 220;
  const plotTop = 16;
  const plotBottom = height - 44;
  const plotLeft = 48;
  const plotRight = width - 16;
  const min = Math.min(0, ...points.map((point) => point.value));
  const max = Math.max(0, ...points.map((point) => point.value));
  const range = max - min || 1;
  const y = (value: number) => plotBottom
    - ((value - min) / range) * (plotBottom - plotTop);
  const slot = points.length > 0
    ? (plotRight - plotLeft) / points.length : plotRight - plotLeft;
  const xCenter = (index: number) => (c.chartType === 'line'
    ? (points.length === 1
      ? (plotLeft + plotRight) / 2
      : plotLeft + (index * (plotRight - plotLeft)) / (points.length - 1))
    : plotLeft + (index + 0.5) * slot);
  const truncate = (label: string) => {
    const maxChars = Math.max(4, Math.floor(slot / 7));
    return label.length > maxChars
      ? `${label.slice(0, maxChars - 1)}…` : label;
  };
  if (c.chartType === 'pie' && points.length > 0) {
    // L25: pie là chartType hợp lệ (schema/registry/legacy block) —
    // runtime hợp nhất phải vẽ tròn như BlockChart, không lặng lẽ
    // thành cột. Giá trị âm/không hữu hạn kẹp 0 cho góc quét.
    const slices = points.map((point) => ({
      ...point, value: Math.max(0, point.value),
    }));
    const total = slices.reduce((a, point) => a + point.value, 0) || 1;
    let acc = 0;
    const colors = DS_TOKENS.chart;
    const gradient = slices.map((point, index) => {
      const start = (acc / total) * 360;
      acc += point.value;
      const end = (acc / total) * 360;
      return `${colors[index % colors.length]} ${start}deg ${end}deg`;
    });
    return (
      <AntdLocale locale={props.locale}>
      <Card size="small" title={resolveLabel(c.label, props.locale)}>
        <Space align="center" size={16}>
          <div aria-label={tr('form.pieChart')} style={{
            width: 140, height: 140, borderRadius: '50%',
            background: `conic-gradient(${gradient.join(',')})`,
          }} />
          <div>{points.map((point) => (
            <div key={point.label}>{point.label}: {point.value}</div>))}</div>
        </Space>
      </Card>
      </AntdLocale>
    );
  }
  return (
    <AntdLocale locale={props.locale}>
    <Card size="small" title={resolveLabel(c.label, props.locale)}>
      {points.length === 0
        ? <Empty image={Empty.PRESENTED_IMAGE_SIMPLE}
            description={tr('form.noChartData')} /> : (
        <svg viewBox={`0 0 ${width} ${height}`} style={{ width: '100%', maxWidth: width }}
          role="img" aria-label={resolveLabel(c.label, props.locale)}>
          {/* Trục + lưới min/0/max để số âm không gây hiểu lầm. */}
          {[min, 0, max].filter((v, i, arr) => arr.indexOf(v) === i)
            .map((tick) => (
              <g key={tick}>
                <line x1={plotLeft} x2={plotRight} y1={y(tick)} y2={y(tick)}
                  stroke="currentColor" strokeOpacity={tick === 0 ? 0.55 : 0.18} />
                <text x={plotLeft - 6} y={y(tick) + 4} textAnchor="end"
                  fontSize={11} fill="currentColor">{tick}</text>
              </g>
            ))}
          {c.chartType === 'line' ? (<>
            <polyline
              fill="none" stroke={DS_TOKENS.color.primary} strokeWidth={2}
              points={points.map((point, i) => `${xCenter(i)},${y(point.value)}`)
                .join(' ')}
            />
            {points.map((point, i) => (
              <circle key={i} cx={xCenter(i)} cy={y(point.value)} r={4}
                fill={DS_TOKENS.color.primary}>
                <title>{`${point.label}: ${point.value}`}</title>
              </circle>
            ))}
          </>) : points.map((point, i) => {
            const barWidth = Math.max(4, Math.min(72, slot - 10));
            const top = y(Math.max(0, point.value));
            const bottom = y(Math.min(0, point.value));
            return (
              <rect
                key={i}
                x={xCenter(i) - barWidth / 2}
                width={barWidth}
                y={top} height={Math.max(1, bottom - top)} fill={DS_TOKENS.color.primary}
              >
                <title>{`${point.label}: ${point.value}`}</title>
              </rect>
            );
          })}
          {points.map((point, i) => (
            <text key={`label-${i}`} x={xCenter(i)} y={height - 24}
              textAnchor="middle" fontSize={12} fill="currentColor">
              <title>{`${point.label}: ${point.value}`}</title>
              {truncate(point.label)}
            </text>
          ))}
          {points.map((point, i) => (
            <text key={`value-${i}`} x={xCenter(i)} y={height - 8}
              textAnchor="middle" fontSize={11} fill="currentColor">
              {point.value}
            </text>
          ))}
        </svg>
      )}
    </Card>
    </AntdLocale>
  );
}

/** Page datatable: ProTable + backend pagination/filter/sort + export + polling. */
export function AntdPageView(props: {
  identity: Identity; page: PageSchema; locale: Locale; handlers?: FormHandlers;
  componentId?: string; scopeId?: string; keyword?: string;
}) {
  const blocks = effectiveBlocks(props.page);
  const isBlockPage = !props.componentId
    && (blocks.length > 1 || blocks[0]?.type !== 'datatable');
  if (isBlockPage) {
    return <AntdPageBlocksView {...props} blocks={blocks} />;
  }
  const { page, locale, identity } = props;
  const actionRef = useRef<ActionType>(null);
  const [keyword, setKeyword] = useState('');
  const keywordRef = useRef('');
  const sorts = pageSortsParam(page.sorts);

  useEffect(() => {
    const polling = clampPollingSeconds(page.pollingSeconds);
    if (!polling) return undefined;
    const timer = window.setInterval(
      () => actionRef.current?.reload(), polling * 1000);
    return () => window.clearInterval(timer);
  }, [page.pollingSeconds]);

  const exportCsv = async () => {
    try {
      const url = pageExportCsvUrl(page.key) + (sorts ? `?sorts=${sorts}` : '');
      const response = await fetchWithTimeout(url, { headers: identityHeaders(identity) });
      if (!response.ok) throw new Error('load failed');
      const blob = await response.blob();
      const objectUrl = URL.createObjectURL(blob);
      const anchor = document.createElement('a');
      anchor.href = objectUrl;
      anchor.download = `${page.key}.csv`;
      anchor.click();
      URL.revokeObjectURL(objectUrl);
    } catch (e) {
      props.handlers?.onApiError?.(displayError(e));
    }
  };

  return (
    <AntdLocale locale={locale}>
    <ProTable<Row>
      key={page.key}
      actionRef={actionRef}
      headerTitle={resolveLabel(page.name, locale)}
      rowKey={(row) => rowKeyOf(row, 0)}
      columns={proColumns(page.columns, locale)}
      search={false}
      options={{ reload: true, density: false, setting: false }}
      scroll={{ x: 'max-content' }}
      pagination={{ pageSize: 5, showSizeChanger: true, responsive: true }}
      toolBarRender={() => [
        <Input.Search
          key="keyword"
          placeholder={tr('form.search')}
          className="datatable-toolbar-search"
          style={{ width: 220 }}
          onSearch={(value) => {
            keywordRef.current = value;
            setKeyword(value);
            actionRef.current?.reload(true);
          }}
        />,
        ...(page.exportCsv ? [
          <Button key="export" onClick={() => void exportCsv()}>
            {tr('common.exportCSV')}
          </Button>,
        ] : []),
      ]}
      request={async (params, sort) => {
        const orderBy = Object.keys(sort ?? {})[0] ?? '';
        const orderDir = orderBy
          ? (sort[orderBy] === 'descend' ? 'desc' : 'asc') : 'asc';
        const query = new URLSearchParams({
          ...(props.componentId ? { componentId: props.componentId } : {}),
          page: String(params.current ?? 1),
          perPage: String(params.pageSize ?? 5),
          orderBy, orderDir,
          keyword: props.keyword ?? keywordRef.current ?? keyword,
          ...(sorts ? { sorts } : {}),
        });
        try {
          const payload = await requestJson<unknown>(
            identity, `${pageDataUrl(page.key)}?${query.toString()}`);
          const result = rowsFromPayload(payload);
          return { data: result.rows, success: true, total: result.total };
        } catch (e) {
          props.handlers?.onApiError?.(displayError(e));
          return { data: [], success: false, total: 0 };
        }
      }}
    />
    </AntdLocale>
  );
}

/** Instructions (description) dưới component display theo contract
 *  FieldWrapper; accessibilityText kèm theo cho screen reader.
 *  Display không qua Field/Form.Item nên không double label. */
export function DisplayDescription(props: {
  component: FormComponent; locale: Locale;
}) {
  const resolved = resolveFieldWrapper(props.component, props.locale);
  if (!resolved.instructions && !resolved.accessibilityText) return null;
  return (
    <Typography.Paragraph type="secondary" style={{ margin: '4px 0 0' }}>
      {resolved.instructions}
      {resolved.accessibilityText ? (
        <span className="sr-only">
          {resolved.instructions ? ' ' : ''}
          {resolved.accessibilityText}
        </span>
      ) : null}
    </Typography.Paragraph>
  );
}

/** Cột bảng: dùng columns cấu hình; trống thì suy từ khóa của dòng đầu. */
function derivedColumns(
  columns: PageColumn[] | undefined, rows: Row[],
): PageColumn[] {
  if (columns && columns.length > 0) return columns;
  const keys = rows.length > 0
    ? Object.keys(rows[0])
      .filter((key) => !/(^id$|Id$|_id$|definitionKey$)/.test(key))
      .slice(0, 8)
    : [];
  return keys.map((name) => ({ name, label: name }));
}

/** Rows từ datasource chuẩn hóa (static/masterData/serviceRegistry/
 *  dataObject) qua các endpoint datasource hiện có. */
async function fetchDatasourceRows(
  identity: Identity, ds: Datasource | undefined, locale: Locale,
): Promise<{ rows: Row[]; total: number }> {
  if (!ds || !isDatasourceComplete(ds)) return { rows: [], total: 0 };
  if (ds.type === 'static') {
    const rows = ds.options.map((o) => ({
      label: resolveLabel(o.label, locale), value: o.value,
    }));
    return { rows, total: rows.length };
  }
  if (ds.type === 'registry') {
    const result = await queryDataSource(identity, ds.sourceId, {
      fields: ds.fields?.length ? ds.fields : undefined,
      page: { offset: 0, limit: 200 },
      parameters: ds.parameters,
    });
    return { rows: result.rows as Row[], total: result.total };
  }
  const url = ds.type === 'masterData'
    ? masterDataDatasourceUrl(ds.collectionKey)
    : ds.type === 'serviceRegistry'
      ? SERVICE_REGISTRY_DATASOURCE_URL
      : DATA_OBJECT_DATASOURCE_URL;
  const payload = await requestJson<unknown>(identity, url,
    ds.type === 'masterData' ? {} : { method: 'POST', body: JSON.stringify(ds) });
  return rowsFromPayload(payload);
}

/** list: ưu tiên mảng trong variable, rồi datasource, cuối cùng items tĩnh. */
export function ListView(props: {
  identity: Identity; component: FormComponent; locale: Locale;
  values: Record<string, unknown>;
}) {
  const c = props.component;
  const ds = effectiveDatasource(c);
  const { rows, error, loading, reload, loadedAt, stale } = useRows(
    () => fetchDatasourceRows(props.identity, ds, props.locale),
    [props.identity, props.locale, JSON.stringify(c.datasource ?? {})]);
  const variableValue = c.variable ? props.values[c.variable] : undefined;
  const fromVariable = Array.isArray(variableValue)
    ? variableValue.map((item) => (isRecord(item)
      ? formatCell(item.label ?? item.name ?? item.value ?? item.id)
      : formatCell(item)))
    : null;
  const entries = fromVariable && fromVariable.length > 0
    ? fromVariable
    : ds
      ? rows.map((row) => formatCell(row.label ?? row.name ?? row.value))
      : (c.items ?? []).map((item) => resolveLabel(item, props.locale));
  const [keyword, setKeyword] = useState('');
  const max = clampMaxRows(c.maxRows, entries.length || 200);
  const filtered = (keyword
    ? entries.filter((entry) => entry.toLowerCase()
      .includes(keyword.toLowerCase()))
    : entries).slice(0, max);
  return (
    <AntdLocale locale={props.locale}>
      <Space orientation="vertical" style={{ width: '100%' }}>
        <Input.Search
          placeholder={tr('form.search')} allowClear
          style={{ maxWidth: 280 }}
          onSearch={setKeyword}
          onChange={(event) => {
            if (!event.target.value) setKeyword('');
          }}
        />
        <List
          size="small" bordered
          header={resolveLabel(c.label, props.locale) || undefined}
          loading={Boolean(ds) && loading}
          dataSource={filtered}
          pagination={filtered.length > 10 ? {
            pageSize: 10,
            showTotal: (count) => tr('form.total', [count]),
          } : false}
          locale={{
            emptyText: tr('form.noData'),
          }}
          renderItem={(entry) => <List.Item>{entry}</List.Item>}
        />
        {entries.length > filtered.length ? (
          <Typography.Text type="secondary">
            {tr('form.total', [entries.length])}
          </Typography.Text>
        ) : null}
      </Space>
      {stale ? (
        <StaleStamp loadedAt={loadedAt} error={error} onRetry={reload} />
      ) : error && ds ? (
        <RowsError error={error} onRetry={reload} />
      ) : null}
      <DisplayDescription component={c} locale={props.locale} />
    </AntdLocale>
  );
}

/** serviceModelTable: bảng từ items của datasource service registry
 *  (datasource khác cũng chạy qua cùng cơ chế rows). */
export function ServiceModelTableView(props: {
  identity: Identity; component: FormComponent; locale: Locale;
}) {
  const c = props.component;
  const ds = effectiveDatasource(c);
  const [keyword, setKeyword] = useState('');
  const { rows, total, error, loading, reload, loadedAt, stale } =
    useRows(
    () => fetchDatasourceRows(props.identity, ds, props.locale),
    [props.identity, props.locale, JSON.stringify(c.datasource ?? {}),
      c.serviceKey, c.operationKey]);
  const max = clampMaxRows(c.maxRows, rows.length || 200);
  const filtered = keyword
    ? rows.filter((row) => Object.values(row).some(
      (value) => formatCell(value).toLowerCase()
        .includes(keyword.toLowerCase())))
    : rows;
  const shown = filtered.slice(0, max);
  const notConfigured = !ds || !isDatasourceComplete(ds);
  return (
    <AntdLocale locale={props.locale}>
      <Card size="small" title={resolveLabel(c.label, props.locale)}>
        {notConfigured ? (
          <Alert type="warning" showIcon
            message={tr('form.thisButtonIsNotFullyConfigured')} />
        ) : error && rows.length === 0
          ? <RowsError error={error} onRetry={reload} /> : (
          <Space orientation="vertical" style={{ width: '100%' }}>
            {stale ? (
              <StaleStamp loadedAt={loadedAt} error={error}
                onRetry={reload} />
            ) : null}
            <Input.Search
              placeholder={tr('form.search')} allowClear
              style={{ maxWidth: 280 }}
              onSearch={setKeyword}
              onChange={(event) => {
                if (!event.target.value) setKeyword('');
              }}
            />
            <ProTable<Row>
              rowKey={tableRowKey(shown)}
              columns={proColumns(derivedColumns(c.columns, rows), props.locale)}
              dataSource={shown} loading={loading}
              search={false} options={false}
              pagination={{
                pageSize: 5, total: shown.length,
                showTotal: (count) => tr('form.total', [count]),
              }}
              scroll={{ x: 'max-content' }}
              locale={{
                emptyText: tr('form.noData'),
              }}
            />
            {filtered.length > shown.length || total > rows.length ? (
              <Typography.Text type="secondary">
                {tr('form.total', [Math.max(total, filtered.length)])}
              </Typography.Text>
            ) : null}
          </Space>
        )}
        <DisplayDescription component={c} locale={props.locale} />
      </Card>
    </AntdLocale>
  );
}

/** File refs từ fileIds tĩnh + variable (giữ tên file nếu variable có). */
function fileRefsOf(
  c: FormComponent, values: Record<string, unknown>,
): FileRef[] {
  const refs = new Map<string, FileRef>();
  for (const id of c.fileIds ?? []) {
    if (id && !refs.has(id)) refs.set(id, { fileId: id });
  }
  if (c.variable) {
    const raw = values[c.variable];
    for (const item of Array.isArray(raw) ? raw : [raw]) {
      const ref = toFileRef(item);
      if (ref) refs.set(ref.fileId, { ...refs.get(ref.fileId), ...ref });
    }
  }
  return [...refs.values()];
}

/** attachmentList: danh sách file đính kèm, tải xuống qua fetch để gắn
 *  identity header (như downloadFile của Work). */
export function AttachmentListView(props: {
  identity: Identity; component: FormComponent; locale: Locale;
  values: Record<string, unknown>;
}) {
  const c = props.component;
  const [error, setError] = useState('');
  const [keyword, setKeyword] = useState('');
  const refs = fileRefsOf(c, props.values);
  const filtered = keyword
    ? refs.filter((ref, index) => fileDisplayName(ref.name, index)
      .toLowerCase().includes(keyword.toLowerCase()))
    : refs;
  return (
    <AntdLocale locale={props.locale}>
      <Card size="small" title={resolveLabel(c.label, props.locale)}>
        {error ? <Alert type="error" message={error} /> : null}
        {refs.length === 0 ? (
          <Empty description={tr('form.noAttachments')} />
        ) : (
          <Space orientation="vertical" style={{ width: '100%' }}>
            <Input.Search
              placeholder={tr('form.search')} allowClear
              style={{ maxWidth: 280 }}
              onSearch={setKeyword}
              onChange={(event) => {
                if (!event.target.value) setKeyword('');
              }}
            />
            <List
              size="small"
              dataSource={filtered}
              pagination={filtered.length > 10 ? {
                pageSize: 10,
                showTotal: (count) => tr('form.total', [count]),
              } : false}
              locale={{ emptyText: tr('form.noAttachments') }}
              renderItem={(ref, index) => (
                <List.Item
                  actions={[
                    <Button
                      key="download" size="small" type="link"
                      disabled={isDisabled(c, props.values)}
                      onClick={() => {
                        setError('');
                        downloadFile(props.identity, ref)
                          .catch((e) => setError(displayError(e)));
                      }}
                    >
                      {tr('common.download')}
                    </Button>,
                  ]}
                >
                  <List.Item.Meta
                    title={fileDisplayName(ref.name, index)}
                    description={[
                      ref.contentType,
                      typeof ref.size === 'number'
                        ? formatBytes(ref.size) : undefined,
                    ].filter(Boolean).join(' · ') || undefined}
                  />
                </List.Item>
              )}
            />
          </Space>
        )}
        <DisplayDescription component={c} locale={props.locale} />
      </Card>
    </AntdLocale>
  );
}

function GalleryImage(props: {
  identity: Identity; fileId: string; height?: number; alt: string;
  fit?: 'cover' | 'contain'; previewable?: boolean;
}) {
  const { blobUrl, error } = useBlobUrl(
    props.identity, fileDownloadUrl(props.fileId));
  if (error) return <Alert type="error" message={neutralLoadError()} />;
  if (!blobUrl) return <CenteredSpin />;
  return (
    <Image
      src={blobUrl} alt={props.alt} preview={props.previewable !== false}
      height={clampHeight(props.height, 160)}
      style={{ objectFit: props.fit ?? 'cover' }}
    />
  );
}

/** imageGallery: ảnh từ fileIds/variable (blob kèm identity header)
 *  và URL tĩnh src/srcs/items (http(s)/data:image/tương đối nội bộ);
 *  xem lớn bằng Image preview group, có pager khi nhiều ảnh. */
export function ImageGalleryView(props: {
  identity: Identity; component: FormComponent; locale: Locale;
  values: Record<string, unknown>;
}) {
  const c = props.component;
  const [page, setPage] = useState(1);
  const refs = fileRefsOf(c, props.values);
  const urls = [
    ...(c.src ? [c.src] : []),
    ...(c.srcs ?? []),
    ...(c.items ?? []).map((item) => resolveLabel(item, props.locale)),
  ].map((url) => safeImageSrc(url)).filter((url): url is string => Boolean(url));
  const entries: ({ kind: 'ref'; ref: FileRef } | { kind: 'url'; url: string })[] = [
    ...refs.map((ref) => ({ kind: 'ref' as const, ref })),
    ...urls.map((url) => ({ kind: 'url' as const, url })),
  ];
  const pageSize = 12;
  const paged = entries.slice((page - 1) * pageSize, page * pageSize);
  const alt = resolveLabel(c.label, props.locale) || tr('form.noImages');
  return (
    <AntdLocale locale={props.locale}>
      <Card size="small" title={resolveLabel(c.label, props.locale)}>
        {entries.length === 0 ? (
          <Empty description={tr('form.noImages')} />
        ) : (
          <Space orientation="vertical" style={{ width: '100%' }}>
            {(() => {
              const img = imageConfig(c);
              const thumbs = (
                <Space wrap>
                  {paged.map((entry, index) => (entry.kind === 'ref' ? (
                    <GalleryImage
                      key={entry.ref.fileId} identity={props.identity}
                      fileId={entry.ref.fileId} height={c.height}
                      alt={fileDisplayName(entry.ref.name, index)}
                      fit={img.fit} previewable={img.previewable}
                    />
                  ) : (
                    <Image
                      key={`${entry.url}-${index}`} src={entry.url} alt={alt}
                      preview={img.previewable}
                      height={clampHeight(c.height, 160)}
                      style={{ objectFit: img.fit }}
                    />
                  )))}
                </Space>
              );
              return img.previewable
                ? <Image.PreviewGroup>{thumbs}</Image.PreviewGroup>
                : thumbs;
            })()}
            {entries.length > pageSize ? (
              <Pagination
                current={page} pageSize={pageSize} total={entries.length}
                showTotal={(count) => tr('form.total', [count])}
                onChange={setPage}
              />
            ) : null}
          </Space>
        )}
        <DisplayDescription component={c} locale={props.locale} />
      </Card>
    </AntdLocale>
  );
}

// ---------- Page blocks (layout nhiều block, lưới 12 cột) ----------

function useBlockRows(
  identity: Identity, pageKey: string, block: PageBlock, keyword: string,
  enabled = true,
) {
  const [rows, setRows] = useState<Row[]>([]);
  const [error, setError] = useState('');
  const [loading, setLoading] = useState(enabled);
  const load = useCallback(async () => {
    try {
      const query = new URLSearchParams({
        componentId: block.id, page: '1', perPage: '200',
        ...(keyword ? { keyword } : {}),
      });
      const payload = await requestJson<unknown>(
        identity, `${pageDataUrl(pageKey)}?${query.toString()}`);
      setRows(rowsFromPayload(payload).rows);
      setError('');
    } catch (e) {
      setError(displayError(e));
    } finally {
      setLoading(false);
    }
  }, [identity, pageKey, block.id, keyword]);
  useEffect(() => { if (enabled) void load(); }, [load, enabled]);
  useEffect(() => {
    const polling = clampPollingSeconds(block.pollingSeconds);
    if (!enabled || !polling) return undefined;
    const timer = window.setInterval(() => void load(), polling * 1000);
    return () => window.clearInterval(timer);
  }, [block.pollingSeconds, load, enabled]);
  return { rows, error, loading };
}

/** L21: KPI/chart block legacy lấy aggregate từ server
 *  (aggregate=true, tính trên toàn bộ hàng đã lọc) thay vì cộng
 *  client trên perPage=200 hàng đầu — quá 200 hàng là lệch số. */
function useBlockAggregate(
  identity: Identity, pageKey: string, block: PageBlock, keyword: string,
  enabled = true,
) {
  const [value, setValue] = useState<number | undefined>(undefined);
  const [points, setPoints] = useState<
    { label: string; value: number }[] | undefined>(undefined);
  const [error, setError] = useState('');
  const [loading, setLoading] = useState(enabled);
  const load = useCallback(async () => {
    try {
      const query = new URLSearchParams({
        componentId: block.id, aggregate: 'true',
        ...(keyword ? { keyword } : {}),
      });
      const payload = await requestJson<Record<string, unknown>>(
        identity, `${pageDataUrl(pageKey)}?${query.toString()}`);
      setValue(typeof payload.value === 'number' ? payload.value : 0);
      setPoints(Array.isArray(payload.points)
        ? payload.points as { label: string; value: number }[]
        : []);
      setError('');
    } catch (e) {
      setError(displayError(e));
    } finally {
      setLoading(false);
    }
  }, [identity, pageKey, block.id, keyword]);
  useEffect(() => { if (enabled) void load(); }, [load, enabled]);
  useEffect(() => {
    const polling = clampPollingSeconds(block.pollingSeconds);
    if (!enabled || !polling) return undefined;
    const timer = window.setInterval(() => void load(), polling * 1000);
    return () => window.clearInterval(timer);
  }, [block.pollingSeconds, load, enabled]);
  return { value, points, error, loading };
}

function BlockChart(props: {
  block: PageBlock; rows: Row[];
  points?: { label: string; value: number }[];
}) {
  const points = props.points
    ?? chartPoints(props.rows, props.block.labelField, props.block.valueField);
  const max = Math.max(0, ...points.map((point) => point.value));
  const min = Math.min(0, ...points.map((point) => point.value));
  const range = max - min || 1;
  if (points.length === 0) {
    return <Empty image={Empty.PRESENTED_IMAGE_SIMPLE}
      description={tr('form.noChartData')} />;
  }
  if (props.block.chartType === 'pie') {
    const total = points.reduce((a, point) => a + point.value, 0) || 1;
    let acc = 0;
    const colors = DS_TOKENS.chart;
    const slices = points.map((point, index) => {
      const start = (acc / total) * 360;
      acc += point.value;
      const end = (acc / total) * 360;
      return `${colors[index % colors.length]} ${start}deg ${end}deg`;
    });
    return (
      <Space align="center" size={16}>
        <div aria-label={tr('form.pieChart')} style={{
          width: 140, height: 140, borderRadius: '50%',
          background: `conic-gradient(${slices.join(',')})`,
        }} />
        <div>{points.map((point) => (
          <div key={point.label}>{point.label}: {point.value}</div>))}</div>
      </Space>
    );
  }
  if (props.block.chartType === 'line') {
    const width = 520; const height = 180;
    const coords = points.map((point, index) => [
      points.length === 1 ? width / 2 : (index / (points.length - 1)) * (width - 20) + 10,
      height - 20 - ((point.value - min) / range) * (height - 40),
    ]);
    return (
      <svg viewBox={`0 0 ${width} ${height}`} style={{ width: '100%' }} role="img"
        aria-label={tr('form.lineChart')}>
        <polyline fill="none" stroke={DS_TOKENS.color.primary} strokeWidth="2"
          points={coords.map(([x, y]) => `${x},${y}`).join(' ')} />
        {coords.map(([x, y], index) => (
          <g key={points[index].label}>
            <circle cx={x} cy={y} r="4" fill={DS_TOKENS.color.primary} />
            <text x={x} y={height - 4} textAnchor="middle" fontSize="11"
              fill="currentColor">{points[index].label}</text>
          </g>
        ))}
      </svg>
    );
  }
  return (
    <div>
      {points.map((point) => (
        <div key={point.label} style={{
          display: 'flex', alignItems: 'center', gap: 8, marginBottom: 6,
        }}>
          <span title={point.label} style={{
            width: 140, overflow: 'hidden', textOverflow: 'ellipsis',
            whiteSpace: 'nowrap',
          }}>
            {point.label}</span>
          <div style={{
            height: 18, borderRadius: 4, background: DS_TOKENS.color.primary,
            width: `${Math.max(2, ((point.value - min) / range) * 60)}%`,
          }} />
          <strong>{point.value}</strong>
        </div>
      ))}
    </div>
  );
}

function PageBlockView(props: {
  identity: Identity; page: PageSchema; block: PageBlock; locale: Locale;
  handlers?: FormHandlers; keyword: string; onKeyword: (value: string) => void;
  scopeId?: string;
}) {
  const { block, locale } = props;
  const needsAggregate = ['chart', 'kpi'].includes(block.type);
  const needsRows = block.type === 'list';
  const { rows, error: rowsError, loading: rowsLoading } = useBlockRows(
    props.identity, props.page.key, block, needsRows ? props.keyword : '', needsRows);
  const aggregate = useBlockAggregate(
    props.identity, props.page.key, block,
    needsAggregate ? props.keyword : '', needsAggregate);
  const error = needsAggregate ? aggregate.error : rowsError;
  const blockLoading = needsAggregate ? aggregate.loading : rowsLoading;
  const title = resolveLabel(block.label, locale);
  let body: React.ReactNode;
  switch (block.type) {
    case 'heading':
      body = <Heading level={3} size="lg">{title}</Heading>;
      break;
    case 'text':
      body = <Typography.Paragraph style={{ margin: 0 }}>
        {resolveLabel(block.text ?? block.label, locale)}</Typography.Paragraph>;
      break;
    case 'filterBar':
      body = (
        <Input.Search
          placeholder={tr('form.filterPage')}
          allowClear
          onSearch={props.onKeyword}
          onChange={(event) => {
            if (!event.target.value) props.onKeyword('');
          }}
        />
      );
      break;
    case 'kpi':
      body = blockLoading ? (
        <Skeleton active paragraph={{ rows: 1 }} title={false} />
      ) : (
        <Statistic
          title={title}
          value={aggregate.value ?? 0}
          precision={block.aggregate === 'avg' ? 2 : 0}
        />
      );
      break;
    case 'chart':
      body = blockLoading ? (
        <Skeleton active paragraph={{ rows: 1 }} title={false} />
      ) : (
        <BlockChart block={block} rows={[]} points={aggregate.points ?? []} />
      );
      break;
    case 'list':
      body = (
        <List
          size="small"
          dataSource={rows.slice(0, 10)}
          locale={{ emptyText: tr('common.noData') }}
          renderItem={(row) => (
            <List.Item>
              {(block.columns?.length ? block.columns : [{ name: 'name', label: tr('common.name60f6') }])
                .map((column) => formatCell(row[column.name]))
                .filter(Boolean).join(' · ')}
            </List.Item>
          )}
        />
      );
      break;
    case 'detail':
      body = (
        <ScopeDetailView
          identity={props.identity}
          locale={locale}
          scopeId={props.scopeId}
          component={{
            id: block.id, type: 'scopeDetail', label: block.label,
            scopeType: props.page.scopeType === 'case'
              || props.page.scopeType === 'process'
              ? props.page.scopeType : undefined,
            scopeFormKey: props.page.scopeFormKey,
            columns: block.columns,
          }}
        />
      );
      break;
    case 'datatable':
    default:
      body = (
        <AntdPageView
          identity={props.identity}
          locale={locale}
          handlers={props.handlers}
          componentId={block.id}
          keyword={props.keyword}
          page={{
            ...props.page,
            name: block.label,
            datasource: block.datasource ?? props.page.datasource,
            columns: block.columns?.length ? block.columns : props.page.columns,
            filterField: block.filterField ?? props.page.filterField,
            exportCsv: block.exportCsv,
            sorts: block.sorts,
            pollingSeconds: block.pollingSeconds,
            blocks: undefined,
          }}
        />
      );
  }
  return (
    <Card
      size="small"
      title={block.type === 'heading' || block.type === 'kpi' ? undefined : title}
      data-testid={`page-block-${block.id}`}
      style={{ height: '100%' }}
    >
      {error && <Alert type="error" showIcon message={error} style={{ marginBottom: 8 }} />}
      {body}
    </Card>
  );
}

export function AntdPageBlocksView(props: {
  identity: Identity; page: PageSchema; locale: Locale; handlers?: FormHandlers;
  blocks: PageBlock[]; scopeId?: string;
}) {
  const [keyword, setKeyword] = useState('');
  return (
    <AntdLocale locale={props.locale}>
      <AntRow gutter={[12, 12]}>
        {props.blocks.map((block) => (
          <Col
            key={block.id}
            xs={24}
            md={Math.min(24, (block.span ?? 12) * 2)}
            lg={(block.span ?? 12) * 2}
            offset={(block.offset ?? 0) * 2}
          >
            <PageBlockView
              identity={props.identity}
              page={props.page}
              block={block}
              locale={props.locale}
              handlers={props.handlers}
              keyword={keyword}
              onKeyword={setKeyword}
              scopeId={props.scopeId}
            />
          </Col>
        ))}
      </AntRow>
    </AntdLocale>
  );
}

// ---------- Page hợp nhất: datatable/kpi/chart/list qua page data API ----------

function pageDataQuery(
  component: FormComponent, parameters: Record<string, string>,
  extra: Record<string, string> = {},
): string {
  const query = new URLSearchParams({
    componentId: component.id, ...extra,
  });
  for (const [key, value] of Object.entries(parameters)) {
    query.set(`p_${key}`, value);
  }
  const sorts = pageSortsParam(component.sorts);
  if (sorts) query.set('sorts', sorts);
  return query.toString();
}

export function UnifiedPageDataView(props: {
  identity: Identity; pageKey: string; component: FormComponent;
  /** R2: dữ liệu mẫu preview — không gọi API đọc/ghi. */
  sampleData?: boolean;
  locale: Locale; parameters: Record<string, string>; keyword?: string;
  handlers?: FormHandlers; scopeId?: string;
  onSelection?: (rows: Row[]) => void;
  /** Tăng số này để tải lại datasource (action reload/onChange). */
  reloadKey?: number;
}) {
  const c = props.component;
  const paramsKey = JSON.stringify(props.parameters);
  const actionRef = useRef<ActionType>(null);
  const [debouncedParams, setDebouncedParams] = useState(paramsKey);
  useEffect(() => {
    const timer = window.setTimeout(() => setDebouncedParams(paramsKey), 300);
    return () => window.clearTimeout(timer);
  }, [paramsKey]);
  useEffect(() => { actionRef.current?.reload(true); }, [debouncedParams, props.keyword, props.reloadKey]);
  useEffect(() => {
    const polling = clampPollingSeconds(c.pollingSeconds);
    if (!polling) return undefined;
    const timer = window.setInterval(
      () => actionRef.current?.reload(), polling * 1000);
    return () => window.clearInterval(timer);
  }, [c.pollingSeconds]);

  const [aggregate, setAggregate] = useState<{ value?: number; points?: { label: string; value: number }[] }>({});
  const [listRows, setListRows] = useState<Row[]>([]);
  const [error, setError] = useState('');
  const [loadedAt, setLoadedAt] = useState<number | null>(null);
  const [aggregateLoading, setAggregateLoading] = useState(true);
  const [pollTick, setPollTick] = useState(0);
  useEffect(() => {
    const polling = clampPollingSeconds(c.pollingSeconds);
    if (!polling || c.type === 'datatable') return undefined;
    const timer = window.setInterval(
      () => setPollTick((tick) => tick + 1), polling * 1000);
    return () => window.clearInterval(timer);
  }, [c.pollingSeconds, c.type]);
  const needsAggregate = c.type === 'kpi' || (c.type === 'chart' && Boolean(c.pageDatasource));
  useEffect(() => {
    if (props.sampleData) return undefined;
    if (!needsAggregate && c.type !== 'list') return undefined;
    let alive = true;
    const parameters = JSON.parse(debouncedParams) as Record<string, string>;
    const query = pageDataQuery(c, parameters, {
      page: '1', perPage: String(clampMaxRows(c.maxRows, 10)),
      ...(needsAggregate ? { aggregate: 'true' } : {}),
      ...(props.keyword ? { keyword: props.keyword } : {}),
    });
    setAggregateLoading(true);
    requestJson<Record<string, unknown>>(
      props.identity, `${pageDataUrl(props.pageKey)}?${query}`)
      .then((body) => {
        if (!alive) return;
        setError('');
        setLoadedAt(Date.now());
        setAggregateLoading(false);
        if (needsAggregate) {
          setAggregate({
            value: typeof body.value === 'number' ? body.value : undefined,
            points: Array.isArray(body.points)
              ? (body.points as { label: string; value: number }[]) : undefined,
          });
        } else {
          setListRows(rowsFromPayload(body).rows);
        }
      })
      .catch((e) => {
        if (alive) { setError(displayError(e)); setAggregateLoading(false); }
      });
    return () => { alive = false; };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [debouncedParams, props.keyword, props.identity, props.pageKey, c.id,
    props.reloadKey, pollTick]);

  if (c.type === 'scopeDetail') {
    return <ScopeDetailView {...props} />;
  }
  if (c.type === 'kpi') {
    return (
      <Card size="small" data-testid={`page-kpi-${c.id}`}>
        {!props.sampleData && error && aggregate.value === undefined
          ? <RowsError error={error}
              onRetry={() => setPollTick((tick) => tick + 1)} />
          : !props.sampleData && aggregateLoading && aggregate.value === undefined ? (
            <Skeleton active paragraph={{ rows: 1 }} title={false} />
          ) : (
            <>
              {readSurfaceStale({
                rowCount: aggregate.value === undefined ? 0 : 1,
                error, loading: aggregateLoading, loadedAt,
              }) ? (
                <StaleStamp loadedAt={loadedAt} error={error}
                  onRetry={() => setPollTick((tick) => tick + 1)} />
              ) : null}
              <Statistic title={resolveLabel(c.label, props.locale)}
                value={props.sampleData ? sampleKpiValue(c) : aggregate.value ?? 0}
                precision={c.aggregate === 'avg' ? 2 : 0} />
            </>
          )}
      </Card>
    );
  }
  if (c.type === 'chart' && c.pageDatasource) {
    const chartComponent: FormComponent = {
      ...c,
      data: props.sampleData
        ? [{ label: 'Mẫu 1', value: 12 }, { label: 'Mẫu 2', value: 19 },
          { label: 'Mẫu 3', value: 8 }]
        : (aggregate.points ?? []).map((point) => ({
          label: point.label, value: point.value,
        })),
    };
    if (!props.sampleData && error && !(aggregate.points?.length)) {
      return <RowsError error={error}
        onRetry={() => setPollTick((tick) => tick + 1)} />;
    }
    return (
      <div>
        {readSurfaceStale({
          rowCount: aggregate.points?.length ?? 0,
          error, loading: aggregateLoading, loadedAt,
        }) ? (
          <StaleStamp loadedAt={loadedAt} error={error}
            onRetry={() => setPollTick((tick) => tick + 1)} />
        ) : null}
        <ChartView component={chartComponent} locale={props.locale} />
      </div>
    );
  }
  if (c.type === 'list' && c.pageDatasource) {
    return (
      <Card size="small" title={resolveLabel(c.label, props.locale)}>
        {!props.sampleData && error && listRows.length === 0
          ? <RowsError error={error}
              onRetry={() => setPollTick((tick) => tick + 1)} /> : (
          <>
          {readSurfaceStale({
            rowCount: listRows.length,
            error, loading: aggregateLoading, loadedAt,
          }) ? (
            <StaleStamp loadedAt={loadedAt} error={error}
              onRetry={() => setPollTick((tick) => tick + 1)} />
          ) : null}
          <List size="small" dataSource={props.sampleData ? sampleRows(c) : listRows}
            loading={aggregateLoading}
            pagination={listRows.length > 10 ? {
              pageSize: 10,
              showTotal: (count) => tr('form.total', [count]),
            } : false}
            locale={{ emptyText: tr('common.noData') }}
            renderItem={(row) => (
              <List.Item>
                {(c.columns?.length ? c.columns : [{ name: 'name', label: tr('common.name60f6') }])
                  .map((column) => formatCell(row[column.name]))
                  .filter(Boolean).join(' · ')}
              </List.Item>
            )} />
          </>
        )}
      </Card>
    );
  }
  // datatable (depth: column config/favorite/cell/group/expandable/select)
  return (
    <RichDataTable
      sampleData={props.sampleData}
      identity={props.identity} pageKey={props.pageKey} component={c}
      locale={props.locale} parametersJson={debouncedParams}
      keyword={props.keyword} handlers={props.handlers}
      onSelection={props.onSelection} reloadKey={props.reloadKey}
    />
  );
}

function RichDataTable(props: {
  identity: Identity; pageKey: string; component: FormComponent;
  sampleData?: boolean;
  locale: Locale; parametersJson: string; keyword?: string;
  handlers?: FormHandlers; onSelection?: (rows: Row[]) => void;
  reloadKey?: number;
}) {
  const c = props.component;
  const locale = props.locale;
  const allColumns = c.columns ?? [];
  const users = useUserNames(props.identity,
    allColumns.some((column) => column.cellType === 'userId'));
  const [preference, setPreference] = useState<TablePreference>({});
  const [columnFilters, setColumnFilters] = useState<Record<string, string>>({});
  const [keyword, setKeyword] = useState('');
  const [sort, setSort] = useState<{ field: string; dir: 'asc' | 'desc' } | null>(null);
  const [page, setPage] = useState(1);
  const [pageSize, setPageSize] = useState(clampMaxRows(c.pageSize, 5));
  const [rows, setRows] = useState<Row[]>([]);
  const [total, setTotal] = useState(0);
  const [tableError, setTableError] = useState('');
  const [loadedAt, setLoadedAt] = useState<number | null>(null);
  const [serverGroups, setServerGroups] = useState<{ value: string; count: number }[]>([]);
  const [loading, setLoading] = useState(true);
  const [selectedKeys, setSelectedKeys] = useState<React.Key[]>([]);
  const [favName, setFavName] = useState('');
  const [reloadTick, setReloadTick] = useState(0);
  const [detail, setDetail] = useState<Row | null>(null);

  useEffect(() => {
    if (props.sampleData) return undefined;
    let alive = true;
    requestJson<TablePreference>(props.identity,
      tablePreferenceUrl(props.pageKey, c.id))
      .then((pref) => { if (alive && pref && typeof pref === 'object') setPreference(pref); })
      .catch(() => { /* preference là tùy chọn, lỗi không chặn bảng */ });
    return () => { alive = false; };
  }, [props.identity, props.pageKey, c.id]);

  const savePreference = useCallback((next: TablePreference) => {
    setPreference(next);
    if (props.sampleData) return;
    void requestJson(props.identity, tablePreferenceUrl(props.pageKey, c.id), {
      method: 'PUT', body: JSON.stringify(next),
    }).catch(() => { /* giữ state local nếu lưu lỗi */ });
  }, [props.identity, props.pageKey, c.id]);

  const effectiveKeyword = keyword || props.keyword || '';
  const filtersKey = JSON.stringify(columnFilters);
  useEffect(() => {
    if (props.sampleData) {
      const rows = sampleRows(c);
      setRows(rows); setTotal(rows.length); setTableError('');
      setLoading(false);
      return undefined;
    }
    let alive = true;
    setLoading(true);
    const parameters = JSON.parse(props.parametersJson) as Record<string, string>;
    const extra: Record<string, string> = {
      page: String(c.infiniteScroll ? 1 : page),
      perPage: String(c.infiniteScroll ? page * pageSize : pageSize),
      ...(effectiveKeyword ? { keyword: effectiveKeyword } : {}),
      ...(sort ? { orderBy: sort.field, orderDir: sort.dir } : {}),
    };
    const query = new URLSearchParams(pageDataQuery(c, parameters, extra));
    for (const [field, value] of Object.entries(
      JSON.parse(filtersKey) as Record<string, string>)) {
      if (value) query.set(`f_${field}`, value);
    }
    const queryDs = c.pageDatasource?.type === 'queryModel'
      ? c.pageDatasource : null;
    const fetchRows: Promise<Record<string, unknown>> = queryDs
      ? modelTypesApi.runQuery(props.identity, queryDs.queryKey,
        queryDs.sourceIndex ?? 'case-instances', {
          parameters: {
            ...(queryDs.parameters ?? {}), ...parameters,
            ...(effectiveKeyword ? { keyword: effectiveKeyword } : {}),
          },
          page: c.infiniteScroll ? 1 : page,
          perPage: c.infiniteScroll ? page * pageSize : pageSize,
          sorts: sort ? [{ field: sort.field, order: sort.dir }] : [],
        }) as Promise<Record<string, unknown>>
      : requestJson<Record<string, unknown>>(props.identity,
        `${pageDataUrl(props.pageKey)}?${query.toString()}`);
    fetchRows
      .then((body) => {
        if (!alive) return;
        const result = rowsFromPayload(body);
        setRows(result.rows);
        setTotal(result.total);
        setTableError('');
        setLoadedAt(Date.now());
        setServerGroups(Array.isArray(body.groups)
          ? body.groups as { value: string; count: number }[] : []);
      })
      .catch((e) => { if (alive) setTableError(displayError(e)); })
      .finally(() => { if (alive) setLoading(false); });
    return () => { alive = false; };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [props.parametersJson, effectiveKeyword, filtersKey, sort, page, pageSize,
    reloadTick, props.identity, props.pageKey, c.id, props.reloadKey]);

  useEffect(() => {
    const polling = clampPollingSeconds(c.pollingSeconds);
    if (!polling) return undefined;
    const timer = window.setInterval(
      () => setReloadTick((tick) => tick + 1), polling * 1000);
    return () => window.clearInterval(timer);
  }, [c.pollingSeconds]);

  const visibleColumns = applyColumnConfig(allColumns, preference.columns);
  const config: ColumnConfig = preference.columns
    ?? defaultColumnConfig(allColumns);
  const setConfig = (next: ColumnConfig) =>
    savePreference({ ...preference, columns: next });
  const moveColumn = (name: string, delta: number) => {
    const order = [...config.order];
    const index = order.indexOf(name);
    const target = index + delta;
    if (index < 0 || target < 0 || target >= order.length) return;
    [order[index], order[target]] = [order[target], order[index]];
    setConfig({ ...config, order });
  };

  const applyFavorite = (favorite: TableFavorite) => {
    if (favorite.columns) {
      savePreference({ ...preference, columns: favorite.columns });
    }
    setSort(favorite.sortField
      ? { field: favorite.sortField, dir: favorite.sortDir ?? 'asc' } : null);
    setKeyword(favorite.keyword ?? '');
    setColumnFilters(favorite.columnFilters ?? {});
    setPage(1);
  };
  const saveFavorite = () => {
    const name = favName.trim();
    if (!name) return;
    const favorite: TableFavorite = {
      name, columns: config,
      sortField: sort?.field, sortDir: sort?.dir,
      keyword: effectiveKeyword || undefined,
      columnFilters,
    };
    savePreference({
      ...preference,
      favorites: [...(preference.favorites ?? [])
        .filter((f) => f.name !== name), favorite],
    });
    setFavName('');
  };

  const exportCsv = async () => {
    try {
      const parameters = JSON.parse(props.parametersJson) as Record<string, string>;
      const query = new URLSearchParams(pageDataQuery(c, parameters,
        effectiveKeyword ? { keyword: effectiveKeyword } : {}));
      for (const [field, value] of Object.entries(columnFilters)) {
        if (value) query.set(`f_${field}`, value);
      }
      const response = await fetchWithTimeout(
        `${pageExportCsvUrl(props.pageKey)}?${query.toString()}`,
        { headers: identityHeaders(props.identity) });
      if (!response.ok) throw new Error('load failed');
      const blob = await response.blob();
      const objectUrl = URL.createObjectURL(blob);
      const anchor = document.createElement('a');
      anchor.href = objectUrl;
      anchor.download = `${props.pageKey}.csv`;
      anchor.click();
      URL.revokeObjectURL(objectUrl);
    } catch (e) {
      props.handlers?.onApiError?.(displayError(e));
    }
  };

  const displayRows: Row[] = c.groupBy
    ? groupRows(rows, c.groupBy, c.groupLabels, serverGroups)
      .flatMap((group) => [
        { __groupHeader: true, __groupLabel: group.label,
          __groupTotal: group.total ?? group.rows.length,
          id: `__group-${group.value}` },
        ...group.rows,
      ])
    : rows;
  const selectable = c.selectable && c.selectable !== 'none';

  const columnConfigPanel = (
    <div style={{ width: 'min(260px, calc(100vw - 32px))' }} data-testid={`column-config-${c.id}`}>
      {config.order.map((name) => {
        const column = allColumns.find((col) => col.name === name);
        if (!column) return null;
        return (
          <div key={name} style={{
            display: 'flex', alignItems: 'center', gap: 6, padding: '2px 0',
          }}>
            <Checkbox
              aria-label={tr('form.showColumn', [name])}
              checked={config.visible.includes(name)}
              onChange={(event) => setConfig({
                ...config,
                visible: event.target.checked
                  ? [...config.visible, name]
                  : config.visible.filter((n) => n !== name),
              })}
            />
            <span style={{ flex: 1 }}>{resolveLabel(column.label, locale)}</span>
            <Button size="small" type="text" aria-label={tr('form.columnUp', [name])}
              icon={<ArrowUpOutlined />} onClick={() => moveColumn(name, -1)} />
            <Button size="small" type="text" aria-label={tr('form.columnDown', [name])}
              icon={<ArrowDownOutlined />} onClick={() => moveColumn(name, 1)} />
          </div>
        );
      })}
      <Button size="small" style={{ marginTop: 8 }} onClick={() => {
        savePreference({ ...preference, columns: undefined });
      }}>{tr('form.reset')}</Button>
    </div>
  );

  const favoritePanel = (
    <div style={{ width: 'min(260px, calc(100vw - 32px))' }} data-testid={`table-favorites-${c.id}`}>
      {(preference.favorites ?? []).map((favorite) => (
        <div key={favorite.name} style={{
          display: 'flex', alignItems: 'center', gap: 6, padding: '2px 0',
        }}>
          <Button size="small" type="link" style={{ flex: 1, textAlign: 'left' }}
            onClick={() => applyFavorite(favorite)}>{favorite.name}</Button>
          <Button size="small" type="text" danger
            aria-label={tr('form.deleteFavorite', [favorite.name])}
            icon={<DeleteOutlined />}
            onClick={() => savePreference({
              ...preference,
              favorites: (preference.favorites ?? [])
                .filter((f) => f.name !== favorite.name),
            })} />
        </div>
      ))}
      <Space.Compact style={{ width: '100%', marginTop: 8 }}>
        <Input aria-label={tr('form.favoriteName')} placeholder={tr('form.viewName')}
          value={favName} onChange={(e) => setFavName(e.target.value)} />
        <Button onClick={saveFavorite}>{tr('common.save')}</Button>
      </Space.Compact>
    </div>
  );

  return (
    <AntdLocale locale={locale}>
      {tableError && rows.length === 0 ? (
        <RowsError error={tableError}
          onRetry={() => setReloadTick((tick) => tick + 1)} />
      ) : readSurfaceStale({
        rowCount: rows.length, error: tableError, loading, loadedAt,
      }) ? (
        <StaleStamp loadedAt={loadedAt} error={tableError}
          onRetry={() => setReloadTick((tick) => tick + 1)} />
      ) : null}
      <ProTable<Row>
        headerTitle={resolveLabel(c.label, locale)}
        rowKey={tableRowKey(displayRows)}
        columns={proColumns(visibleColumns, locale, {
          users, rules: c.conditionalRules, columnFilters,
          onColumnFilter: (field, value) => {
            setColumnFilters((prev) => ({ ...prev, [field]: value }));
            setPage(1);
          },
        })}
        dataSource={displayRows}
        loading={loading}
        search={false}
        options={false}
        scroll={{ x: 'max-content' }}
        locale={{
          emptyText: c.noDataMessage
            ? resolveLabel(c.noDataMessage, locale)
            : tr('common.noData'),
        }}
        pagination={c.infiniteScroll ? false : {
          current: page, pageSize, total,
          showSizeChanger: true,
          pageSizeOptions: (c.pageSizeOptions ?? [5, 10, 20, 50]).map(String),
          responsive: true,
          showTotal: c.showTotal
            ? (count) => tr('form.total', [count])
            : undefined,
          onChange: (next, size) => { setPage(next); setPageSize(size); },
        }}
        onChange={(_pagination, _filters, sorter) => {
          const single = Array.isArray(sorter) ? sorter[0] : sorter;
          if (single?.field && single.order) {
            setSort({
              field: String(single.field),
              dir: single.order === 'descend' ? 'desc' : 'asc',
            });
          } else {
            setSort(null);
          }
        }}
        rowSelection={selectable ? {
          type: c.selectable === 'single' ? 'radio' : 'checkbox',
          selectedRowKeys: selectedKeys,
          getCheckboxProps: (row) => ({ disabled: Boolean(row.__groupHeader) }),
          onChange: (keys, selectedRows) => {
            setSelectedKeys(keys);
            props.onSelection?.(selectedRows.filter((r) => !r.__groupHeader));
          },
        } : undefined}
        expandable={c.expandableFields?.length ? {
          rowExpandable: (row) => !row.__groupHeader
            && expandableVisible(c.expandableWhen, row),
          expandedRowRender: (row) => (
            <Descriptions size="small" column={2} bordered
              items={(c.expandableFields ?? []).map((field) => ({
                key: field,
                label: resolveLabel(
                  allColumns.find((col) => col.name === field)?.label ?? field,
                  locale),
                children: formatCell(rowField(row, field)),
              }))} />
          ),
        } : undefined}
        onRow={(row) => {
          const style = conditionalStyle(c.conditionalRules, row);
          const clickable = Boolean(c.rowClickScopeType) && !row.__groupHeader;
          return {
            style: row.__groupHeader
              ? { background: 'var(--ds-surface-2)', fontWeight: 600 }
              : { color: style.color, background: style.background,
                  cursor: clickable ? 'pointer' : undefined },
            onClick: clickable ? (event) => {
              if ((event.target as HTMLElement).closest(
                'button, a, input, .ant-checkbox, .ant-radio')) return;
              setDetail(row);
            } : undefined,
          };
        }}
        toolBarRender={() => [
          <Input.Search
            key="keyword" aria-label={tr('form.searchInTable')}
            placeholder={tr('form.search')}
            className="datatable-toolbar-search"
            style={{ width: 200 }} allowClear
            value={keyword}
            onChange={(e) => setKeyword(e.target.value)}
            onSearch={() => setPage(1)}
          />,
          ...(c.showTotal ? [
            <Typography.Text key="total" type="secondary">
              {tr('form.total', [total])}
            </Typography.Text>,
          ] : []),
          <Popover key="columns" trigger="click" content={columnConfigPanel}
            title={tr('form.columns')}>
            <Tooltip title={tr('form.columnsd966')}>
              <Button aria-label={tr('form.columnsd966')} icon={<SettingOutlined />} />
            </Tooltip>
          </Popover>,
          <Popover key="favorites" trigger="click" content={favoritePanel}
            title={tr('common.favorite')}>
            <Tooltip title={tr('common.favorite')}>
              <Button aria-label={tr('common.favorite')} icon={<StarOutlined />} />
            </Tooltip>
          </Popover>,
          ...(c.showRefresh !== false ? [
            <Tooltip key="refresh" title={tr('common.refresh')}>
              <Button aria-label={tr('common.refresh')} icon={<ReloadOutlined />}
                onClick={() => setReloadTick((tick) => tick + 1)} />
            </Tooltip>,
          ] : []),
          ...(c.exportCsv ? [
            <Button key="export" onClick={() => void exportCsv()}>
              {tr('common.exportCSV')}
            </Button>,
          ] : []),
        ]}
      />
      {c.infiniteScroll && rows.length < total ? (
        <Button block onClick={() => setPage(page + 1)}>
          {tr('form.loadMoredd5d', [rows.length, total])}
        </Button>
      ) : null}
      {c.rowClickScopeType && (
        <RowDetailDrawer identity={props.identity} locale={locale}
          scopeType={c.rowClickScopeType}
          idField={c.rowClickIdField ?? 'id'}
          row={detail} onClose={() => setDetail(null)} />
      )}
    </AntdLocale>
  );
}

/** Click dòng datatable -> drawer detail scope thật (case/process/task).
 *  Id lấy từ field cấu hình; thiếu id/không quyền/khác tenant hiện
 *  thông báo thân thiện, không lộ dữ liệu. */
function RowDetailDrawer(props: {
  identity: Identity; locale: Locale;
  scopeType: 'case' | 'process' | 'task'; idField: string;
  row: Row | null; onClose: () => void;
}) {
  const [vars, setVars] = useState<Row | null>(null);
  const [error, setError] = useState('');
  const [loading, setLoading] = useState(false);
  const rawId = props.row ? rowField(props.row, props.idField) : undefined;
  const id = rawId === null || rawId === undefined ? '' : String(rawId);
  useEffect(() => {
    if (!props.row) return;
    setVars(null); setError('');
    if (!id) {
      setError(tr('form.thisRowHasNoIdToOpen'));
      return;
    }
    const url = props.scopeType === 'case'
      ? `/api/forms/case-instances/${encodeURIComponent(id)}`
      : props.scopeType === 'process'
        ? `/api/forms/process-instances/${encodeURIComponent(id)}`
        : `/api/forms/tasks/${encodeURIComponent(id)}`;
    setLoading(true);
    requestJson<Record<string, unknown>>(props.identity, url)
      .then((body) => {
        setVars(isRecord(body.variables) ? body.variables : body);
      })
      .catch(() => setError(tr('form.cannotOpenDetailNoPermissionOrNot')))
      .finally(() => setLoading(false));
  }, [props.row, props.scopeType, props.identity, props.locale, id]);
  const title = props.row ? formatCell(props.row.name) : '';
  return (
    <Drawer open={Boolean(props.row)} onClose={props.onClose} size="min(440px, 100vw)"
      title={title} data-testid="row-detail-drawer" destroyOnHidden>
      {props.row && (
        <Descriptions size="small" column={1} bordered
          style={{ marginBottom: 12 }}
          items={Object.entries(props.row)
            .filter(([key, value]) => !key.startsWith('__')
              && value !== null && value !== undefined
              && typeof value !== 'object')
            .map(([key, value]) => ({
              key, label: key, children: formatCell(value),
            }))} />
      )}
      {loading ? <Spin /> : error
        ? <Alert type="warning" showIcon message={error} />
        : vars && Object.keys(vars).length > 0 ? (
          <Descriptions size="small" column={1} bordered
            title={tr('common.variables')}
            items={Object.entries(vars)
              .filter(([key, value]) => !/(^id$|Id$|_id$)/.test(key)
                && value !== null && value !== undefined
                && typeof value !== 'object')
              .map(([key, value]) => ({
                key, label: key, children: formatCell(value),
              }))} />
        ) : null}
    </Drawer>
  );
}

/** Trường hiển thị của scopeDetail: từ scopeFormKey (field bound của
 *  form overview) hoặc columns cấu hình; không đổ toàn bộ variables. */
function scopeDetailFields(
  component: FormComponent, locale: Locale,
): { variable: string; label: string }[] {
  return (component.columns ?? []).map((column) => ({
    variable: column.name,
    label: resolveLabel(column.label, locale) || column.name,
  }));
}

function formBoundFields(
  components: FormComponent[], locale: Locale,
): { variable: string; label: string }[] {
  const fields: { variable: string; label: string }[] = [];
  const walk = (list: FormComponent[]): void => {
    for (const component of list) {
      const sections = component.type === 'tabs' ? component.tabs
        : component.type === 'wizard' ? component.steps
          : component.type === 'accordion' ? component.sections : undefined;
      if (sections) {
        sections.forEach((section) => walk(section.components));
      } else if ((component.type === 'panel' || component.type === 'modal'
        || component.type === 'sidePanel')
        && component.components) {
        walk(component.components);
      } else if (component.variable && !component.ignored) {
        fields.push({
          variable: component.variable,
          label: resolveLabel(component.label, locale) || component.variable,
        });
      }
    }
  };
  walk(components);
  return fields;
}

function ScopeDetailView(props: {
  identity: Identity; component: FormComponent; locale: Locale;
  scopeId?: string;
}) {
  const c = props.component;
  const [vars, setVars] = useState<Row | null>(null);
  const [error, setError] = useState('');
  const [loading, setLoading] = useState(false);
  const [formFields, setFormFields] = useState<
    { variable: string; label: string }[] | null>(null);
  const [keyword, setKeyword] = useState('');
  const [page, setPage] = useState(1);
  const scopeType = c.scopeType;
  const validScope = scopeType === 'case' || scopeType === 'process';
  useEffect(() => {
    if (!props.scopeId || !validScope) { setVars(null); return undefined; }
    let alive = true;
    setLoading(true);
    const base = scopeType === 'case'
      ? `/api/forms/case-instances/${encodeURIComponent(props.scopeId)}`
      : `/api/forms/process-instances/${encodeURIComponent(props.scopeId)}`;
    const params = new URLSearchParams({ scopeType });
    if (c.scopeFormKey) params.set('scopeFormKey', c.scopeFormKey);
    const url = `${base}?${params.toString()}`;
    requestJson<Record<string, unknown>>(props.identity, url)
      .then((body) => {
        if (!alive) return;
        setVars(isRecord(body.variables) ? body.variables : {});
        setError('');
      })
      .catch((e) => { if (alive) setError(displayError(e)); })
      .finally(() => { if (alive) setLoading(false); });
    return () => { alive = false; };
  }, [scopeType, validScope, props.identity, props.scopeId, c.scopeFormKey]);
  useEffect(() => {
    if (!c.scopeFormKey) { setFormFields(null); return undefined; }
    let alive = true;
    requestJson<unknown>(props.identity, formDefinitionUrl(c.scopeFormKey))
      .then((payload) => {
        if (!alive) return;
        const schema = normalizeFormDefinition(payload, c.scopeFormKey);
        setFormFields(schema
          ? formBoundFields(schema.components, props.locale) : []);
      })
      .catch(() => { if (alive) setFormFields([]); });
    return () => { alive = false; };
  }, [c.scopeFormKey, props.identity, props.locale]);

  const fields = formFields ?? scopeDetailFields(c, props.locale);
  const items = vars
    ? fields
      .filter((field) => vars[field.variable] !== undefined)
      .map((field) => ({
        key: field.variable,
        label: field.label,
        children: formatCell(vars[field.variable]),
      }))
    : [];
  const filtered = keyword
    ? items.filter((item) => `${item.label} ${item.children}`.toLowerCase()
      .includes(keyword.toLowerCase()))
    : items;
  const pageSize = 20;
  const paged = filtered.slice((page - 1) * pageSize, page * pageSize);
  return (
    <Card size="small" title={resolveLabel(c.label, props.locale)}>
      {!validScope ? (
        <Alert type="warning" showIcon
          message={tr('form.thisButtonIsNotFullyConfigured')} />
      ) : error ? <Alert type="warning" showIcon message={error} />
        : loading ? <CenteredSpin />
          : !props.scopeId ? (
            <Alert type="info" showIcon
              message={tr('form.openThisPageWithAScopeIdTo')} />
          ) : fields.length === 0 ? (
            <Alert type="warning" showIcon
              message={tr('form.thisButtonIsNotFullyConfigured')} />
          ) : (
            <Space orientation="vertical" style={{ width: '100%' }}>
              <Input.Search
                placeholder={tr('form.search')} allowClear
                style={{ maxWidth: 280 }}
                onSearch={(value) => { setKeyword(value); setPage(1); }}
                onChange={(event) => {
                  if (!event.target.value) { setKeyword(''); setPage(1); }
                }}
              />
              {paged.length > 0 ? (
                <Descriptions size="small" column={1} bordered
                  items={paged} />
              ) : (
                <Empty description={tr('form.noData')} />
              )}
              {filtered.length > pageSize ? (
                <Pagination
                  current={page} pageSize={pageSize} total={filtered.length}
                  showTotal={(count) => tr('form.total', [count])}
                  onChange={setPage}
                />
              ) : null}
            </Space>
          )}
    </Card>
  );
}
