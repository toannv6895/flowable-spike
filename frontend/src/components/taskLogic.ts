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

export function isCompletedTask(task: Pick<WorkTask, 'state' | 'endTime'>): boolean {
  return task.state === 'completed' || Boolean(task.endTime);
}

export function isUnassignedTask(task: Pick<WorkTask, 'assignee' | 'state' | 'endTime'>): boolean {
  return !isCompletedTask(task) && !task.assignee;
}

/** Badge card [observed-demo UI]: Overdue / Completed / Open. */
export function taskBadge(
  task: Pick<WorkTask, 'state' | 'endTime' | 'dueDate' | 'overdue'>,
  now: Date = new Date(),
): 'Overdue' | 'Completed' | 'Open' {
  if (isCompletedTask(task)) return 'Completed';
  const overdue = task.overdue
    ?? (task.dueDate ? new Date(task.dueDate).getTime() < now.getTime() : false);
  return overdue ? 'Overdue' : 'Open';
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
  if (!permissions || permissions.length === 0) return true;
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
