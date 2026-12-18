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
  id: string; type: 'kpi' | 'chart' | 'datatable' | 'list'; title: string;
  source: string; span: number; labelField?: string; valueField?: string;
  aggregate?: string; filterField?: string; filterValue?: string;
  columns?: { field: string; label: string }[]; favorite?: boolean;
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
      setData(await api(identity,
        `/api/dashboards/${dashboard.key}/widgets/${widget.id}/data?${q}`));
    } catch (e) { message.error(String(e)); }
  }, [identity, dashboard.key, widget.id, keyword, sort]);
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
      {widget.type === 'kpi' && (
        <div style={{ fontSize: 36, fontWeight: 700 }}>{data?.value ?? '—'}</div>)}
      {widget.type === 'chart' && points.map((p) => (
        <div key={p.label} className="row" style={{ gap: 8, flexWrap: 'nowrap' }}>
          <span style={{ width: 110, overflow: 'hidden', textOverflow: 'ellipsis',
            whiteSpace: 'nowrap' }}>{p.label}</span>
          <span style={{ height: 14, background: 'var(--accent, #1677ff)',
            width: `${Math.max(2, (p.value / max) * 55)}%` }} />
          <span>{p.value}</span>
        </div>))}
      {(widget.type === 'datatable' || widget.type === 'list') && (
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
            <Button dashed icon={<PlusOutlined />} style={{ gridColumn: 'span 4', minHeight: 90 }}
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
          <Select style={{ width: '100%' }} value={draft.source} options={SOURCES}
            onChange={(source) => setDraft({ ...draft, source })} />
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
            const widget: DashboardWidget = {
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
