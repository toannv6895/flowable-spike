import { t as tr } from '../i18n';
import type {
  CasePlanItemKind, CaseViewPlanItem, LatestStartedCase,
} from '../api/modeling';
import type { WorkInstance } from '../formspike/normalize';

// Logic thuần cho Work case view: tone trạng thái, điều kiện quick action,
// cây stage -> plan item, format biến, merge case start gần nhất vào list.

export type CaseStateTone =
  | 'active' | 'available' | 'completed' | 'terminated' | 'waiting' | 'unknown';

export function normalizeCaseState(state?: string): string {
  return (state ?? '').trim().toLowerCase().replace(/[\s-]+/g, '_');
}

export function caseStateTone(state?: string): CaseStateTone {
  switch (normalizeCaseState(state)) {
    case 'active':
    case 'running':
    case 'in_progress':
      return 'active';
    case 'available':
    case 'enabled':
    case 'ready':
      return 'available';
    case 'completed':
    case 'complete':
    case 'done':
    case 'finished':
      return 'completed';
    case 'terminated':
    case 'failed':
    case 'cancelled':
    case 'canceled':
      return 'terminated';
    case 'waiting':
    case 'suspended':
    case 'disabled':
    case 'pending':
    case 'created':
      return 'waiting';
    default:
      return 'unknown';
  }
}

const STATE_LABEL_KEYS: Record<string, Parameters<typeof tr>[0]> = {
  active: 'common.running',
  running: 'common.running',
  in_progress: 'common.running',
  available: 'caseViewLogic.ready',
  enabled: 'caseViewLogic.ready',
  ready: 'caseViewLogic.ready',
  completed: 'common.done',
  complete: 'common.done',
  done: 'common.done',
  finished: 'common.done',
  terminated: 'caseViewLogic.stopped',
  failed: 'common.error',
  cancelled: 'caseViewLogic.cancelled',
  canceled: 'caseViewLogic.cancelled',
  waiting: 'caseViewLogic.waiting',
  suspended: 'sla.suspend',
  disabled: 'caseViewLogic.off',
  pending: 'caseViewLogic.waiting',
  created: 'caseViewLogic.new',
};

export function caseStateLabel(state?: string): string {
  if (!state) return '—';
  const key = STATE_LABEL_KEYS[normalizeCaseState(state)];
  return key ? tr(key) : tr('work.stateActive');
}

function isFinished(item: CaseViewPlanItem): boolean {
  const tone = caseStateTone(item.state);
  return tone === 'completed' || tone === 'terminated';
}

/** User event trong quick menu: tin cờ available/enabled của backend trước,
 *  thiếu cờ thì state chưa kết thúc/tắt là trigger được. */
export function canTriggerUserEvent(item: CaseViewPlanItem): boolean {
  if (item.available === false || item.enabled === false) return false;
  if (isFinished(item)) return false;
  return normalizeCaseState(item.state) !== 'disabled';
}

/** Discretionary trong quick menu: backend đã liệt kê = thêm được, trừ khi
 *  cờ/state nói rõ không. Item đang active vẫn có thể thêm bản nữa
 *  (repetition) nên không chặn theo state active. */
export function canAddDiscretionary(item: CaseViewPlanItem): boolean {
  if (item.available === false || item.enabled === false) return false;
  return normalizeCaseState(item.state) !== 'disabled';
}

export interface CasePlanNode {
  item: CaseViewPlanItem;
  children: CasePlanNode[];
}

const KIND_ORDER: Record<CasePlanItemKind, number> = {
  stage: 0, task: 1, milestone: 2, userEvent: 3, other: 4,
};

const TONE_ORDER: Record<CaseStateTone, number> = {
  active: 0, available: 1, waiting: 2, unknown: 3, completed: 4, terminated: 5,
};

function comparePlanItems(a: CaseViewPlanItem, b: CaseViewPlanItem): number {
  return Number(a.alternate ?? false) - Number(b.alternate ?? false)
    || (a.order ?? Number.MAX_SAFE_INTEGER)
      - (b.order ?? Number.MAX_SAFE_INTEGER)
    || KIND_ORDER[a.kind] - KIND_ORDER[b.kind]
    || TONE_ORDER[caseStateTone(a.state)] - TONE_ORDER[caseStateTone(b.state)]
    || a.name.localeCompare(b.name, 'vi');
}

/** Cây stage cha -> item con; parentRef khớp instance id hoặc definition id.
 *  Item mồ côi/vòng lặp parent vẫn hiện ở gốc, không mất dòng nào. */
export function buildCasePlanTree(items: CaseViewPlanItem[]): CasePlanNode[] {
  const nodes = items.map((item) => ({ item, children: [] as CasePlanNode[] }));
  const byRef = new Map<string, CasePlanNode>();
  for (const node of nodes) {
    if (node.item.id && !byRef.has(node.item.id)) byRef.set(node.item.id, node);
    if (!byRef.has(node.item.planItemDefinitionId)) {
      byRef.set(node.item.planItemDefinitionId, node);
    }
  }
  const roots: CasePlanNode[] = [];
  const attached = new Set<CasePlanNode>();
  for (const node of nodes) {
    const parent = node.item.parentRef ? byRef.get(node.item.parentRef) : undefined;
    if (parent && parent !== node && !isDescendant(node, parent)) {
      parent.children.push(node);
      attached.add(node);
    }
  }
  for (const node of nodes) {
    if (!attached.has(node)) roots.push(node);
  }
  const sortTree = (list: CasePlanNode[]) => {
    list.sort((a, b) => comparePlanItems(a.item, b.item));
    for (const node of list) sortTree(node.children);
  };
  sortTree(roots);
  return roots;
}

function isDescendant(candidate: CasePlanNode, node: CasePlanNode): boolean {
  // candidate sắp thành cha của node; nếu node đã nằm trong candidate thì
  // gắn vào sẽ tạo vòng lặp.
  return candidate.children.some(
    (child) => child === node || isDescendant(child, node));
}

export interface CaseVariableEntry {
  name: string;
  value: unknown;
  display: string;
}

export function formatCaseVariableValue(value: unknown): string {
  if (value === null || value === undefined) return '—';
  if (typeof value === 'string') return value === '' ? '—' : value;
  if (typeof value === 'number' || typeof value === 'boolean') return String(value);
  try {
    return JSON.stringify(value);
  } catch {
    return String(value);
  }
}

export function caseVariableEntries(
  variables: Record<string, unknown>,
): CaseVariableEntry[] {
  return Object.entries(variables)
    .sort(([a], [b]) => a.localeCompare(b, 'vi'))
    .map(([name, value]) => ({
      name, value, display: formatCaseVariableValue(value),
    }));
}

/** Case start gần nhất chưa có trong GET /api/work/case-instances thì
 *  chèn lên đầu list để mở case view được; đã có thì giữ nguyên list. */
export function mergeLatestCase(
  cases: WorkInstance[],
  latest: LatestStartedCase | null,
): WorkInstance[] {
  if (!latest) return cases;
  if (cases.some((item) => item.id === latest.caseInstanceId)) {
    // Tên list khớp tên detail (tên model người dùng đặt), không lệch
    // giữa tên definition trong XML và tên model ở editor.
    return latest.name
      ? cases.map((item) => (item.id === latest.caseInstanceId
        ? { ...item, name: latest.name as string } : item))
      : cases;
  }
  return [{
    id: latest.caseInstanceId,
    scopeType: 'case',
    definitionKey: latest.caseDefinitionKey ?? '',
    name: latest.name ?? latest.caseDefinitionKey ?? latest.caseInstanceId,
    startTime: latest.startedAt,
  }, ...cases];
}

/** Việc đang mở của case: chỉ việc làm được ngay — task thật, hoặc
 * plan item task đang active. Item available (chờ entry criterion)
 * và discretionary chưa plan không phải việc mở; item enabled
 * (manual activation) hiện qua hành động Bắt đầu riêng. */
export function openCasePlanTasks(
  planItems: CaseViewPlanItem[] | undefined,
): CaseViewPlanItem[] {
  return (planItems ?? []).filter((item) => item.kind === 'task'
    && item.discretionary !== true
    && normalizeCaseState(item.state) === 'active');
}
export function openCaseTaskCount(
  taskCount: number, planItems: CaseViewPlanItem[] | undefined,
): number {
  if (taskCount > 0) return taskCount;
  return openCasePlanTasks(planItems).length;
}

/** Stage timeline order: primary stages in Lifecycle order first,
 * alternate stages after — never alphabetical by definition id. */
export function sortCaseStages(
  items: CaseViewPlanItem[],
): CaseViewPlanItem[] {
  return [...items].sort((a, b) =>
    Number(a.alternate ?? false) - Number(b.alternate ?? false)
    || (a.order ?? Number.MAX_SAFE_INTEGER)
      - (b.order ?? Number.MAX_SAFE_INTEGER)
    || a.name.localeCompare(b.name, 'vi'));
}

/** Display tone for a stage: a stage that completed without ever
 * being entered (empty autoComplete / alternate not taken) is not
 * "done" — it was never reached. */
export function stageNotEntered(
  item: CaseViewPlanItem, allItems?: CaseViewPlanItem[],
): boolean {
  if (caseStateTone(item.state) !== 'completed') return false;
  if (item.entered === false) return true;
  // An empty autoComplete stage completes the instant it is created,
  // so its timestamps look "entered"; no child plan item ever ran in
  // it, which is the honest signal it was never really entered.
  if (allItems) {
    return !allItems.some((child) => child !== item
      && (child.parentRef === item.id
        || child.parentRef === item.planItemDefinitionId));
  }
  return false;
}

export function stageDisplayTone(
  item: CaseViewPlanItem, allItems?: CaseViewPlanItem[],
  caseState?: string,
): CaseStateTone {
  // A completed case never shows a stage as not reached: the case
  // badge and the stage must tell the same story.
  if (caseStateTone(caseState ?? '') === 'completed'
    && caseStateTone(item.state) === 'completed') {
    return 'completed';
  }
  return stageNotEntered(item, allItems)
    ? 'waiting' : caseStateTone(item.state);
}

export function stageDisplayLabel(
  item: CaseViewPlanItem, allItems?: CaseViewPlanItem[],
  caseState?: string,
): string {
  if (caseStateTone(caseState ?? '') === 'completed'
    && caseStateTone(item.state) === 'completed') {
    return caseStateLabel(item.state);
  }
  if (stageNotEntered(item, allItems)) {
    return item.alternate
      ? tr('work.alternateNotEntered') : tr('work.notEntered');
  }
  return caseStateLabel(item.state);
}

/** Tên người để hiển thị: placeholder hệ thống của engine cho
 * "không có người khởi tạo xác thực" không phải tên người — hiện
 * dấu gạch trung tính thay vì identifier thô. Id thô còn lại
 * viết hoa như personLabel ở bề mặt task (olivia -> Olivia) để
 * nhãn người nhất quán mọi bề mặt (wave1 regression-adv-3);
 * tên đã có khoảng trắng giữ nguyên. */
export function displayPersonName(value: unknown): string {
  if (value == null) return '—';
  const text = String(value).trim();
  if (text === '' || text === 'anonymousUser') return '—';
  if (text.includes(' ')) return text;
  // Id mờ (UUID/token dài không khoảng trắng) không phải tên người:
  // nhãn rõ + 4 ký tự cuối để phân biệt, không phơi id thô (F5-D).
  // API có tên hiển thị thì caller truyền tên thay id.
  if (/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i
    .test(text) || (text.length > 24 && /^[A-Za-z0-9_-]+$/.test(text))) {
    return `${tr('common.user')} …${text.slice(-4)}`;
  }
  return text.split(/[._-]+/).filter(Boolean)
    .map((part) => part.charAt(0).toUpperCase() + part.slice(1))
    .join(' ') || text;
}
