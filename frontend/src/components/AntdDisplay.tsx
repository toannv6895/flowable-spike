import { useCallback, useEffect, useRef, useState } from 'react';
import { Alert, Button, Card, ConfigProvider, Descriptions, Empty, Image, Input, Space, Spin, Tag, Typography, theme } from 'antd';
import viVN from 'antd/locale/vi_VN';
import enUS from 'antd/locale/en_US';
import { ProTable } from '@ant-design/pro-components';
import type { ActionType, ProColumns } from '@ant-design/pro-components';
import { Identity } from '../api/types';
import { identityHeaders, requestJson } from '../formspike/api';
import { normalizeDatasource, pageSortsParam } from '../formspike/antdAdapter';
import {
  QUERY_TABLE_URL, WORK_CASE_INSTANCES_URL, WORK_PROCESS_INSTANCES_URL,
  fileDownloadUrl, pageDataUrl, pageExportCsvUrl, workTasksUrl,
} from '../formspike/constants';
import { FormHandlers } from '../formspike/env';
import { isRecord, toFileRef } from '../formspike/normalize';
import {
  FormComponent, Locale, PageColumn, PageSchema, resolveLabel,
} from '../formspike/schema';

export type Row = Record<string, unknown>;

export function AntdLocale(props: { locale: Locale; children: React.ReactNode }) {
  return (
    <ConfigProvider
      locale={props.locale === 'vi' ? viVN : enUS}
      theme={{ algorithm: theme.darkAlgorithm }}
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
        return (
          <a href={linkFromTemplate(column.linkTemplate, row)} target="_blank" rel="noreferrer">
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
  const { rows, total, error, loading } = useRows(async () => {
    const payload = await requestJson<unknown>(props.identity, QUERY_TABLE_URL, {
      method: 'POST',
      body: JSON.stringify({
        source: c.query?.source ?? 'dataObject',
        ...(c.query?.definitionKey ? { definitionKey: c.query.definitionKey } : {}),
        filters: c.query?.filters ?? [],
        page, perPage,
      }),
    });
    return rowsFromPayload(payload);
  }, [page, props.identity, JSON.stringify(c.query ?? {})]);
  return (
    <AntdLocale locale={props.locale}>
    <Card size="small" title={resolveLabel(c.label, props.locale)}>
      {error ? <Alert type="error" message={error} />
        : (
          <ProTable<Row>
            rowKey={(_row, index) => String(index)}
            columns={proColumns(c.columns, props.locale)}
            dataSource={rows} loading={loading} search={false} options={false}
            pagination={{
              current: page, pageSize: perPage, total,
              onChange: (next) => setPage(next),
            }}
          />
        )}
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
    if (!ds) return { rows: [], total: 0 };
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
}) {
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
          page: String(params.current ?? 1),
          perPage: String(params.pageSize ?? 5),
          orderBy, orderDir,
          keyword: keywordRef.current || keyword,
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
