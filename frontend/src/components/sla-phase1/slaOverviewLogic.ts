import { t as tr } from '../../i18n';

/** SLA phase-1 overview contract (GET /api/sla/dashboard/overview). */
export interface SlaOverviewInboxItem {
  instanceId: number;
  definitionKey: string;
  /** Human definition name from the snapshot; null when unknown. */
  definitionName?: string | null;
  assignee?: string | null;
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
  };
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
  switch (scopeType) {
    case 'CASE': return tr('common.case');
    case 'TASK': return tr('common.task');
    default: return tr('common.process');
  }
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
