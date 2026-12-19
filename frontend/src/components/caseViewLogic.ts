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

const STATE_LABELS: Record<string, string> = {
  active: tr('common.running'),
  running: tr('common.running'),
  in_progress: tr('common.running'),
  available: tr('caseViewLogic.ready'),
  enabled: tr('caseViewLogic.ready'),
  ready: tr('caseViewLogic.ready'),
  completed: 'Xong',
  complete: 'Xong',
  done: 'Xong',
  finished: 'Xong',
  terminated: tr('caseViewLogic.stopped'),
  failed: tr('common.error'),
  cancelled: tr('caseViewLogic.cancelled'),
  canceled: tr('caseViewLogic.cancelled'),
  waiting: tr('caseViewLogic.waiting'),
  suspended: tr('sla.suspend'),
  disabled: tr('caseViewLogic.off'),
  pending: tr('caseViewLogic.waiting'),
  created: tr('caseViewLogic.new'),
};

export function caseStateLabel(state?: string): string {
  if (!state) return '—';
  return STATE_LABELS[normalizeCaseState(state)] ?? state;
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
  return TONE_ORDER[caseStateTone(a.state)] - TONE_ORDER[caseStateTone(b.state)]
    || KIND_ORDER[a.kind] - KIND_ORDER[b.kind]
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
  if (!latest || cases.some((item) => item.id === latest.caseInstanceId)) {
    return cases;
  }
  return [{
    id: latest.caseInstanceId,
    scopeType: 'case',
    definitionKey: latest.caseDefinitionKey ?? '',
    name: latest.caseDefinitionKey ?? latest.caseInstanceId,
    startTime: latest.startedAt,
  }, ...cases];
}
