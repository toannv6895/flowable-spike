import { describe, expect, it } from 'vitest';
import {
  HubEnvironment, approvalState, cycleGrant, diffVersions,
  grantEffect, groupCatalog, menuVisibility, nonMatrixGrants,
  isSensitivePermission, permLabel, permissionLabel, removeGrant,
  roleNameError,
  slugRoleKey, ssoError, subdomainError,
} from './rbacLogic';

function fixtureEnvironment(): HubEnvironment {
  return { subdomain: 'cong-ty-abc', domain: 'example.com',
    version: 1, sso: { mode: 'oidc',
      issuerUri: 'https://login.example.com/realms/cong-ty-abc',
      clientId: 'orchestrate-web',
      clientSecretRef: 'secret://sso/client-secret',
      scopes: 'openid profile email' } };
}

describe('tên vai', () => {
  it('rỗng/trùng (không phân biệt hoa thường) bị chặn', () => {
    const roles = [{ id: 'role-auditor', name: 'Kiểm toán viên',
      version: 1, userIds: [], groupIds: [] }];
    expect(roleNameError('  ', roles)).toBe('empty');
    expect(roleNameError('kiểm toán viên', roles)).toBe('taken');
    expect(roleNameError('Kiểm toán viên', roles, 'role-auditor'))
      .toBeNull();
    expect(roleNameError('Vai mới', roles)).toBeNull();
  });
  it('slug trùng khi khác dấu câu (QA D-09)', () => {
    expect(slugRoleKey('Kiểm toán!')).toBe(slugRoleKey('Kiểm toán'));
    expect(slugRoleKey('Quản trị vai trò')).toBe('quan-tri-vai-tro');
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


describe('lát 2: ma trận catalog thật', () => {
  it('ô ma trận chu trình không → cho phép → chặn → không', () => {
    let grants = cycleGrant([], 'work:case:view');
    expect(grantEffect(grants, 'work:case:view')).toBe('allow');
    grants = cycleGrant(grants, 'work:case:view');
    expect(grantEffect(grants, 'work:case:view')).toBe('deny');
    grants = cycleGrant(grants, 'work:case:view');
    expect(grants).toEqual([]);
    expect(grantEffect(grants, 'work:case:view')).toBe('none');
  });
  it('grant scope hẹp giữ nguyên khi đổi ô tenant', () => {
    const scoped = [{ permission: 'work:case:view', effect: 'deny',
      scope: { type: 'workspace', key: 'ws-1' } }];
    const next = cycleGrant(scoped, 'work:case:view');
    expect(next).toContainEqual(scoped[0]);
    expect(grantEffect(next, 'work:case:view')).toBe('allow');
  });
  it('gom catalog theo module/resource/action', () => {
    const groups = groupCatalog([
      { key: 'work:case:view' }, { key: 'work:case:update' },
      { key: 'work:task:view' }, { key: 'hub:job:read' },
    ]);
    expect(groups.map((g) => g.module)).toEqual(['hub', 'work']);
    const work = groups[1];
    expect(work.actions).toEqual(['view', 'update']);
    expect(work.resources.map((r) => r.resource))
      .toEqual(['case', 'task']);
  });
});

describe('lát 2: lịch sử diff + duyệt hai người/step-up', () => {
  const tenant = { type: 'tenant', key: '' };
  const version = (version: number, grants: never[]) => ({
    version, status: 'published',
    definition: { displayName: 'Vai', description: '', grants },
  });
  it('diff thêm/bỏ grant giữa hai version', () => {
    const before = version(1, [
      { permission: 'work:case:view', effect: 'allow', scope: tenant },
    ] as never[]);
    const after = version(2, [
      { permission: 'work:case:update', effect: 'allow', scope: tenant },
    ] as never[]);
    const diff = diffVersions(before, after);
    expect(diff.added.map((g) => g.permission))
      .toEqual(['work:case:update']);
    expect(diff.removed.map((g) => g.permission))
      .toEqual(['work:case:view']);
  });
  it('thêm quyền nhạy cảm cần duyệt hai người + step-up', () => {
    const state = approvalState([
      { permission: 'identity:role:admin', effect: 'allow',
        scope: tenant },
      { permission: 'work:case:view', effect: 'allow', scope: tenant },
    ], [
      { permission: 'work:case:view', effect: 'allow', scope: tenant },
    ]);
    expect(state.sensitiveAdded).toEqual(['identity:role:admin']);
    expect(state.requiresTwoPerson).toBe(true);
    expect(state.requiresStepUp).toBe(true);
    // Backend lát 2: draft chạm quyền nhạy cảm luôn cần duyệt
    // hai người, kể cả đã có từ bản published; phần thêm mới rỗng.
    const again = approvalState([
      { permission: 'identity:role:admin', effect: 'allow',
        scope: tenant },
    ], [
      { permission: 'identity:role:admin', effect: 'allow',
        scope: tenant },
    ]);
    expect(again.sensitiveAdded).toEqual([]);
    expect(again.requiresTwoPerson).toBe(true);
    // Cờ sensitive từ catalog thật thắng quy tắc dự phòng.
    expect(approvalState([
      { permission: 'hub:job:read', effect: 'allow', scope: tenant },
    ], [], new Set(['hub:job:read'])).requiresTwoPerson).toBe(true);
    expect(approvalState([
      { permission: 'hub:job:delete', effect: 'allow',
        scope: tenant },
    ], [], new Set()).requiresTwoPerson).toBe(false);
  });
  it('menu ẩn theo quyền Xem hiệu lực', () => {
    const menus = menuVisibility(['audit:log:view', 'hub:log:read']);
    expect(menus.visible.map((s) => s.section))
      .toEqual(['audit', 'logs']);
    expect(menus.hidden.map((s) => s.section)).toContain('security');
    // role:admin chỉ mở Bảo mật, không mở mọi section Hub.
    expect(menuVisibility(['identity:role:admin'])
      .visible.map((s) => s.section)).toEqual(['security']);
  });
});


describe('QA D-03: deny/scope/wildcard không mất khi sửa ma trận', () => {
  const tenant = { type: 'tenant', key: '' };
  it('wildcard hiển thị hiệu lực, ô ghi đè không xoá wildcard', () => {
    const grants = [{ permission: 'work:*:view', effect: 'allow',
      scope: tenant }];
    expect(grantEffect(grants, 'work:case:view')).toBe('allow');
    const overridden = cycleGrant(grants, 'work:case:view');
    expect(overridden).toContainEqual(grants[0]);
    expect(grantEffect(overridden, 'work:case:view')).toBe('deny');
    expect(grantEffect(overridden, 'work:task:view')).toBe('allow');
    const restored = cycleGrant(overridden, 'work:case:view');
    expect(restored).toEqual(grants);
  });
  it('grant scope hẹp + deny ngoài catalog hiện riêng, gỡ chủ động', () => {
    const grants = [
      { permission: 'work:case:view', effect: 'allow', scope: tenant },
      { permission: 'work:case:delete', effect: 'deny',
        scope: { type: 'workspace', key: 'ws-1' } },
      { permission: 'hub:*:read', effect: 'deny', scope: tenant },
    ];
    const extra = nonMatrixGrants(grants,
      new Set(['work:case:view', 'work:case:delete']));
    expect(extra).toEqual([grants[1], grants[2]]);
    expect(removeGrant(grants, grants[2]))
      .toEqual([grants[0], grants[1]]);
  });
});

describe('ui9b hub: wildcard nhạy cảm + SSO đã cấu hình + nhãn quyền', () => {
  it('grant wildcard chạm permission nhạy cảm là nhạy cảm', () => {
    const catalog = new Set(['audit:log:export', 'hub:secret:write']);
    expect(isSensitivePermission('audit:*:*', catalog)).toBe(true);
    expect(isSensitivePermission('hub:*:*', catalog)).toBe(true);
    expect(isSensitivePermission('work:*:*', catalog)).toBe(false);
    expect(isSensitivePermission('audit:log:view', catalog)).toBe(false);
  });
  it('SSO hợp lệ khi backend đã có bí mật dù không trả ref', () => {
    const env = fixtureEnvironment();
    expect(ssoError({ ...env, sso: { ...env.sso,
      clientSecretRef: null, secretConfigured: true } })).toBe(false);
    expect(ssoError({ ...env, sso: { ...env.sso,
      clientSecretRef: null, secretConfigured: false } })).toBe(true);
  });
  it('nhãn ma trận theo ngôn ngữ, khóa lạ giữ nguyên', () => {
    expect(permLabel('audit', 'vi')).toBe('Kiểm toán');
    expect(permLabel('export', 'en')).toBe('Export');
    expect(permLabel('khong-co', 'vi')).toBe('khong-co');
    expect(permissionLabel('hub:secret:write', 'vi'))
      .toBe('Vận hành · Bí mật · Ghi');
    expect(permissionLabel('hub:*:*', 'vi'))
      .toBe('Vận hành · Tất cả quyền');
    expect(permissionLabel('hub:instance:housekeeping:execute', 'vi'))
      .toBe('Vận hành · Phiên chạy · Dọn dữ liệu · Chạy');
  });
});
