import {
  getLocale, parseServerDate, t as tr, type MessageKey,
} from '../../i18n';

// Logic thuần cho audit search (index projection, fallback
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
  scopeType?: string | null;
  scopeId?: string | null;
  subScopeId?: string | null;
  auditType?: string | null;
  subType?: string | null;
  correlationId?: string | null;
  outcome?: string | null;
  detail?: string | null;
  sensitive?: boolean | null;
}

/** Id rút gọn phân biệt được dòng, không UUID thô. */
export function shortAuditId(value?: string | null): string {
  if (!value) return '—';
  const text = value.trim();
  return text.length > 13 ? `${text.slice(0, 8)}…` : text;
}

/** Token kỹ thuật của action/resource -> nhãn theo locale (§5.3:
 * thuật ngữ giữ EN như Case/Process/SLA, còn lại dịch; token lạ
 * không lộ mã thô mà thành nhãn chung). */
const KNOWN_TOKENS = new Set([
  'instance', 'case', 'process', 'task', 'document', 'content',
  'item', 'variable', 'job', 'deployment', 'definition', 'audit',
  'index', 'note', 'comment', 'conversation', 'user', 'group',
  'role', 'identity', 'session', 'security', 'policy', 'template', 'account',
  'file', 'event', 'channel', 'decision', 'breakpoint',
  'expression', 'trigger', 'revision', 'approval', 'housekeeping',
  'directory', 'assignment', 'authority', 'secret', 'app', 'test',
  'step', 'system', 'async', 'hubinstance', 'contentitem', 'hubcontentitem', 'hubjob',
  'hubdeployment', 'hubdefinition', 'hubindex', 'cmmn',
  'bpmn', 'dmn', 'agent', 'invocation', 'exchange', 'knowledge',
  'created', 'create', 'upload', 'download', 'view', 'edit',
  'update', 'save', 'delete', 'deleted', 'terminate', 'suspend',
  'activate', 'set', 'add', 'remove', 'export', 'rebuild', 'run',
  'retry', 'execute', 'move', 'reschedule', 'login', 'logout',
  'sync', 'assign', 'resolve', 'evaluate', 'capture', 'submit',
  'approve', 'reject', 'complete', 'completed', 'start', 'started',
  'deprovision', 'check', 'pull', 'push', 'commit', 'branch',
  'restore', 'backfill', 'git', 'oidc', 'saml', 'abac',
  'sla', 'claimed', 'breached', 'resumed', 'escalated',
  'oauth', 'client', 'environment', 'form', 'deploy', 'deployed',
  'multilevel', 'clock', 'bootstrap', 'owner', 'list', 'put',
]);

function tokensOf(value: string): string[] {
  return value
    .replace(/([a-z0-9])([A-Z])/g, '$1 $2')
    .toLowerCase().split(/[^a-z0-9]+/).filter(Boolean);
}

const COMPACT_TOKEN_KEYS: Record<string, MessageKey> = {
  hubcontentitem: 'audit.tokDocument',
  hubjob: 'audit.tokJob',
  hubdeployment: 'audit.tokDeployment',
  hubdefinition: 'audit.tokDefinition',
  hubindex: 'audit.tokIndex',
  hubsecret: 'audit.tokSecret',
  oauthclient: 'audit.tokOauthclient',
};

export function auditTokenLabel(token: string): string | null {
  const key = token.toLowerCase();
  if (COMPACT_TOKEN_KEYS[key]) return tr(COMPACT_TOKEN_KEYS[key]);
  return KNOWN_TOKENS.has(key)
    ? tr(`audit.tok${key.charAt(0).toUpperCase()}${key.slice(1)}` as MessageKey) : null;
}

/** Action key nguyên cụm -> câu vận hành (không ghép máy móc). */
const ACTION_PHRASES: Record<string, MessageKey> = {
  'audit-index.rebuild': 'audit.actAuditIndexRebuild',
  'index.rebuild': 'audit.actIndexRebuild',
  'housekeeping.config': 'audit.actHousekeepingConfig',
  'housekeeping.dryrun': 'audit.actHousekeepingDryRun',
  'housekeeping.run': 'audit.actHousekeepingRun',
  'housekeeping.stop': 'audit.actHousekeepingStop',
  'audit-backfill.run': 'audit.actAuditBackfill',
  'oauth-client.list': 'audit.actOauthList',
  'oauth-client.put': 'audit.actOauthPut',
  'secret.list': 'audit.actSecretList',
  'secret.put': 'audit.actSecretPut',
  'app.bootstrap.owner': 'audit.actAppBootstrapOwner',
  'environment_created': 'audit.actEnvironmentCreated',
  'environment.created': 'audit.actEnvironmentCreated',
  'sla.multilevel.clock_created': 'audit.actSlaMultilevelClock',
  'sla.definition_deployed': 'audit.actSlaDefinitionDeployed',
  'form.deploy': 'audit.actFormDeploy',
  'rbac-role.create': 'audit.actRbacRoleCreate',
  'rbac-role.approve': 'audit.actRbacRoleApprove',
  'rbac-role.role-change': 'audit.actRbacRoleChange',
  'rbac.deny': 'audit.actRbacDeny',
};

/** Token động từ đứng cuối action key (job.delete, variable.set…). */
const VERB_TOKENS = new Set([
  'create', 'created', 'upload', 'download', 'view', 'edit',
  'update', 'save', 'delete', 'deleted', 'terminate', 'suspend',
  'activate', 'set', 'add', 'remove', 'export', 'rebuild', 'run',
  'retry', 'execute', 'move', 'reschedule', 'login', 'logout',
  'sync', 'assign', 'resolve', 'evaluate', 'capture', 'submit',
  'approve', 'reject', 'complete', 'completed', 'start', 'started',
  'deprovision', 'check', 'pull', 'push', 'commit', 'restore',
  'backfill', 'claimed', 'breached', 'resumed', 'escalated',
]);

/**
 * Action key -> nhãn vận hành ngắn: cụm đã biết dùng câu riêng,
 * còn lại động từ đứng trước danh từ (Xoá việc chờ, Đặt biến)
 * thay vì ghép token theo thứ tự key (Việc chờ xoá).
 */
export function auditActionLabel(value?: string | null): string {
  if (!value?.trim()) return '—';
  const phrase = ACTION_PHRASES[value.trim().toLowerCase()];
  if (phrase) return tr(phrase);
  const tokens = tokensOf(value);
  const labels = tokens
    .map(auditTokenLabel).filter((label): label is string => !!label);
  if (labels.length === 0) return tr('audit.tokOther');
  const last = tokens[tokens.length - 1];
  if (tokens.length > 1 && VERB_TOKENS.has(last)
    && labels.length === tokens.length) {
    const verb = labels[labels.length - 1];
    let noun = labels.slice(0, -1).join(' ');
    // VI: danh từ thường viết thường sau động từ (giữ Case/Process).
    if (getLocale() === 'vi'
      && !/^(Case|Process|SLA|Git|OIDC|SAML|ABAC)\b/.test(noun)) {
      noun = noun.charAt(0).toLowerCase() + noun.slice(1);
    }
    const text = `${verb} ${noun}`;
    return text.charAt(0).toUpperCase() + text.slice(1);
  }
  const text = labels.join(' ');
  return text.charAt(0).toUpperCase() + text.slice(1);
}

/** resourceType/scopeType thô (contentItem, hubInstance, cmmn…)
 * -> nhãn người đọc được; loại lạ thành nhãn chung, không mã thô. */
export function auditTypeName(value?: string | null): string {
  if (!value?.trim()) return '';
  const compact = value.trim().toLowerCase().replace(/[^a-z0-9]/g, '');
  const compactLabel = auditTokenLabel(compact);
  if (compactLabel) return compactLabel;
  // Loại lạ (custom scope…) không suy thành động từ "Cập nhật":
  // chỉ nhãn khi mọi token đều đã biết, còn lại để caller hiện "—".
  const tokens = tokensOf(value);
  return tokens.length > 0 && tokens.every((token) => auditTokenLabel(token))
    ? auditActionLabel(value) : '';
}

/** Giờ audit "HH:mm DD/MM" — cùng dấu "/" với chart Theo ngày
 * (dayLabel) và Instances; Intl vi-VN thiếu năm cho "20-12". */
export function auditTimeLabel(value?: string | null): string {
  if (!value) return '—';
  // Server timestamps without an offset are UTC; render in the
  // same zone Work uses (Asia/Ho_Chi_Minh for VI) instead of
  // reading the UTC wall clock as local time, which showed the
  // same event 7 hours apart between Work and Hub (wave1b ui-6).
  const date = parseServerDate(value);
  if (Number.isNaN(date.getTime())) return '—';
  const parts = new Intl.DateTimeFormat(
    getLocale() === 'vi' ? 'vi-VN' : 'en-GB', {
      timeZone: getLocale() === 'vi' ? 'Asia/Ho_Chi_Minh' : undefined,
      hour: '2-digit', minute: '2-digit', hour12: false,
      day: '2-digit', month: '2-digit',
    }).formatToParts(date);
  const part = (type: string) => parts.find(
    (p) => p.type === type)?.value ?? '00';
  return `${part('hour')}:${part('minute')} `
    + `${part('day')}/${part('month')}`;
}

export function scopeLabel(item: AuditSearchItem): string {
  // Chỉ loại phạm vi người đọc được; id kỹ thuật ở chi tiết thu gọn.
  return auditTypeName(item.scopeType) || '—';
}

export function resourceDetailLabel(item: AuditSearchItem): string {
  const label = resourceLabel(item);
  // Content audit detail carries the document name (backend
  // adv-5): show type + name so the object is traceable.
  if (item.action?.startsWith('content.') && item.detail?.trim()) {
    const name = item.detail.split('·')[0].trim();
    if (name && !name.includes('=')) return `${label} · ${name}`;
  }
  return label;
}

/**
 * Detail audit tiếng người: bỏ dump kỹ thuật của hàng cũ
 * (SourceResult[...], kind=… engine=null error=…, type=case
 * variable=…) và UUID thô; giữ phần đọc được.
 */
export function auditDetailText(detail?: string | null): string {
  if (!detail?.trim()) return '';
  const scopeText = (value: string): string => (value === 'all'
    ? tr('housekeeping.scopeAll')
    : value === 'process' ? tr('common.process')
      : value === 'case' ? tr('common.case') : value);
  // Raw engine phrases never reach the panel: a failure detail
  // like "armyTerm instance not found" becomes one human sentence
  // in the current locale (wave1 ui-1).
  if (/secret store is disabled/i.test(detail)
    || /no encryption key configured/i.test(detail)) {
    return tr('audit.detailSecretStoreDisabled');
  }
  if (/\bnot found\b/i.test(detail)) {
    return tr('audit.detailNotFound');
  }
  // Backfill detail, old English sentence or structured
  // created=/sources= form: render in the reader's locale.
  const backfill = /created (\d+) entries from (\d+) sources/i
    .exec(detail)
    ?? /\bcreated=(\d+)\b[^]*\bsources=(\d+)\b/.exec(detail);
  if (backfill) {
    return tr('audit.detailBackfill',
      [backfill[1], backfill[2]]);
  }
  if (/\boperation failed\b/i.test(detail)
    || /\bhousekeeping run failed\b/i.test(detail)) {
    return tr('audit.detailFailed');
  }
  let text = detail
    .replace(/SourceResult\[[^\]]*\]/g, '')
    .replace(/\bsources=\[[^\]]*\]/g, '')
    // Housekeeping detail cũ dạng biến hệ thống -> tiếng người
    // theo locale, không lộ key tiếng Anh ở panel chính.
    .replace(/\bretentionDays=(\d+)/g,
      `${tr('housekeeping.retention')}: $1 ${tr('housekeeping.days')} ·`)
    .replace(/\bscopeType=(\S+)/g,
      (_m, value: string) => `${tr('audit.scope')}: ${scopeText(value)} ·`)
    .replace(/\bprocessInstances=(\d+)/g,
      `${tr('common.process')}: $1 ·`)
    .replace(/\bcaseInstances=(\d+)/g, `${tr('common.case')}: $1 ·`)
    .replace(/\bscheduleEnabled=(true|false)/g,
      (_m, value: string) => `${tr('housekeeping.schedule')}: `
        + (value === 'true' ? tr('common.on') : tr('common.off'))
        + ' ·')
    .replace(/\bstopped=true/g, tr('hub.runStopped'))
    .replace(/\b(kind|engine|error|type)=\S+/g, '')
    .replace(/\bvariable=(\S+)/g, '$1')
    .replace(/\breason=/g, '')
    // Dump key=value còn lại là dữ liệu kỹ thuật: bỏ khỏi panel
    // chính (id kỹ thuật đã nằm trong mục thu gọn).
    .replace(/\b[a-z][a-zA-Z0-9]*=\S+/g, '')
    .replace(/\s{2,}/g, ' ')
    .replace(/\s*·\s*$/, '')
    .replace(/^\s*·\s*/, '')
    .trim();
  text = maskUuids(text);
  return text === 'created=0' || text === '' ? '' : text;
}

/**
 * Suy giảm thật: search phải fallback, hoặc index đang bật mà
 * không tới được / còn hàng chờ relay. Index tắt theo cấu hình
 * là trạng thái bình thường (đọc thẳng nguồn chính), không badge
 * cảnh báo thường trực.
 */
export function auditDegraded(
  degraded: boolean, status: AuditIndexStatus | null,
): boolean {
  if (degraded) return true;
  if (!status || !status.enabled) return false;
  const pending = (status.outbox?.pending ?? 0)
    + (status.outbox?.sending ?? 0);
  return !status.reachable || pending > 0;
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
  relayEnabled?: boolean;
  rebuildAvailable?: boolean;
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

/** Id kỹ thuật không lên list/detail thường trực, UUID hay không
 * (army-fake-job, scope key, số phiên…): resource chỉ hiện loại
 * người đọc được; id nằm trong "Chi tiết kỹ thuật" (sổ tay §2). */
export function resourceLabel(item: AuditSearchItem): string {
  return auditTypeName(item.resourceType?.trim()) || '—';
}

export function actorLabel(item: AuditSearchItem): string {
  const actor = item.actorId?.trim();
  if (actor && !isUuid(actor)) return actor;
  // SYSTEM/ASYNC/USER thô không lên UI: nhãn theo locale.
  return auditTokenLabel(item.actorType?.trim() ?? '') ?? '—';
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

/** Rebuild offered only while the index can actually drain the
 * queue (runtime-3/adv-5); unknown status keeps the button. */
export function auditRebuildAvailable(
  status: AuditIndexStatus | null,
): boolean {
  if (!status) return true;
  return status.rebuildAvailable
    ?? (status.enabled && status.relayEnabled !== false);
}

export function indexDot(status: AuditIndexStatus | null):
    'ok' | 'warn' | 'off' | 'unknown' {
  if (!status) return 'unknown';
  if (!status.enabled) return 'off';
  if (!status.reachable) return 'warn';
  return (status.outbox?.failed ?? 0) > 0 ? 'warn' : 'ok';
}

/** Aggregation chip is a toggle: clicking the active chip clears
 * that filter instead of re-applying it (wave1 ui-5). */
export function toggleChipValue<T extends string>(
  current: T | undefined, next: T,
): T | undefined {
  return current === next ? undefined : next;
}
