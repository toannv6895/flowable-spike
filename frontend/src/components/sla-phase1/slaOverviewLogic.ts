import { t as tr } from '../../i18n';
import { breakdownLabel } from '../sla-multilevel/multilevelLogic';

export { breakdownLabel };

/** SLA phase-1 overview contract (GET /api/sla/dashboard/overview). */
export interface SlaOverviewInboxItem {
  instanceId: number;
  definitionKey: string;
  /** Human definition name from the snapshot; null when unknown. */
  definitionName?: string | null;
  assignee?: string | null;
  /** Tên hiển thị thật của người xử lý nếu API có. */
  assigneeName?: string | null;
  scopeType: string;
  scopeId: string;
  taskId?: string | null;
  state: string;
  urgency: number;
  breakdown: { code: string; points: number }[];
  nearestDue?: string | null;
  minutesRemaining?: number | null;
  overdue: boolean;
}

export interface SlaOverview {
  tenantId: string;
  generatedAt: string;
  dashboard: {
    atRiskWithinHours: number;
    kpis: {
      total: number; active: number; suspended: number;
      completed: number; breached: number; atRisk: number;
      breachRatePercent: number;
    };
    atRisk: unknown[];
    recentBreaches: unknown[];
    scanTruncated?: boolean;
  };
  /** DB scan cap hit: KPIs/inbox cover a capped subset (AG-3). */
  scanTruncated?: boolean;
  urgencyInbox: SlaOverviewInboxItem[];
  urgencyInboxHasMore?: boolean;
  reactionDuration: { sampleCount: number; p50Minutes?: number | null; p95Minutes?: number | null };
  completionDuration: { sampleCount: number; p50Minutes?: number | null; p95Minutes?: number | null };
  auditSource: string;
  auditDegraded: boolean;
  auditHasMore?: boolean;
  /** live (postgres) | projection (quickwit, lag unknown) | unavailable */
  auditFreshness?: string;
  recentAuditEvents: {
    action?: string | null; outcome?: string | null;
    resourceId?: string | null; detail?: string | null;
    occurredAt?: string | null;
  }[];
}

/**
 * Scope label with existing terminology keys (Hồ sơ/Việc/Quy trình).
 * Unknown scopes fall back to the process label; a future STAGE scope
 * needs its own key before it is emitted (review minor, carry-over).
 */
export function scopeLabel(scopeType: string): string {
  switch (scopeType.toUpperCase()) {
    case 'CASE': return tr('common.case');
    case 'STAGE': return tr('sla.mlLevelStage');
    case 'STEP': return tr('common.step');
    case 'TASK': return tr('common.task');
    default: return tr('common.process');
  }
}

/**
 * Dữ liệu có thể cũ: nguồn kiểm toán là bản chiếu/không dùng được,
 * hoặc ảnh chụp overview quá 5 phút. Không gọi dữ liệu chiếu là live.
 */
/** Capped scan (AG-3): figures are partial, never exact. */
export function isScanTruncated(
  overview: Pick<SlaOverview, 'scanTruncated' | 'dashboard'>,
): boolean {
  return overview.scanTruncated === true
    || overview.dashboard?.scanTruncated === true;
}

export function isStaleOverview(
  overview: Pick<SlaOverview, 'generatedAt' | 'auditFreshness'>,
  now = new Date(),
): boolean {
  if (overview.auditFreshness
    && overview.auditFreshness !== 'live') return true;
  const generated = Date.parse(overview.generatedAt);
  return !Number.isNaN(generated)
    && now.getTime() - generated > 5 * 60_000;
}

/** Thời lượng phút thành chữ có đơn vị rõ (không "6m" cụt). */
export function durationMinutesLabel(minutes: number): string {
  const total = Math.max(0, Math.round(minutes));
  if (total < 60) {
    return `${total} ${tr(total === 1
      ? 'sla.unitMinuteOne' : 'sla.unitMinute')}`;
  }
  if (total < 60 * 24) {
    const hours = Math.floor(total / 60);
    const rest = total % 60;
    return `${hours} ${tr(hours === 1
      ? 'sla.unitHourOne' : 'sla.unitHour')}`
      + (rest ? ` ${rest} ${tr(rest === 1
        ? 'sla.unitMinuteOne' : 'sla.unitMinute')}` : '');
  }
  const days = Math.floor(total / (60 * 24));
  return `${days} ${tr(days === 1 ? 'sla.unitDayOne' : 'sla.unitDay')}`;
}

/** Nhãn percentile đuôi chậm + cỡ mẫu; thiếu mẫu trả null. */
export function percentileLabel(
  kind: 'reaction' | 'completion',
  duration: { sampleCount: number; p50Minutes?: number | null; p95Minutes?: number | null },
): string | null {
  if (!duration || duration.sampleCount === 0
    || duration.p50Minutes == null || duration.p95Minutes == null) {
    return null;
  }
  return tr(
    kind === 'reaction'
      ? 'sla.percentileReaction' : 'sla.percentileCompletion',
    [durationMinutesLabel(duration.p50Minutes),
      durationMinutesLabel(duration.p95Minutes),
      duration.sampleCount],
  );
}

/**
 * Display name for an inbox row: the human definition name when the
 * server has one, never the raw camelCase definitionKey (review M3).
 */
export function displayName(item: SlaOverviewInboxItem): string | null {
  const name = item.definitionName?.trim();
  return name ? name : null;
}

/**
 * Actionable target for an inbox row: deep-link to the task in Work
 * when the SLA instance is bound to one, otherwise the open-work list.
 */
export function inboxHref(item: SlaOverviewInboxItem): string {
  return item.taskId
    ? `#/tasks/open/${encodeURIComponent(item.taskId)}`
    : '#/tasks/open';
}

export type UrgencyTone = 'danger' | 'warn' | 'neutral';

export function urgencyTone(item: SlaOverviewInboxItem): UrgencyTone {
  if (item.overdue || item.urgency >= 65) return 'danger';
  if (item.urgency >= 25) return 'warn';
  return 'neutral';
}

/**
 * Shared design-system badge class for the tone (review M3: the old
 * data-tone attribute had no CSS and every badge rendered grey).
 */
export function urgencyBadgeClass(item: SlaOverviewInboxItem): string {
  switch (urgencyTone(item)) {
    case 'danger': return 'badge danger';
    case 'warn': return 'badge warning';
    default: return 'badge';
  }
}

/** Inbox is server-ordered by urgency; keep a stable client guard. */
export function sortInbox(
  items: SlaOverviewInboxItem[],
): SlaOverviewInboxItem[] {
  return [...items].sort((a, b) =>
    Number(a.state === 'SUSPENDED') - Number(b.state === 'SUSPENDED')
    || b.urgency - a.urgency
    || String(a.nearestDue ?? '').localeCompare(String(b.nearestDue ?? ''))
    || a.instanceId - b.instanceId);
}
