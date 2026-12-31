import { fetchWithTimeout } from '../api/http';
import { t as tr } from '../i18n';
import { useCallback, useEffect, useState } from 'react';
import { Button, Drawer, Input, Modal, Select, Space } from 'antd';
import {
  BarChartOutlined, CopyOutlined, DeleteOutlined, EditOutlined,
  SearchOutlined, StarFilled, StarOutlined,
} from '@ant-design/icons';
import { Identity } from '../api/types';
import { identityHeaders } from '../formspike/api';
import { csrfHeaders } from '../api/identitySession';
import { Pager, toastApiError } from './ui';
import { Btn, IconBtn as DsIconBtn } from '../ui';
import { CanonicalIcon } from '../icons';
import { SlaOverviewPanel } from './sla-phase1/SlaOverviewPanel';
import { SlaMultilevelPanel } from './sla-multilevel/SlaMultilevelPanel';
import { SlaFailedSignalsPanel } from './sla/SlaFailedSignalsPanel';
import {
  can, usePermissions, useSlaAllowed,
} from '../api/rbacPermissions';

export interface DashboardWidget {
  id: string;
  type: 'kpi' | 'chart' | 'datatable' | 'list' | 'component';
  title: string;
  source: string; span: number; labelField?: string; valueField?: string;
  aggregate?: string; filterField?: string; filterValue?: string;
  columns?: { field: string; label: string }[]; favorite?: boolean;
  componentKey?: string; pinnedVersion?: number;
  componentType?: string; resolvedVersion?: number;
  latestVersion?: number; updateAvailable?: boolean;
  componentMissing?: boolean;
}
export interface Dashboard {
  key: string; name: string; owner: string; mine: boolean; favorite: boolean;
  sharedGroups: string[]; widgets: DashboardWidget[];
}

const STATUS_KEYS: Record<string, string> = {
  running: 'common.running', active: 'common.active',
  completed: 'common.completed', suspended: 'common.suspended',
  terminated: 'common.terminated', deleted: 'common.deleted',
  open: 'common.open',
  // Trạng thái việc từ API: trước đây 'assigned' hiện nguyên tiếng Anh.
  assigned: 'common.assigned', unassigned: 'common.unassigned',
};
// Trạng thái bảng Tổng quan: badge đúng họ màu (đang chạy/chờ =
// hổ phách, xong = xanh lá, lỗi/hủy = đỏ), không chữ thường trơ.
const statusTone = (value: unknown): string => {
  const text = String(value ?? '').toLowerCase();
  if (/hoàn thành|completed|done|xong/.test(text)) return 'success';
  if (/vi phạm|breach|error|lỗi|hủy|cancel|từ chối|reject/.test(text)) {
    return 'danger';
  }
  return 'warning';
};

const statusText = (value: unknown): string => {
  const raw = String(value ?? '');
  const key = STATUS_KEYS[raw.toLowerCase()];
  return key ? tr(key as Parameters<typeof tr>[0]) : raw;
};

const UUID_RE =
  /[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/i;
const SCOPE_PREFIX_KEYS: Record<string, string> = {
  step: 'common.step', case: 'common.case', stage: 'sla.mlLevelStage',
  process: 'common.process', task: 'common.task',
};

/**
 * Nhãn dữ liệu widget đọc được: không hiện UUID/mã thô kiểu
 * "step:<uuid>" (chỉ còn "Bước"), UUID trần thành "—", phần chữ
 * người đọc được cạnh UUID thì giữ lại; trạng thái dịch qua
 * statusText (assigned -> Đã giao).
 */
export const displayLabel = (value: unknown): string => {
  const raw = String(value ?? '').trim();
  if (!raw) return raw;
  const scoped = /^(step|case|stage|process|task)[:/]\s*(.+)$/i.exec(raw);
  if (scoped && UUID_RE.test(scoped[2])) {
    const key = SCOPE_PREFIX_KEYS[scoped[1].toLowerCase()];
    return tr(key as Parameters<typeof tr>[0]);
  }
  if (UUID_RE.test(raw)) {
    const cleaned = raw.replace(UUID_RE, '')
      .replace(/^[\s:·-]+|[\s:·-]+$/g, '').trim();
    return cleaned ? statusText(cleaned) : '—';
  }
  return statusText(raw);
};

const SOURCES = [
  { value: 'cases', get label() { return tr('common.case'); } }, { value: 'processes', get label() { return tr('common.process'); } },
  { value: 'tasks', get label() { return tr('common.task'); } }, { value: 'slaDefinitions', label: 'SLA' },
];
const TYPES = [
  { value: 'kpi', label: 'KPI' }, { value: 'chart', get label() { return tr('common.chart'); } },
  { value: 'datatable', get label() { return tr('common.table'); } }, { value: 'list', get label() { return tr('dashboards.list'); } },
  { value: 'component', get label() { return tr('common.component'); } },
];
const FIELD_LABEL_KEYS: Record<string, string> = {
  name: 'common.name60f6', definitionKey: 'sla.definitionKey',
  status: 'common.status', assignee: 'common.assignee',
  key: 'common.key', type: 'common.type',
  dueDay: 'common.dueDate', calendarKey: 'sla.calendarKey',
};
const fieldLabel = (field: string): string => {
  const key = FIELD_LABEL_KEYS[field];
  return key ? tr(key as Parameters<typeof tr>[0]) : field;
};

const FIELDS: Record<string, string[]> = {
  cases: ['name', 'definitionKey', 'status', 'assignee', 'startDay', 'startMonth'],
  processes: ['name', 'definitionKey', 'status', 'assignee', 'startDay', 'startMonth'],
  tasks: ['name', 'definitionKey', 'status', 'assignee', 'createDay', 'dueDay'],
  slaDefinitions: ['key', 'name', 'type', 'calendarKey'],
};

async function api(identity: Identity, path: string, init?: RequestInit) {
  const res = await fetchWithTimeout(path, {
    ...init,
    headers: { 'Content-Type': 'application/json', ...identityHeaders(identity),
      ...csrfHeaders(), ...(init?.headers as object) },
  });
  if (!res.ok) throw new Error((await res.text()).slice(0, 200) || `HTTP ${res.status}`);
  return res.status === 204 ? null : res.json();
}

function WidgetView({ identity, dashboard, widget, refreshKey, onToggleFavorite, editing, onRemove, narrow }: {
  identity: Identity; dashboard: Dashboard; widget: DashboardWidget; refreshKey: number; narrow?: boolean;
  onToggleFavorite: () => void; editing: boolean; onRemove: () => void;
}) {
  const [data, setData] = useState<any>(null);
  const [keyword, setKeyword] = useState('');
  const [sort, setSort] = useState<string | undefined>();
  const [visibleCols, setVisibleCols] = useState<string[] | undefined>();
  const [page, setPage] = useState(0);
  const load = useCallback(async () => {
    const q = new URLSearchParams({ perPage: '10', page: String(page + 1) });
    if (keyword) q.set('keyword', keyword);
    if (sort) q.set('sorts', sort);
    try {
      setData(widget.type === 'component'
        ? await api(identity,
          `/api/dashboards/${dashboard.key}/components/${widget.id}/query`,
          { method: 'POST', body: JSON.stringify({ perPage: 10 }) })
        : await api(identity,
          `/api/dashboards/${dashboard.key}/widgets/${widget.id}/data?${q}`));
    } catch (e) { toastApiError(e); }
  }, [identity, dashboard.key, widget.id, widget.type, keyword, sort, page]);
  useEffect(() => { void load(); }, [load, refreshKey]);

  const items: any[] = data?.items ?? [];
  const allCols = widget.columns?.length ? widget.columns
    : Object.keys(items[0] ?? {}).slice(0, 6)
      .map((f) => ({ field: f, label: fieldLabel(f) }));
  // UI9: cột toàn rỗng (Người xử lý toàn "—") là nhiễu, ẩn khi mọi
  // hàng đều trống; cột tên luôn giữ để bảng không mất neo đọc.
  const cols = (visibleCols
    ? allCols.filter((c) => visibleCols.includes(c.field)) : allCols)
    .filter((c) => items.length === 0 || c.field === 'name'
      || items.some((r) => r[c.field] != null && r[c.field] !== ''));
  const points: { label: string; value: number }[] = data?.points ?? [];
  const max = Math.max(1, ...points.map((p) => p.value));

  return (
    <div className="card dashboard-widget" data-region="dashboard.widget"
      data-row="dashboard.widget"
      style={{ gridColumn: narrow ? '1 / -1' : `span ${widget.span}`, minWidth: 0, overflow: 'hidden', padding: 14 }}>
      <div className="row" style={{ justifyContent: 'space-between', flexWrap: 'nowrap' }}>
        <strong title={widget.title}
          style={{ overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>
          {widget.title}</strong>
        <span className="row dashboard-widget-actions" style={{ gap: 2, flexWrap: 'nowrap' }}>
          <DsIconBtn label={tr('common.favorite')}
            icon={widget.favorite
              ? <StarFilled aria-hidden /> : <StarOutlined aria-hidden />}
            dataIcon="star" active={widget.favorite}
            onClick={onToggleFavorite} />
          <DsIconBtn label={tr('common.refresh')}
            icon={<CanonicalIcon action="refresh" />} dataIcon="refresh"
            onClick={() => void load()} />
          {editing && <DsIconBtn label={tr('dashboards.deleteWidget')}
            icon={<DeleteOutlined aria-hidden />} dataIcon="trash" danger
            onClick={onRemove} />}
        </span>
      </div>
      {(widget.updateAvailable || data?.updateAvailable) && (
        <span className="badge">{tr('dashboards.newVersionAvailable')}</span>)}
      {widget.componentMissing && (
        <span className="badge">{tr('dashboards.componentDeleted')}</span>)}
      {(widget.type === 'kpi'
        || (widget.type === 'component'
          && (data?.type ?? widget.componentType) === 'value')) && (
        <div style={{
          fontSize: 32, fontWeight: 700, lineHeight: 1.15, marginTop: 4,
        }}>{data?.value ?? '—'}</div>)}
      {widget.type === 'component'
        && (data?.type ?? widget.componentType) === 'pieChart'
        && (points.length === 0 && data
          ? <p className="muted" style={{ margin: '6px 0 0' }}>
              {tr('common.noData')}</p>
          : <PiePoints points={points} />)}
      {widget.type === 'component'
        && (data?.type ?? widget.componentType) === 'lineChart'
        && (points.length === 0 && data
          ? <p className="muted" style={{ margin: '6px 0 0' }}>
              {tr('common.noData')}</p>
          : <LinePoints points={points} />)}
      {(widget.type === 'chart'
        || (widget.type === 'component'
          && (data?.type ?? widget.componentType) === 'barChart'))
        && (points.length === 0 && data
          ? <p className="muted" style={{ margin: '6px 0 0' }}>
              {tr('common.noData')}</p>
          : points.map((p) => (
        <div key={p.label} className="row" style={{ gap: 8, flexWrap: 'nowrap' }}>
          <span style={{ flex: '0 1 110px', minWidth: 56, overflow: 'hidden',
            textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>{displayLabel(p.label)}</span>
          <span className="dashboard-bar-track" aria-hidden>
            <span className="dashboard-bar-fill"
              style={{ width: `${Math.max(2, (p.value / max) * 100)}%` }} />
          </span>
          <span>{p.value}</span>
        </div>)))}
      {(widget.type === 'datatable' || widget.type === 'list'
        || (widget.type === 'component'
          && (data?.type ?? widget.componentType) === 'table')) && (
        <>
          <div className="row dashboard-widget-filters">
            <Input.Search size="small" placeholder={tr('common.filter')}
              aria-label={tr('common.filter')}
              enterButton={(
                <Button size="small" aria-label={tr('common.search')}
                  icon={<SearchOutlined aria-hidden />} />
              )}
              onSearch={setKeyword} allowClear />
            <Select size="small" placeholder={tr('common.sort')}
              aria-label={tr('common.sort')} allowClear
              options={allCols.flatMap((c) => [
                { value: `${c.field}:asc`,
                  label: <>{c.label} <CanonicalIcon action="sortAsc"
                    context="inline" /></> },
                { value: `${c.field}:desc`,
                  label: <>{c.label} <CanonicalIcon action="sortDesc"
                    context="inline" /></> }])}
              onChange={setSort} />
            {widget.type === 'datatable' && (
              <Select size="small" mode="multiple" placeholder={tr('form.columns')}
                aria-label={tr('form.columns')}
                options={allCols.map((c) => ({ value: c.field, label: c.label }))}
                onChange={(v) => setVisibleCols(v.length ? v : undefined)} />)}
          </div>
          <div className="dashboard-table-wrap">
            {widget.type === 'list' ? items.map((row, i) => (
              <div key={i} style={{
                padding: '5px 0', display: 'flex', gap: 12,
                alignItems: 'baseline',
                borderBottom: '1px solid var(--ds-border-subtle)',
              }}>
                <span style={{
                  flex: '1 1 auto', minWidth: 0, overflow: 'hidden',
                  textOverflow: 'ellipsis', whiteSpace: 'nowrap',
                }}>{displayLabel(row.name ?? row.key ?? '') || '—'}</span>
                {row.status ? (
                  <span className={`badge ${statusTone(row.status)}`}
                    style={{ flex: '0 0 auto' }}>
                    {displayLabel(row.status)}</span>
                ) : null}
              </div>)) : (
              <table className="ds-table"><thead><tr>{cols.map((c) => <th key={c.field}>{c.label}</th>)}</tr></thead>
                <tbody>{items.map((row, i) => (
                  <tr key={i}>{cols.map((c) => (
                    <td key={c.field}>{row[c.field] == null
                      || row[c.field] === '' ? '—'
                      : c.field === 'status' ? (
                        <span className={`badge ${statusTone(row[c.field])}`}>
                          {displayLabel(row[c.field])}</span>
                      ) : displayLabel(row[c.field])}</td>))}</tr>))}
                </tbody></table>)}
          </div>
          <div className="row" style={{ justifyContent: 'space-between' }}>
            <span className="muted">{data && (data.total ?? 0) === 0
              ? tr('common.noData')
              : `${data?.total ?? 0} ${tr('common.rows')}`}</span>
            {widget.type !== 'component' && (
              <Pager page={page} perPage={10} total={data?.total ?? 0}
                onPage={setPage} />)}
          </div>
        </>)}
    </div>
  );
}

// Màu pie cố định theo trạng thái (không theo thứ tự dữ liệu):
// hoàn thành xanh lá, chờ/tạm dừng hổ phách, lỗi đỏ, đang chạy teal;
// nhãn còn lại lấy chart token theo thứ tự nhãn đã sắp xếp nên đổi
// thứ tự dữ liệu không đổi màu của cùng một nhãn.
const PIE_STATUS_COLORS: [RegExp, string][] = [
  [/^(completed|complete|done|finished|success|hoàn thành|đã xong)$/i,
    'var(--ds-success-fill)'],
  [/^(waiting|pending|suspended|paused|chờ|tạm dừng|đang chờ)$/i,
    'var(--ds-warning-fill)'],
  [/^(failed|failure|error|terminated|deleted|rejected|lỗi|thất bại|đã huỷ|đã hủy)$/i,
    'var(--ds-danger-fill)'],
  [/^(running|active|open|đang chạy|đang mở|đang xử lý)$/i,
    'var(--ds-chart-1)'],
];
export const pieColor = (label: string, fallbackIndex: number): string => {
  const status = PIE_STATUS_COLORS.find(([pattern]) =>
    pattern.test(label.trim()));
  return status ? status[1]
    : `var(--ds-chart-${(fallbackIndex % 8) + 1})`;
};

function PiePoints({ points }: {
  points: { label: string; value: number }[];
}) {
  const total = Math.max(1, points.reduce((sum, p) => sum + p.value, 0));
  const fallbackOrder = [...new Set(points.map((p) => p.label))]
    .filter((label) => !PIE_STATUS_COLORS.some(([pattern]) =>
      pattern.test(label.trim())))
    .sort((a, b) => a.localeCompare(b));
  let angle = -90;
  const slices = points.map((p) => {
    const sweep = (p.value / total) * 360;
    const start = angle;
    angle += sweep;
    const rad = (deg: number) => (deg * Math.PI) / 180;
    const x1 = 50 + 48 * Math.cos(rad(start));
    const y1 = 50 + 48 * Math.sin(rad(start));
    const x2 = 50 + 48 * Math.cos(rad(angle));
    const y2 = 50 + 48 * Math.sin(rad(angle));
    return {
      ...p, color: pieColor(p.label, fallbackOrder.indexOf(p.label)),
      path: sweep >= 359.9
        ? 'M50,2 A48,48 0 1,1 49.9,2 Z'
        : `M50,50 L${x1},${y1} A48,48 0 ${sweep > 180 ? 1 : 0},1 ${x2},${y2} Z`,
    };
  });
  return (
    <div className="row" data-chart="pie"
      style={{ gap: 12, flexWrap: 'wrap' }}>
      <svg viewBox="0 0 100 100" width={110} height={110} role="img"
        aria-label={tr('dashboards.pieChart')}>
        {slices.map((slice) => (
          <path key={slice.label} d={slice.path} fill={slice.color} />))}
      </svg>
      <div>
        {slices.map((slice) => (
          <div key={slice.label} className="row" style={{ gap: 6 }}>
            <span style={{ width: 10, height: 10, borderRadius: 2, flex: '0 0 auto', background: slice.color }} />
            <span>{displayLabel(slice.label)}</span><strong>{slice.value}</strong>
          </div>))}
      </div>
    </div>
  );
}

function LinePoints({ points }: {
  points: { label: string; value: number }[];
}) {
  const max = Math.max(1, ...points.map((p) => p.value));
  const coords = points.map((p, i) => {
    const x = points.length <= 1 ? 50 : (i / (points.length - 1)) * 96 + 2;
    const y = 56 - (p.value / max) * 50;
    return `${x},${y}`;
  }).join(' ');
  return (
    <div data-chart="line">
      <svg viewBox="0 0 100 60" width="100%" height={110}
        preserveAspectRatio="none" role="img" aria-label={tr('dashboards.lineChart')}>
        <polyline points={coords} fill="none" stroke="var(--ds-chart-1)"
          strokeWidth={2} vectorEffect="non-scaling-stroke" />
      </svg>
      <div className="row" style={{ gap: 8, flexWrap: 'wrap' }}>
        {points.map((p) => (
          <span key={p.label} className="muted">
            {displayLabel(p.label)}: {p.value}
          </span>))}
      </div>
    </div>
  );
}

export function DashboardsPanel({ identity }: { identity: Identity }) {
  const slaAllowed = useSlaAllowed(identity);
  const { permissions } = usePermissions(identity);
  const canWrite = can(permissions, 'dashboardWrite');
  const [dashboards, setDashboards] = useState<Dashboard[]>([]);
  const [selectedKey, setSelectedKey] = useState<string>();
  const [editing, setEditing] = useState(false);
  const [refreshKey, setRefreshKey] = useState(0);
  const [createOpen, setCreateOpen] = useState(false);
  const [name, setName] = useState('');
  const [widgetOpen, setWidgetOpen] = useState(false);
  const [draft, setDraft] = useState<Partial<DashboardWidget>>(
    { type: 'kpi', source: 'cases', span: 4, title: '' });
  const [catalog, setCatalog] = useState<
    { key: string; name: string; type: string }[]>([]);
  // Mobile: widget một cột toàn ngang thay vì span/12 bị bóp nhỏ.
  const [narrow, setNarrow] = useState(
    () => window.matchMedia('(max-width: 640px)').matches);
  useEffect(() => {
    const mq = window.matchMedia('(max-width: 640px)');
    const onChange = () => setNarrow(mq.matches);
    mq.addEventListener('change', onChange);
    return () => mq.removeEventListener('change', onChange);
  }, []);
  useEffect(() => {
    if (!widgetOpen) return;
    api(identity, '/api/platform-api/dashboard-component-definitions')
      .then((result: any) => setCatalog(result.items ?? []))
      .catch(() => setCatalog([]));
  }, [identity, widgetOpen]);

  const load = useCallback(async () => {
    try {
      const list: Dashboard[] = await api(identity, '/api/dashboards');
      setDashboards(list);
      setSelectedKey((k) => k && list.some((d) => d.key === k) ? k : list[0]?.key);
    } catch (e) { toastApiError(e); }
  }, [identity]);
  useEffect(() => { void load(); }, [load]);

  const selected = dashboards.find((d) => d.key === selectedKey);
  const save = async (d: Dashboard) => {
    const updated = await api(identity, `/api/dashboards/${d.key}`,
      { method: 'PUT', body: JSON.stringify(d) });
    setDashboards((all) => all.map((x) => x.key === d.key ? updated : x));
  };

  return (
    <>
    <section className="card" data-region="dashboard.overview"
      style={{ marginBottom: 16 }}>
      <div className="row dashboard-head">
        <h2 style={{
          margin: 0, display: 'inline-flex', alignItems: 'center', gap: 8,
        }}><BarChartOutlined aria-hidden /> {tr('dashboards.myDashboards')}</h2>
        {/* UI Gate 2026-12-24: mobile selector một hàng trọn,
            cụm icon một hàng riêng căn phải — không còn 2 icon
            rơi xuống hàng lẻ (styles.css .dashboard-head-*). */}
        {dashboards.length > 0 && (
        <div className="dashboard-head-controls">
          <Select showSearch optionFilterProp="searchText"
            className="dashboard-head-select"
            aria-label={tr('dashboards.selectADashboard')}
            value={selectedKey} placeholder={tr('dashboards.selectADashboard')}
            options={dashboards.map((d) => ({
              value: d.key, searchText: d.name,
              label: d.favorite
                ? <><CanonicalIcon action="star" context="inline" /> {d.name}</>
                : d.name }))}
            onChange={setSelectedKey} />
          <span className="dashboard-head-icons">
          {canWrite && (
          <DsIconBtn label={tr('dashboards.newDashboard')}
            icon={<CanonicalIcon action="plus" />} dataIcon="plus"
            onClick={() => setCreateOpen(true)} />
          )}
          {selected && <>
            {canWrite && (
            <DsIconBtn label={tr('common.favorite')}
              icon={selected.favorite
                ? <StarFilled aria-hidden /> : <StarOutlined aria-hidden />}
              dataIcon="star" active={selected.favorite}
              onClick={() => void save({ ...selected, favorite: !selected.favorite })} />
            )}
            {canWrite && (
            <DsIconBtn label={tr('common.duplicate')}
              icon={<CopyOutlined aria-hidden />} dataIcon="copy"
              onClick={async () => {
                const copy = await api(identity, `/api/dashboards/${selected.key}/duplicate`,
                  { method: 'POST' });
                await load(); setSelectedKey(copy.key);
              }} />
            )}
            <DsIconBtn label={tr('common.refresh')}
              icon={<CanonicalIcon action="refresh" />} dataIcon="refresh"
              onClick={() => setRefreshKey((k) => k + 1)} />
            {canWrite && selected.mine && <DsIconBtn label={tr('common.edit')}
              icon={<EditOutlined aria-hidden />} dataIcon="edit"
              active={editing}
              onClick={() => setEditing(!editing)} />}
            {canWrite && selected.mine && editing && <DsIconBtn
              label={tr('dashboards.deleteDashboard')}
              icon={<DeleteOutlined aria-hidden />} dataIcon="trash" danger
              onClick={async () => {
                await api(identity, `/api/dashboards/${selected.key}`, { method: 'DELETE' });
                setEditing(false); await load();
              }} />}
          </>}
          </span>
        </div>
        )}
      </div>

      {!selected && (
        <div className="empty-state" role="status">
          <BarChartOutlined aria-hidden />
          <span className="muted">
            {tr('common.noData')}
          </span>
          {canWrite && (
          <Btn variant="primary"
            icon={<CanonicalIcon action="plus" />} dataIcon="plus"
            onClick={() => setCreateOpen(true)}>
            {tr('dashboards.newDashboard')}
          </Btn>
          )}
        </div>
      )}
      {selected && (
        <div style={{ display: 'grid',
          gridTemplateColumns: narrow
            ? 'minmax(0,1fr)' : 'repeat(12, minmax(0,1fr))',
          gap: 12, marginTop: 12 }}>
          {selected.widgets.map((w) => (
            <WidgetView key={w.id} identity={identity} dashboard={selected} widget={w} narrow={narrow}
              refreshKey={refreshKey} editing={canWrite && editing && selected.mine}
              onToggleFavorite={() => void save({ ...selected, widgets: selected.widgets.map(
                (x) => x.id === w.id ? { ...x, favorite: !x.favorite } : x) })}
              onRemove={() => void save({ ...selected,
                widgets: selected.widgets.filter((x) => x.id !== w.id) })} />
          ))}
          {selected.widgets.length === 0 && !editing && (
            <div className="empty-state" role="status"
              style={{ gridColumn: '1 / -1' }}>
              <BarChartOutlined aria-hidden />
              <span className="muted">{tr('common.noData')}</span>
              {selected.mine && (
                <Btn variant="primary" aria-label={tr('dashboards.widget')}
                  icon={<CanonicalIcon action="plus" />} dataIcon="plus"
                  onClick={() => { setEditing(true); setWidgetOpen(true); }}>
                  {tr('dashboards.widget')}
                </Btn>
              )}
            </div>
          )}
          {editing && selected.mine && (
            <Btn variant="secondary" className="dashboard-add-widget"
              aria-label={tr('dashboards.widget')}
              style={{ gridColumn: narrow ? '1 / -1' : 'span 4', minHeight: 90 }}
              onClick={() => setWidgetOpen(true)}>
              <CanonicalIcon action="plus" /> {tr('dashboards.widget')}
            </Btn>)}
        </div>)}

      <Modal title={tr('dashboards.newDashboard')} open={createOpen} onCancel={() => setCreateOpen(false)}
        onOk={async () => {
          const created = await api(identity, '/api/dashboards',
            { method: 'POST', body: JSON.stringify({ name, widgets: [] }) });
          setCreateOpen(false); setName(''); await load();
          setSelectedKey(created.key); setEditing(true);
        }}>
        <Input placeholder={tr('dashboards.dashboardName')}
          aria-label={tr('dashboards.dashboardName')} value={name}
          onChange={(e) => setName(e.target.value)} />
      </Modal>

      <Drawer title={tr('dashboards.widget')} open={widgetOpen} onClose={() => setWidgetOpen(false)} size={340}>
        <Space direction="vertical" style={{ width: '100%' }}>
          <Input placeholder={tr('common.title')}
            aria-label={tr('common.title')} value={draft.title}
            onChange={(e) => setDraft({ ...draft, title: e.target.value })} />
          <Select style={{ width: '100%' }} value={draft.type}
            aria-label={tr('common.type')} options={TYPES.map((o) => ({ ...o }))}
            onChange={(type) => setDraft({ ...draft, type })} />
          {draft.type === 'component' ? (
            <>
              <Select style={{ width: '100%' }} placeholder={tr('common.component')}
                aria-label={tr('common.component')} value={draft.componentKey}
                options={catalog.map((c) => ({
                  value: c.key, label: `${c.name} (${c.type})`,
                }))}
                onChange={(componentKey) => setDraft({
                  ...draft, componentKey,
                  title: draft.title || catalog.find(
                    (c) => c.key === componentKey)?.name || '',
                })} />
              <Input placeholder={tr('dashboards.pinVersionBlankLatest')}
                aria-label={tr('dashboards.ghimVersion')} inputMode="numeric"
                onChange={(e) => setDraft({
                  ...draft,
                  pinnedVersion: e.target.value
                    ? Number(e.target.value) : undefined,
                })} />
            </>
          ) : (
            <Select style={{ width: '100%' }} value={draft.source}
              aria-label={tr('common.source')} options={SOURCES.map((o) => ({ ...o }))}
              onChange={(source) => setDraft({ ...draft, source })} />
          )}
          <Select style={{ width: '100%' }} placeholder={tr('common.groupBy')}
            aria-label={tr('common.groupBy')} allowClear
            options={(FIELDS[draft.source ?? 'cases'])
              .map((f) => ({ value: f, label: fieldLabel(f) }))}
            onChange={(labelField) => setDraft({ ...draft, labelField })} />
          <Select style={{ width: '100%' }} placeholder={tr('dashboards.width')}
            aria-label={tr('dashboards.width')} value={draft.span}
            options={[3, 4, 6, 8, 12].map((s) => ({ value: s, label: `${s}/12` }))}
            onChange={(span) => setDraft({ ...draft, span })} />
          <Input placeholder={tr('dashboards.filterFieldEGStatus')}
            aria-label={tr('dashboards.filterFieldEGStatus')}
            onChange={(e) => setDraft({ ...draft, filterField: e.target.value })} />
          <Input placeholder={tr('common.filterValue')}
            aria-label={tr('common.filterValue')}
            onChange={(e) => setDraft({ ...draft, filterValue: e.target.value })} />
          <Btn variant="primary" style={{ width: '100%' }}
            onClick={async () => {
            if (!selected) return;
            const widget: DashboardWidget = draft.type === 'component'
              ? {
                id: `w${Date.now().toString(36)}`, type: 'component',
                title: draft.title || 'Component', source: 'component',
                span: draft.span ?? 4,
                componentKey: draft.componentKey,
                pinnedVersion: draft.pinnedVersion,
              }
              : {
                id: `w${Date.now().toString(36)}`, type: draft.type ?? 'kpi',
                title: draft.title || 'Widget', source: draft.source ?? 'cases',
                span: draft.span ?? 4, labelField: draft.labelField,
                filterField: draft.filterField || undefined,
                filterValue: draft.filterValue || undefined,
                columns: (FIELDS[draft.source ?? 'cases']).slice(0, 5)
                  .map((f) => ({ field: f, label: fieldLabel(f) })),
              };
            await save({ ...selected, widgets: [...selected.widgets, widget] });
            setWidgetOpen(false);
          }}>{tr('common.add9b1c')}</Btn>
        </Space>
      </Drawer>
    </section>
    {slaAllowed && (<section aria-label="SLA">
      <h2 style={{
        margin: '0 0 12px', display: 'flex', alignItems: 'center',
        gap: 8, fontSize: 16,
      }}>SLA</h2>
      <div style={{
        display: 'grid', gap: 16, alignItems: 'stretch',
        gridTemplateColumns: narrow
          ? 'minmax(0,1fr)' : 'repeat(2, minmax(0,1fr))',
      }}>
        <SlaOverviewPanel identity={identity} />
        <SlaMultilevelPanel identity={identity} variant="overview" />
      </div>
      <div style={{ marginTop: 16 }}>
        <SlaFailedSignalsPanel identity={identity} />
      </div>
    )</section>)}
    </>
  );
}
