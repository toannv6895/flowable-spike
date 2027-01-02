import { describe, expect, it } from 'vitest';
import {
  NavNode, ShellLayout, TargetModelOption, WorkspaceAppPageMount,
} from './api';
import { DEFAULT_WORKSPACE_LAYOUT } from './logic';
import {
  applyShellTemplatePreset, canDropNav, createNavNode, createShellItem,
  deriveLegacyLayout, duplicateNode, effectiveShell, findNav, flattenNav,
  indentNavNode, insertHeaderItem, insertNavNode, labelOf, moveHeaderItem,
  moveNavNode, cloneShell, normalizeShell, outdentNavNode, presetShell,
  projectPages, publishChecklist, publishIssueLabel, removeNode,
  seedNavigationIfEmpty, shellTemplatePresetOf,
  appearanceOf, hasAppbarItem, normalizeShellAppearance, shiftNode,
  synthesizeShell, toggleAppbarItem, updateNavNode, validateShell,
  withAppearance,
  withNavigationMode,
} from './shellLogic';

const page = (
  pageKey: string, order: number,
  extra: Partial<WorkspaceAppPageMount> = {},
): WorkspaceAppPageMount => ({
  pageKey,
  urlSegment: pageKey,
  label: { vi: `Trang ${pageKey}`, en: `Page ${pageKey}` },
  order,
  accessPermissions: [],
  icon: 'layout',
  menuGroup: null,
  hidden: false,
  ...extra,
});

const pages: WorkspaceAppPageMount[] = [
  page('dashboard', 10),
  page('orders', 20, {
    menuGroup: { vi: 'Bán hàng', en: 'Sales' },
    accessPermissions: ['sales'],
  }),
  page('invoices', 30, {
    menuGroup: { vi: 'Bán hàng', en: 'Sales' }, hidden: true,
  }),
];

const targets: TargetModelOption[] = [
  { key: 'dashboard', name: 'Tổng quan', refKey: 'dashboard', type: 'page' },
  { key: 'orders', name: 'Đơn hàng', refKey: 'orders', type: 'page' },
  { key: 'invoices', name: 'Hoá đơn', refKey: 'invoices', type: 'page' },
  { key: 'leave', name: 'Nghỉ phép', refKey: 'leave', type: 'form' },
  { key: 'monthly', name: 'Báo cáo tháng', refKey: 'monthly', type: 'report' },
  { key: 'kpi', name: 'KPI', refKey: 'kpi', type: 'dashboardComponent' },
];

function shell(): ShellLayout {
  return synthesizeShell(
    { ...DEFAULT_WORKSPACE_LAYOUT, showSearch: true },
    pages, 'ERP', 'bank');
}

describe('synthesize shell từ pages/layout cũ', () => {
  it('header theo cờ show*, navigation nhóm theo menuGroup', () => {
    const result = shell();
    expect(result.version).toBe(1);
    expect(result.header.map((i) => i.type)).toEqual([
      'logo', 'title', 'pageTitle', 'spacer', 'search',
      'iconButton', 'iconButton', 'user',
    ]);
    expect(result.header[5].action?.kind).toBe('inbox');
    expect(result.header[6].action?.kind).toBe('favorites');
    expect(result.navigation).toHaveLength(2);
    expect(result.navigation[0].type).toBe('item');
    const menu = result.navigation[1];
    expect(menu.type).toBe('menu');
    expect(menu.label).toEqual({ vi: 'Bán hàng', en: 'Sales' });
    expect(menu.children.map((n) => n.targetKey))
      .toEqual(['orders', 'invoices']);
    expect(menu.children[0].accessGroups).toEqual(['sales']);
    expect(menu.children[1].hidden).toBe(true);
  });

  it('header tắt thì header rỗng, không mất navigation', () => {
    const result = synthesizeShell(
      {
        ...DEFAULT_WORKSPACE_LAYOUT,
        header: {
          enabled: false, showAppName: true,
          showPageTitle: true, showUser: true,
        },
      },
      pages, 'ERP');
    expect(result.header).toEqual([]);
    expect(flattenNav(result.navigation)).toHaveLength(4);
  });

  it('effectiveShell ưu tiên shell hợp lệ, hỏng thì synthesize', () => {
    const stored = shell();
    const layout = { ...DEFAULT_WORKSPACE_LAYOUT, shell: stored };
    expect(effectiveShell(layout, [], 'ERP')).toEqual(stored);
    const broken = {
      ...DEFAULT_WORKSPACE_LAYOUT,
      shell: { version: 2 } as unknown as ShellLayout,
    };
    expect(effectiveShell(broken, pages, 'ERP').navigation).toHaveLength(2);
    expect(normalizeShell(null)).toBeNull();
    expect(normalizeShell({ version: 1, header: 'x', navigation: [] }))
      .toBeNull();
  });

  it('normalizeShell điền mặc định và bỏ node lạ', () => {
    const normalized = normalizeShell({
      version: 1,
      header: [{ id: 'h1', type: 'button', label: 'Tạo' },
        { id: 'h2', type: 'alien' }],
      navigation: [{
        id: 'n1', type: 'menu', label: { vi: 'Menu' },
        children: [{ id: 'n2', type: 'item', label: { vi: 'Mục' } }],
      }],
    });
    expect(normalized?.header).toHaveLength(1);
    expect(normalized?.header[0].accessGroups).toEqual([]);
    expect(normalized?.navigation[0].children[0].children).toEqual([]);
    expect(normalized?.navigation[0].hidden).toBe(false);
    expect(normalized?.navigationMode).toBe('menu');
  });

  it('navigationMode treeButtons giữ qua normalize/clone, lạ về menu', () => {
    const tree = withNavigationMode(shell(), 'treeButtons');
    expect(tree.navigationMode).toBe('treeButtons');
    expect(cloneShell(tree).navigationMode).toBe('treeButtons');
    expect(normalizeShell(tree)?.navigationMode).toBe('treeButtons');
    expect(normalizeShell({ ...tree, navigationMode: 'grid' })
      ?.navigationMode).toBe('menu');
    expect(shell().navigationMode).toBe('menu');
  });
});

describe('projection shell -> pages', () => {
  it('chỉ item page, đúng thứ tự duyệt cây, group/access/hidden giữ nguyên', () => {
    const projected = projectPages(shell());
    expect(projected.map((p) => p.pageKey))
      .toEqual(['dashboard', 'orders', 'invoices']);
    expect(projected.map((p) => p.order)).toEqual([10, 20, 30]);
    expect(projected[0].menuGroup).toBeNull();
    expect(projected[1].menuGroup).toEqual({ vi: 'Bán hàng', en: 'Sales' });
    expect(projected[1].accessPermissions).toEqual(['sales']);
    expect(projected[2].hidden).toBe(true);
  });

  it('round-trip synthesize -> project không mất page', () => {
    const projected = projectPages(shell());
    expect(projected.map((p) => [p.pageKey, p.urlSegment]))
      .toEqual(pages.map((p) => [p.pageKey, p.urlSegment]));
  });

  it('item form/report/dashboard/caseList không vào pages', () => {
    let result = shell();
    result = insertNavNode(
      result, createNavNode('item', 'form', targets[3]), null, 99);
    result = insertNavNode(
      result, createNavNode('item', 'report', targets[4]), null, 99);
    result = insertNavNode(
      result, createNavNode('item', 'dashboard', targets[5]), null, 99);
    expect(projectPages(result)).toHaveLength(3);
  });

  it('deriveLegacyLayout suy cờ phẳng + landing từ shell', () => {
    const layout = deriveLegacyLayout(DEFAULT_WORKSPACE_LAYOUT, shell());
    expect(layout.header).toEqual({
      enabled: true, showAppName: true, showPageTitle: true, showUser: true,
    });
    expect(layout.showSearch).toBe(true);
    expect(layout.navigation).toEqual(
      { showInbox: true, showFavorites: true });
    expect(layout.landingPageUrl).toBe('dashboard');
    expect(layout.shell?.version).toBe(1);
  });
});

describe('move/nest/indent/outdent', () => {
  it('kéo item vào menu, ra cấp 1, đổi thứ tự trong cấp', () => {
    const base = shell();
    const dashboard = base.navigation[0];
    const menu = base.navigation[1];
    const nested = moveNavNode(base, dashboard.id, menu.id, 0);
    expect(nested.navigation).toHaveLength(1);
    expect(nested.navigation[0].children.map((n) => n.targetKey))
      .toEqual(['dashboard', 'orders', 'invoices']);
    const out = moveNavNode(nested, dashboard.id, null, 1);
    expect(out.navigation.map((n) => n.type)).toEqual(['menu', 'item']);
    const orders = findNav(base.navigation, menu.children[0].id);
    const swapped = shiftNode(base, 'navigation', orders!.node.id, 1);
    expect(swapped.navigation[1].children.map((n) => n.targetKey))
      .toEqual(['invoices', 'orders']);
    // biên: lên ở đầu cấp là no-op giữ nguyên tham chiếu
    expect(shiftNode(base, 'navigation', dashboard.id, -1)).toBe(base);
  });

  it('indent vào menu phía trên, outdent ra sau cha', () => {
    let base = shell();
    const menu = base.navigation[1];
    // đưa menu lên đầu rồi indent item dashboard vào menu
    base = shiftNode(base, 'navigation', menu.id, -1);
    const dashboard = base.navigation[1];
    const indented = indentNavNode(base, dashboard.id);
    expect(indented.navigation).toHaveLength(1);
    expect(findNav(indented.navigation, dashboard.id)?.depth).toBe(2);
    const outdented = outdentNavNode(indented, dashboard.id);
    expect(findNav(outdented.navigation, dashboard.id)?.depth).toBe(1);
    expect(outdented.navigation[1].id).toBe(dashboard.id);
  });

  it('submenu chỉ trong menu, depth không quá 3, không thả vào hậu duệ', () => {
    const base = shell();
    const menu = base.navigation[1];
    const submenu = createNavNode('submenu');
    const withSub = insertNavNode(base, submenu, menu.id, 0);
    expect(findNav(withSub.navigation, submenu.id)?.depth).toBe(2);
    // submenu ở cấp 1 bị chặn
    expect(insertNavNode(base, createNavNode('submenu'), null, 0)).toBe(base);
    // menu vào menu bị chặn
    expect(moveNavNode(base, menu.id, menu.id, 0)).toBe(base);
    // item vào submenu được (depth 3), menu con của submenu bị chặn
    const dashboard = base.navigation[0];
    const deep = moveNavNode(withSub, dashboard.id, submenu.id, 0);
    expect(findNav(deep.navigation, dashboard.id)?.depth).toBe(3);
    expect(canDropNav(menu, submenu, 2)).toBe(false);
    expect(canDropNav(createNavNode('item', 'page'), submenu, 2)).toBe(true);
    expect(canDropNav(
      createNavNode('submenu'), submenu, 2)).toBe(false);
  });

  it('header: reorder, singleton không chèn/nhân bản trùng', () => {
    const base = shell();
    const logo = base.header[0];
    const moved = moveHeaderItem(base, logo.id, 2);
    expect(moved.header[2].id).toBe(logo.id);
    expect(insertHeaderItem(base, createShellItem('search'), 0)).toBe(base);
    expect(duplicateNode(base, 'header', logo.id).newId).toBeNull();
    const button = createShellItem('button');
    const withButton = insertHeaderItem(base, button, 99);
    const dup = duplicateNode(withButton, 'header', button.id);
    expect(dup.newId).not.toBeNull();
    expect(dup.shell.header.filter((i) => i.type === 'button'))
      .toHaveLength(2);
  });

  it('duplicate navigation: id mới, path duy nhất, xoá node', () => {
    const base = shell();
    const menu = base.navigation[1];
    const dup = duplicateNode(base, 'navigation', menu.id);
    expect(dup.newId).not.toBeNull();
    const paths = flattenNav(dup.shell.navigation)
      .map((f) => f.node.path).filter(Boolean);
    expect(new Set(paths).size).toBe(paths.length);
    expect(paths).toContain('orders-copy');
    const removed = removeNode(dup.shell, 'navigation', dup.newId!);
    expect(flattenNav(removed.navigation)).toHaveLength(4);
  });

  it('updateNavNode giữ id và children', () => {
    const base = shell();
    const menu = base.navigation[1];
    const updated = updateNavNode(base, menu.id, {
      label: { vi: 'Kinh doanh', en: 'Business' }, hidden: true,
    });
    const node = findNav(updated.navigation, menu.id)?.node;
    expect(node?.label).toEqual({ vi: 'Kinh doanh', en: 'Business' });
    expect(node?.children).toHaveLength(2);
    expect(node?.hidden).toBe(true);
  });
});

describe('validate client', () => {
  it('shell synthesize hợp lệ với targets đầy đủ', () => {
    const issues = validateShell(shell(), targets);
    expect(issues.filter((i) => i.severity === 'error')).toEqual([]);
  });

  it('bắt trùng path, path reserved, đích không tồn tại, thiếu nhãn', () => {
    let base = shell();
    const ghost: NavNode = {
      ...createNavNode('item', 'page'),
      label: { vi: '', en: '' },
      path: 'work',
      targetKey: 'ghost-page',
    };
    base = insertNavNode(base, ghost, null, 99);
    const dupe: NavNode = {
      ...createNavNode('item', 'form', targets[3]),
      path: 'dashboard',
    };
    base = insertNavNode(base, dupe, null, 99);
    const codes = validateShell(base, targets).map((i) => i.code);
    expect(codes).toContain('invalidPath');
    expect(codes).toContain('unknownTarget');
    expect(codes).toContain('missingLabel');
    expect(codes).toContain('duplicatePath');
  });

  it('bắt singleton trùng, menu rỗng cảnh báo, divider đặt sai cảnh báo', () => {
    const base = shell();
    const bad: ShellLayout = {
      ...base,
      header: [...base.header, createShellItem('user')],
      navigation: [
        createNavNode('divider'),
        createNavNode('menu'),
        ...base.navigation,
      ],
    };
    const issues = validateShell(bad, targets);
    expect(issues.some(
      (i) => i.code === 'duplicateSingleton' && i.severity === 'error'))
      .toBe(true);
    expect(issues.some(
      (i) => i.code === 'emptyMenu' && i.severity === 'warning')).toBe(true);
    expect(issues.some(
      (i) => i.code === 'dividerPlacement' && i.severity === 'warning'))
      .toBe(true);
  });

  it('item thiếu đích page/caseList đều lỗi (khớp validator backend)', () => {
    let base = shell();
    base = insertNavNode(base, {
      ...createNavNode('item', 'page'), path: 'trong', targetKey: '',
    }, null, 99);
    base = insertNavNode(base, {
      ...createNavNode('item', 'caseList'), path: 'ho-so', targetKey: '',
    }, null, 99);
    const errors = validateShell(base, targets)
      .filter((i) => i.severity === 'error');
    expect(errors.map((i) => i.code))
      .toEqual(['missingTarget', 'missingTarget']);
  });

  it('header quá 12 và customEvent/createCase thiếu key là lỗi chặn lưu', () => {
    const base = shell();
    const bad: ShellLayout = {
      ...base,
      header: [
        ...Array.from({ length: 13 }, () => createShellItem('spacer')),
        createShellItem('button'),
      ],
    };
    const errors = validateShell(bad, targets)
      .filter((i) => i.severity === 'error').map((i) => i.code);
    expect(errors).toContain('headerTooMany');
    expect(errors).toContain('missingEventKey');
  });
});

describe('preset gieo mẫu', () => {
  it('ERP không inbox/favorites/createCase; Hồ sơ có đủ', () => {
    const erp = presetShell(
      'erp', DEFAULT_WORKSPACE_LAYOUT, pages, 'ERP', 'bank');
    expect(erp.header.some((i) => i.action?.kind === 'inbox')).toBe(false);
    expect(erp.header.some((i) => i.action?.kind === 'createCase'))
      .toBe(false);
    const caseShell = presetShell(
      'case', DEFAULT_WORKSPACE_LAYOUT, [], 'Hồ sơ vay');
    expect(caseShell.header.some((i) => i.action?.kind === 'createCase'))
      .toBe(true);
    expect(caseShell.header.some((i) => i.action?.kind === 'inbox'))
      .toBe(true);
    expect(caseShell.navigation[0].type).toBe('menu');
    expect(caseShell.navigation[0].children[0].targetKind).toBe('caseList');
    const hybrid = presetShell(
      'hybrid', DEFAULT_WORKSPACE_LAYOUT, pages, 'Kết hợp');
    expect(projectPages(hybrid)).toHaveLength(3);
    // Preset tao ho so chua co ma loai ho so: loi ro rang de dien
    // trong properties, thay vi luu len backend roi nhan 400.
    expect(validateShell(hybrid, targets)
      .filter((i) => i.severity === 'error').map((i) => i.code))
      .toEqual(['missingTarget']);
  });
});

describe('placeholder binding', () => {
  const boundNode = (): NavNode => ({
    ...createNavNode('item', 'report', targets[4]),
    path: 'bao-cao',
    targetId: 'monthly', targetVersion: 3,
    binding: {
      mode: 'dynamic',
      rules: [
        { subjectType: 'group', subjectId: 'managers',
          targetKind: 'report', targetKey: 'mgrReport',
          targetId: 'mgr', targetVersion: 2 },
        { subjectType: 'user', subjectId: 'alice',
          targetKind: 'report', targetKey: 'aliceReport',
          targetId: 'alice', targetVersion: null },
      ],
      fallback: { targetKind: 'report', targetKey: 'fallbackReport',
        targetId: 'fb', targetVersion: 1 },
    },
  });

  it('normalize giữ ID/version/binding; taskList tạo được', () => {
    const node = boundNode();
    const normalized = normalizeShell({
      version: 1, header: [], navigation: [node],
    });
    expect(normalized?.navigation[0].targetVersion).toBe(3);
    expect(normalized?.navigation[0].binding?.rules).toHaveLength(2);
    const tasks = createNavNode('item', 'taskList');
    expect(tasks.targetKind).toBe('taskList');
    expect(tasks.path).toBe('viec');
  });

  it('resolve user > group > fallback', async () => {
    const { resolvePlaceholderTarget } = await import('./shellLogic');
    const node = boundNode();
    expect(resolvePlaceholderTarget(node,
      { user: 'alice', groups: ['managers'] }).targetKey)
      .toBe('aliceReport');
    expect(resolvePlaceholderTarget(node,
      { user: 'bob', groups: ['managers'] }).targetVersion).toBe(2);
    expect(resolvePlaceholderTarget(node,
      { user: 'bob', groups: [] }).targetKey).toBe('fallbackReport');
  });

  it('validate bắt xung đột luật cùng chủ thể và khác loại', () => {
    const node = boundNode();
    node.binding!.rules.push({
      subjectType: 'group', subjectId: 'managers',
      targetKind: 'dashboard', targetKey: 'kpi',
    });
    const shellWith: ShellLayout = {
      version: 1, header: [], navigation: [node],
    };
    const codes = validateShell(shellWith, targets)
      .filter((i) => i.severity === 'error').map((i) => i.code);
    expect(codes).toContain('bindingConflict');
    expect(codes).toContain('bindingKindConflict');
  });
});

describe('seedNavigationIfEmpty R103', () => {
  const empty: ShellLayout = {
    version: 1, header: [], navigation: [], navigationMode: 'menu',
  } as ShellLayout;
  const targets: TargetModelOption[] = [
    { key: 'home', name: 'Trang chủ', refKey: 'home', type: 'page' },
    { key: 'loanForm', name: 'Đề nghị vay', refKey: 'loanForm', type: 'form' },
    { key: 'svc', name: 'Service', refKey: 'svc', type: 'service' },
  ] as TargetModelOption[];
  it('seeds menu only from page targets (form/report are actions)', () => {
    const seeded = seedNavigationIfEmpty(empty, targets);
    expect(seeded.navigation).toHaveLength(1);
    expect(seeded.navigation[0].targetKey).toBe('home');
    expect(seeded.navigation[0].targetKind).toBe('page');
  });
  it('keeps existing navigation untouched', () => {
    const withNav = { ...empty, navigation: [createNavNode('menu')] };
    expect(seedNavigationIfEmpty(withNav, targets)).toBe(withNav);
  });
  it('no seedable targets keeps empty shell', () => {
    expect(seedNavigationIfEmpty(empty, [])).toBe(empty);
  });
});

describe('R107 shell template presets + legacy menu warning', () => {
  const target = (key: string, type: string): TargetModelOption => ({
    key, name: key, refKey: key, type,
  } as TargetModelOption);
  const base = (): ShellLayout => ({
    version: 1, header: [], navigationMode: 'menu',
    navigation: [
      createNavNode('item', 'page', target('home', 'page')),
      createNavNode('item', 'form', target('loanForm', 'form')),
    ],
  });
  it('appWork adds a separate system section, app menu untouched', () => {
    const next = applyShellTemplatePreset(base(), 'appWork');
    expect(next.navigation).toHaveLength(3);
    const system = next.navigation[2];
    expect(system.type).toBe('menu');
    expect(labelOf(system.label, 'vi')).toBe('Hệ thống');
    expect(system.children.map((c) => c.targetKind))
      .toEqual(['caseList', 'taskList']);
    expect(shellTemplatePresetOf(next)).toBe('appWork');
  });
  it('workPortal puts system first; appOnly removes it; idempotent', () => {
    const portal = applyShellTemplatePreset(base(), 'workPortal');
    expect(labelOf(portal.navigation[0].label, 'vi')).toBe('Hệ thống');
    expect(shellTemplatePresetOf(portal)).toBe('workPortal');
    const again = applyShellTemplatePreset(portal, 'appWork');
    expect(again.navigation.filter(
      (n) => labelOf(n.label, 'vi') === 'Hệ thống')).toHaveLength(1);
    const only = applyShellTemplatePreset(again, 'appOnly');
    expect(flattenNav(only.navigation).some(
      (f) => f.node.targetKind === 'caseList')).toBe(false);
    expect(shellTemplatePresetOf(only)).toBe('appOnly');
    expect(only.navigation.map((n) => n.targetKind))
      .toEqual(['page', 'form']);
  });
  it('validateShell warns (not errors) on legacy form/report menu', () => {
    const issues = validateShell(base(), [
      target('home', 'page'), target('loanForm', 'form'),
    ]);
    const legacy = issues.filter((i) => i.code === 'legacyMenuTarget');
    expect(legacy).toHaveLength(1);
    expect(legacy[0].severity).toBe('warning');
  });
});

describe('R108 shell appearance + appbar toggles', () => {
  const base = (): ShellLayout => ({
    version: 1, navigationMode: 'menu', navigation: [],
    header: [createShellItem('logo'), createShellItem('spacer'),
      createShellItem('user')],
  });
  it('normalizes appearance, defaults for legacy, rejects bad color', () => {
    expect(normalizeShellAppearance(undefined).appbarSticky).toBe(true);
    expect(normalizeShellAppearance({ accentColor: 'red' }).accentColor)
      .toBeNull();
    expect(normalizeShellAppearance({ accentColor: '#0F766E' }).accentColor)
      .toBe('#0f766e');
    const shell = withAppearance(base(), { sidebarShowIcons: false });
    expect(appearanceOf(shell).sidebarShowIcons).toBe(false);
    expect(appearanceOf(cloneShell(shell)).sidebarShowIcons).toBe(false);
    expect(normalizeShell(JSON.parse(JSON.stringify(shell)))?.appearance)
      .toEqual(shell.appearance);
  });
  it('toggles logo/title/search/user/notification in place order', () => {
    let shell = toggleAppbarItem(base(), 'title', true, 'CRM');
    expect(shell.header.map((i) => i.type))
      .toEqual(['logo', 'title', 'spacer', 'user']);
    expect(labelOf(shell.header[1].label, 'en')).toBe('CRM');
    shell = toggleAppbarItem(shell, 'search', true);
    shell = toggleAppbarItem(shell, 'notification', true);
    expect(shell.header.map((i) => i.type)).toEqual(
      ['logo', 'title', 'spacer', 'search', 'iconButton', 'user']);
    expect(hasAppbarItem(shell, 'notification')).toBe(true);
    shell = toggleAppbarItem(shell, 'notification', false);
    shell = toggleAppbarItem(shell, 'logo', false);
    expect(hasAppbarItem(shell, 'notification')).toBe(false);
    expect(hasAppbarItem(shell, 'logo')).toBe(false);
    // Bật lại mục đã có là no-op (không trùng singleton).
    expect(toggleAppbarItem(shell, 'search', true)).toBe(shell);
  });
});

describe('R113 publishChecklist', () => {
  const shellWith = (nav: NavNode[]): ShellLayout => ({
    version: 1,
    header: [createShellItem('logo'), createShellItem('title')],
    navigation: nav,
  });
  const pageNode = (path: string, hidden = false): NavNode => ({
    ...createNavNode('item', 'page',
      { key: 'home', refKey: 'home', name: 'Trang', type: 'page' }),
    path, hidden,
  });
  it('app sẵn sàng: không issue chặn xuất bản', () => {
    const issues = publishChecklist(shellWith([pageNode('home')]), {
      enabled: true, urlSegment: 'duc-dung', landingPageUrl: 'home',
    });
    expect(issues.filter((i) => i.severity === 'error')).toEqual([]);
  });
  it('chặn: URL sai, menu không Page, landing ngoài menu', () => {
    const issues = publishChecklist(shellWith([]), {
      enabled: true, urlSegment: 'Đức Dũng!',
      landingPageUrl: 'home',
    });
    const codes = issues.map((i) => i.code);
    expect(codes).toContain('invalidAppUrl');
    expect(codes).toContain('noPageInMenu');
    expect(codes).toContain('landingNotInMenu');
  });
  it('cảnh báo: tắt app, landing ẩn, restricted trống, thiếu logo', () => {
    const shell = shellWith([pageNode('home', true)]);
    shell.header = [];
    const issues = publishChecklist(shell, {
      enabled: false, urlSegment: 'app', landingPageUrl: 'home',
      accessMode: 'restricted', accessSubjectCount: 0,
    });
    const codes = issues.map((i) => i.code);
    expect(codes).toContain('appDisabled');
    expect(codes).toContain('landingHidden');
    expect(codes).toContain('restrictedNoSubjects');
    expect(codes).toContain('noLogo');
    expect(publishIssueLabel('noPageInMenu', false))
      .toContain('Menu');
    expect(publishIssueLabel('noPageInMenu', true))
      .toContain('Menu');
  });
});
