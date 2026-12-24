import { describe, expect, it } from 'vitest';
import {
  PERMISSION_MODULES, countPermissions, moduleState, roleNameError,
  ALL_SCREENS, HubEnvironment, HubRole, PermAction, simulateUser, ssoError,
  subdomainError,
  toggleModule, togglePermission, visibleScreenIds,
} from './rbacLogic';

// Fixture test tại chỗ (không phải dữ liệu mẫu của UI).
function fixtureRoles(): HubRole[] {
  const all = Object.fromEntries(ALL_SCREENS.map(
    (screen) => [screen.id, ['view', 'edit', 'delete'] as PermAction[]]));
  return [
    { id: 'role-admin', name: 'Quản trị viên', system: true,
      version: 1, permissions: all, userIds: ['admin.user'],
      groupIds: ['admin'] },
    { id: 'role-auditor', name: 'Kiểm toán viên', version: 1,
      permissions: { 'hub.audit': ['view'], 'hub.logs': ['view'],
        'work.dashboard': ['view'] },
      userIds: ['tuan.audit'], groupIds: [] },
    { id: 'role-staff', name: 'Nhân viên xử lý', version: 1,
      permissions: { 'work.tasks': ['view', 'edit'],
        'work.cases': ['view', 'edit'],
        'work.dashboard': ['view'] },
      userIds: [], groupIds: ['approvers'] },
  ];
}
function fixtureEnvironment(): HubEnvironment {
  return { subdomain: 'cong-ty-abc', domain: 'example.com',
    version: 1, sso: { mode: 'oidc',
      issuerUri: 'https://login.example.com/realms/cong-ty-abc',
      clientId: 'orchestrate-web',
      clientSecretRef: 'secret://sso/client-secret',
      scopes: 'openid profile email' } };
}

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
    const roles = fixtureRoles();
    const sim = simulateUser(roles, 'ha.staff', ['approvers']);
    expect(sim.roleNames).toEqual(['Nhân viên xử lý']);
    expect(sim.screens.map((s) => s.screen.id).sort())
      .toEqual(['work.cases', 'work.dashboard', 'work.tasks']);
    expect(sim.hiddenCount).toBeGreaterThan(0);
    const tasks = sim.screens.find((s) => s.screen.id === 'work.tasks');
    expect(tasks?.actions).toEqual(['view', 'edit']);
  });

  it('kiểm toán viên chỉ thấy kiểm toán/nhật ký/tổng quan', () => {
    const sim = simulateUser(fixtureRoles(), 'tuan.audit', []);
    expect(sim.screens.map((s) => s.screen.id).sort())
      .toEqual(['hub.audit', 'hub.logs', 'work.dashboard']);
  });

  it('user không vai nào: không thấy màn nào', () => {
    const sim = simulateUser(fixtureRoles(), 'nobody', []);
    expect(sim.screens).toEqual([]);
    expect(sim.roleNames).toEqual([]);
  });

  it('vai hệ thống thấy mọi màn', () => {
    const admin = fixtureRoles()[0];
    expect(visibleScreenIds(admin.permissions).length)
      .toBe(simulateUser(fixtureRoles(), 'admin.user', []).screens.length);
  });
});

describe('tên vai', () => {
  it('rỗng/trùng (không phân biệt hoa thường) bị chặn', () => {
    const roles = fixtureRoles();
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
    const env = fixtureEnvironment();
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
