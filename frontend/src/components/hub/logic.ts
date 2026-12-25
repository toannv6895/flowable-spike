import { formatDateTime as formatDateTimeIntl, t as tr } from '../../i18n';
import { DS_PRIMARY } from '../../designSystem';
// Logic thuần cho Hub phase 1: quyền, section, nhãn trạng thái,
// action khả dụng theo loại instance/job. Test ở logic.test.ts.

export const HUB_SECTIONS = [
  'instances', 'health', 'jobs', 'incidents', 'deployments',
  'content', 'indexes', 'tenant-variables', 'panels',
  'identity', 'audit', 'ledger', 'logs', 'housekeeping', 'security',
  'environment',
] as const;

export type HubSection = typeof HUB_SECTIONS[number];

export const HUB_SECTION_LABELS: Record<HubSection, string> = {
  get health() { return tr('hub.sectionHealth'); },
  get incidents() { return tr('hub.sectionIncidents'); },
  get 'tenant-variables'() {
    return tr('hub.sectionTenantVariables');
  },
  get panels() { return tr('hub.sectionPanels'); },
  get instances() { return tr('hub.sectionInstances'); },
  get jobs() { return tr('hub.sectionJobs'); },
  get deployments() { return tr('hub.sectionDeployments'); },
  get content() { return tr('hub.sectionContent'); },
  get indexes() { return tr('hub.sectionIndexes'); },
  get identity() { return tr('hub.sectionIdentity'); },
  get audit() { return tr('hub.sectionAudit'); },
  get ledger() { return tr('hub.sectionLedger'); },
  get logs() { return tr('hub.sectionLogs'); },
  get housekeeping() { return tr('hub.sectionHousekeeping'); },
  get security() { return tr('hub.sectionSecurity'); },
  get environment() { return tr('hub.sectionEnvironment'); },
};

export function parseGroups(groups: string): Set<string> {
  return new Set(groups.split(',').map((g) => g.trim()).filter(Boolean));
}

/** Hub mở cho operator/reader hoặc bất kỳ permission mịn hub:*
 * nào [docs]; backend enforce 403 theo từng action. */
export function canAccessHub(groups: string): boolean {
  const set = parseGroups(groups);
  return set.has('access-hub') || set.has('admin')
    || set.has('access-hub-readonly')
    || set.has('identity:role:view') || set.has('identity:role:admin')
    || [...set].some((g) => g.startsWith('hub:'));
}

/**
 * Mirror của HubAccessControl backend: permission dạng
 * hub:<area>:<type>:<action>, * wildcard một cấp; cấp action nào
 * cũng kéo theo read của area/type đó [docs]. Operator qua mọi
 * action, reader chỉ read.
 */
export function hasHubPermission(groups: string,
                                 permission: string): boolean {
  const set = parseGroups(groups);
  if (set.has('access-hub') || set.has('admin')) return true;
  const need = permission.split(':');
  const isRead = need[need.length - 1] === 'read';
  if (isRead && set.has('access-hub-readonly')) return true;
  return [...set].filter((g) => g.startsWith('hub:')).some((g) => {
    const grant = g.split(':');
    const covers = need.every((segment, i) =>
      // Trailing wildcard covers the remaining levels.
      (grant[grant.length - 1] === '*' && i >= grant.length - 1)
      || (i < grant.length
        && (grant[i] === '*' || grant[i] === segment)))
      && (grant.length <= need.length
        || grant[need.length] === '*');
    if (covers) return true;
    // Action được cấp kéo theo View của cùng area/type.
    return isRead && need.slice(0, -1).every((segment, i) =>
      i < grant.length && (grant[i] === '*' || grant[i] === segment));
  });
}

/** Read-only Hub role: xem được, mọi thao tác ghi bị backend chặn. */
/** Read permission per Hub section, mirroring HubAccessControl. */
export const HUB_SECTION_PERMISSIONS: Record<HubSection, string> = {
  health: 'hub:system:read',
  incidents: 'hub:incident:read',
  'tenant-variables': 'hub:tenant-variable:read',
  // Panel con kiểm riêng hub:panel:<panel>:read trong visible.
  panels: 'hub:panel:decisions:read',
  instances: 'hub:instance:work:read',
  jobs: 'hub:job:read',
  deployments: 'hub:deployment:read',
  content: 'hub:content:read',
  indexes: 'hub:index:read',
  identity: 'hub:identity:read',
  audit: 'hub:permission:audit:read',
  ledger: 'ledger:balance:view',
  logs: 'hub:log:read',
  housekeeping: 'hub:instance:housekeeping:read',
  security: 'hub:secret:read',
  environment: 'hub:environment:read',
};

/**
 * Sections the caller may actually read (wave1b adv-5): a fine
 * grained role (e.g. audit-read only) sees just its section and
 * lands on it, instead of a full sidebar over a 403 panel.
 */
export function visibleHubSections(groups: string): HubSection[] {
  return HUB_SECTIONS.filter((section) => {
    // Bảo mật (OAuth/bí mật): reader chỉ-đọc không vào được,
    // khớp gate backend hub:oauth:*/hub:secret:* (write-side).
    if (section === 'panels') {
      return ['decisions', 'master-data', 'form-instances',
        'action-instances', 'sequence-values', 'sla-audit']
        .some((panel) => hasHubPermission(
          groups, `hub:panel:${panel}:read`));
    }
    if (section === 'security') {
      return canSeeSecurityPanel(groups, 'roles')
        || canSeeSecurityPanel(groups, 'oauth')
        || canSeeSecurityPanel(groups, 'secret');
    }
    // Môi trường (subdomain/SSO): như Bảo mật, reader ẩn.
    if (section === 'environment') {
      return canSeeEnvironment(groups);
    }
    return hasHubPermission(groups, HUB_SECTION_PERMISSIONS[section]);
  });
}

/** Panel Bảo mật theo quyền mịn: operator thấy đủ, reader ẩn,
 * hub:secret:read chỉ panel Bí mật, hub:oauth:* chỉ OAuth. */
export function canSeeSecurityPanel(
  groups: string, area: 'roles' | 'oauth' | 'secret',
): boolean {
  const set = parseGroups(groups);
  if (set.has('access-hub') || set.has('admin')) return true;
  // Cấp đọc/quản trị vai trò theo permission RBAC thật.
  if (area === 'roles' && (set.has('identity:role:view')
      || set.has('identity:role:admin'))) return true;
  const key = area === 'roles' ? 'role' : area;
  return [...set].some((g) => g === `hub:${key}:read`
    || g === `hub:${key}:write` || g === `hub:${key}:*`
    || g === 'hub:*');
}

export function canWriteSecurityPanel(
  groups: string, area: 'roles' | 'oauth' | 'secret',
): boolean {
  const set = parseGroups(groups);
  if (set.has('access-hub') || set.has('admin')) return true;
  if (area === 'roles' && set.has('identity:role:admin')) return true;
  const key = area === 'roles' ? 'role' : area;
  return [...set].some((g) => g === `hub:${key}:write`
    || g === `hub:${key}:*` || g === 'hub:*');
}

/** Môi trường: operator/admin hoặc hub:environment:read/write. */
export function canSeeEnvironment(groups: string): boolean {
  const set = parseGroups(groups);
  if (set.has('access-hub') || set.has('admin')) return true;
  return [...set].some((g) => g === 'hub:environment:read'
    || g === 'hub:environment:write' || g === 'hub:environment:*'
    || g === 'hub:*');
}

export function canWriteEnvironment(groups: string): boolean {
  const set = parseGroups(groups);
  if (set.has('access-hub') || set.has('admin')) return true;
  return [...set].some((g) => g === 'hub:environment:write'
    || g === 'hub:environment:*' || g === 'hub:*');
}

/** API chưa sẵn sàng (404) hoặc kho chưa bật (503):
 * UI hiện trạng thái gọn thay vì lỗi thô. */
export function hubApiPending(error: unknown): boolean {
  const status = (error as { status?: unknown } | null)?.status;
  return status === 404 || status === 503;
}

/** Phiên bản đích chuyển được: cùng key, đúng engine, khác
 * phiên bản hiện tại; mới nhất trước. */
export function migrationTargets(
  deployments: {
    engine: string;
    definitions?: {
      id: string; key: string; name?: string | null;
      version: number; suspended?: boolean;
    }[];
  }[],
  detail: {
    type: string; definitionId?: string | null;
    definitionKey?: string | null;
  },
) {
  const engine = detail.type === 'case' ? 'cmmn' : 'bpmn';
  const seen = new Set<string>();
  return deployments
    .filter((deployment) => deployment.engine === engine)
    .flatMap((deployment) => deployment.definitions ?? [])
    .filter((definition) =>
      definition.key === detail.definitionKey
      && definition.id !== detail.definitionId
      && !seen.has(definition.id) && seen.add(definition.id))
    .sort((a, b) => b.version - a.version);
}

/** Deep-link hash for a Hub section: #/hub/<section> (adv-4). */
export function hubHash(section: HubSection): string {
  return `#/hub/${section}`;
}

export function parseHubHash(hash: string): HubSection | null {
  const match = /^#\/hub\/([a-z-]+)$/.exec(hash ?? '');
  return match && (HUB_SECTIONS as readonly string[])
    .includes(match[1]) ? match[1] as HubSection : null;
}

/** Any Hub hash, including the bare #/hub and broken sections:
 * these belong to Hub, never to Design (wave1b adv-1/ui-2/ui-6). */
export function isHubHash(hash: string): boolean {
  return /^#\/hub(\/|$)/.test(hash ?? '');
}

export interface HubRoute {
  section: HubSection;
  /** Canonical hash the address bar should show. */
  hash: string;
  /** True when the link named a section that does not exist. */
  badLink: boolean;
}

/**
 * Resolve a Hub hash against the sections the role may read:
 * bare #/hub lands on the first readable section, a readable
 * section opens itself, an unreadable one (audit-only opening
 * #/hub/instances) lands on the first readable section with the
 * hash corrected to match the content (adv-8), and an unknown
 * section is a broken link reported as such (ui-6) — none of
 * them fall through to Design with a permission banner.
 */
export function resolveHubHash(
  hash: string, visible: HubSection[],
): HubRoute | null {
  if (!isHubHash(hash) || visible.length === 0) return null;
  const linked = parseHubHash(hash);
  if (linked && visible.includes(linked)) {
    return { section: linked, hash: hubHash(linked), badLink: false };
  }
  const bare = hash === '#/hub' || hash === '#/hub/';
  return {
    section: visible[0],
    hash: hubHash(visible[0]),
    badLink: !bare && !linked,
  };
}

/** Empty-state kind for Jobs: filtered vs handled-all (ui-5). */
export function jobsEmptyTextKey(
  filtered: boolean, totalInKind: number | undefined,
): 'hub.emptyJobs' | 'hub.emptyJobsFiltered' | 'hub.emptyJobsDone' {
  if (filtered) return 'hub.emptyJobsFiltered';
  return totalInKind === 0 ? 'hub.emptyJobsDone' : 'hub.emptyJobs';
}

/** Mã kỹ thuật hiển thị gọn, không UUID thô: giữ 8 ký tự cuối
 * để đối chiếu, bản đầy đủ chỉ qua nút Sao chép. */
export function shortTechId(id: string | null | undefined): string {
  const value = (id ?? '').trim();
  if (!value) return '—';
  const uuid = /[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/i;
  if (!uuid.test(value)) return value;
  const head = value.replace(uuid, '').replace(/:+$/, '');
  const tail = value.replace(/-/g, '').slice(-8);
  return head ? `${head} · …${tail}` : `…${tail}`;
}

export function isHubReadOnly(groups: string): boolean {
  const set = parseGroups(groups);
  return set.has('access-hub-readonly')
    && !set.has('access-hub') && !set.has('admin');
}

export type VariableType = 'text' | 'number' | 'boolean';

export function variableTypeOf(value: unknown): VariableType {
  if (typeof value === 'number') return 'number';
  if (typeof value === 'boolean') return 'boolean';
  return 'text';
}

/**
 * Kiểu biến do người dùng chọn rõ ràng; sửa biến chữ "0123"/"true"
 * giữ nguyên chữ, số không hợp lệ (1e999) báo lỗi thay vì thành null.
 */
export function parseVariableInput(
  text: string, type: VariableType,
): { ok: true; value: unknown } | { ok: false; error: string } {
  if (type === 'number') {
    const value = Number(text.trim());
    return text.trim() !== '' && Number.isFinite(value)
      ? { ok: true, value }
      : { ok: false, error: tr('hub.variableInvalidNumber') };
  }
  if (type === 'boolean') {
    const lower = text.trim().toLowerCase();
    return lower === 'true' || lower === 'false'
      ? { ok: true, value: lower === 'true' }
      : { ok: false, error: tr('hub.variableInvalidBoolean') };
  }
  return { ok: true, value: text };
}

// Mirror backend HubSupport.SECRET_KEY (OWASP: session, cookie,
const SECRET_NAME = /(password|passwd|pwd|secret|token|api[-_]?key|private[-_]?key|access[-_]?key|authorization|auth[-_]?header|credential|session|cookie|bearer|jwt)/i;
export function isSecretVariableName(name: string): boolean {
  return SECRET_NAME.test(name);
}

/** Toast bulk phản ánh kết quả thật: 0 thành công là lỗi. */
export function bulkToastKind(succeeded: number, failed: number):
    'success' | 'warning' | 'error' {
  if (succeeded === 0 && failed > 0) return 'error';
  return failed > 0 ? 'warning' : 'success';
}

/** Nhãn hoạt động: element id camelCase không lên UI nguyên văn. */
export function activityLabel(name?: string | null): string {
  if (!name?.trim()) return '—';
  const known: Record<string, string> = {
    planItemReview: tr('cmmn.review'),
  };
  if (known[name]) return known[name];
  if (/^[a-z][a-zA-Z0-9]*$/.test(name) && /[A-Z]/.test(name)) {
    const words = name.replace(/([a-z0-9])([A-Z])/g, '$1 $2');
    return words.charAt(0).toUpperCase() + words.slice(1);
  }
  return name;
}

export type InstanceType = 'case' | 'process' | 'task';

/** Type filter incl. Tất cả (ui-9): process/case/task together by
 * default instead of hiding process behind the Case tab. */
export const INSTANCE_TYPE_FILTERS: { value: string; label: string }[] = [
  { value: 'all', get label() { return tr('common.all'); } },
  { value: 'case', get label() { return tr('common.case'); } },
  { value: 'process', get label() { return tr('common.process'); } },
  { value: 'task', get label() { return tr('common.task'); } },
];

export const INSTANCE_TYPES: { value: InstanceType; label: string }[] = [
  { value: 'case', get label() { return tr('common.case'); } },
  { value: 'process', get label() { return tr('common.process'); } },
  { value: 'task', get label() { return tr('common.task'); } },
];

export const INSTANCE_STATUS_OPTIONS: { value: string; label: string }[] = [
  { value: '', get label() { return `${tr('common.status')}: ${tr('common.all')}`; } },
  { value: 'running', get label() { return tr('common.running'); } },
  { value: 'suspended', get label() { return tr('common.suspended'); } },
  { value: 'assigned', get label() { return tr('common.assigned'); } },
  { value: 'unassigned', get label() { return tr('common.unassigned'); } },
  { value: 'completed', get label() { return tr('common.completed'); } },
  { value: 'terminated', get label() { return tr('common.terminated'); } },
];

export function statusLabel(status?: string | null): string {
  if (!status) return '—';
  const key = status.toLowerCase();
  if (key === 'completed' || key === 'success') {
    return tr('hub.runCompleted');
  }
  if (key === 'failed' || key === 'error') return tr('hub.runFailed');
  if (key === 'running' || key === 'active') return tr('hub.runRunning');
  if (key === 'stopped') return tr('hub.runStopped');
  if (key === 'enabled') return tr('identity.enabled');
  if (key === 'available') return tr('hub.runRunning');
  return INSTANCE_STATUS_OPTIONS.find((o) => o.value === key)?.label
    ?? status.charAt(0).toUpperCase() + status.slice(1);
}

/** Nhóm quyền kỹ thuật access-* hiện nhãn người đọc được. */
export function groupLabel(group: string): string {
  const known: Record<string, string> = {
    'access-hub': 'Hub',
    'access-hub-readonly': 'Hub · ' + tr('hub.groupReadOnly'),
    'access-forms': tr('hub.groupForms'),
    'access-slas': tr('hub.groupSlas'),
    'access-events': tr('hub.groupEvents'),
    'access-channels': tr('hub.groupChannels'),
    'access-design': tr('hub.groupDesign'),
    'access-modeling': tr('hub.groupModeling'),
    'access-modeling-write': tr('hub.groupModelingWrite'),
    'access-inspect': tr('hub.groupInspect'),
    'access-identity-admin': tr('hub.sectionIdentity'),
    admin: tr('hub.groupAdmin'),
  };
  if (group.startsWith('hub:')) {
    // Permission mịn hiện dạng đọc được: Hub · <area> · <action>.
    const parts = group.split(':').slice(1)
      .filter((part) => part !== 'work' && part !== 'permission');
    return ['Hub', ...parts].join(' · ');
  }
  // Nhóm access-* lạ cũng không lộ id kỹ thuật trên UI.
  return known[group]
    ?? (group.startsWith('access-') ? tr('common.groups') : group);
}


export function statusColor(status?: string | null): string {
  switch (status) {
    case 'running': case 'assigned': return DS_PRIMARY; // DC-4 teal duy nhất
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
  type: string; name?: string | null;
  definitionKey?: string | null;
  definitionName?: string | null;
  businessKey?: string | null; assignee?: string | null;
  definitionVersion?: number | null;
}): string {
  const parts = [typeLabel(item.type)];
  // Tên người dùng trước; key kỹ thuật chỉ khi không có tên.
  const definition = item.definitionName?.trim()
    || item.definitionKey?.trim();
  // Tên phiên đã là tên định nghĩa thì không lặp lại ở dòng phụ.
  if (definition && definition !== item.name?.trim()) {
    parts.push(item.definitionVersion != null
      ? `${definition} v${item.definitionVersion}`
      : definition);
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
    // Delete permanently removes a finished instance of any type
    // (docs; wave1b runtime-1), terminate needs a running one.
    return status !== 'deleted' ? ['delete'] : [];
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
