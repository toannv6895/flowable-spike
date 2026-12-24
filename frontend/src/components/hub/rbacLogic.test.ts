import { describe, expect, it } from 'vitest';
import {
  PERMISSION_MODULES, countPermissions, moduleState, roleNameError,
  seedEnvironment, seedRoles, simulateUser, ssoError, subdomainError,
  toggleModule, togglePermission, visibleScreenIds,
} from './rbacLogic';

describe('ma trận quyền', () => {
  it('bật Sửa/Xoá kéo theo Xem, tắt Xem xoá cả hàng', () => {
    let perms = togglePermission({}, 'work.tasks', 'edit', true);
    expect(perms['work.tasks']).toEqual(['view', 'edit']);
    perms = togglePermission(perms, 'work.tasks', 'delete', true);
    expect(perms['work.tasks']).toEqual(['view', 'edit', 'delete']);
    perms = togglePermission(perms, 'work.tasks', 'view', false);
    expect(perms['work.tasks']).toBeUndefined();
  });

  it('không sửa map gốc', () => {
    const before = { 'work.tasks': ['view' as const] };
    togglePermission(before, 'work.tasks', 'edit', true);
    expect(before['work.tasks']).toEqual(['view']);
  });

  it('trạng thái module all/some/none + bật/tắt cả module', () => {
    const hub = PERMISSION_MODULES.find((m) => m.id === 'hub')!;
    let perms = toggleModule({}, hub, 'view', true);
    expect(moduleState(perms, hub, 'view')).toBe('all');
    perms = togglePermission(perms, 'hub.audit', 'view', false);
    expect(moduleState(perms, hub, 'view')).toBe('some');
    perms = toggleModule(perms, hub, 'view', false);
    expect(moduleState(perms, hub, 'view')).toBe('none');
    expect(countPermissions(perms)).toBe(0);
  });
});

describe('mô phỏng user thấy gì', () => {
  it('hợp nhất vai trực tiếp + qua nhóm, màn ẩn đếm đúng', () => {
    const roles = seedRoles();
    const sim = simulateUser(roles, 'ha.staff', ['approvers']);
    expect(sim.roleNames).toEqual(['Nhân viên xử lý']);
    expect(sim.screens.map((s) => s.screen.id).sort())
      .toEqual(['work.cases', 'work.dashboard', 'work.tasks']);
    expect(sim.hiddenCount).toBeGreaterThan(0);
    const tasks = sim.screens.find((s) => s.screen.id === 'work.tasks');
    expect(tasks?.actions).toEqual(['view', 'edit']);
  });

  it('kiểm toán viên chỉ thấy kiểm toán/nhật ký/tổng quan', () => {
    const sim = simulateUser(seedRoles(), 'tuan.audit', []);
    expect(sim.screens.map((s) => s.screen.id).sort())
      .toEqual(['hub.audit', 'hub.logs', 'work.dashboard']);
  });

  it('user không vai nào: không thấy màn nào', () => {
    const sim = simulateUser(seedRoles(), 'nobody', []);
    expect(sim.screens).toEqual([]);
    expect(sim.roleNames).toEqual([]);
  });

  it('vai hệ thống thấy mọi màn', () => {
    const admin = seedRoles()[0];
    expect(visibleScreenIds(admin.permissions).length)
      .toBe(simulateUser(seedRoles(), 'olivia', []).screens.length);
  });
});

describe('tên vai', () => {
  it('rỗng/trùng (không phân biệt hoa thường) bị chặn', () => {
    const roles = seedRoles();
    expect(roleNameError('  ', roles)).toBe('empty');
    expect(roleNameError('kiểm toán viên', roles)).toBe('taken');
    expect(roleNameError('Kiểm toán viên', roles, 'role-auditor'))
      .toBeNull();
    expect(roleNameError('Vai mới', roles)).toBeNull();
  });
});

describe('subdomain + SSO', () => {
  it('subdomain hợp lệ/không hợp lệ/dành riêng', () => {
    expect(subdomainError('cong-ty-abc')).toBeNull();
    expect(subdomainError('')).toBe('empty');
    expect(subdomainError('ab')).toBe('invalid');
    expect(subdomainError('-abc')).toBe('invalid');
    expect(subdomainError('a--b')).toBe('invalid');
    expect(subdomainError('có-dấu')).toBe('invalid');
    expect(subdomainError('admin')).toBe('reserved');
    expect(subdomainError('API')).toBe('reserved');
  });

  it('SSO tắt luôn hợp lệ; OIDC thiếu secret ref là lỗi', () => {
    const env = seedEnvironment();
    expect(ssoError(env)).toBe(false);
    expect(ssoError({ ...env, sso: { mode: 'off' } })).toBe(false);
    expect(ssoError({
      ...env,
      sso: { ...env.sso, clientSecretRef: 'plain-text' },
    })).toBe(true);
    expect(ssoError({
      ...env, sso: { ...env.sso, issuerUri: 'http://x.vn' },
    })).toBe(true);
    expect(ssoError({
      ...env,
      sso: { mode: 'saml', issuerUri: 'https://idp.example.com/meta' },
    })).toBe(false);
  });
});
