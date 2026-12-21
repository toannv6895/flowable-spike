// Tasks T1-T10 semantics (research demo 2026-12-18): filter chính
// thức mine/unassigned/open/completed/all — không có "Created by
// me" cho tasks. Logic thuần để test không cần browser.
import { t as tr } from '../i18n';
import type { WorkTask } from '../formspike/normalize';

export type TaskFilter = 'mine' | 'unassigned' | 'open' | 'completed' | 'all';

export const TASK_FILTERS: { value: TaskFilter; label: string }[] = [
  { value: 'mine', get label() { return tr('common.forMe'); } },
  { value: 'unassigned', get label() { return tr('common.unassigned'); } },
  { value: 'open', get label() { return tr('common.open'); } },
  { value: 'completed', get label() { return tr('common.completed'); } },
  { value: 'all', get label() { return tr('common.all'); } },
];

/** Chip hiện trực tiếp; Completed/All nằm trong chevron như demo. */
export const TASK_FILTER_CHIPS = TASK_FILTERS.slice(0, 3);
export const TASK_FILTER_MORE = TASK_FILTERS.slice(3);

export function isTaskFilter(value: string): value is TaskFilter {
  return TASK_FILTERS.some((f) => f.value === value);
}

/** Empty-state text theo đúng filter đang xem (không dùng text của
 * "Cho tôi" cho "Chưa giao"/"Đã hoàn thành"...). */
export function emptyTaskHint(filter: TaskFilter): string {
  switch (filter) {
    case 'unassigned': return tr('work.noUnassignedHint');
    case 'open': return tr('work.noOpenHint');
    case 'completed': return tr('work.noCompletedHint');
    case 'all': return tr('work.noAllHint');
    default: return tr('work.noTasksHint');
  }
}

/** Tạo mới chỉ có nghĩa ở filter việc đang sống của mình/tất cả;
 * "Chưa giao" và "Đã hoàn thành" không tạo ra mục thuộc filter đó. */
export function canCreateFromTaskEmpty(filter: TaskFilter): boolean {
  return filter === 'mine' || filter === 'open' || filter === 'all';
}

/**
 * Tên hiển thị của người: nhãn từ danh bạ (assignment options) nếu
 * có; không thì viết hoa id (olivia -> Olivia) thay vì hiện id thô
 * trên card/detail (wave1 ui-6).
 */
export function personLabel(
  id: string | null | undefined,
  options: readonly { value: string; label: string }[] = [],
): string {
  if (!id) return tr('work.nobody');
  const found = options.find((o) => o.value === id);
  if (found?.label) return found.label;
  return id.split(/[._-]+/).filter(Boolean)
    .map((part) => part.charAt(0).toUpperCase() + part.slice(1))
    .join(' ') || id;
}

/** Nhãn người nhận việc trên card/detail: assignee bị che với
 * người ngoài (status='assigned', assignee=null) là "Đã giao",
 * không phải "Chưa giao" (wave1 runtime-1). */
export function assigneeDisplayLabel(
  task: Pick<WorkTask, 'assignee' | 'status'>,
  options: readonly { value: string; label: string }[] = [],
): string {
  if (task.assignee) return personLabel(task.assignee, options);
  return task.status === 'assigned'
    ? tr('common.assigned') : tr('work.nobody');
}

export function isCompletedTask(task: Pick<WorkTask, 'state' | 'endTime'>): boolean {
  return task.state === 'completed' || Boolean(task.endTime);
}

export function isUnassignedTask(
  task: Pick<WorkTask, 'assignee' | 'state' | 'endTime' | 'status'>,
): boolean {
  // Outsider rows redact assignee to null while status stays
  // 'assigned' (wave1 regression-adversarial-1): that is someone
  // else's task, not a claimable pool task.
  if (task.status === 'assigned') return false;
  return !isCompletedTask(task) && !task.assignee;
}

/** Badge card [observed-demo UI]: Overdue / Completed / Open. */
export function taskBadge(
  task: Pick<WorkTask, 'state' | 'endTime' | 'dueDate' | 'overdue'>,
  now: Date = new Date(),
): 'Overdue' | 'Completed' | 'Open' | 'Abandoned' {
  if (task.state === 'abandoned') return 'Abandoned';
  if (isCompletedTask(task)) return 'Completed';
  const overdue = task.overdue
    ?? (task.dueDate ? new Date(task.dueDate).getTime() < now.getTime() : false);
  return overdue ? 'Overdue' : 'Open';
}

/** Nhãn badge theo locale hiện tại (badge code giữ nguyên để test/CSS). */
export function taskBadgeLabel(
  badge: ReturnType<typeof taskBadge>,
): string {
  return badge === 'Overdue' ? tr('work.overdue')
    : badge === 'Abandoned' ? tr('work.abandonedState')
    : badge === 'Completed' ? tr('common.completed') : tr('common.open');
}

/** Ưu tiên 0–100 của engine -> nhãn nghiệp vụ, không hiện số thô. */
export function priorityLabel(priority: unknown): string {
  const value = Number(priority);
  if (!Number.isFinite(value)) return String(priority ?? '—');
  return value >= 67 ? tr('work.priorityHigh')
    : value >= 34 ? tr('work.priorityMedium')
    : tr('work.priorityLow');
}

/** Loại sự kiện lịch sử task -> nhãn nghiệp vụ, không lộ mã hệ thống. */
export function taskHistoryLabel(type: unknown): string {
  const key = String(type ?? '').toUpperCase();
  if (key.includes('CREATED')) return tr('work.historyCreated');
  if (key.includes('COMPLETED')) return tr('work.historyCompleted');
  if (key.includes('ASSIGNEE')) return tr('work.historyAssignee');
  if (key.includes('DUEDATE') || key.includes('DUE_DATE')) {
    return tr('work.historyDueDate');
  }
  if (key.includes('PRIORITY')) return tr('work.historyPriority');
  if (key.includes('DESCRIPTION')) return tr('work.historyDescription');
  if (key.includes('NAME')) return tr('work.historyName');
  if (key.includes('IDENTITY_LINK_ADDED')) {
    return tr('work.historyPeopleAdded');
  }
  if (key.includes('IDENTITY_LINK_REMOVED')) {
    return tr('work.historyPeopleRemoved');
  }
  if (key.includes('IDENTITY')) return tr('work.historyPeople');
  if (key.includes('COMMENT')) return tr('work.historyComment');
  return tr('work.historyUpdated');
}

/**
 * Next involved task sau complete: task open đầu tiên (thứ tự list
 * server = sort mặc định) cùng process/case scope, trừ task vừa
 * xong. Không có thì undefined -> auto-select mục đầu như cũ.
 */
export function nextInvolvedTask(
  tasks: readonly WorkTask[],
  completed: Pick<WorkTask, 'taskId' | 'processInstanceId' | 'caseInstanceId'>,
): WorkTask | undefined {
  return tasks.find((task) => task.taskId !== completed.taskId
    && !isCompletedTask(task)
    && ((completed.processInstanceId
          && task.processInstanceId === completed.processInstanceId)
        || (completed.caseInstanceId
          && task.caseInstanceId === completed.caseInstanceId)));
}

/** Permission task.* từ detail; completed = chỉ xem. */
export function canTask(
  permissions: readonly string[] | null | undefined,
  permission: string,
  completed: boolean,
): boolean {
  if (completed) return permission.endsWith('.view') || permission === 'task.view';
  // Không có permission list (detail lỗi/chưa tải): chỉ xem, không
  // hiện hành động ghi mà API sẽ từ chối.
  if (!permissions || permissions.length === 0) {
    return permission.endsWith('.view') || permission === 'task.view';
  }
  return permissions.includes(permission);
}

/** Deep-link #/tasks/<filter>/<taskId> (không đụng Workspace App hash). */
export function taskHash(filter: TaskFilter, taskId?: string | null): string {
  return taskId
    ? `#/tasks/${filter}/${encodeURIComponent(taskId)}`
    : `#/tasks/${filter}`;
}

export function parseTaskHash(
  hash: string,
): { filter: TaskFilter; taskId: string | null } | null {
  const match = /^#\/tasks\/([^/]+)(?:\/([^/]+))?$/.exec(hash ?? '');
  if (!match || !isTaskFilter(match[1])) return null;
  try {
    return {
      filter: match[1],
      taskId: match[2] ? decodeURIComponent(match[2]) : null,
    };
  } catch {
    return null;
  }
}

/** #/tasks/... nhưng filter không hợp lệ: link việc hỏng, không
 * phải trang chủ Design — App đưa về danh sách việc mặc định. */
export function isBadTaskLink(hash: string): boolean {
  return /^#\/tasks\//.test(hash ?? '') && !parseTaskHash(hash);
}

/** Chi tiết lịch sử hiển thị: bỏ prefix kỹ thuật của bản ghi cũ
 * ("participant:officer1" -> "officer1"); loại sự kiện đã nói
 * thêm/gỡ nên không cần prefix trên UI. */
export function taskHistoryDetail(detail: unknown): string {
  if (detail == null || detail === '') return '';
  return String(detail).replace(/^(?:participant|candidate):/, '');
}

type DetailRow = Record<string, unknown>;

const strOrNull = (value: unknown): string | null =>
  value == null || value === '' ? null : String(value);
const strList = (value: unknown): string[] | undefined =>
  Array.isArray(value) ? value.map((item) => String(item)) : undefined;

/**
 * Gộp detail thật (GET /tasks/{id}) vào object task đang giữ ở
 * list/detail. Deep-link/search/audit mở task bằng placeholder
 * chỉ có id + tên tạm; header đọc detail nên đúng, còn card list
 * và grid tóm tắt đọc placeholder nên ghi sai "Chưa giao" và
 * thiếu ngày tạo/ưu tiên (regression runtime-2/ui-2/adv-1).
 * Trường nào detail không trả thì giữ nguyên giá trị hiện có.
 */
export function mergeTaskDetail(
  current: WorkTask, row: DetailRow, people: DetailRow = {},
): WorkTask {
  const has = (key: string) =>
    Object.prototype.hasOwnProperty.call(row, key);
  const merged: WorkTask = { ...current };
  if (has('name') && row.name) merged.name = String(row.name);
  if (has('description')) merged.description = strOrNull(row.description);
  if (Object.prototype.hasOwnProperty.call(people, 'assignee')) {
    merged.assignee = strOrNull(people.assignee);
  } else if (has('assignee')) {
    merged.assignee = strOrNull(row.assignee);
  }
  if (Object.prototype.hasOwnProperty.call(people, 'owner')) {
    merged.owner = strOrNull(people.owner);
  } else if (has('owner')) {
    merged.owner = strOrNull(row.owner);
  }
  if (has('createTime')) merged.createTime = strOrNull(row.createTime);
  if (has('dueDate')) merged.dueDate = strOrNull(row.dueDate);
  if (has('endTime')) merged.endTime = strOrNull(row.endTime);
  if (has('completedBy')) merged.completedBy = strOrNull(row.completedBy);
  if (has('state')) merged.state = strOrNull(row.state);
  if (has('status')) merged.status = strOrNull(row.status);
  if (has('overdue')) merged.overdue = row.overdue === true;
  if (has('rootName')) merged.rootName = strOrNull(row.rootName);
  if (has('rootKind')) merged.rootKind = strOrNull(row.rootKind);
  if (has('parentName')) merged.parentName = strOrNull(row.parentName);
  if (has('parentTaskId')) {
    merged.parentTaskId = strOrNull(row.parentTaskId);
  }
  if (has('processInstanceId')) {
    merged.processInstanceId = strOrNull(row.processInstanceId);
  }
  if (has('caseInstanceId')) {
    merged.caseInstanceId = strOrNull(row.caseInstanceId);
  }
  if (has('priority')) {
    merged.priority = typeof row.priority === 'number'
      ? row.priority : null;
  }
  if (has('formKey')) merged.formKey = strOrNull(row.formKey);
  if (has('delegationState')) {
    merged.delegationState = strOrNull(row.delegationState);
  }
  const candidateUsers = strList(people.candidateUsers)
    ?? strList(row.candidateUsers);
  if (candidateUsers) merged.candidateUsers = candidateUsers;
  const candidateGroups = strList(people.candidateGroups)
    ?? strList(row.candidateGroups);
  if (candidateGroups) merged.candidateGroups = candidateGroups;
  return merged;
}

/** Hai object task có khác nhau ở trường hiển thị nào không —
 * tránh vòng lặp setState khi detail tải lại cùng dữ liệu. */
export function taskSummaryChanged(a: WorkTask, b: WorkTask): boolean {
  const keys = [
    'name', 'description', 'assignee', 'owner', 'createTime',
    'dueDate', 'endTime', 'completedBy', 'state', 'status',
    'overdue', 'rootName', 'parentName', 'priority', 'formKey',
    'delegationState',
  ] as const;
  if (keys.some((key) => (a[key] ?? null) !== (b[key] ?? null))) {
    return true;
  }
  return a.candidateUsers.join(',') !== b.candidateUsers.join(',')
    || a.candidateGroups.join(',') !== b.candidateGroups.join(',');
}
