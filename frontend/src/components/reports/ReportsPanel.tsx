import { formatDate as formatDateIntl, t as tr } from '../../i18n';
import {
  ReactElement, useCallback, useEffect, useMemo, useRef, useState,
} from 'react';
import { Input, Segmented, Select, Tooltip } from 'antd';
import {
  BarChartOutlined, CheckSquareOutlined, FireOutlined, InboxOutlined,
  DatabaseOutlined, ReloadOutlined, RocketOutlined,
} from '@ant-design/icons';
import { Identity } from '../../api/types';
import { describeError } from '../../formspike/api';
import { IconBtn } from '../ui';
import { CanonicalIcon } from '../../icons';
import {
  ReportParams, ReportResult, SearchItem, searchReportsApi,
} from './api';
import {
  GROUP_BY_OPTIONS, HEAT_LEGEND, RANGE_PRESETS, REPORT_KEYS, REPORT_LABELS,
  RangePreset, STATUS_OPTIONS, colLabel, defaultGroupBy,
  heatCellStyle, isInstancesReport, itemSubtitle, itemTitle, presetRange,
  statusLabel,
} from './logic';
import { Btn, IconBtn as DsIconBtn, TextField } from '../../ui';
import { can, usePermissions } from '../../api/rbacPermissions';
// Work > Reports: 6 report thật trên search index — thẻ tổng, filter
// ngày/group-by/definition/state/status/assignee, bảng groups, instances,
// heat-map ma trận. Ít chữ, icon/button gọn.

const REPORT_ICONS: Record<string, ReactElement> = {
  'case-instance-count': <InboxOutlined aria-hidden />,
  'case-instances': <InboxOutlined aria-hidden />,
  'process-instance-count': <RocketOutlined aria-hidden />,
  'process-instances': <RocketOutlined aria-hidden />,
  'heat-map': <FireOutlined aria-hidden />,
  'human-tasks': <CheckSquareOutlined aria-hidden />,
};

const PER_PAGE = 20;

function formatDate(value?: string | null): string {
  if (!value) return '—';
  const date = new Date(value);
  return Number.isNaN(date.getTime()) ? value
    : formatDateIntl(date);
}

export function ReportsPanel({ identity, onOpenItem }: {
  identity: Identity;
  onOpenItem: (item: SearchItem) => void;
}) {
  const { permissions } = usePermissions(identity);
  const canRebuildIndex = can(permissions, 'searchRebuild');
  const [selected, setSelected] = useState<string>('case-instance-count');
  const [preset, setPreset] = useState<RangePreset>('7d');
  const [customFrom, setCustomFrom] = useState('');
  const [customTo, setCustomTo] = useState('');
  const [groupBy, setGroupBy] = useState(defaultGroupBy('case-instance-count'));
  const [bucket, setBucket] = useState('day');
  const [heatType, setHeatType] = useState('all');
  const [definitionKey, setDefinitionKey] = useState('');
  const [stateFilter, setStateFilter] = useState('');
  const [status, setStatus] = useState('');
  const [assignee, setAssignee] = useState('');
  const [page, setPage] = useState(0);
  const [totals, setTotals] = useState<Record<string, number>>({});
  const [result, setResult] = useState<ReportResult | null>(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [rebuildMsg, setRebuildMsg] = useState<
    { ok: boolean; text: string } | null>(null);
  const [rebuilding, setRebuilding] = useState(false);
  const [nonce, setNonce] = useState(0);
  const requestSeq = useRef(0);

  const range = useMemo(() => preset === 'custom'
    ? { from: customFrom || undefined, to: customTo || undefined }
    : presetRange(preset), [preset, customFrom, customTo]);

  // Text filter debounce: gõ không bắn request từng ký tự.
  const [debounced, setDebounced] = useState({ definitionKey, stateFilter, assignee });
  useEffect(() => {
    const timer = setTimeout(
      () => setDebounced({ definitionKey, stateFilter, assignee }), 400);
    return () => clearTimeout(timer);
  }, [definitionKey, stateFilter, assignee]);

  const baseParams: ReportParams = useMemo(() => ({
    ...range,
    definitionKey: debounced.definitionKey.trim() || undefined,
    state: debounced.stateFilter.trim() || undefined,
    status: status || undefined,
    assignee: debounced.assignee.trim() || undefined,
  }), [range, debounced, status]);

  const selectReport = (key: string) => {
    setSelected(key);
    setGroupBy(defaultGroupBy(key));
    setPage(0);
  };

  useEffect(() => { setPage(0); }, [baseParams, groupBy, bucket, heatType]);

  const load = useCallback(async () => {
    const seq = ++requestSeq.current;
    setLoading(true);
    try {
      const detailParams: ReportParams = {
        ...baseParams, groupBy,
        ...(selected === 'heat-map' ? { bucket, type: heatType } : {}),
        ...(isInstancesReport(selected) ? { page, perPage: PER_PAGE } : {}),
      };
      const [detail, ...cards] = await Promise.all([
        searchReportsApi.runReport(identity, selected, detailParams),
        ...REPORT_KEYS.map((key) => searchReportsApi
          .runReport(identity, key, { ...baseParams, perPage: 1 })
          .catch(() => null)),
      ]);
      if (seq !== requestSeq.current) return;
      setResult(detail);
      setError(null);
      const next: Record<string, number> = {};
      REPORT_KEYS.forEach((key, i) => {
        if (cards[i]) next[key] = cards[i]!.total;
      });
      next[selected] = detail.total;
      setTotals(next);
    } catch (loadError) {
      if (seq !== requestSeq.current) return;
      setError(describeError(loadError));
    } finally {
      if (seq === requestSeq.current) setLoading(false);
    }
  }, [identity, selected, baseParams, groupBy, bucket, heatType, page]);

  useEffect(() => { void load(); }, [load, nonce]);

  const rebuild = async () => {
    setRebuilding(true);
    setRebuildMsg(null);
    try {
      const job = await searchReportsApi.rebuildIndex(identity);
      setRebuildMsg(job.status === 'completed'
        ? { ok: true, text: String(job.indexed?.total ?? 0) }
        : { ok: false, text: String(job.error ?? job.status) });
      setNonce((n) => n + 1);
    } catch (rebuildError) {
      setRebuildMsg({ ok: false, text: describeError(rebuildError) });
    } finally {
      setRebuilding(false);
    }
  };

  const groups = result?.groups ?? [];
  const maxGroup = Math.max(1, ...groups.map((g) => g.count));
  const items = result?.items ?? [];
  const totalPages = Math.max(1, Math.ceil((result?.total ?? 0) / PER_PAGE));

  return (
    <section data-region="reports.panel" className="card reports-panel" style={{ marginBottom: 16 }}>
      <div className="reports-head">
        <h2 style={{ margin: 0 }}><BarChartOutlined aria-hidden /> {tr('reports.reports')}</h2>
        <span className="reports-head-actions">
          {rebuildMsg && (
            <span className="muted">
              <CanonicalIcon action={rebuildMsg.ok ? 'check' : 'x'}
                context="status" /> {rebuildMsg.text}
            </span>
          )}
          {canRebuildIndex && (
            <IconBtn label={tr('reports.rebuildIndex')} disabled={rebuilding}
              onClick={() => void rebuild()}>
              <DatabaseOutlined spin={rebuilding} />
            </IconBtn>
          )}
          <IconBtn label={tr('common.refresh')} onClick={() => setNonce((n) => n + 1)}>
            <ReloadOutlined spin={loading} />
          </IconBtn>
        </span>
      </div>

      <div className="work-report-grid reports-cards">
        {REPORT_KEYS.map((key) => (
          <Btn variant="ghost" key={key} type="button" aria-pressed={selected === key}
            className={`work-report-card${selected === key ? ' active' : ''}`}
            onClick={() => selectReport(key)}>
            {REPORT_ICONS[key]}
            <span>{REPORT_LABELS[key]}</span>
            <strong>{totals[key] ?? '—'}</strong>
          </Btn>
        ))}
      </div>

      <div className="reports-filters">
        <Segmented size="small" value={preset} options={RANGE_PRESETS.map((o) => ({ ...o }))}
          onChange={(value) => setPreset(value as RangePreset)} />
        {preset === 'custom' && (
          <>
            <TextField type="date" controlClassName="reports-date" aria-label={tr('common.from')}
              value={customFrom} onChange={(e) => setCustomFrom(e.target.value)} />
            <TextField type="date" controlClassName="reports-date" aria-label={tr('common.to')}
              value={customTo} onChange={(e) => setCustomTo(e.target.value)} />
          </>
        )}
        <Select size="small" className="reports-filter" aria-label={tr('common.groupBy')}
          value={groupBy} options={GROUP_BY_OPTIONS.map((o) => ({ ...o }))}
          onChange={setGroupBy} />
        {selected === 'heat-map' && (
          <>
            <Segmented size="small" value={bucket}
              options={[{ value: 'day', label: tr('reports.day') },
                { value: 'week', label: tr('reports.week') }]}
              onChange={(value) => setBucket(String(value))} />
            <Select size="small" className="reports-filter" aria-label={tr('common.type')}
              value={heatType} onChange={setHeatType}
              options={[{ value: 'all', label: tr('common.all') },
                { value: 'case', label: tr('common.case') },
                { value: 'process', label: tr('common.process') },
                { value: 'task', label: tr('common.task') }]} />
          </>
        )}
        <Input size="small" allowClear className="reports-filter"
          placeholder={tr('common.definitionKey')}
          aria-label={tr('common.definitionKey')}
          value={definitionKey}
          onChange={(e) => setDefinitionKey(e.target.value)} />
        <Select size="small" className="reports-filter" aria-label={tr('common.status')}
          value={status} options={STATUS_OPTIONS.map((o) => ({ ...o }))} onChange={setStatus} />
        <Input size="small" allowClear className="reports-filter"
          placeholder={tr('reports.stateFilter')}
          aria-label={tr('reports.stateFilter')}
          value={stateFilter}
          onChange={(e) => setStateFilter(e.target.value)} />
        <Input size="small" allowClear className="reports-filter"
          placeholder={tr('common.assignee')} aria-label={tr('common.assignee')}
          value={assignee} onChange={(e) => setAssignee(e.target.value)} />
      </div>

      {error && <div className="alert error" style={{ marginTop: 12 }}>{error}</div>}
      {loading && !result && <p className="muted">{tr('common.loading01fc')}</p>}

      {result && selected === 'heat-map' && (
        <HeatMap result={result} bucket={bucket} />
      )}

      {result && selected !== 'heat-map' && (
        <>
          <div className="reports-table-wrap">
            <table className="reports-table">
              <thead>
                <tr>
                  <th>{GROUP_BY_OPTIONS.find((o) => o.value === groupBy)?.label}</th>
                  <th className="num">{tr('reports.count')}</th>
                  {selected === 'human-tasks' && (<>
                    <th className="num">{tr('common.open')}</th>
                    <th className="num">{tr('common.done')}</th>
                    <th className="num">{tr('reports.overdue')}</th>
                  </>)}
                  <th className="reports-bar-col" aria-hidden />
                </tr>
              </thead>
              <tbody>
                {groups.map((group, i) => (
                  <tr key={`${group.key ?? ''}-${i}`}>
                    <td className="reports-group-label">{group.label}</td>
                    <td className="num"><strong>{group.count}</strong></td>
                    {selected === 'human-tasks' && (<>
                      <td className="num">{group.open ?? 0}</td>
                      <td className="num">{group.completed ?? 0}</td>
                      <td className={`num${(group.overdue ?? 0) > 0 ? ' reports-overdue' : ''}`}>
                        {group.overdue ?? 0}</td>
                    </>)}
                    <td className="reports-bar-col">
                      <span className="reports-bar"
                        style={{ width: `${Math.round(group.count / maxGroup * 100)}%` }} />
                    </td>
                  </tr>
                ))}
                {groups.length === 0 && (
                  <tr><td colSpan={6} className="muted reports-empty-cell">
                    {tr('reports.emptyForMetric')}</td></tr>
                )}
              </tbody>
            </table>
          </div>

          {isInstancesReport(selected) && (
            <>
              <div className="reports-items">
                {items.map((item) => (
                  <Btn variant="ghost" key={`${item.type}-${item.id}`} type="button"
                    className="reports-item" onClick={() => onOpenItem(item)}>
                    <span className="reports-item-main">
                      <strong>{itemTitle(item)}</strong>
                      <span className="muted">{itemSubtitle(item)}</span>
                    </span>
                    <span className="reports-item-meta muted">
                      {statusLabel(item.status)} · {formatDate(item.startTime)}
                    </span>
                  </Btn>
                ))}
                {items.length === 0 && (
                  <p className="muted">{tr('common.noData')}</p>)}
              </div>
              {totalPages > 1 && (
                <div className="reports-pager">
                  <DsIconBtn label={tr('common.previousPage')}
                    dataIcon="chevronLeft"
                    icon={<CanonicalIcon action="chevronLeft" context="navigation" />}
                    disabled={page <= 0}
                    onClick={() => setPage((p) => Math.max(0, p - 1))} />
                  <span className="muted">{page + 1}/{totalPages}</span>
                  <DsIconBtn label={tr('common.nextPage')}
                    dataIcon="chevronRight"
                    icon={<CanonicalIcon action="chevronRight" context="navigation" />}
                    disabled={page + 1 >= totalPages}
                    onClick={() => setPage((p) => p + 1)} />
                </div>
              )}
            </>
          )}
        </>
      )}
    </section>
  );
}

function HeatMap({ result, bucket }: { result: ReportResult; bucket: string }) {
  const wrapRef = useRef<HTMLDivElement>(null);
  useEffect(() => {
    const wrap = wrapRef.current;
    if (wrap) wrap.scrollLeft = wrap.scrollWidth;
  }, [result]);
  const rows = result.rows ?? [];
  const cols = result.cols ?? [];
  const matrix = result.matrix ?? [];
  const max = result.max ?? 0;
  if (rows.length === 0 || cols.length === 0) {
    return <p className="muted">—</p>;
  }
  return (
    <>
      <div className="reports-heat-wrap" ref={wrapRef}>
        <table className="reports-heat">
          <thead>
            <tr>
              <th className="reports-heat-corner" />
              {cols.map((col) => (
                <th key={col.key} title={col.label}>
                  {colLabel(col.label, bucket)}
                </th>
              ))}
            </tr>
          </thead>
          <tbody>
            {rows.map((row, r) => (
              <tr key={`${row.key ?? ''}-${r}`}>
                <th className="reports-heat-rowlabel" title={row.label}>
                  {row.label}
                </th>
                {cols.map((col, c) => {
                  const count = matrix[r]?.[c] ?? 0;
                  const style = heatCellStyle(max > 0 ? count / max : 0);
                  return (
                    <td key={col.key}>
                      <Tooltip title={`${row.label} · ${col.label}: ${count}`}>
                        <span className="reports-heat-cell" style={style}
                          aria-label={`${row.label} ${col.label} ${count}`}>
                          {count > 0 ? count : ''}
                        </span>
                      </Tooltip>
                    </td>
                  );
                })}
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      <div className="reports-heat-legend" aria-hidden>
        <span className="muted">0</span>
        {HEAT_LEGEND.map((t) => (
          <span key={t} className="reports-heat-swatch"
            style={{ background: heatCellStyle(t).background }} />
        ))}
        <span className="muted">{max}</span>
      </div>
    </>
  );
}
