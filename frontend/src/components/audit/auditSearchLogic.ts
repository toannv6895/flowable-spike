// Logic thuần cho audit search (Quickwit projection, fallback
// PostgreSQL). Contract: AuditQuickwitController — tenant luôn do
// backend suy từ identity, UI không gửi tenant.
export interface AuditSearchItem {
  eventId?: string | null;
  auditId?: number | null;
  occurredAt?: string | null;
  category?: string | null;
  action?: string | null;
  actorType?: string | null;
  actorId?: string | null;
  resourceType?: string | null;
  resourceId?: string | null;
  outcome?: string | null;
  detail?: string | null;
}

export interface AuditBucket { key: string; count: number }

export interface AuditSearchResult {
  items: AuditSearchItem[];
  source: string;
  degraded: boolean;
  hasMore: boolean;
}

export interface AuditAggregations {
  source: string;
  degraded: boolean;
  byDay: AuditBucket[];
  byAction: AuditBucket[];
  byOutcome: AuditBucket[];
}

export interface AuditStats {
  total: number;
  byCategory: AuditBucket[];
  byOutcome: AuditBucket[];
  byAction: AuditBucket[];
}

export interface AuditIndexStatus {
  enabled: boolean;
  reachable: boolean;
  indexDocCount?: number | null;
  outbox?: {
    pending: number;
    sending: number;
    failed: number;
    lagSeconds?: number | null;
  } | null;
}

export type AuditRange = '24h' | '7d' | '30d' | 'all';

export interface AuditFilters {
  q: string;
  category?: string;
  action: string;
  actor: string;
  outcome?: string;
  range: AuditRange;
}

export const AUDIT_PAGE_SIZE = 50;
export const AUDIT_RANGES: AuditRange[] = ['24h', '7d', '30d', 'all'];
export const AUDIT_OUTCOMES = ['SUCCESS', 'FAILURE'];
export const SOURCE_QUICKWIT = 'quickwit';

const RANGE_MS: Record<Exclude<AuditRange, 'all'>, number> = {
  '24h': 24 * 60 * 60 * 1000,
  '7d': 7 * 24 * 60 * 60 * 1000,
  '30d': 30 * 24 * 60 * 60 * 1000,
};

export function auditQueryParams(
  filters: AuditFilters, offset: number, now: Date = new Date(),
): URLSearchParams {
  const params = new URLSearchParams({
    limit: String(AUDIT_PAGE_SIZE), offset: String(offset),
  });
  if (filters.q.trim()) params.set('q', filters.q.trim());
  if (filters.category) params.set('category', filters.category);
  if (filters.action.trim()) params.set('action', filters.action.trim());
  if (filters.actor.trim()) params.set('actor', filters.actor.trim());
  if (filters.outcome) params.set('outcome', filters.outcome);
  if (filters.range !== 'all') {
    params.set('from',
      new Date(now.getTime() - RANGE_MS[filters.range]).toISOString());
    params.set('to', now.toISOString());
  }
  return params;
}

const UUID_RE =
  /[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/gi;

export function isUuid(value?: string | null): boolean {
  return !!value && new RegExp(`^${UUID_RE.source}$`, 'i').test(value.trim());
}

/** UUID thô không lên UI: resource chỉ hiện type + id đọc được. */
export function resourceLabel(item: AuditSearchItem): string {
  const type = item.resourceType?.trim();
  const id = item.resourceId?.trim();
  if (type && id && !isUuid(id)) return `${type}: ${id}`;
  return type || (id && !isUuid(id) ? id : '—');
}

export function actorLabel(item: AuditSearchItem): string {
  const actor = item.actorId?.trim();
  if (actor && !isUuid(actor)) return actor;
  return item.actorType?.trim() || '—';
}

export function maskUuids(text?: string | null): string {
  return (text ?? '').replace(UUID_RE, '…');
}

export function outcomeColor(outcome?: string | null): string {
  if (outcome === 'SUCCESS') return 'green';
  if (outcome === 'FAILURE' || outcome === 'DENIED') return 'red';
  return 'default';
}

/** Bucket ngày: key có thể là epoch ms (Quickwit) hoặc yyyy-MM-dd (PG). */
export function dayLabel(key: string): string {
  const numeric = Number(key);
  const date = Number.isFinite(numeric) && numeric > 0
    ? new Date(numeric) : new Date(`${key}T00:00:00`);
  if (Number.isNaN(date.getTime())) return key;
  return `${String(date.getDate()).padStart(2, '0')}/${
    String(date.getMonth() + 1).padStart(2, '0')}`;
}

export function topBuckets(buckets: AuditBucket[], limit: number):
    AuditBucket[] {
  return [...buckets].sort((a, b) => b.count - a.count).slice(0, limit);
}

export function recentDays(buckets: AuditBucket[], limit: number):
    AuditBucket[] {
  return [...buckets]
    .sort((a, b) => String(a.key).localeCompare(String(b.key)))
    .slice(-limit);
}

export function indexDot(status: AuditIndexStatus | null):
    'ok' | 'warn' | 'off' | 'unknown' {
  if (!status) return 'unknown';
  if (!status.enabled) return 'off';
  if (!status.reachable) return 'warn';
  return (status.outbox?.failed ?? 0) > 0 ? 'warn' : 'ok';
}
