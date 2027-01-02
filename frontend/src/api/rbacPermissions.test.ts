import { describe, expect, it } from 'vitest';
import {
  can, canWriteSecurityTab, hasPermission, hubSearchTypeVisible,
  permissionMatches, visibleAreas, visibleDesignViews,
  visibleHubSections, visibleSecurityTabs, visibleWorkSearchTypes,
  visibleWorkSections, runtimeShellMode, isStudioUser,
} from './rbacPermissions';

const set = (...keys: string[]) => new Set(keys);

describe('fail-closed: chưa có permission thì không menu nào', () => {
  it('tập rỗng ẩn mọi khu vực/section/tab/search', () => {
    expect(visibleAreas(set())).toEqual({
      design: false, work: false, hub: false, inspect: false,
    });
    expect(visibleDesignViews(set())).toEqual([]);
    expect(visibleWorkSections(set())).toEqual([]);
    expect(visibleHubSections(set())).toEqual([]);
    expect(visibleSecurityTabs(set())).toEqual([]);
    expect(visibleWorkSearchTypes(set())).toEqual([]);
    expect(hubSearchTypeVisible(set(), 'incidents')).toBe(false);
  });

  it('group legacy không tự mở menu khi permission rỗng', () => {
    const groups = 'admin,access-hub,access-design,access-forms,'
      + 'access-inspect,access-slas';
    expect(visibleAreas(set(), groups)).toEqual({
      design: false, work: false, hub: false, inspect: false,
    });
    expect(visibleHubSections(set(), groups)).toEqual([]);
  });
});

describe('user ít quyền chỉ thấy đúng phần của mình', () => {
  it('chỉ work:task:view -> Work>Việc + Báo cáo, search chỉ task', () => {
    const perms = set('work:task:view');
    expect(visibleAreas(perms)).toEqual({
      design: false, work: true, hub: false, inspect: false,
    });
    expect(visibleWorkSections(perms))
      .toEqual(['home', 'tasks', 'reports']);
    expect(visibleWorkSearchTypes(perms)).toEqual(['task']);
    expect(can(perms, 'workCreate')).toBe(false);
    expect(can(perms, 'workWrite')).toBe(false);
  });

  it('quyền phụ trợ Work (danh bạ/org/bản ghi) không mở Design/Hub', () => {
    const perms = set('work:task:view', 'work:case:view',
      'identity:user:view', 'identity:group:view',
      'identity:org:view', 'data:record:view',
      'dashboard:dashboard:view');
    expect(visibleAreas(perms)).toEqual({
      design: false, work: true, hub: false, inspect: false,
    });
  });

  it('chỉ dashboard:view -> Work chỉ Tổng quan', () => {
    const perms = set('dashboard:dashboard:view');
    expect(visibleWorkSections(perms))
      .toEqual(['home', 'dashboards']);
    expect(can(perms, 'dashboardWrite')).toBe(false);
  });

  it('chỉ hub:job:read -> Hub chỉ Jobs, badge Jobs được phép', () => {
    const perms = set('hub:job:read');
    expect(visibleAreas(perms).hub).toBe(true);
    expect(visibleHubSections(perms)).toEqual(['jobs']);
  });

  it('chỉ identity:role:view -> Hub Bảo mật>Vai trò, readonly', () => {
    const perms = set('identity:role:view');
    expect(visibleHubSections(perms)).toEqual(['security']);
    expect(visibleSecurityTabs(perms)).toEqual(['roles']);
    expect(canWriteSecurityTab(perms, 'roles')).toBe(false);
    // Không kéo theo Design>Danh tính hay Môi trường.
    expect(visibleDesignViews(perms)).toEqual([]);
  });

  it('audit-only thấy Audit, không thấy Bảo mật/Môi trường', () => {
    const perms = set('audit:log:view');
    expect(visibleHubSections(perms)).toEqual(['audit']);
    expect(visibleSecurityTabs(perms)).toEqual([]);
  });
});

describe('reader Hub không thấy admin/secret/environment', () => {
  const readerHub = set(
    'hub:access:read', 'hub:job:read', 'hub:deployment:read',
    'hub:content:read', 'hub:index:read', 'hub:identity:read',
    'hub:log:read', 'hub:incident:read', 'hub:batch:read',
    'hub:system:read', 'hub:tenant-variable:read',
    'hub:instance:work:read', 'hub:instance:housekeeping:read',
    'hub:permission:audit:read');

  it('ẩn security + environment, hiện panels qua proxy', () => {
    const sections = visibleHubSections(readerHub);
    expect(sections).not.toContain('security');
    expect(sections).not.toContain('environment');
    expect(sections).toContain('panels');
    expect(sections).toContain('audit');
    expect(visibleSecurityTabs(readerHub)).toEqual([]);
    expect(visibleAreas(readerHub).design).toBe(false);
  });

  it('readonly: không execute/rebuild/migrate/ghi biến', () => {
    expect(can(readerHub, 'hubHousekeepingExecute')).toBe(false);
    expect(can(readerHub, 'hubIndexRebuild')).toBe(false);
    expect(can(readerHub, 'hubInstanceMigrate')).toBe(false);
    expect(can(readerHub, 'hubTenantVariableWrite')).toBe(false);
    expect(can(readerHub, 'hubEnvironmentWrite')).toBe(false);
  });

  it('Ctrl-K Hub lọc theo section', () => {
    expect(hubSearchTypeVisible(readerHub, 'incidents')).toBe(true);
    expect(hubSearchTypeVisible(readerHub, 'decisions')).toBe(true);
    expect(hubSearchTypeVisible(readerHub, 'task')).toBe(false);
    expect(hubSearchTypeVisible(readerHub, 'unknown')).toBe(false);
  });
});

describe('readonly khi có Xem không sửa', () => {
  it('design reader: thấy Models, ẩn Import, không ghi/phát hành', () => {
    const perms = set('design:workspace:view', 'design:app:view',
      'design:model:view', 'inspect:instance:view');
    expect(visibleDesignViews(perms)).toEqual(['models', 'graphs', 'logs']);
    expect(can(perms, 'designWrite')).toBe(false);
    expect(can(perms, 'designPublish')).toBe(false);
    expect(can(perms, 'governanceView')).toBe(false);
    expect(visibleAreas(perms).inspect).toBe(true);
    expect(can(perms, 'inspectWrite')).toBe(false);
    expect(can(perms, 'inspectDelete')).toBe(false);
  });

  it('records-only vào Design>Bản ghi, không Models', () => {
    expect(visibleDesignViews(set('data:record:view')))
      .toEqual(['records']);
  });

  it('SLA view không kéo theo SLA write', () => {
    const perms = set('sla:sla:view');
    expect(can(perms, 'slaView')).toBe(true);
    expect(can(perms, 'slaWrite')).toBe(false);
  });

  // M4: Designer có quyền xem danh bạ nhưng mọi fetch của
  // IdentityAdminPanel nằm dưới /api/identity/admin (backend đòi
  // identity:provider:admin) -> mở tile là nhận bảng 403.
  it('quyền xem danh bạ không mở tile Danh tính', () => {
    const directory = set('design:model:view', 'identity:user:view',
      'identity:group:view', 'identity:org:view');
    // Org vẫn mở (/api/org đọc gate bằng identity:org:view), chỉ
    // Danh tính admin là ẩn.
    expect(visibleDesignViews(directory))
      .toEqual(['models', 'graphs', 'org', 'logs']);
    expect(visibleDesignViews(directory)).not.toContain('identity');
  });

  it('chỉ identity:provider:admin mới mở tile Danh tính', () => {
    expect(visibleDesignViews(set('identity:provider:admin')))
      .toEqual(['identity']);
    expect(visibleDesignViews(set('identity:user:update',
      'identity:group:update'))).toEqual([]);
  });
});

describe('admin và wildcard', () => {
  it('wildcard khớp theo segment', () => {
    expect(permissionMatches('design:*:*', 'design:model:view'))
      .toBe(true);
    expect(permissionMatches('hub:*:*:*', 'hub:instance:work:read'))
      .toBe(true);
    expect(permissionMatches('hub:*', 'hub:job:read')).toBe(true);
    expect(permissionMatches('hub:job:*', 'hub:job:read'))
      .toBe(true);
    expect(permissionMatches('hub:job:*', 'hub:secret:read'))
      .toBe(false);
    expect(hasPermission(set('work:*:*'), 'work:task:view'))
      .toBe(true);
  });

  it('grant toàn quyền mở mọi khu vực', () => {
    const perms = set('design:*:*', 'work:*:*', 'hub:*:*',
      'hub:*:*:*', 'inspect:*:*', 'identity:*:*', 'data:*:*',
      'dashboard:*:*', 'audit:*:*', 'sla:*:*',
      'governance:*:*');
    expect(visibleAreas(perms)).toEqual({
      design: true, work: true, hub: true, inspect: true,
    });
    expect(visibleSecurityTabs(perms))
      .toEqual(['roles', 'oauth', 'secret']);
    expect(canWriteSecurityTab(perms, 'secret')).toBe(true);
  });
});

describe('R111 runtime shell theo role', () => {
  it('admin/dev/designer = studio, preview ép app', () => {
    const admin = set('design:model:view', 'work:case:view',
      'work:case:create');
    expect(runtimeShellMode(admin)).toBe('studio');
    expect(isStudioUser(admin)).toBe(true);
    expect(runtimeShellMode(admin, '', true)).toBe('app');
  });
  it('app user chỉ Work = app, không quyền = none', () => {
    expect(runtimeShellMode(set('work:case:view'))).toBe('app');
    expect(runtimeShellMode(set())).toBe('none');
    expect(runtimeShellMode(set(), 'admin,access-design')).toBe('none');
  });
});
