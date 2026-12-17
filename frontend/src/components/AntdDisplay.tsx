import { useCallback, useEffect, useRef, useState } from 'react';
import { Alert, Button, Card, Col, ConfigProvider, Descriptions, Empty, Image, Input, List, Row as AntRow, Space, Spin, Statistic, Tag, Typography, theme } from 'antd';
import viVN from 'antd/locale/vi_VN';
import enUS from 'antd/locale/en_US';
import { ProTable } from '@ant-design/pro-components';
import type { ActionType, ProColumns } from '@ant-design/pro-components';
import { Identity } from '../api/types';
import { downloadFile, identityHeaders, requestJson } from '../formspike/api';
import {
  effectiveDatasource, isDatasourceComplete, isDisabled,
  normalizeDatasource, pageSortsParam,
} from '../formspike/antdAdapter';
import {
  DATA_OBJECT_DATASOURCE_URL, QUERY_TABLE_URL, SERVICE_REGISTRY_DATASOURCE_URL,
  WORK_CASE_INSTANCES_URL, WORK_PROCESS_INSTANCES_URL,
  fileDownloadUrl, masterDataDatasourceUrl, pageDataUrl, pageExportCsvUrl,
  workTasksUrl,
} from '../formspike/constants';
import { FormHandlers } from '../formspike/env';
import { FileRef, isRecord, toFileRef } from '../formspike/normalize';
import {
  Datasource, FormComponent, Locale, PageBlock, PageColumn, PageSchema, resolveLabel,
} from '../formspike/schema';
import { aggregateRows, chartPoints, effectiveBlocks } from '../formspike/pageBuilder';

export type Row = Record<string, unknown>;

export function AntdLocale(props: { locale: Locale; children: React.ReactNode }) {
  return (
    <ConfigProvider
      locale={props.locale === 'vi' ? viVN : enUS}
      theme={{ algorithm: theme.defaultAlgorithm }}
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

export function proColumns(
  columns: PageColumn[] | undefined, locale: Locale,
): ProColumns<Row>[] {
  return (columns ?? []).map((column) => ({
    title: resolveLabel(column.label, locale),
    dataIndex: column.name,
    key: column.name,
    sorter: column.sortable || undefined,
    search: false,
    render: (_dom, row) => {
      const value = row[column.name];
      if (column.cellType === 'badge') {
        return <Tag color="blue">{formatCell(value)}</Tag>;
      }
      if (column.cellType === 'link' && column.linkTemplate) {
        const href = linkFromTemplate(column.linkTemplate, row);
        const internal = href.startsWith('#/');
        return (
          <a href={href} {...(internal ? {} : { target: '_blank', rel: 'noreferrer' })}>
            {formatCell(value)}
          </a>
        );
      }
      return formatCell(value);
    },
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
            pagination={{
              current: page, pageSize: perPage, total,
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

function GalleryItem(props: { identity: Identity; fileId: string; locale: Locale }) {
  const { blobUrl, error } = useBlobUrl(props.identity, fileDownloadUrl(props.fileId));
  if (error) return <Alert type="error" message={`${props.fileId}: ${error}`} />;
  if (!blobUrl) return <Spin />;
  return (
    <Space orientation="vertical">
      <Image src={blobUrl} alt={props.fileId} width={160} />
      <a href={blobUrl} download={props.fileId}>
        {props.locale === 'vi' ? 'Tải xuống' : 'Download'} {props.fileId}
      </a>
    </Space>
  );
}

export function DocumentGalleryView(props: {
  identity: Identity; component: FormComponent; locale: Locale;
  values: Record<string, unknown>;
}) {
  const ids = fileIdsOf(props.component, props.values);
  return (
    <Card size="small" title={resolveLabel(props.component.label, props.locale)}>
      {ids.length === 0
        ? <Empty description={props.locale === 'vi' ? 'Chưa có tài liệu.' : 'No documents.'} />
        : (
          <Space wrap>
            {ids.map((id) => (
              <GalleryItem key={id} identity={props.identity} fileId={id} locale={props.locale} />
            ))}
          </Space>
        )}
    </Card>
  );
}

export function PdfViewerView(props: {
  identity: Identity; component: FormComponent; locale: Locale;
  values: Record<string, unknown>;
}) {
  const c = props.component;
  const fileId = fileIdsOf(c, props.values)[0];
  const { blobUrl, error } = useBlobUrl(
    props.identity, fileId ? fileDownloadUrl(fileId) : undefined);
  const src = c.src || blobUrl;
  return (
    <AntdLocale locale={props.locale}>
    <Card size="small" title={resolveLabel(c.label, props.locale)}>
      {error ? <Alert type="error" message={error} />
        : src ? (
          <Space orientation="vertical" style={{ width: '100%' }}>
            <object
              data={src} type="application/pdf"
              style={{ width: '100%', height: c.height ?? 480 }}
              aria-label={resolveLabel(c.label, props.locale)}
            />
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
          {c.chartType === 'line' ? (
            <polyline
              fill="none" stroke="#1677ff" strokeWidth={2}
              points={points.map((p, i) => {
                const x = points.length === 1 ? width / 2
                  : 40 + (i * (width - 80)) / (points.length - 1);
                const y = height - 40 - (p.value / max) * (height - 80);
                return `${x},${y}`;
              }).join(' ')}
            />
          ) : points.map((p, i) => {
            const barWidth = (width - 80) / points.length;
            const barHeight = (p.value / max) * (height - 80);
            return (
              <rect
                key={p.label} x={40 + i * barWidth + 4} width={Math.max(4, barWidth - 8)}
                y={height - 40 - barHeight} height={barHeight} fill="#1677ff"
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
      pagination={{ pageSize: 5, showSizeChanger: true }}
      toolBarRender={() => [
        <Input.Search
          key="keyword"
          placeholder={locale === 'vi' ? 'Tìm kiếm' : 'Search'}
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
    const colors = ['#1677ff', '#52c41a', '#faad14', '#f5222d', '#722ed1', '#13c2c2'];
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
        <polyline fill="none" stroke="#1677ff" strokeWidth="2"
          points={coords.map(([x, y]) => `${x},${y}`).join(' ')} />
        {coords.map(([x, y], index) => (
          <g key={points[index].label}>
            <circle cx={x} cy={y} r="4" fill="#1677ff" />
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
            height: 18, borderRadius: 4, background: '#1677ff',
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
}) {
  const c = props.component;
  const paramsKey = JSON.stringify(props.parameters);
  const actionRef = useRef<ActionType>(null);
  const [debouncedParams, setDebouncedParams] = useState(paramsKey);
  useEffect(() => {
    const timer = window.setTimeout(() => setDebouncedParams(paramsKey), 300);
    return () => window.clearTimeout(timer);
  }, [paramsKey]);
  useEffect(() => { actionRef.current?.reload(true); }, [debouncedParams, props.keyword]);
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
  }, [debouncedParams, props.keyword, props.identity, props.pageKey, c.id]);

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
  // datatable
  const exportCsv = async () => {
    try {
      const parameters = JSON.parse(debouncedParams) as Record<string, string>;
      const query = pageDataQuery(c, parameters,
        props.keyword ? { keyword: props.keyword } : {});
      const response = await fetch(
        `${pageExportCsvUrl(props.pageKey)}?${query}`,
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
  return (
    <AntdLocale locale={props.locale}>
      <ProTable<Row>
        key={`${debouncedParams}|${props.keyword ?? ''}`}
        actionRef={actionRef}
        headerTitle={resolveLabel(c.label, props.locale)}
        rowKey={(_row, index) => String(index)}
        columns={proColumns(c.columns, props.locale)}
        search={false}
        options={{ reload: true, density: false, setting: false }}
        pagination={{ pageSize: 5, showSizeChanger: true }}
        toolBarRender={() => (c.exportCsv ? [
          <Button key="export" onClick={() => void exportCsv()}>
            {props.locale === 'vi' ? 'Xuất CSV' : 'Export CSV'}
          </Button>,
        ] : [])}
        request={async (params, sort) => {
          const orderBy = Object.keys(sort ?? {})[0] ?? '';
          const orderDir = orderBy
            ? (sort[orderBy] === 'descend' ? 'desc' : 'asc') : 'asc';
          const parameters = JSON.parse(debouncedParams) as Record<string, string>;
          const query = pageDataQuery(c, parameters, {
            page: String(params.current ?? 1),
            perPage: String(params.pageSize ?? 5),
            orderBy, orderDir,
            ...(props.keyword ? { keyword: props.keyword } : {}),
          });
          try {
            const payload = await requestJson<unknown>(
              props.identity, `${pageDataUrl(props.pageKey)}?${query}`);
            const result = rowsFromPayload(payload);
            return { data: result.rows, success: true, total: result.total };
          } catch (e) {
            props.handlers?.onApiError?.(
              e instanceof Error ? e.message : String(e));
            return { data: [], success: false, total: 0 };
          }
        }}
      />
    </AntdLocale>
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
