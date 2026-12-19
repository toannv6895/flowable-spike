import { formatDateTime as formatDateTimeIntl, t as tr } from '../../i18n';
// Logic thuần cho Hub phase 1: quyền, section, nhãn trạng thái,
// action khả dụng theo loại instance/job. Test ở logic.test.ts.

export const HUB_SECTIONS = [
  'instances', 'jobs', 'deployments', 'content', 'indexes',
  'identity', 'audit', 'logs', 'housekeeping',
] as const;

export type HubSection = typeof HUB_SECTIONS[number];

export const HUB_SECTION_LABELS: Record<HubSection, string> = {
  get instances() { return tr('hub.sectionInstances'); },
  get jobs() { return tr('hub.sectionJobs'); },
  get deployments() { return tr('hub.sectionDeployments'); },
  get content() { return tr('hub.sectionContent'); },
  get indexes() { return tr('hub.sectionIndexes'); },
  get identity() { return tr('hub.sectionIdentity'); },
  get audit() { return tr('hub.sectionAudit'); },
  get logs() { return tr('hub.sectionLogs'); },
  get housekeeping() { return tr('hub.sectionHousekeeping'); },
};

export function parseGroups(groups: string): Set<string> {
  return new Set(groups.split(',').map((g) => g.trim()).filter(Boolean));
}

/** Hub chỉ mở cho access-hub/admin (backend enforce 403 tương ứng). */
export function canAccessHub(groups: string): boolean {
  const set = parseGroups(groups);
  return set.has('access-hub') || set.has('admin');
}

export type InstanceType = 'case' | 'process' | 'task';

export const INSTANCE_TYPES: { value: InstanceType; label: string }[] = [
  { value: 'case', get label() { return tr('common.case'); } },
  { value: 'process', get label() { return tr('common.process'); } },
  { value: 'task', get label() { return tr('common.task'); } },
];

export const INSTANCE_STATUS_OPTIONS: { value: string; label: string }[] = [
  { value: '', get label() { return tr('common.status'); } },
  { value: 'running', get label() { return tr('common.running'); } },
  { value: 'suspended', get label() { return tr('common.suspended'); } },
  { value: 'assigned', get label() { return tr('common.assigned'); } },
  { value: 'unassigned', get label() { return tr('common.unassigned'); } },
  { value: 'completed', get label() { return tr('common.completed'); } },
  { value: 'terminated', get label() { return tr('common.terminated'); } },
];

export function statusLabel(status?: string | null): string {
  if (!status) return '—';
  return INSTANCE_STATUS_OPTIONS.find((o) => o.value === status)?.label
    ?? status.charAt(0).toUpperCase() + status.slice(1);
}

export function statusColor(status?: string | null): string {
  switch (status) {
    case 'running': case 'assigned': return 'blue';
    case 'suspended': case 'unassigned': return 'gold';
    case 'completed': return 'green';
    case 'terminated': case 'deleted': return 'red';
    default: return 'default';
  }
}

export function typeLabel(type: string): string {
  return INSTANCE_TYPES.find((t) => t.value === type)?.label ?? type;
}

/** Tên hiển thị chính: không bao giờ là UUID thô. */
export function instanceTitle(item: {
  name?: string | null; definitionName?: string | null;
  definitionKey?: string | null; type: string;
}): string {
  return item.name?.trim() || item.definitionName?.trim()
    || item.definitionKey?.trim() || typeLabel(item.type);
}

export function instanceSubtitle(item: {
  type: string; definitionKey?: string | null;
  businessKey?: string | null; assignee?: string | null;
  definitionVersion?: number | null;
}): string {
  const parts = [typeLabel(item.type)];
  if (item.definitionKey) {
    parts.push(item.definitionVersion != null
      ? `${item.definitionKey} v${item.definitionVersion}`
      : item.definitionKey);
  }
  if (item.businessKey) parts.push(item.businessKey);
  if (item.assignee) parts.push(item.assignee);
  return parts.join(' · ');
}

export type InstanceAction = 'suspend' | 'activate' | 'terminate' | 'delete';

/**
 * Action vận hành khả dụng. Case CMMN không suspend được (giới hạn
 * engine) nên không có nút; instance đã xong không còn action.
 */
export function instanceActions(type: string, status?: string | null):
    InstanceAction[] {
  if (status === 'completed' || status === 'terminated'
    || status === 'deleted') {
    return type === 'case' && status !== 'deleted' ? ['delete'] : [];
  }
  if (type === 'process') {
    return status === 'suspended'
      ? ['activate', 'terminate', 'delete']
      : ['suspend', 'terminate', 'delete'];
  }
  return ['terminate', 'delete'];
}

export const JOB_KINDS = [
  'deadletter', 'executable', 'timer', 'suspended', 'history',
] as const;

export type JobKind = typeof JOB_KINDS[number];

export const JOB_KIND_LABELS: Record<string, string> = {
  get deadletter() { return tr('hub.jobKindDeadletter'); },
  get executable() { return tr('hub.jobKindExecutable'); },
  get timer() { return tr('hub.jobKindTimer'); },
  get suspended() { return tr('hub.jobKindSuspended'); },
  get history() { return tr('hub.jobKindHistory'); },
};

export type JobAction = 'execute' | 'retry' | 'reschedule' | 'delete';

export function jobActions(kind: string): JobAction[] {
  switch (kind) {
    case 'deadletter': case 'suspended': return ['retry', 'execute', 'delete'];
    case 'timer': return ['execute', 'reschedule', 'delete'];
    case 'history': return ['execute', 'delete'];
    default: return ['execute', 'delete'];
  }
}

export function jobTitle(job: {
  elementName?: string | null; elementId?: string | null;
  handlerType?: string | null;
}): string {
  return job.elementName?.trim() || job.elementId?.trim()
    || job.handlerType?.trim() || 'Job';
}

export function formatBytes(size?: number | null): string {
  if (size == null || Number.isNaN(size)) return '—';
  if (size < 1024) return `${size} B`;
  if (size < 1024 * 1024) return `${(size / 1024).toFixed(1)} KB`;
  return `${(size / (1024 * 1024)).toFixed(1)} MB`;
}

export function formatDateTime(value?: string | null): string {
  if (!value) return '—';
  const date = new Date(value);
  return Number.isNaN(date.getTime()) ? value
    : formatDateTimeIntl(date, {
      day: '2-digit', month: '2-digit', year: 'numeric',
      hour: '2-digit', minute: '2-digit',
    });
}

export function pageCount(total: number, perPage: number): number {
  return Math.max(1, Math.ceil(total / Math.max(1, perPage)));
}

export function variableText(value: unknown): string {
  if (value == null) return '—';
  if (typeof value === 'boolean') return value ? 'true' : 'false';
  return String(value);
}
