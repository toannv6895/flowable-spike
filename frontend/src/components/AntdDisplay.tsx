import { useCallback, useEffect, useRef, useState } from 'react';
import { Alert, Button, Card, Checkbox, Col, ConfigProvider, Descriptions, Drawer, Empty, Image, Input, List, Modal, Popover, Row as AntRow, Space, Spin, Statistic, Tag, Tooltip, Typography, theme } from 'antd';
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
import { documentsApi, downloadFile, identityHeaders, requestJson, workApi } from '../formspike/api';
import {
  effectiveDatasource, isDatasourceComplete, isDisabled,
  normalizeDatasource, pageSortsParam,
} from '../formspike/antdAdapter';
import {
  DATA_OBJECT_DATASOURCE_URL, IDENTITY_USERS_URL, QUERY_TABLE_URL,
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
import { FileRef, isRecord, toFileRef } from '../formspike/normalize';
import {
  Datasource, FormComponent, Locale, PageBlock, PageColumn, PageSchema, resolveLabel,
} from '../formspike/schema';
import {
  attachmentConfig, formatBytes, hasContentQuery, resolveGalleryQuery,
  type RuntimeScope,
} from '../formspike/attachment';
import { cachedBlobUrl } from './documents/blob';
import {
  normalizeDefinitions, previewSource, thumbnailSource,
} from './documents/logic';
import { aggregateRows, chartPoints, effectiveBlocks } from '../formspike/pageBuilder';
import { modelTypesApi } from './modeltypes/api';

export type Row = Record<string, unknown>;

export function AntdLocale(props: { locale: Locale; children: React.ReactNode }) {
  return (
    <ConfigProvider
      locale={props.locale === 'vi' ? viVN : enUS}
      theme={{ algorithm: theme.defaultAlgorithm, token: { colorPrimary: '#0e7490', borderRadius: 4 } }}
    >
      {props.children}
    </ConfigProvider>
  );
}

export function formatCell(value: unknown): string {
  if (value === null || value === undefined) return '';
  if (typeof value === 'boolean') return value ? '✓' : '—';
  if (typeof value === 'object') return JSON.stringify(value);
  return String(value);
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
        {formatCell(value)}</Tag>;
    case 'custom': {
      const text = column.template
        ? renderCellTemplate(column.template, row) : formatCell(value);
      return style.badgeColor || column.badgeColors
        ? <Tag color={style.badgeColor ?? badgeColor(column, value)}>{text}</Tag>
        : wrap(text);
    }
    case 'link': {
      if (!column.linkTemplate) return wrap(formatCell(value));
      const href = linkFromTemplate(column.linkTemplate, row);
      const internal = href.startsWith('#/');
      return (
        <a href={href} {...(internal ? {} : { target: '_blank', rel: 'noreferrer' })}>
          {formatCell(value)}
        </a>
      );
    }
    case 'userId':
      return wrap(users[formatCell(value)] ?? formatCell(value));
    case 'localDate':
      return wrap(formatLocalDate(value, column.format));
    case 'number':
      return wrap(formatNumberCell(value, column.format, false, locale));
    case 'currency':
      return wrap(formatNumberCell(value, column.format, true, locale));
    case 'boolean':
      return wrap(value === true || value === 'true'
        ? (locale === 'vi' ? 'Có' : 'Yes')
        : value === false || value === 'false'
          ? (locale === 'vi' ? 'Không' : 'No') : formatCell(value));
    default:
      return wrap(formatCell(value));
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
            placeholder={locale === 'vi' ? 'Lọc…' : 'Filter…'}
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
            }}>{locale === 'vi' ? 'Lọc' : 'Filter'}</Button>
            <Button size="small" onClick={() => {
              options.onColumnFilter?.(column.name, '');
              clearFilters?.();
              confirm();
            }}>{locale === 'vi' ? 'Xoá' : 'Clear'}</Button>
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
  const loadRef = useRef(load);
  loadRef.current = load;
  const reload = useCallback(() => {
    setLoading(true);
    loadRef.current()
      .then((r) => { setRows(r.rows); setTotal(r.total); setError(''); })
      .catch((e) => setError(e instanceof Error ? e.message : String(e)))
      .finally(() => setLoading(false));
  }, []);
  useEffect(reload, [reload, ...deps]);
  return { rows, total, error, loading, reload };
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
  const { rows, error, loading } = useRows(async () => {
    const payload = await requestJson<unknown>(props.identity, url);
    const result = rowsFromPayload(payload);
    const max = c.maxRows && c.maxRows > 0 ? c.maxRows : result.rows.length;
    return { rows: result.rows.slice(0, max), total: result.total };
  }, [url, props.identity]);
  const idOf = (row: Row) => formatCell(
    row.taskId ?? row.processInstanceId ?? row.caseInstanceId ?? row.id);
  const columns: ProColumns<Row>[] = [
    ...proColumns(c.columns?.length ? c.columns : [
      { name: 'name', label: props.locale === 'vi' ? 'Tên' : 'Name' },
      { name: 'assignee', label: props.locale === 'vi' ? 'Người xử lý' : 'Assignee' },
      { name: 'dueDate', label: props.locale === 'vi' ? 'Hạn' : 'Due' },
    ], props.locale),
    {
      title: '', key: 'open', search: false,
      render: (_dom, row) => (
        <Button
          size="small" type="link"
          onClick={() => {
            const id = idOf(row);
            if (props.handlers?.onOpenWorkItem) {
              props.handlers.onOpenWorkItem({ kind, id, row });
            } else {
              window.open(kind === 'task'
                ? `/api/forms/tasks/${encodeURIComponent(id)}`
                : `/api/forms/${kind}-instances/${encodeURIComponent(id)}`, '_blank');
            }
          }}
        >
          {props.locale === 'vi' ? 'Mở' : 'Open'}
        </Button>
      ),
    },
  ];
  return (
    <AntdLocale locale={props.locale}>
    <Card size="small" title={resolveLabel(c.label, props.locale)}>
      {error ? <Alert type="error" message={error} />
        : (
          <ProTable<Row>
            rowKey={(row) => idOf(row) || JSON.stringify(row)}
            columns={columns} dataSource={rows} loading={loading}
            search={false} options={false} pagination={{ pageSize: 5 }}
            scroll={{ x: 'max-content' }}
            locale={{ emptyText: props.locale === 'vi' ? 'Không có dữ liệu.' : 'No data.' }}
          />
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
  const perPage = c.maxRows && c.maxRows > 0 ? c.maxRows : 10;
  // dataObjectTable: query-table cố định source dataObject, definitionKey
  // lấy từ config chính, query hoặc datasource dataObject.
  const ds = effectiveDatasource(c);
  const definitionKey = c.definitionKey?.trim()
    || c.query?.definitionKey
    || (ds?.type === 'dataObject' ? ds.definitionKey : undefined);
  const source = c.type === 'dataObjectTable'
    ? 'dataObject' : (c.query?.source ?? 'dataObject');
  const { rows, total, error, loading } = useRows(async () => {
    if (source === 'dataObject' && !definitionKey) {
      return { rows: [], total: 0 };
    }
    const payload = await requestJson<unknown>(props.identity, QUERY_TABLE_URL, {
      method: 'POST',
      body: JSON.stringify({
        source,
        ...(definitionKey ? { definitionKey } : {}),
        filters: c.query?.filters ?? [],
        page, perPage,
      }),
    });
    return rowsFromPayload(payload);
  }, [page, props.identity, source, definitionKey,
    JSON.stringify(c.query?.filters ?? [])]);
  return (
    <AntdLocale locale={props.locale}>
    <Card size="small" title={resolveLabel(c.label, props.locale)}>
      {error ? <Alert type="error" message={error} />
        : (
          <ProTable<Row>
            rowKey={(_row, index) => String(index)}
            columns={proColumns(derivedColumns(c.columns, rows), props.locale)}
            dataSource={rows} loading={loading} search={false} options={false}
            scroll={{ x: 'max-content' }}
            pagination={{
              current: page, pageSize: perPage, total, responsive: true,
              onChange: (next) => setPage(next),
            }}
          />
        )}
      <DisplayDescription component={c} locale={props.locale} />
    </Card>
    </AntdLocale>
  );
}

export function MasterDetailView(props: {
  identity: Identity; component: FormComponent; locale: Locale;
}) {
  const c = props.component;
  const [selected, setSelected] = useState<Row | null>(null);
  const { rows, error, loading } = useRows(async () => {
    const ds = normalizeDatasource(c.datasource);
    if (!ds || !isDatasourceComplete(ds)) return { rows: [], total: 0 };
    if (ds.type === 'static') {
      const staticRows = ds.options.map((o) => ({
        label: resolveLabel(o.label, props.locale), value: o.value,
      }));
      return { rows: staticRows, total: staticRows.length };
    }
    const url = ds.type === 'masterData'
      ? `/api/forms/datasources/master-data/${encodeURIComponent(ds.collectionKey)}`
      : ds.type === 'serviceRegistry'
        ? '/api/forms/datasources/service-registry'
        : '/api/forms/datasources/data-object';
    const payload = await requestJson<unknown>(props.identity, url,
      ds.type === 'masterData' ? {} : { method: 'POST', body: JSON.stringify(ds) });
    return rowsFromPayload(payload);
  }, [props.identity, JSON.stringify(c.datasource ?? {})]);
  const max = c.maxRows && c.maxRows > 0 ? c.maxRows : rows.length;
  return (
    <AntdLocale locale={props.locale}>
    <Card size="small" title={resolveLabel(c.label, props.locale)}>
      {error ? <Alert type="error" message={error} /> : (
        <Space orientation="vertical" style={{ width: '100%' }}>
          <ProTable<Row>
            rowKey={(_row, index) => String(index)}
            columns={proColumns(c.columns?.length ? c.columns : [
              { name: 'label', label: props.locale === 'vi' ? 'Tên' : 'Name' },
              { name: 'value', label: props.locale === 'vi' ? 'Giá trị' : 'Value' },
            ], props.locale)}
            dataSource={rows.slice(0, max)} loading={loading}
            search={false} options={false} pagination={false}
            scroll={{ x: 'max-content' }}
            onRow={(row) => ({ onClick: () => setSelected(row) })}
          />
          {selected ? (
            <Descriptions bordered size="small" column={1}>
              {(c.detailComponents ?? []).map((detail) => (
                <Descriptions.Item
                  key={detail.id}
                  label={resolveLabel(detail.label, props.locale)}
                >
                  {detail.text !== undefined
                    ? resolveLabel(detail.text, props.locale)
                    : formatCell(detail.variable ? selected[detail.variable] : '')}
                </Descriptions.Item>
              ))}
            </Descriptions>
          ) : (
            <Typography.Text type="secondary">
              {props.locale === 'vi'
                ? 'Chọn một dòng để xem chi tiết.' : 'Select a row to see details.'}
            </Typography.Text>
          )}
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
    fetch(url, { headers: identityHeaders(identity) })
      .then(async (response) => {
        if (!response.ok) throw new Error(`HTTP ${response.status}`);
        return response.blob();
      })
      .then((blob) => {
        if (!alive) return;
        objectUrl = URL.createObjectURL(blob);
        setBlobUrl(objectUrl);
      })
      .catch((e) => { if (alive) setError(e instanceof Error ? e.message : String(e)); });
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

function GalleryKindIcon({ fileRef, size = 28 }: {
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
function GalleryPreview(props: {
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
    const url = preview?.url ?? original;
    if (preview && url) candidates.push({ url, kind: preview.kind });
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
  if (!blobUrl) return <Spin size="small" />;
  return candidate.kind === 'image' ? (
    <Image src={blobUrl} alt={props.fileRef.name ?? props.fileRef.fileId}
      preview={false}
      onError={() => setAttempt((current) => current + 1)}
      style={{
        width: '100%', height: props.height, objectFit: 'cover',
        borderRadius: 6, display: 'block',
      }} />
  ) : (
    <object data={blobUrl} type="application/pdf"
      aria-label={props.fileRef.name ?? props.fileRef.fileId}
      style={{
        width: '100%', height: props.height, borderRadius: 6,
        display: 'block', pointerEvents: props.large ? 'auto' : 'none',
      }} />
  );
}

/**
 * DOC-06 gallery items: contentQuery -> GET /api/forms/gallery with the
 * runtime scope substituted; otherwise static fileIds + variable refs.
 * Refetches when the resolved query or bound file ids change (e.g. an
 * upload in the same form landed in the same scope).
 */
function useGalleryItems(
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
      maxRows: component.maxRows,
    })
      .then((items) => {
        if (alive) setState({ items, loading: false, error: '' });
      })
      .catch((e: unknown) => {
        if (alive) {
          setState({
            items: [], loading: false,
            error: e instanceof Error ? e.message : String(e),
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
        e instanceof Error ? e.message : String(e)));
  };
  const itemMeta = (ref: FileRef) => (
    <Space size={4} wrap>
      {ref.size !== undefined ? (
        <Typography.Text type="secondary">
          {formatBytes(ref.size)}
        </Typography.Text>
      ) : null}
      {ref.definitionKey ? <Tag>{definitionNames[ref.definitionKey] ?? ref.definitionKey}</Tag> : null}
    </Space>
  );
  return (
    <Card size="small" title={resolveLabel(c.label, props.locale)}
      data-testid="document-gallery">
      {error || downloadError ? (
        <Alert type="error" message={error || downloadError}
          style={{ marginBottom: 8 }} />
      ) : null}
      {loading ? <Spin /> : items.length === 0 ? (
        <Empty description={props.locale === 'vi'
          ? 'Chưa có tài liệu.' : 'No documents.'} />
      ) : previewType === 'none' ? (
        <Space wrap size={[4, 4]}>
          {items.map((ref) => (
            <Tag key={ref.fileId} style={{ margin: 0 }}>
              {ref.name ?? ref.fileId}
            </Tag>
          ))}
        </Space>
      ) : previewType === 'list' || previewType === 'icon' ? (
        <List size="small" dataSource={items} renderItem={(ref) => (
          <List.Item actions={[
            openDocument ? (
              <Button key="open" size="small" type="link"
                onClick={() => setOpenRef(ref)}>
                {props.locale === 'vi' ? 'Mở' : 'Open'}
              </Button>
            ) : null,
            <Button key="download" size="small" type="link"
              onClick={() => download(ref)}>
              {props.locale === 'vi' ? 'Tải xuống' : 'Download'}
            </Button>,
          ]}>
            <List.Item.Meta
              avatar={<GalleryKindIcon fileRef={ref} size={20} />}
              title={ref.name ?? ref.fileId}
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
          {items.map((ref) => (
            <div key={ref.fileId} className="flw-attach-card">
              <button type="button" className="flw-attach-thumb"
                aria-label={ref.name ?? ref.fileId}
                onClick={() => (openDocument ? setOpenRef(ref) : download(ref))}>
                <GalleryPreview identity={props.identity} fileRef={ref}
                  height={c.height ?? (previewType === 'gallery' ? 104 : 80)} />
              </button>
              <Typography.Text ellipsis title={ref.name ?? ref.fileId}
                style={{ display: 'block', fontSize: 12 }}>
                {ref.name ?? ref.fileId}
              </Typography.Text>
              <div className="flw-attach-card-foot">
                {itemMeta(ref)}
                <Button size="small" type="link"
                  onClick={() => download(ref)}>
                  {props.locale === 'vi' ? 'Tải' : 'Download'}
                </Button>
              </div>
            </div>
          ))}
        </div>
      )}
      <Modal open={openRef !== null} footer={null}
        title={openRef?.name ?? openRef?.fileId}
        onCancel={() => setOpenRef(null)} width={760}
        style={{ maxWidth: '100vw' }}>
        {openRef ? (
          <Space orientation="vertical" style={{ width: '100%' }}>
            <GalleryPreview identity={props.identity} fileRef={openRef}
              height={500} large />
            <Button onClick={() => download(openRef)}>
              {props.locale === 'vi' ? 'Tải xuống' : 'Download'}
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
  const src = c.src || blobUrl;
  return (
    <AntdLocale locale={props.locale}>
    <Card size="small" title={resolveLabel(c.label, props.locale)}>
      {error || galleryError ? (
        <Alert type="error" message={error || galleryError} />
      ) : loading && !src ? <Spin />
        : src ? (
          <Space orientation="vertical" style={{ width: '100%' }}>
            <object
              data={src} type="application/pdf"
              style={{ width: '100%', height: c.height ?? 480 }}
              aria-label={resolveLabel(c.label, props.locale)}
            />
            {fileRef ? (
              <Typography.Text type="secondary">
                {fileRef.name ?? fileRef.fileId}
              </Typography.Text>
            ) : null}
            <a href={src} target="_blank" rel="noreferrer">
              {props.locale === 'vi' ? 'Mở / tải PDF' : 'Open / download PDF'}
            </a>
          </Space>
        ) : (
          <Empty description={props.locale === 'vi'
            ? 'Chưa cấu hình PDF (src hoặc file).' : 'No PDF configured (src or file).'} />
        )}
    </Card>
    </AntdLocale>
  );
}

export function ChartView(props: { component: FormComponent; locale: Locale }) {
  const c = props.component;
  const points = (c.data ?? []).map((p) => ({
    label: resolveLabel(p.label, props.locale), value: p.value,
  }));
  const max = Math.max(1, ...points.map((p) => p.value));
  const width = 520;
  const height = 220;
  return (
    <AntdLocale locale={props.locale}>
    <Card size="small" title={resolveLabel(c.label, props.locale)}>
      {points.length === 0 ? <Empty /> : (
        <svg viewBox={`0 0 ${width} ${height}`} style={{ width: '100%', maxWidth: width }}
          role="img" aria-label={resolveLabel(c.label, props.locale)}>
          {c.chartType === 'line' ? (<>
            <polyline
              fill="none" stroke="#0e7490" strokeWidth={2}
              points={points.map((p, i) => {
                const x = points.length === 1 ? width / 2
                  : 40 + (i * (width - 80)) / (points.length - 1);
                const y = height - 40 - (p.value / max) * (height - 80);
                return `${x},${y}`;
              }).join(' ')}
            />
            {points.map((p, i) => {
              const x = points.length === 1 ? width / 2
                : 40 + (i * (width - 80)) / (points.length - 1);
              const y = height - 40 - (p.value / max) * (height - 80);
              return <circle key={p.label} cx={x} cy={y} r={4} fill="#0e7490" />;
            })}
          </>) : points.map((p, i) => {
            const barWidth = Math.min(120, (width - 80) / points.length);
            const barHeight = (p.value / max) * (height - 80);
            return (
              <rect
                key={p.label}
                x={40 + ((i + 0.5) * (width - 80)) / points.length - barWidth / 2 + 4}
                width={Math.max(4, barWidth - 8)}
                y={height - 40 - barHeight} height={barHeight} fill="#0e7490"
              />
            );
          })}
          {points.map((p, i) => {
            const x = c.chartType === 'line'
              ? (points.length === 1 ? width / 2 : 40 + (i * (width - 80)) / (points.length - 1))
              : 40 + ((i + 0.5) * (width - 80)) / points.length;
            return (
              <text key={`${p.label}-label`} x={x} y={height - 16}
                textAnchor="middle" fontSize={12} fill="currentColor">
                {p.label} ({p.value})
              </text>
            );
          })}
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
    if (!page.pollingSeconds || page.pollingSeconds <= 0) return undefined;
    const timer = window.setInterval(
      () => actionRef.current?.reload(), page.pollingSeconds * 1000);
    return () => window.clearInterval(timer);
  }, [page.pollingSeconds]);

  const exportCsv = async () => {
    try {
      const url = pageExportCsvUrl(page.key) + (sorts ? `?sorts=${sorts}` : '');
      const response = await fetch(url, { headers: identityHeaders(identity) });
      if (!response.ok) throw new Error(`HTTP ${response.status}`);
      const blob = await response.blob();
      const objectUrl = URL.createObjectURL(blob);
      const anchor = document.createElement('a');
      anchor.href = objectUrl;
      anchor.download = `${page.key}.csv`;
      anchor.click();
      URL.revokeObjectURL(objectUrl);
    } catch (e) {
      props.handlers?.onApiError?.(e instanceof Error ? e.message : String(e));
    }
  };

  return (
    <AntdLocale locale={locale}>
    <ProTable<Row>
      key={page.key}
      actionRef={actionRef}
      headerTitle={resolveLabel(page.name, locale)}
      rowKey={(_row, index) => String(index)}
      columns={proColumns(page.columns, locale)}
      search={false}
      options={{ reload: true, density: false, setting: false }}
      scroll={{ x: 'max-content' }}
      pagination={{ pageSize: 5, showSizeChanger: true, responsive: true }}
      toolBarRender={() => [
        <Input.Search
          key="keyword"
          placeholder={locale === 'vi' ? 'Tìm kiếm' : 'Search'}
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
            {locale === 'vi' ? 'Xuất CSV' : 'Export CSV'}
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
          props.handlers?.onApiError?.(e instanceof Error ? e.message : String(e));
          return { data: [], success: false, total: 0 };
        }
      }}
    />
    </AntdLocale>
  );
}

/** Mô tả (description) dưới component display; tooltip/labelPosition do
 *  renderer cha xử lý như các type cũ. */
export function DisplayDescription(props: {
  component: FormComponent; locale: Locale;
}) {
  if (props.component.description === undefined) return null;
  return (
    <Typography.Paragraph type="secondary" style={{ margin: '4px 0 0' }}>
      {resolveLabel(props.component.description, props.locale)}
    </Typography.Paragraph>
  );
}

/** Cột bảng: dùng columns cấu hình; trống thì suy từ khóa của dòng đầu. */
function derivedColumns(
  columns: PageColumn[] | undefined, rows: Row[],
): PageColumn[] {
  if (columns && columns.length > 0) return columns;
  const keys = rows.length > 0 ? Object.keys(rows[0]).slice(0, 8) : [];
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
  const { rows, error, loading } = useRows(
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
      ? rows.map((row) => formatCell(row.label ?? row.name ?? row.value ?? row.id))
      : (c.items ?? []).map((item) => resolveLabel(item, props.locale));
  return (
    <AntdLocale locale={props.locale}>
      <List
        size="small" bordered
        header={resolveLabel(c.label, props.locale) || undefined}
        loading={Boolean(ds) && loading}
        dataSource={entries}
        locale={{
          emptyText: props.locale === 'vi' ? 'Không có dữ liệu.' : 'No data.',
        }}
        renderItem={(entry) => <List.Item>{entry}</List.Item>}
      />
      {error && ds ? <Alert type="error" message={error} /> : null}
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
  const { rows, error, loading } = useRows(
    () => fetchDatasourceRows(props.identity, ds, props.locale),
    [props.identity, props.locale, JSON.stringify(c.datasource ?? {})]);
  const max = c.maxRows && c.maxRows > 0 ? c.maxRows : rows.length;
  return (
    <AntdLocale locale={props.locale}>
      <Card size="small" title={resolveLabel(c.label, props.locale)}>
        {error ? <Alert type="error" message={error} /> : (
          <ProTable<Row>
            rowKey={(_row, index) => String(index)}
            columns={proColumns(derivedColumns(c.columns, rows), props.locale)}
            dataSource={rows.slice(0, max)} loading={loading}
            search={false} options={false} pagination={{ pageSize: 5 }}
            scroll={{ x: 'max-content' }}
            locale={{
              emptyText: props.locale === 'vi' ? 'Không có dữ liệu.' : 'No data.',
            }}
          />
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
  const refs = fileRefsOf(c, props.values);
  return (
    <AntdLocale locale={props.locale}>
      <Card size="small" title={resolveLabel(c.label, props.locale)}>
        {error ? <Alert type="error" message={error} /> : null}
        {refs.length === 0 ? (
          <Empty description={props.locale === 'vi'
            ? 'Chưa có tệp đính kèm.' : 'No attachments.'} />
        ) : (
          <List
            size="small"
            dataSource={refs}
            renderItem={(ref) => (
              <List.Item
                actions={[
                  <Button
                    key="download" size="small" type="link"
                    disabled={isDisabled(c, props.values)}
                    onClick={() => {
                      setError('');
                      downloadFile(props.identity, ref)
                        .catch((e) => setError(
                          e instanceof Error ? e.message : String(e)));
                    }}
                  >
                    {props.locale === 'vi' ? 'Tải xuống' : 'Download'}
                  </Button>,
                ]}
              >
                <List.Item.Meta
                  title={ref.name ?? ref.fileId}
                  description={[
                    ref.contentType,
                    typeof ref.size === 'number' ? `${ref.size} B` : undefined,
                  ].filter(Boolean).join(' · ') || undefined}
                />
              </List.Item>
            )}
          />
        )}
        <DisplayDescription component={c} locale={props.locale} />
      </Card>
    </AntdLocale>
  );
}

function GalleryImage(props: {
  identity: Identity; fileId: string; height?: number;
}) {
  const { blobUrl, error } = useBlobUrl(
    props.identity, fileDownloadUrl(props.fileId));
  if (error) return <Alert type="error" message={`${props.fileId}: ${error}`} />;
  if (!blobUrl) return <Spin />;
  return (
    <Image
      src={blobUrl} alt={props.fileId}
      height={props.height ?? 160} style={{ objectFit: 'cover' }}
    />
  );
}

/** imageGallery: ảnh từ fileIds/variable (blob kèm identity header)
 *  hoặc URL tĩnh trong items/src; xem lớn bằng Image preview group. */
export function ImageGalleryView(props: {
  identity: Identity; component: FormComponent; locale: Locale;
  values: Record<string, unknown>;
}) {
  const c = props.component;
  const refs = fileRefsOf(c, props.values);
  const urls = refs.length > 0 ? [] : [
    ...(c.src ? [c.src] : []),
    ...(c.items ?? [])
      .map((item) => resolveLabel(item, props.locale))
      .filter((url) => /^(https?:\/\/|data:image\/)/i.test(url)),
  ];
  return (
    <AntdLocale locale={props.locale}>
      <Card size="small" title={resolveLabel(c.label, props.locale)}>
        {refs.length === 0 && urls.length === 0 ? (
          <Empty description={props.locale === 'vi'
            ? 'Chưa có ảnh.' : 'No images.'} />
        ) : (
          <Image.PreviewGroup>
            <Space wrap>
              {refs.map((ref) => (
                <GalleryImage
                  key={ref.fileId} identity={props.identity}
                  fileId={ref.fileId} height={c.height}
                />
              ))}
              {urls.map((url) => (
                <Image
                  key={url} src={url} alt={resolveLabel(c.label, props.locale)}
                  height={c.height ?? 160} style={{ objectFit: 'cover' }}
                />
              ))}
            </Space>
          </Image.PreviewGroup>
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
      setError(e instanceof Error ? e.message : String(e));
    }
  }, [identity, pageKey, block.id, keyword]);
  useEffect(() => { if (enabled) void load(); }, [load, enabled]);
  useEffect(() => {
    if (!enabled || !block.pollingSeconds || block.pollingSeconds <= 0) return undefined;
    const timer = window.setInterval(() => void load(), block.pollingSeconds * 1000);
    return () => window.clearInterval(timer);
  }, [block.pollingSeconds, load, enabled]);
  return { rows, error };
}

function BlockChart(props: { block: PageBlock; rows: Row[] }) {
  const points = chartPoints(props.rows, props.block.labelField, props.block.valueField);
  const max = Math.max(1, ...points.map((point) => point.value));
  if (points.length === 0) return <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} />;
  if (props.block.chartType === 'pie') {
    const total = points.reduce((a, point) => a + point.value, 0) || 1;
    let acc = 0;
    const colors = ['#0e7490', '#52c41a', '#faad14', '#f5222d', '#722ed1', '#13c2c2'];
    const slices = points.map((point, index) => {
      const start = (acc / total) * 360;
      acc += point.value;
      const end = (acc / total) * 360;
      return `${colors[index % colors.length]} ${start}deg ${end}deg`;
    });
    return (
      <Space align="center" size={16}>
        <div aria-label="pie chart" style={{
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
      height - 20 - (point.value / max) * (height - 40),
    ]);
    return (
      <svg viewBox={`0 0 ${width} ${height}`} style={{ width: '100%' }} role="img"
        aria-label="line chart">
        <polyline fill="none" stroke="#0e7490" strokeWidth="2"
          points={coords.map(([x, y]) => `${x},${y}`).join(' ')} />
        {coords.map(([x, y], index) => (
          <g key={points[index].label}>
            <circle cx={x} cy={y} r="4" fill="#0e7490" />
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
          <span style={{ width: 140, overflow: 'hidden', textOverflow: 'ellipsis' }}>
            {point.label}</span>
          <div style={{
            height: 18, borderRadius: 4, background: '#0e7490',
            width: `${Math.max(2, (point.value / max) * 60)}%`,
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
  const needsRows = ['chart', 'kpi', 'list'].includes(block.type);
  const { rows, error } = useBlockRows(
    props.identity, props.page.key, block, needsRows ? props.keyword : '', needsRows);
  const [scopeVars, setScopeVars] = useState<Row | null>(null);
  const [scopeError, setScopeError] = useState('');
  useEffect(() => {
    if (block.type !== 'detail') return;
    const scopeType = props.page.scopeType;
    if (!props.scopeId || !scopeType || scopeType === 'none') {
      setScopeVars(null);
      return;
    }
    const url = scopeType === 'case'
      ? `/api/forms/case-instances/${encodeURIComponent(props.scopeId)}`
      : `/api/forms/process-instances/${encodeURIComponent(props.scopeId)}`;
    requestJson<Record<string, unknown>>(props.identity, url)
      .then((body) => {
        setScopeVars(isRecord(body.variables) ? body.variables : {});
        setScopeError('');
      })
      .catch((e) => setScopeError(e instanceof Error ? e.message : String(e)));
  }, [block.type, props.identity, props.page.scopeType, props.scopeId]);

  const title = resolveLabel(block.label, locale);
  let body: React.ReactNode;
  switch (block.type) {
    case 'heading':
      body = <Typography.Title level={3} style={{ margin: 0 }}>{title}</Typography.Title>;
      break;
    case 'text':
      body = <Typography.Paragraph style={{ margin: 0 }}>
        {resolveLabel(block.text ?? block.label, locale)}</Typography.Paragraph>;
      break;
    case 'filterBar':
      body = (
        <Input.Search
          placeholder={locale === 'vi' ? 'Lọc toàn trang…' : 'Filter page…'}
          allowClear
          onSearch={props.onKeyword}
          onChange={(event) => {
            if (!event.target.value) props.onKeyword('');
          }}
        />
      );
      break;
    case 'kpi':
      body = (
        <Statistic
          title={title}
          value={aggregateRows(rows, block.aggregate, block.valueField)}
          precision={block.aggregate === 'avg' ? 2 : 0}
        />
      );
      break;
    case 'chart':
      body = <BlockChart block={block} rows={rows} />;
      break;
    case 'list':
      body = (
        <List
          size="small"
          dataSource={rows.slice(0, 10)}
          locale={{ emptyText: locale === 'vi' ? 'Chưa có dữ liệu' : 'No data' }}
          renderItem={(row) => (
            <List.Item>
              {(block.columns?.length ? block.columns : [{ name: 'name', label: 'Name' }])
                .map((column) => formatCell(row[column.name]))
                .filter(Boolean).join(' · ')}
            </List.Item>
          )}
        />
      );
      break;
    case 'detail':
      body = scopeError
        ? <Alert type="warning" showIcon message={scopeError} />
        : scopeVars
          ? (
            <Descriptions size="small" column={1} bordered
              items={Object.entries(scopeVars).map(([key, value]) => ({
                key, label: key, children: formatCell(value),
              }))} />
          )
          : (
            <Alert type="info" showIcon message={locale === 'vi'
              ? 'Mở page kèm scopeId (case/process) để xem biến và form scope'
                + (props.page.scopeFormKey ? ` (${props.page.scopeFormKey})` : '')
              : 'Open this page with a scopeId to see scope variables'} />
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
    if (!c.pollingSeconds || c.pollingSeconds <= 0) return undefined;
    const timer = window.setInterval(
      () => actionRef.current?.reload(), c.pollingSeconds * 1000);
    return () => window.clearInterval(timer);
  }, [c.pollingSeconds]);

  const [aggregate, setAggregate] = useState<{ value?: number; points?: { label: string; value: number }[] }>({});
  const [listRows, setListRows] = useState<Row[]>([]);
  const [error, setError] = useState('');
  const needsAggregate = c.type === 'kpi' || (c.type === 'chart' && Boolean(c.pageDatasource));
  useEffect(() => {
    if (!needsAggregate && c.type !== 'list') return undefined;
    let alive = true;
    const parameters = JSON.parse(debouncedParams) as Record<string, string>;
    const query = pageDataQuery(c, parameters, {
      page: '1', perPage: String(c.maxRows && c.maxRows > 0 ? c.maxRows : 10),
      ...(needsAggregate ? { aggregate: 'true' } : {}),
      ...(props.keyword ? { keyword: props.keyword } : {}),
    });
    requestJson<Record<string, unknown>>(
      props.identity, `${pageDataUrl(props.pageKey)}?${query}`)
      .then((body) => {
        if (!alive) return;
        setError('');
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
      .catch((e) => { if (alive) setError(e instanceof Error ? e.message : String(e)); });
    return () => { alive = false; };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [debouncedParams, props.keyword, props.identity, props.pageKey, c.id, props.reloadKey]);

  if (c.type === 'scopeDetail') {
    return <ScopeDetailView {...props} />;
  }
  if (c.type === 'kpi') {
    return (
      <Card size="small" data-testid={`page-kpi-${c.id}`}>
        {error ? <Alert type="error" message={error} /> : (
          <Statistic title={resolveLabel(c.label, props.locale)}
            value={aggregate.value ?? 0}
            precision={c.aggregate === 'avg' ? 2 : 0} />
        )}
      </Card>
    );
  }
  if (c.type === 'chart' && c.pageDatasource) {
    const chartComponent: FormComponent = {
      ...c,
      data: (aggregate.points ?? []).map((point) => ({
        label: point.label, value: point.value,
      })),
    };
    return error
      ? <Alert type="error" message={error} />
      : <ChartView component={chartComponent} locale={props.locale} />;
  }
  if (c.type === 'list' && c.pageDatasource) {
    return (
      <Card size="small" title={resolveLabel(c.label, props.locale)}>
        {error ? <Alert type="error" message={error} /> : (
          <List size="small" dataSource={listRows}
            locale={{ emptyText: props.locale === 'vi' ? 'Chưa có dữ liệu' : 'No data' }}
            renderItem={(row) => (
              <List.Item>
                {(c.columns?.length ? c.columns : [{ name: 'name', label: 'Name' }])
                  .map((column) => formatCell(row[column.name]))
                  .filter(Boolean).join(' · ')}
              </List.Item>
            )} />
        )}
      </Card>
    );
  }
  // datatable (depth: column config/favorite/cell/group/expandable/select)
  return (
    <RichDataTable
      identity={props.identity} pageKey={props.pageKey} component={c}
      locale={props.locale} parametersJson={debouncedParams}
      keyword={props.keyword} handlers={props.handlers}
      onSelection={props.onSelection} reloadKey={props.reloadKey}
    />
  );
}

function RichDataTable(props: {
  identity: Identity; pageKey: string; component: FormComponent;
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
  const [pageSize, setPageSize] = useState(c.pageSize ?? 5);
  const [rows, setRows] = useState<Row[]>([]);
  const [total, setTotal] = useState(0);
  const [serverGroups, setServerGroups] = useState<{ value: string; count: number }[]>([]);
  const [loading, setLoading] = useState(true);
  const [selectedKeys, setSelectedKeys] = useState<React.Key[]>([]);
  const [favName, setFavName] = useState('');
  const [reloadTick, setReloadTick] = useState(0);
  const [detail, setDetail] = useState<Row | null>(null);

  useEffect(() => {
    let alive = true;
    requestJson<TablePreference>(props.identity,
      tablePreferenceUrl(props.pageKey, c.id))
      .then((pref) => { if (alive && pref && typeof pref === 'object') setPreference(pref); })
      .catch(() => { /* preference là tùy chọn, lỗi không chặn bảng */ });
    return () => { alive = false; };
  }, [props.identity, props.pageKey, c.id]);

  const savePreference = useCallback((next: TablePreference) => {
    setPreference(next);
    void requestJson(props.identity, tablePreferenceUrl(props.pageKey, c.id), {
      method: 'PUT', body: JSON.stringify(next),
    }).catch(() => { /* giữ state local nếu lưu lỗi */ });
  }, [props.identity, props.pageKey, c.id]);

  const effectiveKeyword = keyword || props.keyword || '';
  const filtersKey = JSON.stringify(columnFilters);
  useEffect(() => {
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
        setServerGroups(Array.isArray(body.groups)
          ? body.groups as { value: string; count: number }[] : []);
      })
      .catch((e) => props.handlers?.onApiError?.(
        e instanceof Error ? e.message : String(e)))
      .finally(() => { if (alive) setLoading(false); });
    return () => { alive = false; };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [props.parametersJson, effectiveKeyword, filtersKey, sort, page, pageSize,
    reloadTick, props.identity, props.pageKey, c.id, props.reloadKey]);

  useEffect(() => {
    if (!c.pollingSeconds || c.pollingSeconds <= 0) return undefined;
    const timer = window.setInterval(
      () => setReloadTick((tick) => tick + 1), c.pollingSeconds * 1000);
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
      const response = await fetch(
        `${pageExportCsvUrl(props.pageKey)}?${query.toString()}`,
        { headers: identityHeaders(props.identity) });
      if (!response.ok) throw new Error(`HTTP ${response.status}`);
      const blob = await response.blob();
      const objectUrl = URL.createObjectURL(blob);
      const anchor = document.createElement('a');
      anchor.href = objectUrl;
      anchor.download = `${props.pageKey}.csv`;
      anchor.click();
      URL.revokeObjectURL(objectUrl);
    } catch (e) {
      props.handlers?.onApiError?.(e instanceof Error ? e.message : String(e));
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
              aria-label={`Hiện cột ${name}`}
              checked={config.visible.includes(name)}
              onChange={(event) => setConfig({
                ...config,
                visible: event.target.checked
                  ? [...config.visible, name]
                  : config.visible.filter((n) => n !== name),
              })}
            />
            <span style={{ flex: 1 }}>{resolveLabel(column.label, locale)}</span>
            <Button size="small" type="text" aria-label={`Cột ${name} lên`}
              icon={<ArrowUpOutlined />} onClick={() => moveColumn(name, -1)} />
            <Button size="small" type="text" aria-label={`Cột ${name} xuống`}
              icon={<ArrowDownOutlined />} onClick={() => moveColumn(name, 1)} />
          </div>
        );
      })}
      <Button size="small" style={{ marginTop: 8 }} onClick={() => {
        savePreference({ ...preference, columns: undefined });
      }}>{locale === 'vi' ? 'Mặc định' : 'Reset'}</Button>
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
            aria-label={`Xoá favorite ${favorite.name}`}
            icon={<DeleteOutlined />}
            onClick={() => savePreference({
              ...preference,
              favorites: (preference.favorites ?? [])
                .filter((f) => f.name !== favorite.name),
            })} />
        </div>
      ))}
      <Space.Compact style={{ width: '100%', marginTop: 8 }}>
        <Input aria-label="Tên favorite" placeholder={locale === 'vi' ? 'Tên view' : 'View name'}
          value={favName} onChange={(e) => setFavName(e.target.value)} />
        <Button onClick={saveFavorite}>{locale === 'vi' ? 'Lưu' : 'Save'}</Button>
      </Space.Compact>
    </div>
  );

  return (
    <AntdLocale locale={locale}>
      <ProTable<Row>
        headerTitle={resolveLabel(c.label, locale)}
        rowKey={(row, index) => rowKeyOf(row, index ?? 0)}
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
            : locale === 'vi' ? 'Chưa có dữ liệu' : 'No data',
        }}
        pagination={c.infiniteScroll ? false : {
          current: page, pageSize, total,
          showSizeChanger: true,
          pageSizeOptions: (c.pageSizeOptions ?? [5, 10, 20, 50]).map(String),
          responsive: true,
          showTotal: c.showTotal
            ? (count) => locale === 'vi' ? `Tổng ${count}` : `Total ${count}`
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
              ? { background: '#fafafa', fontWeight: 600 }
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
            key="keyword" aria-label="Tìm trong bảng"
            placeholder={locale === 'vi' ? 'Tìm kiếm' : 'Search'}
            className="datatable-toolbar-search"
            style={{ width: 200 }} allowClear
            value={keyword}
            onChange={(e) => setKeyword(e.target.value)}
            onSearch={() => setPage(1)}
          />,
          ...(c.showTotal ? [
            <Typography.Text key="total" type="secondary">
              {locale === 'vi' ? `Tổng ${total}` : `Total ${total}`}
            </Typography.Text>,
          ] : []),
          <Popover key="columns" trigger="click" content={columnConfigPanel}
            title={locale === 'vi' ? 'Cột' : 'Columns'}>
            <Tooltip title={locale === 'vi' ? 'Cấu hình cột' : 'Columns'}>
              <Button aria-label="Cấu hình cột" icon={<SettingOutlined />} />
            </Tooltip>
          </Popover>,
          <Popover key="favorites" trigger="click" content={favoritePanel}
            title="Favorite">
            <Tooltip title="Favorite">
              <Button aria-label="Favorite" icon={<StarOutlined />} />
            </Tooltip>
          </Popover>,
          ...(c.showRefresh !== false ? [
            <Tooltip key="refresh" title={locale === 'vi' ? 'Tải lại' : 'Refresh'}>
              <Button aria-label="Tải lại" icon={<ReloadOutlined />}
                onClick={() => setReloadTick((tick) => tick + 1)} />
            </Tooltip>,
          ] : []),
          ...(c.exportCsv ? [
            <Button key="export" onClick={() => void exportCsv()}>
              {locale === 'vi' ? 'Xuất CSV' : 'Export CSV'}
            </Button>,
          ] : []),
        ]}
      />
      {c.infiniteScroll && rows.length < total ? (
        <Button block onClick={() => setPage(page + 1)}>
          {locale === 'vi' ? `Tải thêm (${rows.length}/${total})`
            : `Load more (${rows.length}/${total})`}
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
      setError(props.locale === 'vi'
        ? 'Dòng này không có id để mở chi tiết.'
        : 'This row has no id to open.');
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
      .catch(() => setError(props.locale === 'vi'
        ? 'Không mở được chi tiết (không có quyền hoặc không tồn tại).'
        : 'Cannot open detail (no permission or not found).'))
      .finally(() => setLoading(false));
  }, [props.row, props.scopeType, props.identity, props.locale, id]);
  const title = props.row
    ? formatCell(props.row.name) || id : '';
  return (
    <Drawer open={Boolean(props.row)} onClose={props.onClose} width="min(440px, 100vw)"
      title={title} data-testid="row-detail-drawer" destroyOnClose>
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
            title={props.locale === 'vi' ? 'Biến' : 'Variables'}
            items={Object.entries(vars).map(([key, value]) => ({
              key, label: key, children: formatCell(value),
            }))} />
        ) : null}
    </Drawer>
  );
}

function ScopeDetailView(props: {
  identity: Identity; component: FormComponent; locale: Locale;
  scopeId?: string;
}) {
  const c = props.component;
  const [vars, setVars] = useState<Row | null>(null);
  const [error, setError] = useState('');
  useEffect(() => {
    const scopeType = c.scopeType ?? 'case';
    if (!props.scopeId || scopeType === 'none') { setVars(null); return; }
    const url = scopeType === 'case'
      ? `/api/forms/case-instances/${encodeURIComponent(props.scopeId)}`
      : `/api/forms/process-instances/${encodeURIComponent(props.scopeId)}`;
    requestJson<Record<string, unknown>>(props.identity, url)
      .then((body) => {
        setVars(isRecord(body.variables) ? body.variables : {});
        setError('');
      })
      .catch((e) => setError(e instanceof Error ? e.message : String(e)));
  }, [c.scopeType, props.identity, props.scopeId]);
  return (
    <Card size="small" title={resolveLabel(c.label, props.locale)}>
      {error ? <Alert type="warning" showIcon message={error} />
        : vars ? (
          <Descriptions size="small" column={1} bordered
            items={Object.entries(vars).map(([key, value]) => ({
              key, label: key, children: formatCell(value),
            }))} />
        ) : (
          <Alert type="info" showIcon message={props.locale === 'vi'
            ? 'Mở page kèm scopeId để xem biến của case/process.'
            : 'Open this page with a scopeId to see scope variables.'} />
        )}
    </Card>
  );
}
