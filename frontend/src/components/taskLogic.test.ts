import { describe, expect, it } from 'vitest';
import { setLocale } from '../i18n';
import type { WorkTask } from '../formspike/normalize';
import {
  TASK_FILTERS, canTask, isUnassignedTask, nextInvolvedTask,
  parseTaskHash, taskBadge, taskHash,
} from './taskLogic';

const task = (partial: Partial<WorkTask>): WorkTask => ({
  taskId: 't1', name: 'Task', candidateUsers: [], candidateGroups: [],
  ...partial,
});

describe('taskLogic T1-T10', () => {
  it('filters are the demo five, no Created by me', () => {
    expect(TASK_FILTERS.map((f) => f.label)).toEqual([
      'Cho tôi', 'Chưa giao', 'Mở', 'Đã hoàn thành', 'Tất cả',
    ]);
    setLocale('en');
    try {
      expect(TASK_FILTERS.map((f) => f.label)).toEqual([
        'For me', 'Unassigned', 'Open', 'Completed', 'All',
      ]);
    } finally {
      setLocale('vi');
    }
  });

  it('badge overdue/completed/open', () => {
    const now = new Date('2026-12-19T00:00:00Z');
    expect(taskBadge(task({ dueDate: '2026-12-18T00:00:00Z' }), now))
      .toBe('Overdue');
    expect(taskBadge(task({ state: 'completed' }), now)).toBe('Completed');
    expect(taskBadge(task({ dueDate: '2026-12-20T00:00:00Z' }), now))
      .toBe('Open');
    expect(taskBadge(task({}), now)).toBe('Open');
  });

  it('unassigned only for open tasks', () => {
    expect(isUnassignedTask(task({ assignee: null }))).toBe(true);
    expect(isUnassignedTask(task({ assignee: 'olivia' }))).toBe(false);
    expect(isUnassignedTask(task({ assignee: null, state: 'completed' })))
      .toBe(false);
  });

  it('next involved stays in the same scope', () => {
    const done = task({ taskId: 'a', processInstanceId: 'p1' });
    const tasks = [
      task({ taskId: 'x', processInstanceId: 'p2' }),
      task({ taskId: 'b', processInstanceId: 'p1' }),
      task({ taskId: 'c', caseInstanceId: 'case1' }),
    ];
    expect(nextInvolvedTask(tasks, done)?.taskId).toBe('b');
    expect(nextInvolvedTask(tasks, task({ taskId: 'z' }))).toBeUndefined();
  });

  it('permissions: completed is view-only', () => {
    expect(canTask([], 'task.comment.create', false)).toBe(true);
    expect(canTask(['task.view'], 'task.comment.create', false)).toBe(false);
    expect(canTask([], 'task.comment.view', true)).toBe(true);
    expect(canTask([], 'task.comment.create', true)).toBe(false);
  });

  it('deep-link hash round-trips and rejects other hashes', () => {
    expect(parseTaskHash(taskHash('completed', 'id 1')))
      .toEqual({ filter: 'completed', taskId: 'id 1' });
    expect(parseTaskHash('#/tasks/mine'))
      .toEqual({ filter: 'mine', taskId: null });
    expect(parseTaskHash('#/loanApp/loanPage')).toBeNull();
    expect(parseTaskHash('#/tasks/createdByMe')).toBeNull();
  });
});
