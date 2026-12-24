// Audit search: filter + aggregation + detail. Không nêu tên công
// nghệ nền trong UI; degraded chỉ hiện badge trung tính. Index status /
// rebuild chỉ hiện khi API Hub cho phép (403 thì ẩn lặng).
import { t as tr, type MessageKey } from '../../i18n';
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  BuildOutlined, DownloadOutlined, ReloadOutlined, SearchOutlined,
  UnorderedListOutlined,
} from '@ant-design/icons';
import { Button, Input, Modal, Select, Skeleton, Tag } from 'antd';
import type { Identity } from '../../api/types';
import { fetchBlob, requestJson } from '../../formspike/api';
import { IconBtn, ScrollCue, toastApiError, toastSuccess } from '../ui';
import {
  AUDIT_OUTCOMES, AUDIT_RANGES, AuditAggregations,
  AuditFilters, AuditIndexStatus, AuditRange, AuditSearchItem,
  AuditSearchResult, AuditStats, actorLabel, auditActionLabel,
  auditDegraded, auditDetailText, auditQueryParams, auditTimeLabel, dayLabel,
  auditRebuildAvailable, outcomeColor, recentDays,
  resourceDetailLabel, resourceLabel,
  scopeLabel, toggleChipValue, topBuckets,
} from './auditSearchLogic';
import { HubEmpty } from '../hub/shared';
import { hasHubPermission, shortTechId } from '../hub/logic';
import { Btn, Chip } from '../../ui';
const OUTCOME_KEYS: Record<string, MessageKey> = {
  SUCCESS: 'audit.outcomeSuccess',
  FAILURE: 'audit.outcomeFailure',
  DENIED: 'audit.outcomeDenied',
  DENY: 'audit.outcomeDeny',
  ALLOW: 'audit.outcomeAllow',
};
const CATEGORY_KEYS: Record<string, MessageKey> = {
  BUSINESS: 'audit.catBusiness',
  CONTENT: 'audit.catContent',
  CONFIG: 'audit.catConfig',
  HUB: 'audit.catHub',
  INSPECT: 'audit.catInspect',
  LOGIN: 'audit.catLogin',
  SECURITY: 'audit.catSecurity',
  SYSTEM: 'audit.catSystem',
  SECRET: 'audit.catSecret',
  GOVERNANCE: 'audit.catGovernance',
  VIEW: 'audit.catView',
  LOGOUT: 'audit.catLogout',
  DENIED: 'audit.catDenied',
  SYNC: 'audit.catSync',
  DEPROVISION: 'audit.catDeprovision',
  RESOLVE: 'audit.catResolve',
  AUTHORITY: 'audit.catAuthority',
  ABAC: 'audit.catAbac',
  SESSION: 'audit.catSession',
};
const outcomeLabel = (value?: string | null): string =>
  (value && OUTCOME_KEYS[value] ? tr(OUTCOME_KEYS[value]) : value ?? '—');
const categoryLabel = (value?: string | null): string =>
  (value && CATEGORY_KEYS[value]
    ? tr(CATEGORY_KEYS[value]) : value ?? '—');
const actionLabel = auditActionLabel;

const RANGE_LABELS: Record<AuditRange, MessageKey> = {
  '24h': 'audit.range24h',
  '7d': 'audit.range7d',
  '30d': 'audit.range30d',
  all: 'common.all',
};

const shortTime = auditTimeLabel;

export function AuditSearchPanel({ identity, showIndex = false }: {
  identity: Identity;
  showIndex?: boolean;
}) {
  const [filters, setFilters] = useState<AuditFilters>({
    q: '', action: '', actor: '', range: '7d',
  });
  const [items, setItems] = useState<AuditSearchItem[]>([]);
  const [degraded, setDegraded] = useState(false);
  const [hasMore, setHasMore] = useState(false);
  const [aggs, setAggs] = useState<AuditAggregations | null>(null);
  const [stats, setStats] = useState<AuditStats | null>(null);
  const [categories, setCategories] = useState<string[]>([]);
  const [indexStatus, setIndexStatus] =
    useState<AuditIndexStatus | null>(null);
  const [selected, setSelected] = useState<AuditSearchItem | null>(null);
  const [loading, setLoading] = useState(false);
  const [showAllActions, setShowAllActions] = useState(false);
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
      setDegraded(search.degraded);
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
    // Export đúng tập đang lọc: q/category/action/actor/outcome/range.
    const params = auditQueryParams(filters, 0);
    params.delete('limit');
    params.delete('offset');
    params.set('format', format);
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
  const showFallback = auditDegraded(degraded,
    showIndex ? indexStatus : null);
  const patch = (part: Partial<AuditFilters>) =>
    setFilters((prev) => ({ ...prev, ...part }));

  return (
    <section data-region="audit.search" className="hub-panel audit-search"
      aria-label={tr('hub.sectionAudit')}>
      <div className="hub-filters">
        <strong className="audit-title">
          <UnorderedListOutlined aria-hidden /> {tr('hub.sectionAudit')}
        </strong>
        {showFallback && (
          <Tag color="gold">{tr('audit.fallback')}</Tag>
        )}
        <span className="audit-head-actions">
          {showIndex && indexStatus
            && hasHubPermission(identity.groups, 'hub:index:rebuild') && (
            <Button size="small" icon={<BuildOutlined aria-hidden />}
              disabled={!auditRebuildAvailable(indexStatus)}
              title={auditRebuildAvailable(indexStatus)
                ? undefined : tr('audit.rebuildUnavailable')}
              onClick={rebuild}>
              {tr('audit.rebuildIndex')}
            </Button>
          )}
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
          options={categories.map((c) => ({
            value: c, label: categoryLabel(c),
          }))} />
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
          options={AUDIT_OUTCOMES.map((o) => ({
            value: o, label: outcomeLabel(o),
          }))} />
        <Select className="hub-filter" aria-label={tr('common.time')}
          value={filters.range}
          onChange={(range) => patch({ range })}
          options={AUDIT_RANGES.map((r) => ({
            value: r, label: tr(RANGE_LABELS[r]),
          }))} />
        {(filters.q || filters.category || filters.action
          || filters.actor || filters.outcome
          || filters.range !== '7d') && (
          <Btn variant="ghost" type="button"
            onClick={() => setFilters({
              q: '', action: '', actor: '', range: '7d',
            })}>
            {tr('hub.clearFilters')}
          </Btn>
        )}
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
                    <small className="audit-bar-count">{day.count}</small>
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
                {(showAllActions
                  ? topBuckets(aggs.byAction, aggs.byAction.length)
                  : topBuckets(aggs.byAction, 5)).map((bucket) => (
                  <Chip key={bucket.key}
                    className="hub-chip"
                    active={filters.action === bucket.key}
                    onClick={() => patch({
                      action: toggleChipValue(
                        filters.action || undefined, bucket.key) ?? '',
                    })}>
                    {actionLabel(bucket.key)} {bucket.count}
                  </Chip>
                ))}
                {aggs.byAction.length > 5 && (
                  <Btn variant="ghost" className="hub-chip"
                    aria-expanded={showAllActions}
                    onClick={() => setShowAllActions((v) => !v)}>
                    {showAllActions
                      ? tr('audit.showLess')
                      : tr('audit.moreActions',
                        [aggs.byAction.length - 5])}
                  </Btn>
                )}
              </span>
            </div>
          )}
          {aggs.byOutcome.length > 0 && (
            <div className="audit-agg" aria-label={tr('audit.byOutcome')}>
              <span className="muted">{tr('audit.byOutcome')}</span>
              <span className="hub-chips">
                {aggs.byOutcome.map((bucket) => (
                  <Chip key={bucket.key}
                    className="hub-chip"
                    active={filters.outcome === bucket.key}
                    onClick={() => patch({
                      outcome: toggleChipValue(
                        filters.outcome, bucket.key),
                    })}>
                    {outcomeLabel(bucket.key)} {bucket.count}
                  </Chip>
                ))}
              </span>
            </div>
          )}
        </div>
      )}

      <div className="audit-body">
        <div className="audit-list-col">
        <ScrollCue className="hub-list audit-list">
        <div>
          {loading && items.length === 0 && (
            <div className="hub-loading" aria-busy="true">
              <Skeleton active paragraph={{ rows: 4 }} />
            </div>
          )}
          {items.map((item, index) => (
            <div key={`${item.eventId ?? item.auditId ?? index}`}
              className={`hub-row${selected === item ? ' selected' : ''}`} data-row="true">
              <Btn variant="ghost" type="button" className="hub-row-main"
                onClick={() => setSelected(item)}>
                <strong title={actionLabel(item.action)}>{actionLabel(item.action)}</strong>
                <span className="muted">
                  {actorLabel(item)} · {resourceLabel(item)}
                  {item.scopeId && scopeLabel(item) !== resourceLabel(item)
                    ? ` · ${scopeLabel(item)}` : ''}
                </span>
              </Btn>
              <span className="hub-row-meta muted">
                {shortTime(item.occurredAt)}
              </span>
              {item.category && <Tag>{categoryLabel(item.category)}</Tag>}
              {item.outcome && (
                <Tag color={outcomeColor(item.outcome)}>
                  {outcomeLabel(item.outcome)}
                </Tag>
              )}
            </div>
          ))}
          {items.length === 0 && !loading && (
            <HubEmpty text={tr('audit.emptyFiltered')}
              actionLabel={tr('hub.clearFilters')}
              onAction={() => setFilters({
                q: '', action: '', actor: '', range: 'all',
              })} />
          )}
        </div>
        </ScrollCue>
        {items.length > 0 && (
          <div className="audit-list-footer">
            <span className="muted">
              1–{items.length}
              {stats ? ` / ${stats.total}` : ''}
            </span>
            {hasMore && (
              <Button size="small" loading={loading}
                onClick={() => void load(items.length)}>
                {tr('audit.loadMore')}
              </Button>
            )}
          </div>
        )}
        </div>

        {selected && (
          <aside className="audit-detail"
            aria-label={tr('audit.detail')}>
            <div className="hub-detail-head">
              <strong>{actionLabel(selected.action)}</strong>
              {selected.outcome && (
                <Tag color={outcomeColor(selected.outcome)}>
                  {outcomeLabel(selected.outcome)}
                </Tag>
              )}
              {selected.sensitive && (
                <Tag color="red">{tr('hub.permSensitive')}</Tag>
              )}
            </div>
            {([
              [tr('common.time'), shortTime(selected.occurredAt)],
              [tr('common.category'), categoryLabel(selected.category)],
              [tr('audit.actor'), actorLabel(selected)],
              [tr('audit.resource'), resourceDetailLabel(selected)],
              ...(scopeLabel(selected) !== '—'
                ? [[tr('audit.scope'), scopeLabel(selected)] as const]
                : []),
            ] as const).map(([label, value]) => (
              <div key={label} className="hub-meta-row">
                <span className="muted">{label}</span>
                <span className="hub-meta-value">{value}</span>
              </div>
            ))}
            {auditDetailText(selected.detail) && (
              <p className="audit-detail-text">
                {auditDetailText(selected.detail)}
              </p>
            )}
            {(selected.resourceId || selected.scopeId
              || selected.correlationId) && (
              <details className="hub-tech">
                <summary>{tr('audit.technical')}</summary>
                {selected.resourceId && (
                  <div className="hub-tech-row">
                    <span className="muted">{tr('audit.resource')}</span>
                    <code>{shortTechId(selected.resourceId)}</code>
                  </div>
                )}
                {selected.scopeId
                  && selected.scopeId !== selected.resourceId && (
                  <div className="hub-tech-row">
                    <span className="muted">{tr('audit.scope')}</span>
                    <code>{shortTechId(selected.scopeId)}</code>
                  </div>
                )}
                {selected.correlationId
                  && selected.correlationId !== selected.resourceId
                  && selected.correlationId !== selected.scopeId && (
                  <div className="hub-tech-row">
                    <span className="muted">
                      {tr('audit.correlation')}
                    </span>
                    <code>{shortTechId(selected.correlationId)}</code>
                  </div>
                )}
              </details>
            )}
          </aside>
        )}
      </div>
    </section>
  );
}
