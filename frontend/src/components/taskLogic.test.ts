import { describe, expect, it } from 'vitest';
import { setLocale } from '../i18n';
import type { WorkTask } from '../formspike/normalize';
import {
  TASK_FILTERS, assigneeDisplayLabel, canCreateFromTaskEmpty, canTask,
  emptyTaskHint,
  isUnassignedTask, nextInvolvedTask,
  isBadTaskLink, parseTaskHash, personLabel, priorityLabel, taskBadge,
  taskBadgeLabel, taskHash,
  taskHistoryLabel,
} from './taskLogic';
import {
  workInstancesUrl, workTasksFilterUrl, workUnifiedInstancesUrl,
} from '../formspike/constants';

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
    expect(taskBadge(task({ state: 'abandoned',
      endTime: '2026-12-19T00:00:00Z' }), now)).toBe('Abandoned');
  });

  it('priority shows a business label, never the raw 0-100 number', () => {
    setLocale('vi');
    expect(priorityLabel(50)).toBe('Trung bình');
    expect(priorityLabel(90)).toBe('Cao');
    expect(priorityLabel(10)).toBe('Thấp');
    expect(taskBadgeLabel('Abandoned')).toBe('Đã hủy bỏ');
  });

  it('unassigned only for open tasks', () => {
    expect(isUnassignedTask(task({ assignee: null }))).toBe(true);
    expect(isUnassignedTask(task({ assignee: 'olivia' }))).toBe(false);
    expect(isUnassignedTask(task({ assignee: null, state: 'completed' })))
      .toBe(false);
    // Outsider redaction: assignee null nhưng status assigned.
    expect(isUnassignedTask(task({ assignee: null, status: 'assigned' })))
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
    // Wave-1: no permission list = view-only, never write.
    expect(canTask([], 'task.comment.create', false)).toBe(false);
    expect(canTask([], 'task.comment.view', false)).toBe(true);
    expect(canTask(['task.comment.create'], 'task.comment.create', false))
      .toBe(true);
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
    expect(isBadTaskLink('#/tasks/banana/does-not-exist')).toBe(true);
    expect(isBadTaskLink('#/tasks/open')).toBe(false);
    expect(isBadTaskLink('#/loanApp/loanPage')).toBe(false);
  });
});

describe('wave-1 work/tasks labels + server search urls', () => {
  it('badge/history labels follow locale, no raw codes', () => {
    setLocale('vi');
    expect(taskBadgeLabel('Overdue')).toBe('Quá hạn');
    expect(taskBadgeLabel('Open')).toBe('Mở');
    expect(taskHistoryLabel('USER_TASK_CREATED')).toBe('Đã tạo');
    expect(taskHistoryLabel('USER_TASK_ASSIGNEE_CHANGED'))
      .toBe('Đổi người xử lý');
    setLocale('en');
    try {
      expect(taskBadgeLabel('Overdue')).toBe('Overdue');
      expect(taskHistoryLabel('USER_TASK_COMPLETED')).toBe('Completed');
    } finally {
      setLocale('vi');
    }
  });

  it('search q goes to the server for tasks and instances', () => {
    expect(workTasksFilterUrl('open', 0, 20, 'việc của tôi'))
      .toContain('q=vi%E1%BB%87c%20c%E1%BB%A7a%20t%C3%B4i');
    expect(workTasksFilterUrl('open', 0, 20)).not.toContain('q=');
    expect(workInstancesUrl('case', 0, 2, 'loan'))
      .toBe('/api/work/case-instances?start=0&size=2&q=loan');
    expect(workInstancesUrl('process', 20, 20))
      .toBe('/api/work/process-instances?start=20&size=20');
    // Sort/SLA go to the server too (global, not page-local).
    expect(workTasksFilterUrl('mine', 0, 20, '', 'name', 'breached'))
      .toBe('/api/work/tasks?filter=mine&start=0&size=20'
        + '&sort=name&sla=breached');
    expect(workUnifiedInstancesUrl(20, 20, 'loan', 'oldest', 'none', 'mine'))
      .toBe('/api/work/instances?start=20&size=20&q=loan'
        + '&sort=oldest&sla=none&filter=mine');
  });
});

describe('wave-1 round-2 empty state theo filter', () => {
  it('mỗi filter một text riêng, không mượn text Cho tôi', () => {
    setLocale('vi');
    expect(emptyTaskHint('mine'))
      .toBe('Việc được giao cho bạn sẽ hiện ở đây.');
    expect(emptyTaskHint('unassigned'))
      .toBe('Chưa có việc nào đang chờ nhận.');
    expect(emptyTaskHint('completed'))
      .toBe('Chưa có việc đã hoàn thành.');
    expect(emptyTaskHint('unassigned'))
      .not.toContain('giao cho bạn');
  });

  it('Tạo mới chỉ ở filter tạo ra được mục thuộc filter đó', () => {
    expect(canCreateFromTaskEmpty('unassigned')).toBe(false);
    expect(canCreateFromTaskEmpty('completed')).toBe(false);
    expect(canCreateFromTaskEmpty('mine')).toBe(true);
    expect(canCreateFromTaskEmpty('open')).toBe(true);
    expect(canCreateFromTaskEmpty('all')).toBe(true);
  });
});

describe('wave-1 dev round2 regressions', () => {
  it('history phân biệt thêm/gỡ người, bỏ prefix kỹ thuật', async () => {
    const { taskHistoryDetail } = await import('./taskLogic');
    setLocale('vi');
    expect(taskHistoryLabel('USER_TASK_IDENTITY_LINK_ADDED'))
      .toBe('Thêm người tham gia');
    expect(taskHistoryLabel('USER_TASK_IDENTITY_LINK_REMOVED'))
      .toBe('Gỡ người tham gia');
    expect(taskHistoryDetail('participant:officer1')).toBe('officer1');
    expect(taskHistoryDetail('candidate:officer1')).toBe('officer1');
    expect(taskHistoryDetail('officer1')).toBe('officer1');
    expect(taskHistoryDetail(null)).toBe('');
  });

  it('merge detail vào placeholder deep-link: assignee/trường đủ', async () => {
    const { mergeTaskDetail, taskSummaryChanged } =
      await import('./taskLogic');
    const placeholder = task({ taskId: 't9', name: 'Việc' });
    const merged = mergeTaskDetail(placeholder, {
      name: 'army-work-tasks-dev2 adhoc', assignee: 'olivia',
      createTime: '2026-12-20T01:00:00Z', priority: 50,
      dueDate: null, formKey: null, state: 'open',
    }, { assignee: 'olivia', owner: 'olivia',
      candidateUsers: [], candidateGroups: [] });
    expect(merged.assignee).toBe('olivia');
    expect(merged.name).toContain('adhoc');
    expect(merged.createTime).toBe('2026-12-20T01:00:00Z');
    expect(merged.priority).toBe(50);
    expect(taskSummaryChanged(placeholder, merged)).toBe(true);
    expect(taskSummaryChanged(merged, { ...merged })).toBe(false);
    // Detail không trả trường nào thì giữ nguyên giá trị cũ.
    const kept = mergeTaskDetail(merged, {}, {});
    expect(kept.assignee).toBe('olivia');
    expect(taskSummaryChanged(merged, kept)).toBe(false);
  });
  it('personLabel: nhãn danh bạ thắng, id thô viết hoa (ui-6)', () => {
    expect(personLabel('olivia', [{ value: 'olivia', label: 'Olivia N.' }]))
      .toBe('Olivia N.');
    expect(personLabel('olivia')).toBe('Olivia');
    expect(personLabel('loan.officer1')).toBe('Loan Officer1');
    expect(personLabel(null)).toBe('Chưa giao');
  });

  it('empty Completed/Chưa giao không mời Tạo mới (ui-1)', () => {
    expect(canCreateFromTaskEmpty('completed')).toBe(false);
    expect(canCreateFromTaskEmpty('unassigned')).toBe(false);
    expect(canCreateFromTaskEmpty('mine')).toBe(true);
    expect(emptyTaskHint('completed'))
      .toBe('Chưa có việc đã hoàn thành.');
  });
});

describe('wave1 dev round1 vote7', () => {
  it('runtime-1: assignee bị che là Đã giao, không phải Chưa giao', () => {
    setLocale('vi');
    expect(assigneeDisplayLabel({ assignee: null, status: 'assigned' }))
      .toBe('Đã giao');
    expect(assigneeDisplayLabel({ assignee: null, status: 'unassigned' }))
      .toBe('Chưa giao');
    expect(assigneeDisplayLabel({ assignee: 'olivia', status: 'assigned' }))
      .toBe('Olivia');
    setLocale('en');
    expect(assigneeDisplayLabel({ assignee: null, status: 'assigned' }))
      .toBe('Assigned');
    setLocale('vi');
  });
});
