// Audit search: filter + aggregation + detail trên Quickwit
// projection (fallback PostgreSQL, badge nguồn ngắn). Index status /
// rebuild chỉ hiện khi API Hub cho phép (403 thì ẩn lặng).
import { formatDateTime, t as tr, type MessageKey } from '../../i18n';
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  DownloadOutlined, ReloadOutlined, SearchOutlined, SyncOutlined,
  UnorderedListOutlined,
} from '@ant-design/icons';
import { Button, Input, Modal, Select, Tag } from 'antd';
import type { Identity } from '../../api/types';
import { fetchBlob, requestJson } from '../../formspike/api';
import { IconBtn, toastApiError, toastSuccess } from '../ui';
import {
  AUDIT_OUTCOMES, AUDIT_RANGES, AuditAggregations,
  AuditFilters, AuditIndexStatus, AuditRange, AuditSearchItem,
  AuditSearchResult, AuditStats, SOURCE_QUICKWIT, actorLabel,
  auditQueryParams, dayLabel, indexDot, maskUuids, outcomeColor,
  recentDays, resourceLabel, topBuckets,
} from './auditSearchLogic';

const RANGE_LABELS: Record<AuditRange, MessageKey> = {
  '24h': 'audit.range24h',
  '7d': 'audit.range7d',
  '30d': 'audit.range30d',
  all: 'common.all',
};

const shortTime = (value?: string | null): string => {
  if (!value) return '—';
  const date = new Date(value);
  return Number.isNaN(date.getTime()) ? '—'
    : formatDateTime(date, {
      day: '2-digit', month: '2-digit', hour: '2-digit', minute: '2-digit',
    });
};

export function AuditSearchPanel({ identity, showIndex = false }: {
  identity: Identity;
  showIndex?: boolean;
}) {
  const [filters, setFilters] = useState<AuditFilters>({
    q: '', action: '', actor: '', range: '7d',
  });
  const [items, setItems] = useState<AuditSearchItem[]>([]);
  const [source, setSource] = useState<string | null>(null);
  const [hasMore, setHasMore] = useState(false);
  const [aggs, setAggs] = useState<AuditAggregations | null>(null);
  const [stats, setStats] = useState<AuditStats | null>(null);
  const [categories, setCategories] = useState<string[]>([]);
  const [indexStatus, setIndexStatus] =
    useState<AuditIndexStatus | null>(null);
  const [selected, setSelected] = useState<AuditSearchItem | null>(null);
  const [loading, setLoading] = useState(false);
  const [nonce, setNonce] = useState(0);
  const requestSeq = useRef(0);

  const load = useCallback(async (offset: number) => {
    const seq = ++requestSeq.current;
    setLoading(true);
    try {
      const params = auditQueryParams(filters, offset);
      const [search, aggregations, exact] = await Promise.all([
        requestJson<AuditSearchResult>(
          identity, `/api/audit/search?${params}`),
        requestJson<AuditAggregations>(
          identity, `/api/audit/aggregations?${params}`),
        requestJson<AuditStats>(identity, `/api/audit/stats?${params}`),
      ]);
      if (seq !== requestSeq.current) return;
      setItems((prev) => (offset === 0
        ? search.items : [...prev, ...search.items]));
      setSource(search.source);
      setHasMore(search.hasMore);
      setAggs(aggregations);
      setStats(exact);
      setCategories((prev) => [...new Set([
        ...prev, ...exact.byCategory.map((b) => b.key),
      ])].sort());
      if (offset === 0) setSelected(search.items[0] ?? null);
    } catch (error) {
      if (seq === requestSeq.current) toastApiError(error);
    } finally {
      if (seq === requestSeq.current) setLoading(false);
    }
  }, [identity, filters]);

  useEffect(() => {
    const timer = setTimeout(() => { void load(0); }, 300);
    return () => clearTimeout(timer);
  }, [load, nonce]);

  const loadIndex = useCallback(async () => {
    if (!showIndex) return;
    try {
      setIndexStatus(await requestJson<AuditIndexStatus>(
        identity, '/api/hub/audit-index'));
    } catch {
      setIndexStatus(null);
    }
  }, [identity, showIndex]);

  useEffect(() => { void loadIndex(); }, [loadIndex, nonce]);

  const rebuild = () => {
    Modal.confirm({
      title: tr('audit.rebuildConfirm'),
      okText: tr('common.confirm'),
      cancelText: tr('common.cancel'),
      onOk: async () => {
        try {
          await requestJson(identity, '/api/hub/audit-index/rebuild',
            { method: 'POST' });
          toastSuccess(tr('audit.rebuilt'));
          setNonce((n) => n + 1);
        } catch (error) {
          toastApiError(error);
          throw error;
        }
      },
    });
  };

  const exportAs = async (format: 'csv' | 'json') => {
    const params = new URLSearchParams({ format, limit: '500' });
    if (filters.category) params.set('category', filters.category);
    if (filters.actor.trim()) params.set('actor', filters.actor.trim());
    if (filters.action.trim()) params.set('action', filters.action.trim());
    try {
      const blob = await fetchBlob(
        identity, `/api/audit/export?${params}`);
      const url = URL.createObjectURL(blob);
      const link = document.createElement('a');
      link.href = url;
      link.download = `audit.${format}`;
      link.click();
      URL.revokeObjectURL(url);
    } catch (error) {
      toastApiError(error);
    }
  };

  const days = useMemo(
    () => recentDays(aggs?.byDay ?? [], 14), [aggs]);
  const maxDay = Math.max(1, ...days.map((d) => d.count));
  const pending = (indexStatus?.outbox?.pending ?? 0)
    + (indexStatus?.outbox?.sending ?? 0);
  const dot = indexDot(indexStatus);
  const patch = (part: Partial<AuditFilters>) =>
    setFilters((prev) => ({ ...prev, ...part }));

  return (
    <section className="hub-panel audit-search"
      aria-label={tr('common.audit')}>
      <div className="hub-filters">
        <strong className="audit-title">
          <UnorderedListOutlined aria-hidden /> {tr('common.audit')}
        </strong>
        {source && (
          <Tag color={source === SOURCE_QUICKWIT ? 'geekblue' : 'gold'}>
            {source === SOURCE_QUICKWIT ? 'Quickwit' : 'PostgreSQL'}
          </Tag>
        )}
        {stats && (
          <span className="muted">
            {tr('common.total')} {stats.total}
          </span>
        )}
        {showIndex && indexStatus && (
          <span className="audit-index-status">
            <span className={`status-dot ${dot}`} aria-hidden />
            {indexStatus.indexDocCount != null && (
              <span className="muted">
                {indexStatus.indexDocCount} {tr('audit.indexDocs')}
              </span>
            )}
            {pending > 0 && (
              <span className="muted">
                {pending} {tr('audit.pending')}
              </span>
            )}
            <IconBtn label={tr('audit.rebuildIndex')} onClick={rebuild}>
              <SyncOutlined aria-hidden />
            </IconBtn>
          </span>
        )}
        <span className="audit-head-actions">
          <Button size="small" icon={<DownloadOutlined aria-hidden />}
            aria-label={tr('audit.exportAuditCSV')}
            onClick={() => void exportAs('csv')}>CSV</Button>
          <Button size="small" icon={<DownloadOutlined aria-hidden />}
            aria-label={tr('audit.exportAuditJSON')}
            onClick={() => void exportAs('json')}>JSON</Button>
          <IconBtn label={tr('audit.reloadAudit')}
            onClick={() => setNonce((n) => n + 1)}>
            <ReloadOutlined spin={loading} aria-hidden />
          </IconBtn>
        </span>
      </div>

      <div className="hub-filters">
        <Input className="hub-search"
          placeholder={tr('audit.searchPlaceholder')}
          aria-label={tr('common.search')}
          prefix={<SearchOutlined aria-hidden />}
          value={filters.q}
          onChange={(e) => patch({ q: e.target.value })} />
        <Select className="hub-filter" allowClear
          aria-label={tr('common.category')}
          placeholder={tr('common.category')}
          value={filters.category}
          onChange={(category) => patch({ category })}
          options={categories.map((c) => ({ value: c, label: c }))} />
        <Input className="hub-filter" placeholder={tr('common.action')}
          aria-label={tr('common.action')} value={filters.action}
          onChange={(e) => patch({ action: e.target.value })} />
        <Input className="hub-filter" placeholder={tr('audit.actor')}
          aria-label={tr('audit.actor')} value={filters.actor}
          onChange={(e) => patch({ actor: e.target.value })} />
        <Select className="hub-filter" allowClear
          aria-label={tr('audit.outcome')}
          placeholder={tr('audit.outcome')}
          value={filters.outcome}
          onChange={(outcome) => patch({ outcome })}
          options={AUDIT_OUTCOMES.map((o) => ({ value: o, label: o }))} />
        <Select className="hub-filter" aria-label={tr('common.time')}
          value={filters.range}
          onChange={(range) => patch({ range })}
          options={AUDIT_RANGES.map((r) => ({
            value: r, label: tr(RANGE_LABELS[r]),
          }))} />
      </div>

      {aggs && (days.length > 0 || aggs.byAction.length > 0) && (
        <div className="audit-aggs">
          {days.length > 0 && (
            <div className="audit-agg" aria-label={tr('audit.byDay')}>
              <span className="muted">{tr('audit.byDay')}</span>
              <div className="audit-bars">
                {days.map((day) => (
                  <span key={day.key} className="audit-bar"
                    title={`${dayLabel(day.key)} · ${day.count}`}>
                    <span className="audit-bar-fill" style={{
                      height: `${Math.max(8,
                        (day.count / maxDay) * 100)}%`,
                    }} />
                    <small>{dayLabel(day.key)}</small>
                  </span>
                ))}
              </div>
            </div>
          )}
          {aggs.byAction.length > 0 && (
            <div className="audit-agg" aria-label={tr('audit.byAction')}>
              <span className="muted">{tr('audit.byAction')}</span>
              <span className="hub-chips">
                {topBuckets(aggs.byAction, 5).map((bucket) => (
                  <button key={bucket.key} type="button"
                    className="hub-chip"
                    onClick={() => patch({ action: bucket.key })}>
                    {bucket.key} {bucket.count}
                  </button>
                ))}
              </span>
            </div>
          )}
          {aggs.byOutcome.length > 0 && (
            <div className="audit-agg" aria-label={tr('audit.byOutcome')}>
              <span className="muted">{tr('audit.byOutcome')}</span>
              <span className="hub-chips">
                {aggs.byOutcome.map((bucket) => (
                  <button key={bucket.key} type="button"
                    className="hub-chip"
                    onClick={() => patch({ outcome: bucket.key })}>
                    {bucket.key} {bucket.count}
                  </button>
                ))}
              </span>
            </div>
          )}
        </div>
      )}

      <div className="audit-body">
        <div className="hub-list audit-list">
          {items.map((item, index) => (
            <div key={`${item.eventId ?? item.auditId ?? index}`}
              className={`hub-row${selected === item ? ' selected' : ''}`}>
              <button type="button" className="hub-row-main"
                onClick={() => setSelected(item)}>
                <strong>{item.action ?? '—'}</strong>
                <span className="muted">
                  {actorLabel(item)} · {resourceLabel(item)}
                </span>
              </button>
              <span className="hub-row-meta muted">
                {shortTime(item.occurredAt)}
              </span>
              {item.category && <Tag>{item.category}</Tag>}
              {item.outcome && (
                <Tag color={outcomeColor(item.outcome)}>
                  {item.outcome}
                </Tag>
              )}
            </div>
          ))}
          {items.length === 0 && !loading && (
            <div className="hub-empty muted">—</div>
          )}
          {hasMore && (
            <Button type="link" loading={loading}
              onClick={() => void load(items.length)}>
              {tr('audit.loadMore')}
            </Button>
          )}
        </div>

        {selected && (
          <aside className="audit-detail"
            aria-label={tr('audit.detail')}>
            <div className="hub-detail-head">
              <strong>{selected.action ?? '—'}</strong>
              {selected.outcome && (
                <Tag color={outcomeColor(selected.outcome)}>
                  {selected.outcome}
                </Tag>
              )}
            </div>
            {([
              [tr('common.time'), shortTime(selected.occurredAt)],
              [tr('common.category'), selected.category ?? '—'],
              [tr('audit.actor'), actorLabel(selected)],
              [tr('audit.resource'), resourceLabel(selected)],
            ] as const).map(([label, value]) => (
              <div key={label} className="hub-meta-row">
                <span className="muted">{label}</span>
                <span className="hub-meta-value">{value}</span>
              </div>
            ))}
            {selected.detail && (
              <p className="audit-detail-text">
                {maskUuids(selected.detail)}
              </p>
            )}
          </aside>
        )}
      </div>
    </section>
  );
}
