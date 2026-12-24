import { describe, expect, it } from 'vitest';
import {
  activityLabel, bulkToastKind, canAccessHub, formatBytes, groupLabel,
  hasHubPermission,
  instanceActions, instanceSubtitle, isHubReadOnly,
  instanceTitle, jobActions, jobTitle, pageCount,
  parseVariableInput, statusColor, statusLabel, variableText,
  variableTypeOf,
} from './logic';

describe('hub logic', () => {
  it('canAccessHub chỉ access-hub/admin', () => {
    expect(canAccessHub('access-forms,approvers')).toBe(false);
    expect(canAccessHub('access-forms,access-hub')).toBe(true);
    expect(canAccessHub('admin')).toBe(true);
    expect(canAccessHub('')).toBe(false);
    expect(canAccessHub(' access-hub , approvers ')).toBe(true);
    expect(canAccessHub('access-hub-readonly')).toBe(true);
    expect(isHubReadOnly('access-hub-readonly')).toBe(true);
    expect(isHubReadOnly('access-hub-readonly,access-hub')).toBe(false);
  });

  it('permission mịn hub:area:type:action (adv-11)', () => {
    const hk = 'hub:instance:housekeeping:execute';
    expect(canAccessHub(hk)).toBe(true);
    expect(hasHubPermission(hk, hk)).toBe(true);
    // Action kéo theo read cùng area/type, không mở area khác.
    expect(hasHubPermission(hk, 'hub:instance:housekeeping:read'))
      .toBe(true);
    expect(hasHubPermission(hk, 'hub:instance:work:terminate'))
      .toBe(false);
    expect(hasHubPermission(hk, 'hub:job:execute')).toBe(false);
    // Wildcard một cấp + hub:*.
    expect(hasHubPermission('hub:job:*', 'hub:job:delete')).toBe(true);
    expect(hasHubPermission('hub:*', 'hub:content:delete')).toBe(true);
    // Reader chỉ read, operator mọi action.
    expect(hasHubPermission('access-hub-readonly',
      'hub:instance:work:read')).toBe(true);
    expect(hasHubPermission('access-hub-readonly', hk)).toBe(false);
    expect(hasHubPermission('access-hub', hk)).toBe(true);
    expect(statusLabel('STOPPED')).toBe('Đã dừng');
    expect(groupLabel(hk)).toBe('Hub · instance · housekeeping · execute');
  });

  it('instanceActions: case không suspend, process theo trạng thái', () => {
    expect(instanceActions('case', 'running'))
      .toEqual(['terminate', 'delete']);
    expect(instanceActions('process', 'running'))
      .toEqual(['suspend', 'terminate', 'delete']);
    expect(instanceActions('process', 'suspended'))
      .toEqual(['activate', 'terminate', 'delete']);
    expect(instanceActions('task', 'assigned'))
      .toEqual(['terminate', 'delete']);
    expect(instanceActions('process', 'completed')).toEqual(['delete']);
    expect(instanceActions('task', 'terminated')).toEqual(['delete']);
    expect(instanceActions('process', 'deleted')).toEqual([]);
    expect(instanceActions('case', 'completed')).toEqual(['delete']);
  });

  it('jobActions theo kind', () => {
    expect(jobActions('deadletter')).toEqual(['retry', 'execute', 'delete']);
    expect(jobActions('timer')).toEqual(['execute', 'reschedule', 'delete']);
    expect(jobActions('executable')).toEqual(['execute', 'delete']);
    expect(jobActions('history')).toEqual(['execute', 'delete']);
  });

  it('tiêu đề không rơi xuống UUID thô', () => {
    expect(instanceTitle({ type: 'case', definitionKey: 'loanCase' }))
      .toBe('loanCase');
    expect(instanceTitle({ type: 'process' })).toBe('Quy trình');
    expect(instanceSubtitle({
      type: 'case', definitionKey: 'loanCase', definitionVersion: 3,
      businessKey: 'BK-1',
    })).toBe('Hồ sơ · loanCase v3 · BK-1');
    // Tên định nghĩa người dùng thắng key kỹ thuật (score9 round3).
    expect(instanceSubtitle({
      type: 'case', definitionKey: 'loanApplication',
      definitionName: 'Hồ sơ vay', businessKey: 'LN-1',
    })).toBe('Hồ sơ · Hồ sơ vay · LN-1');
    // Tên phiên trùng tên định nghĩa: dòng phụ không lặp (ui9c).
    expect(instanceSubtitle({
      type: 'task', name: 'Phê duyệt hồ sơ',
      definitionName: 'Phê duyệt hồ sơ', assignee: 'olivia',
    })).toBe('Việc · olivia');
    expect(jobTitle({ handlerType: 'timer-start-event' }))
      .toBe('timer-start-event');
    expect(jobTitle({})).toBe('Job');
  });

  it('nhãn/màu/format phụ', () => {
    expect(statusLabel('running')).toBe('Đang chạy');
    expect(statusLabel(null)).toBe('—');
    expect(statusColor('terminated')).toBe('red');
    // DC-4: đang chạy/đã giao là teal primary, không blue.
    expect(statusColor('running')).toBe('#0e7490');
    expect(statusColor('assigned')).toBe('#0e7490');
    expect(formatBytes(512)).toBe('512 B');
    expect(formatBytes(2048)).toBe('2.0 KB');
    expect(pageCount(41, 20)).toBe(3);
    expect(pageCount(0, 20)).toBe(1);
    expect(variableText(true)).toBe('true');
    expect(variableText(null)).toBe('—');
  });

  it('status COMPLETED/FAILED và group access-* có nhãn VI', () => {
    expect(statusLabel('COMPLETED')).toBe('Đã xong');
    expect(statusLabel('FAILED')).toBe('Lỗi');
    expect(groupLabel('access-hub')).toBe('Hub');
    expect(groupLabel('access-slas')).toBe('SLA');
    expect(groupLabel('access-events')).toBe('Sự kiện');
    expect(groupLabel('access-channels')).toBe('Kênh');
    expect(groupLabel('access-modeling-write'))
      .toBe('Mô hình (ghi)');
    expect(groupLabel('access-unknown-thing')).toBe('Nhóm');
    expect(groupLabel('approvers')).toBe('approvers');
  });

  it('sửa biến giữ kiểu, số lạ báo lỗi (runtime-6/adv-8)', () => {
    expect(parseVariableInput('0123', 'text'))
      .toEqual({ ok: true, value: '0123' });
    expect(parseVariableInput('true', 'text'))
      .toEqual({ ok: true, value: 'true' });
    expect(parseVariableInput('42', 'number'))
      .toEqual({ ok: true, value: 42 });
    expect(parseVariableInput('1e999', 'number').ok).toBe(false);
    expect(parseVariableInput('', 'number').ok).toBe(false);
    expect(variableTypeOf('0123')).toBe('text');
    expect(variableTypeOf(7)).toBe('number');
  });

  it('bulk toast + activity label (adv-10/ui-7)', () => {
    expect(bulkToastKind(0, 1)).toBe('error');
    expect(bulkToastKind(1, 1)).toBe('warning');
    expect(bulkToastKind(2, 0)).toBe('success');
    expect(activityLabel('planItemReview')).not.toContain('planItem');
    expect(statusLabel('active')).toBe('Đang chạy');
    expect(groupLabel('access-forms')).toBe('Biểu mẫu');
  });
});

describe('wave1 r2: masking biến nhạy cảm mở rộng', () => {
  it('privateKey/pwd/sessionId/cookie/authHeader đều secret', async () => {
    const { isSecretVariableName } = await import('./logic');
    for (const name of ['privateKey', 'pwd', 'sessionId', 'cookie',
      'authHeader', 'password', 'apiToken', 'clientSecret']) {
      expect(isSecretVariableName(name), name).toBe(true);
    }
    expect(isSecretVariableName('amount')).toBe(false);
    expect(isSecretVariableName('customerName')).toBe(false);
  });
});

describe('wave1b hub-audit dev round 1', () => {
  it('audit-read chỉ thấy section Kiểm toán (adv-5)', async () => {
    const { visibleHubSections } = await import('./logic');
    expect(visibleHubSections('hub:permission:audit:read,access-forms'))
      .toEqual(['audit']);
    expect(visibleHubSections('access-hub')).toHaveLength(15);
    expect(visibleHubSections('access-hub-readonly')).toHaveLength(13);
    expect(visibleHubSections('access-hub-readonly'))
      .not.toContain('security');
    expect(visibleHubSections('access-hub-readonly'))
      .not.toContain('environment');
    // Fine-grained vai trò/môi trường chỉ mở đúng section của mình.
    expect(visibleHubSections('hub:role:read')).toEqual(['security']);
    expect(visibleHubSections('hub:environment:write'))
      .toEqual(['environment']);
    expect(visibleHubSections('hub:job:read')).toEqual(['jobs']);
  });
  it('deep-link hash Hub (adv-4)', async () => {
    const { hubHash, parseHubHash } = await import('./logic');
    expect(hubHash('audit')).toBe('#/hub/audit');
    expect(parseHubHash('#/hub/housekeeping')).toBe('housekeeping');
    expect(parseHubHash('#/hub/bogus')).toBeNull();
    expect(parseHubHash('#/tasks/open')).toBeNull();
  });
  it('empty Jobs phân biệt filter vs đã xử lý hết (ui-5)', async () => {
    const { jobsEmptyTextKey } = await import('./logic');
    expect(jobsEmptyTextKey(true, 0)).toBe('hub.emptyJobsFiltered');
    expect(jobsEmptyTextKey(false, 0)).toBe('hub.emptyJobsDone');
    expect(jobsEmptyTextKey(false, undefined)).toBe('hub.emptyJobs');
  });
});

describe('wave1b hub-audit dev round 2 routing (adv-1/ui-2/ui-6/adv-8)', () => {
  it('bare/bogus/unreadable Hub hash resolve inside Hub', async () => {
    const { isHubHash, resolveHubHash, visibleHubSections } =
      await import('./logic');
    const admin = visibleHubSections('access-hub');
    const auditOnly =
      visibleHubSections('hub:permission:audit:read');
    expect(isHubHash('#/hub')).toBe(true);
    expect(isHubHash('#/hub/bogus-xyz')).toBe(true);
    expect(isHubHash('#/tasks/open')).toBe(false);
    // Admin bare -> default section, hash corrected, not bad link.
    expect(resolveHubHash('#/hub', admin)).toEqual({
      section: 'instances', hash: '#/hub/instances', badLink: false,
    });
    // Audit-only bare + unreadable section -> Kiểm toán, hash khớp.
    expect(resolveHubHash('#/hub', auditOnly)).toEqual({
      section: 'audit', hash: '#/hub/audit', badLink: false,
    });
    expect(resolveHubHash('#/hub/instances', auditOnly)).toEqual({
      section: 'audit', hash: '#/hub/audit', badLink: false,
    });
    // Bogus section -> broken link, still lands in Hub.
    expect(resolveHubHash('#/hub/bogus-xyz', admin)).toEqual({
      section: 'instances', hash: '#/hub/instances', badLink: true,
    });
    expect(resolveHubHash('#/hub/audit', admin)).toEqual({
      section: 'audit', hash: '#/hub/audit', badLink: false,
    });
    expect(resolveHubHash('#/tasks/open', admin)).toBeNull();
  });
  it('Instances filter có Tất cả đứng đầu (ui-9)', async () => {
    const { INSTANCE_TYPE_FILTERS } = await import('./logic');
    expect(INSTANCE_TYPE_FILTERS.map((o) => o.value))
      .toEqual(['all', 'case', 'process', 'task']);
    expect(INSTANCE_TYPE_FILTERS[0].label).toBe('Tất cả');
  });
});


describe('lát 2 RBAC: cấp đọc/quản trị vai trò', () => {
  it('identity:role:view chỉ thấy Bảo mật, không ghi được', async () => {
    const { canAccessHub, canSeeSecurityPanel, canWriteSecurityPanel,
      visibleHubSections, resolveHubHash } = await import('./logic');
    expect(canAccessHub('identity:role:view')).toBe(true);
    expect(visibleHubSections('identity:role:view'))
      .toEqual(['security']);
    expect(canSeeSecurityPanel('identity:role:view', 'roles'))
      .toBe(true);
    expect(canWriteSecurityPanel('identity:role:view', 'roles'))
      .toBe(false);
    expect(canSeeSecurityPanel('identity:role:view', 'secret'))
      .toBe(false);
    // Route không có quyền xem bị chuyển về section đọc được.
    expect(resolveHubHash('#/hub/jobs',
      visibleHubSections('identity:role:view'))).toEqual({
      section: 'security', hash: '#/hub/security', badLink: false,
    });
  });
  it('identity:role:admin ghi được vai trò', async () => {
    const { canWriteSecurityPanel } = await import('./logic');
    expect(canWriteSecurityPanel('identity:role:admin', 'roles'))
      .toBe(true);
  });
});
