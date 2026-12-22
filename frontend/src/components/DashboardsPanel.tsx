import { t as tr } from '../i18n';
import { useCallback, useEffect, useState } from 'react';
import { Button, Drawer, Input, Modal, Select, Space, Tooltip } from 'antd';
import {
  BarChartOutlined, CopyOutlined, DeleteOutlined, EditOutlined, PlusOutlined,
  ReloadOutlined, StarFilled, StarOutlined,
} from '@ant-design/icons';
import { Identity } from '../api/types';
import { identityHeaders } from '../formspike/api';
import { csrfHeaders } from '../api/identitySession';
import { IconBtn, Pager, toastApiError } from './ui';
import { SlaOverviewPanel } from './sla-phase1/SlaOverviewPanel';
import { SlaMultilevelPanel } from './sla-multilevel/SlaMultilevelPanel';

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
};
const statusText = (value: unknown): string => {
  const raw = String(value ?? '');
  const key = STATUS_KEYS[raw.toLowerCase()];
  return key ? tr(key as Parameters<typeof tr>[0]) : raw;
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
    : Object.keys(items[0] ?? {}).slice(0, 6).map((f) => ({ field: f, label: f }));
  const cols = visibleCols ? allCols.filter((c) => visibleCols.includes(c.field)) : allCols;
  const points: { label: string; value: number }[] = data?.points ?? [];
  const max = Math.max(1, ...points.map((p) => p.value));

  return (
    <div className="card" style={{ gridColumn: narrow ? '1 / -1' : `span ${widget.span}`, minWidth: 0, overflow: 'hidden', padding: 14 }}>
      <div className="row" style={{ justifyContent: 'space-between', flexWrap: 'nowrap' }}>
        <strong style={{ overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>
          {widget.title}</strong>
        <span className="row" style={{ gap: 2, flexWrap: 'nowrap' }}>
          <IconBtn label={tr('common.favorite')} onClick={onToggleFavorite}>
            {widget.favorite ? <StarFilled /> : <StarOutlined />}</IconBtn>
          <IconBtn label={tr('common.refresh')} onClick={() => void load()}><ReloadOutlined /></IconBtn>
          {editing && <IconBtn label={tr('dashboards.deleteWidget')} danger onClick={onRemove}><DeleteOutlined /></IconBtn>}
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
        && <PiePoints points={points} />}
      {widget.type === 'component'
        && (data?.type ?? widget.componentType) === 'lineChart'
        && <LinePoints points={points} />}
      {(widget.type === 'chart'
        || (widget.type === 'component'
          && (data?.type ?? widget.componentType) === 'barChart'))
        && (points.length === 0 && data
          ? <p className="muted" style={{ margin: '6px 0 0' }}>
              {tr('common.noData')}</p>
          : points.map((p) => (
        <div key={p.label} className="row" style={{ gap: 8, flexWrap: 'nowrap' }}>
          <span style={{ flex: '0 1 110px', minWidth: 56, overflow: 'hidden',
            textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>{statusText(p.label)}</span>
          <span style={{ height: 14, background: 'var(--ds-primary, #0e7490)',
            width: `${Math.max(2, (p.value / max) * 55)}%` }} />
          <span>{p.value}</span>
        </div>)))}
      {(widget.type === 'datatable' || widget.type === 'list'
        || (widget.type === 'component'
          && (data?.type ?? widget.componentType) === 'table')) && (
        <>
          <div className="row" style={{ gap: 6, marginBottom: 8 }}>
            <Input.Search size="small" placeholder={tr('common.filter')}
              style={{ flex: '1 1 130px', minWidth: 0, maxWidth: 220 }}
              onSearch={setKeyword} allowClear />
            <Select size="small" placeholder={tr('common.sort')}
              style={{ flex: '1 1 130px', minWidth: 0, maxWidth: 220 }} allowClear
              options={allCols.flatMap((c) => [
                { value: `${c.field}:asc`, label: `${c.label} ↑` },
                { value: `${c.field}:desc`, label: `${c.label} ↓` }])}
              onChange={setSort} />
            {widget.type === 'datatable' && (
              <Select size="small" mode="multiple" placeholder={tr('form.columns')} style={{ minWidth: 130 }}
                options={allCols.map((c) => ({ value: c.field, label: c.label }))}
                onChange={(v) => setVisibleCols(v.length ? v : undefined)} />)}
          </div>
          <div style={{ overflowX: 'auto' }}>
            {widget.type === 'list' ? items.map((row, i) => (
              <div key={i} style={{
                padding: '5px 0', display: 'flex', gap: 12,
                alignItems: 'baseline',
                borderBottom: '1px solid var(--border, #eee)',
              }}>
                <span style={{
                  flex: '1 1 auto', minWidth: 0, overflow: 'hidden',
                  textOverflow: 'ellipsis', whiteSpace: 'nowrap',
                }}>{String(row.name ?? row.key ?? row.id ?? '')}</span>
                <span className="muted" style={{
                  flex: '0 0 auto', whiteSpace: 'nowrap', fontSize: 12.5,
                }}>{row.status
                  ? statusText(row.status)
                  : String(row.definitionKey ?? '')}</span>
              </div>)) : (
              <table className="ds-table"><thead><tr>{cols.map((c) => <th key={c.field}>{c.label}</th>)}</tr></thead>
                <tbody>{items.map((row, i) => (
                  <tr key={i}>{cols.map((c) => (
                    <td key={c.field}>{c.field === 'status'
                      ? statusText(row[c.field])
                      : String(row[c.field] ?? '—')}</td>))}</tr>))}
                </tbody></table>)}
          </div>
          <div className="row" style={{ justifyContent: 'space-between' }}>
            <span className="muted">{data?.total ?? 0} {tr('common.rows')}</span>
            {widget.type !== 'component' && (
              <Pager page={page} perPage={10} total={data?.total ?? 0}
                onPage={setPage} />)}
          </div>
        </>)}
    </div>
  );
}

// Series bắt đầu từ teal chính, không xanh dương primary cũ (S9-D4).
const PIE_COLORS = ['#0e7490', '#d97706', '#65a30d', '#7c3aed',
  '#dc2626', '#0891b2', '#db2777', '#52616c'];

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
        aria-label={tr('dashboards.pieChart')}>
        {slices.map((slice) => (
          <path key={slice.label} d={slice.path} fill={slice.color} />))}
      </svg>
      <div>
        {slices.map((slice) => (
          <div key={slice.label} className="row" style={{ gap: 6 }}>
            <span style={{ width: 10, height: 10, borderRadius: 2, flex: '0 0 auto', background: slice.color }} />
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
        preserveAspectRatio="none" role="img" aria-label={tr('dashboards.lineChart')}>
        <polyline points={coords} fill="none" stroke="#0e7490"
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
    <section className="card" style={{ marginBottom: 16 }}>
      <div className="row" style={{
        justifyContent: 'space-between', flexWrap: 'wrap', gap: 8,
      }}>
        <h2 style={{
          margin: 0, display: 'inline-flex', alignItems: 'center', gap: 8,
        }}><BarChartOutlined aria-hidden /> {tr('dashboards.myDashboards')}</h2>
        {dashboards.length > 0 && (
        <Space style={{
          display: 'flex', flexWrap: 'nowrap', flex: '1 1 300px',
          justifyContent: 'flex-end', minWidth: 0,
        }}>
          <Select showSearch optionFilterProp="label"
            aria-label={tr('dashboards.selectADashboard')}
            style={{ flex: '1 1 140px', minWidth: 0, maxWidth: 260 }}
            value={selectedKey} placeholder={tr('dashboards.selectADashboard')}
            options={dashboards.map((d) => ({
              value: d.key, label: `${d.favorite ? '★ ' : ''}${d.name}` }))}
            onChange={setSelectedKey} />
          <Tooltip title={tr('dashboards.newDashboard')}><Button icon={<PlusOutlined />}
            onClick={() => setCreateOpen(true)} /></Tooltip>
          {selected && <>
            <Tooltip title={tr('common.favorite')}><Button
              icon={selected.favorite ? <StarFilled /> : <StarOutlined />}
              onClick={() => void save({ ...selected, favorite: !selected.favorite })} /></Tooltip>
            <Tooltip title={tr('common.duplicate')}><Button icon={<CopyOutlined />} onClick={async () => {
              const copy = await api(identity, `/api/dashboards/${selected.key}/duplicate`,
                { method: 'POST' });
              await load(); setSelectedKey(copy.key);
            }} /></Tooltip>
            <Tooltip title={tr('common.refresh')}><Button icon={<ReloadOutlined />}
              onClick={() => setRefreshKey((k) => k + 1)} /></Tooltip>
            {selected.mine && <Tooltip title={tr('common.edit')}><Button icon={<EditOutlined />}
              type={editing ? 'primary' : 'default'}
              onClick={() => setEditing(!editing)} /></Tooltip>}
            {selected.mine && editing && <Tooltip title={tr('dashboards.deleteDashboard')}><Button danger
              icon={<DeleteOutlined />} onClick={async () => {
                await api(identity, `/api/dashboards/${selected.key}`, { method: 'DELETE' });
                setEditing(false); await load();
              }} /></Tooltip>}
          </>}
        </Space>
        )}
      </div>

      {!selected && (
        <div className="empty-state" role="status">
          <BarChartOutlined aria-hidden />
          <span className="muted">
            {tr('common.noData')}
          </span>
          <Button type="primary" icon={<PlusOutlined aria-hidden />}
            onClick={() => setCreateOpen(true)}>
            {tr('dashboards.newDashboard')}
          </Button>
        </div>
      )}
      {selected && (
        <div style={{ display: 'grid',
          gridTemplateColumns: narrow
            ? 'minmax(0,1fr)' : 'repeat(12, minmax(0,1fr))',
          gap: 12, marginTop: 12 }}>
          {selected.widgets.map((w) => (
            <WidgetView key={w.id} identity={identity} dashboard={selected} widget={w} narrow={narrow}
              refreshKey={refreshKey} editing={editing && selected.mine}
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
                <Button type="primary" icon={<PlusOutlined aria-hidden />}
                  onClick={() => { setEditing(true); setWidgetOpen(true); }}>
                  {tr('dashboards.widget')}
                </Button>
              )}
            </div>
          )}
          {editing && selected.mine && (
            <Button type="dashed" icon={<PlusOutlined />}
              style={{ gridColumn: narrow ? '1 / -1' : 'span 4', minHeight: 90 }}
              onClick={() => setWidgetOpen(true)}>{tr('dashboards.widget')}</Button>)}
        </div>)}

      <Modal title={tr('dashboards.newDashboard')} open={createOpen} onCancel={() => setCreateOpen(false)}
        onOk={async () => {
          const created = await api(identity, '/api/dashboards',
            { method: 'POST', body: JSON.stringify({ name, widgets: [] }) });
          setCreateOpen(false); setName(''); await load();
          setSelectedKey(created.key); setEditing(true);
        }}>
        <Input placeholder={tr('dashboards.dashboardName')} value={name}
          onChange={(e) => setName(e.target.value)} />
      </Modal>

      <Drawer title={tr('dashboards.widget')} open={widgetOpen} onClose={() => setWidgetOpen(false)} size={340}>
        <Space direction="vertical" style={{ width: '100%' }}>
          <Input placeholder={tr('common.title')} value={draft.title}
            onChange={(e) => setDraft({ ...draft, title: e.target.value })} />
          <Select style={{ width: '100%' }} value={draft.type} options={TYPES.map((o) => ({ ...o }))}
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
            <Select style={{ width: '100%' }} value={draft.source} options={SOURCES.map((o) => ({ ...o }))}
              onChange={(source) => setDraft({ ...draft, source })} />
          )}
          <Select style={{ width: '100%' }} placeholder={tr('common.groupBy')} allowClear
            options={(FIELDS[draft.source ?? 'cases']).map((f) => ({ value: f, label: f }))}
            onChange={(labelField) => setDraft({ ...draft, labelField })} />
          <Select style={{ width: '100%' }} placeholder={tr('dashboards.width')} value={draft.span}
            options={[3, 4, 6, 8, 12].map((s) => ({ value: s, label: `${s}/12` }))}
            onChange={(span) => setDraft({ ...draft, span })} />
          <Input placeholder={tr('dashboards.filterFieldEGStatus')}
            onChange={(e) => setDraft({ ...draft, filterField: e.target.value })} />
          <Input placeholder={tr('common.filterValue')}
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
          }}>{tr('common.add9b1c')}</Button>
        </Space>
      </Drawer>
    </section>
    <section aria-label="SLA">
      <h2 style={{
        margin: '0 0 12px', display: 'flex', alignItems: 'center',
        gap: 8, fontSize: 16,
      }}>SLA</h2>
      <div style={{
        display: 'grid', gap: 16, alignItems: 'start',
        gridTemplateColumns: narrow
          ? 'minmax(0,1fr)' : 'repeat(2, minmax(0,1fr))',
      }}>
        <SlaOverviewPanel identity={identity} />
        <SlaMultilevelPanel identity={identity} variant="overview" />
      </div>
    </section>
    </>
  );
}
