import { useCallback, useEffect, useState } from 'react';
import { Button, Drawer, Input, Modal, Select, Space, Tooltip, message } from 'antd';
import {
  BarChartOutlined, CopyOutlined, DeleteOutlined, EditOutlined, PlusOutlined,
  ReloadOutlined, StarFilled, StarOutlined,
} from '@ant-design/icons';
import { Identity } from '../api/types';
import { identityHeaders } from '../formspike/api';
import { csrfHeaders } from '../api/identitySession';
import { IconBtn } from './ui';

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

const SOURCES = [
  { value: 'cases', label: 'Case' }, { value: 'processes', label: 'Process' },
  { value: 'tasks', label: 'Task' }, { value: 'slaDefinitions', label: 'SLA' },
];
const TYPES = [
  { value: 'kpi', label: 'KPI' }, { value: 'chart', label: 'Biểu đồ' },
  { value: 'datatable', label: 'Bảng' }, { value: 'list', label: 'Danh sách' },
  { value: 'component', label: 'Component' },
];
const FIELDS: Record<string, string[]> = {
  cases: ['name', 'definitionKey', 'status', 'assignee', 'startDay', 'startMonth'],
  processes: ['name', 'definitionKey', 'status', 'assignee', 'startDay', 'startMonth'],
  tasks: ['name', 'definitionKey', 'status', 'assignee', 'createDay', 'dueDay'],
  slaDefinitions: ['key', 'name', 'type', 'calendarKey'],
};

async function api(identity: Identity, path: string, init?: RequestInit) {
  const res = await fetch(path, {
    ...init,
    headers: { 'Content-Type': 'application/json', ...identityHeaders(identity),
      ...csrfHeaders(), ...(init?.headers as object) },
  });
  if (!res.ok) throw new Error((await res.text()).slice(0, 200) || `HTTP ${res.status}`);
  return res.status === 204 ? null : res.json();
}

function WidgetView({ identity, dashboard, widget, refreshKey, onToggleFavorite, editing, onRemove }: {
  identity: Identity; dashboard: Dashboard; widget: DashboardWidget; refreshKey: number;
  onToggleFavorite: () => void; editing: boolean; onRemove: () => void;
}) {
  const [data, setData] = useState<any>(null);
  const [keyword, setKeyword] = useState('');
  const [sort, setSort] = useState<string | undefined>();
  const [visibleCols, setVisibleCols] = useState<string[] | undefined>();
  const load = useCallback(async () => {
    const q = new URLSearchParams({ perPage: '10' });
    if (keyword) q.set('keyword', keyword);
    if (sort) q.set('sorts', sort);
    try {
      setData(widget.type === 'component'
        ? await api(identity,
          `/api/dashboards/${dashboard.key}/components/${widget.id}/query`,
          { method: 'POST', body: JSON.stringify({ perPage: 10 }) })
        : await api(identity,
          `/api/dashboards/${dashboard.key}/widgets/${widget.id}/data?${q}`));
    } catch (e) { message.error(String(e)); }
  }, [identity, dashboard.key, widget.id, widget.type, keyword, sort]);
  useEffect(() => { void load(); }, [load, refreshKey]);

  const items: any[] = data?.items ?? [];
  const allCols = widget.columns?.length ? widget.columns
    : Object.keys(items[0] ?? {}).slice(0, 6).map((f) => ({ field: f, label: f }));
  const cols = visibleCols ? allCols.filter((c) => visibleCols.includes(c.field)) : allCols;
  const points: { label: string; value: number }[] = data?.points ?? [];
  const max = Math.max(1, ...points.map((p) => p.value));

  return (
    <div className="card" style={{ gridColumn: `span ${widget.span}`, minWidth: 0, overflow: 'hidden' }}>
      <div className="row" style={{ justifyContent: 'space-between', flexWrap: 'nowrap' }}>
        <strong style={{ overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>
          {widget.title}</strong>
        <span className="row" style={{ gap: 2, flexWrap: 'nowrap' }}>
          <IconBtn label="Yêu thích" onClick={onToggleFavorite}>
            {widget.favorite ? <StarFilled /> : <StarOutlined />}</IconBtn>
          <IconBtn label="Tải lại" onClick={() => void load()}><ReloadOutlined /></IconBtn>
          {editing && <IconBtn label="Xoá widget" danger onClick={onRemove}><DeleteOutlined /></IconBtn>}
        </span>
      </div>
      {(widget.updateAvailable || data?.updateAvailable) && (
        <span className="badge">Có bản mới</span>)}
      {widget.componentMissing && (
        <span className="badge">Component đã bị xoá</span>)}
      {(widget.type === 'kpi'
        || (widget.type === 'component'
          && (data?.type ?? widget.componentType) === 'value')) && (
        <div style={{ fontSize: 36, fontWeight: 700 }}>{data?.value ?? '—'}</div>)}
      {widget.type === 'component'
        && (data?.type ?? widget.componentType) === 'pieChart'
        && <PiePoints points={points} />}
      {widget.type === 'component'
        && (data?.type ?? widget.componentType) === 'lineChart'
        && <LinePoints points={points} />}
      {(widget.type === 'chart'
        || (widget.type === 'component'
          && (data?.type ?? widget.componentType) === 'barChart'))
        && points.map((p) => (
        <div key={p.label} className="row" style={{ gap: 8, flexWrap: 'nowrap' }}>
          <span style={{ width: 110, overflow: 'hidden', textOverflow: 'ellipsis',
            whiteSpace: 'nowrap' }}>{p.label}</span>
          <span style={{ height: 14, background: 'var(--accent, #1677ff)',
            width: `${Math.max(2, (p.value / max) * 55)}%` }} />
          <span>{p.value}</span>
        </div>))}
      {(widget.type === 'datatable' || widget.type === 'list'
        || (widget.type === 'component'
          && (data?.type ?? widget.componentType) === 'table')) && (
        <>
          <div className="row" style={{ gap: 6, marginBottom: 8 }}>
            <Input.Search size="small" placeholder="Lọc" style={{ width: 150 }}
              onSearch={setKeyword} allowClear />
            <Select size="small" placeholder="Sắp xếp" style={{ width: 150 }} allowClear
              options={allCols.flatMap((c) => [
                { value: `${c.field}:asc`, label: `${c.label} ↑` },
                { value: `${c.field}:desc`, label: `${c.label} ↓` }])}
              onChange={setSort} />
            {widget.type === 'datatable' && (
              <Select size="small" mode="multiple" placeholder="Cột" style={{ minWidth: 130 }}
                options={allCols.map((c) => ({ value: c.field, label: c.label }))}
                onChange={(v) => setVisibleCols(v.length ? v : undefined)} />)}
          </div>
          <div style={{ overflowX: 'auto' }}>
            {widget.type === 'list' ? items.map((row, i) => (
              <div key={i} style={{ padding: '4px 0', borderBottom: '1px solid var(--border, #eee)' }}>
                {String(row.name ?? row.key ?? row.id ?? '')}
                <span className="muted"> {String(row.status ?? row.definitionKey ?? '')}</span>
              </div>)) : (
              <table><thead><tr>{cols.map((c) => <th key={c.field}>{c.label}</th>)}</tr></thead>
                <tbody>{items.map((row, i) => (
                  <tr key={i}>{cols.map((c) => (
                    <td key={c.field}>{String(row[c.field] ?? '—')}</td>))}</tr>))}
                </tbody></table>)}
          </div>
          <div className="muted">{data?.total ?? 0} dòng</div>
        </>)}
    </div>
  );
}

const PIE_COLORS = ['#0f766e', '#2563eb', '#d97706', '#dc2626', '#7c3aed',
  '#0891b2', '#65a30d', '#db2777'];

function PiePoints({ points }: {
  points: { label: string; value: number }[];
}) {
  const total = Math.max(1, points.reduce((sum, p) => sum + p.value, 0));
  let angle = -90;
  const slices = points.map((p, i) => {
    const sweep = (p.value / total) * 360;
    const start = angle;
    angle += sweep;
    const rad = (deg: number) => (deg * Math.PI) / 180;
    const x1 = 50 + 48 * Math.cos(rad(start));
    const y1 = 50 + 48 * Math.sin(rad(start));
    const x2 = 50 + 48 * Math.cos(rad(angle));
    const y2 = 50 + 48 * Math.sin(rad(angle));
    return {
      ...p, color: PIE_COLORS[i % PIE_COLORS.length],
      path: sweep >= 359.9
        ? 'M50,2 A48,48 0 1,1 49.9,2 Z'
        : `M50,50 L${x1},${y1} A48,48 0 ${sweep > 180 ? 1 : 0},1 ${x2},${y2} Z`,
    };
  });
  return (
    <div className="row" style={{ gap: 12, flexWrap: 'nowrap' }}>
      <svg viewBox="0 0 100 100" width={110} height={110} role="img"
        aria-label="Pie chart">
        {slices.map((slice) => (
          <path key={slice.label} d={slice.path} fill={slice.color} />))}
      </svg>
      <div>
        {slices.map((slice) => (
          <div key={slice.label} className="row" style={{ gap: 6 }}>
            <span style={{ width: 10, height: 10, background: slice.color }} />
            <span>{slice.label}</span><strong>{slice.value}</strong>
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
    <div>
      <svg viewBox="0 0 100 60" width="100%" height={110}
        preserveAspectRatio="none" role="img" aria-label="Line chart">
        <polyline points={coords} fill="none" stroke="#0f766e"
          strokeWidth={2} vectorEffect="non-scaling-stroke" />
      </svg>
      <div className="row" style={{ gap: 8, flexWrap: 'wrap' }}>
        {points.map((p) => (
          <span key={p.label} className="muted">
            {p.label}: {p.value}
          </span>))}
      </div>
    </div>
  );
}

export function DashboardsPanel({ identity }: { identity: Identity }) {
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
    } catch (e) { message.error(String(e)); }
  }, [identity]);
  useEffect(() => { void load(); }, [load]);

  const selected = dashboards.find((d) => d.key === selectedKey);
  const save = async (d: Dashboard) => {
    const updated = await api(identity, `/api/dashboards/${d.key}`,
      { method: 'PUT', body: JSON.stringify(d) });
    setDashboards((all) => all.map((x) => x.key === d.key ? updated : x));
  };

  return (
    <section className="card" style={{ marginBottom: 16 }}>
      <div className="row" style={{ justifyContent: 'space-between' }}>
        <h2 style={{ margin: 0 }}><BarChartOutlined /> Dashboards</h2>
        <Space wrap>
          <Select style={{ minWidth: 200 }} value={selectedKey} placeholder="Chọn dashboard"
            options={dashboards.map((d) => ({
              value: d.key, label: `${d.favorite ? '★ ' : ''}${d.name}` }))}
            onChange={setSelectedKey} />
          <Tooltip title="Dashboard mới"><Button icon={<PlusOutlined />}
            onClick={() => setCreateOpen(true)} /></Tooltip>
          {selected && <>
            <Tooltip title="Yêu thích"><Button
              icon={selected.favorite ? <StarFilled /> : <StarOutlined />}
              onClick={() => void save({ ...selected, favorite: !selected.favorite })} /></Tooltip>
            <Tooltip title="Nhân bản"><Button icon={<CopyOutlined />} onClick={async () => {
              const copy = await api(identity, `/api/dashboards/${selected.key}/duplicate`,
                { method: 'POST' });
              await load(); setSelectedKey(copy.key);
            }} /></Tooltip>
            <Tooltip title="Tải lại"><Button icon={<ReloadOutlined />}
              onClick={() => setRefreshKey((k) => k + 1)} /></Tooltip>
            {selected.mine && <Tooltip title="Sửa"><Button icon={<EditOutlined />}
              type={editing ? 'primary' : 'default'}
              onClick={() => setEditing(!editing)} /></Tooltip>}
            {selected.mine && editing && <Tooltip title="Xoá dashboard"><Button danger
              icon={<DeleteOutlined />} onClick={async () => {
                await api(identity, `/api/dashboards/${selected.key}`, { method: 'DELETE' });
                setEditing(false); await load();
              }} /></Tooltip>}
          </>}
        </Space>
      </div>

      {!selected && <p className="muted">Chưa có dashboard. Bấm + để tạo.</p>}
      {selected && (
        <div style={{ display: 'grid', gridTemplateColumns: 'repeat(12, minmax(0,1fr))',
          gap: 12, marginTop: 12 }}>
          {selected.widgets.map((w) => (
            <WidgetView key={w.id} identity={identity} dashboard={selected} widget={w}
              refreshKey={refreshKey} editing={editing && selected.mine}
              onToggleFavorite={() => void save({ ...selected, widgets: selected.widgets.map(
                (x) => x.id === w.id ? { ...x, favorite: !x.favorite } : x) })}
              onRemove={() => void save({ ...selected,
                widgets: selected.widgets.filter((x) => x.id !== w.id) })} />
          ))}
          {editing && selected.mine && (
            <Button type="dashed" icon={<PlusOutlined />} style={{ gridColumn: 'span 4', minHeight: 90 }}
              onClick={() => setWidgetOpen(true)}>Widget</Button>)}
        </div>)}

      <Modal title="Dashboard mới" open={createOpen} onCancel={() => setCreateOpen(false)}
        onOk={async () => {
          const created = await api(identity, '/api/dashboards',
            { method: 'POST', body: JSON.stringify({ name, widgets: [] }) });
          setCreateOpen(false); setName(''); await load();
          setSelectedKey(created.key); setEditing(true);
        }}>
        <Input placeholder="Tên dashboard" value={name}
          onChange={(e) => setName(e.target.value)} />
      </Modal>

      <Drawer title="Widget" open={widgetOpen} onClose={() => setWidgetOpen(false)} width={340}>
        <Space direction="vertical" style={{ width: '100%' }}>
          <Input placeholder="Tiêu đề" value={draft.title}
            onChange={(e) => setDraft({ ...draft, title: e.target.value })} />
          <Select style={{ width: '100%' }} value={draft.type} options={TYPES}
            onChange={(type) => setDraft({ ...draft, type })} />
          {draft.type === 'component' ? (
            <>
              <Select style={{ width: '100%' }} placeholder="Component"
                aria-label="Component" value={draft.componentKey}
                options={catalog.map((c) => ({
                  value: c.key, label: `${c.name} (${c.type})`,
                }))}
                onChange={(componentKey) => setDraft({
                  ...draft, componentKey,
                  title: draft.title || catalog.find(
                    (c) => c.key === componentKey)?.name || '',
                })} />
              <Input placeholder="Ghim version (trống = mới nhất)"
                aria-label="Ghim version" inputMode="numeric"
                onChange={(e) => setDraft({
                  ...draft,
                  pinnedVersion: e.target.value
                    ? Number(e.target.value) : undefined,
                })} />
            </>
          ) : (
            <Select style={{ width: '100%' }} value={draft.source} options={SOURCES}
              onChange={(source) => setDraft({ ...draft, source })} />
          )}
          <Select style={{ width: '100%' }} placeholder="Nhóm theo" allowClear
            options={(FIELDS[draft.source ?? 'cases']).map((f) => ({ value: f, label: f }))}
            onChange={(labelField) => setDraft({ ...draft, labelField })} />
          <Select style={{ width: '100%' }} placeholder="Chiều rộng" value={draft.span}
            options={[3, 4, 6, 8, 12].map((s) => ({ value: s, label: `${s}/12` }))}
            onChange={(span) => setDraft({ ...draft, span })} />
          <Input placeholder="Trường lọc (vd status)"
            onChange={(e) => setDraft({ ...draft, filterField: e.target.value })} />
          <Input placeholder="Giá trị lọc"
            onChange={(e) => setDraft({ ...draft, filterValue: e.target.value })} />
          <Button type="primary" block onClick={async () => {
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
                  .map((f) => ({ field: f, label: f })),
              };
            await save({ ...selected, widgets: [...selected.widgets, widget] });
            setWidgetOpen(false);
          }}>Thêm</Button>
        </Space>
      </Drawer>
    </section>
  );
}
