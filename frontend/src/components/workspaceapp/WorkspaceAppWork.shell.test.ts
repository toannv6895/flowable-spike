import { describe, expect, it } from 'vitest';
import {
  collectShellButtonItems, filterShellNavigation, firstShellNavTarget,
  findShellNavNodeByKey, parseWorkspaceShell,
  pruneShellNavigation, resolveShellDestination,
  shellNavNodeContainsRoute, visibleShellHeaderItems,
} from './WorkspaceAppWork';

// Runtime shell kéo-thả (layout.shell v1): parser fail-closed, đích
// page/form mở hash như cũ, action an toàn, đích chưa nối = partial.

const pages = [
  { pageKey: 'donHang', urlSegment: 'don-hang' },
  { pageKey: 'tongQuan', urlSegment: 'tong-quan' },
];

describe('parseWorkspaceShell', () => {
  it('không có shell / version lạ -> null (giữ hành vi cũ)', () => {
    expect(parseWorkspaceShell(undefined)).toBeNull();
    expect(parseWorkspaceShell({ preset: 'left' })).toBeNull();
    expect(parseWorkspaceShell({
      shell: { version: 2, header: [], navigation: [] },
    })).toBeNull();
    expect(parseWorkspaceShell({ shell: { version: 1 } })).toBeNull();
    // Shell rỗng cả header+navigation = chưa cấu hình, giữ menu cũ.
    expect(parseWorkspaceShell({
      shell: { version: 1, header: [], navigation: [] },
    })).toBeNull();
  });

  it('đọc header/navigation theo thứ tự, bỏ type lạ, giữ hidden/badge', () => {
    const shell = parseWorkspaceShell({
      preset: 'left',
      shell: {
        version: 1,
        header: [
          { type: 'logo', icon: 'bank' },
          { type: 'title', label: { vi: 'ERP', en: 'ERP' } },
          { type: 'spacer' },
          { type: 'search', label: 'Tìm' },
          { type: 'iconButton', icon: 'bell', badge: 3, action: 'inbox' },
          { type: 'user' },
          { type: 'khong-co' },
          { type: 'button', label: 'Ẩn', hidden: true },
        ],
        navigation: [
          {
            type: 'submenu', label: 'Bán hàng', icon: 'shoppingCart',
            children: [
              {
                type: 'item', label: 'Đơn hàng', targetKind: 'page',
                targetKey: 'donHang', badge: '2',
              },
              { type: 'divider' },
              {
                type: 'item', label: 'Báo cáo', targetKind: 'report',
                targetKey: 'salesReport',
              },
            ],
          },
          { type: 'item', label: 'Ẩn', hidden: true, targetKind: 'page', path: 'tong-quan' },
        ],
      },
    });
    expect(shell?.header.map((item) => item.type)).toEqual([
      'logo', 'title', 'spacer', 'search', 'iconButton', 'user', 'button',
    ]);
    expect(shell?.header[4].badge).toBe(3);
    expect(visibleShellHeaderItems(shell?.header ?? [])
      .map((item) => item.type)).not.toContain('button');
    const nav = pruneShellNavigation(shell?.navigation ?? []);
    expect(nav).toHaveLength(1);
    expect(nav[0].children?.map((node) => node.type))
      .toEqual(['item', 'divider', 'item']);
  });

  it('treeButtons parse mode và collect nút lá theo nhóm cha', () => {
    const shell = parseWorkspaceShell({
      shell: {
        version: 1, navigationMode: 'treeButtons', header: [],
        navigation: [
          { id: 'sales', type: 'menu', label: 'Bán hàng', children: [
            { id: 'orders', type: 'item', label: 'Đơn hàng',
              targetKind: 'page', targetKey: 'donHang', badge: '2' },
            { id: 'reports', type: 'submenu', label: 'Báo cáo',
              children: [
                { id: 'monthly', type: 'item', label: 'Doanh thu',
                  targetKind: 'report', targetKey: 'salesReport' },
                { id: 'secret', type: 'item', label: 'Ẩn',
                  hidden: true, targetKind: 'page', path: 'tong-quan' },
              ] },
          ] },
          { id: 'tasks', type: 'item', label: 'Việc của tôi',
            targetKind: 'taskList', targetKey: 'mine' },
        ],
      },
    });
    expect(shell?.navigationMode).toBe('treeButtons');
    const buttons = collectShellButtonItems(
      pruneShellNavigation(shell?.navigation ?? []));
    expect(buttons.map((item) => item.node.id))
      .toEqual(['orders', 'monthly', 'tasks']);
    expect(buttons[1].groupPath.map((node) => node.id))
      .toEqual(['sales', 'reports']);
    expect(findShellNavNodeByKey(
      shell?.navigation ?? [], buttons[1].nodeKey)?.id).toBe('monthly');
    expect(parseWorkspaceShell({
      shell: { version: 1, navigationMode: 'grid', header: [],
        navigation: [{ type: 'item', label: 'X' }] },
    })?.navigationMode).toBe('menu');
  });

  it('toolbar con ẩn hết thì bỏ; nhóm rỗng không đích thì bỏ', () => {
    expect(visibleShellHeaderItems([
      { type: 'toolbar', children: [{ type: 'button', hidden: true }] },
      { type: 'toolbar' },
    ]).map((item) => item.type)).toEqual(['toolbar']);
    expect(pruneShellNavigation([
      { type: 'divider' },
      { type: 'menu', label: 'Rỗng', children: [{ type: 'item', hidden: true }] },
      { type: 'divider' },
      { type: 'item', label: 'Trang', targetKind: 'page', path: 'tong-quan' },
      { type: 'divider' },
    ]).map((node) => node.type)).toEqual(['item']);
  });
});

describe('resolveShellDestination', () => {
  const base = { appUrl: 'erp', label: 'Đơn hàng', pages };

  it('page/form mở #/app/page như cũ (path, targetKey=pageKey, #/app/page)', () => {
    expect(resolveShellDestination({
      ...base, targetKind: 'page', path: 'don-hang',
    })).toMatchObject({ kind: 'page', hash: '#/erp/don-hang' });
    expect(resolveShellDestination({
      ...base, targetKind: 'form', targetKey: 'donHang',
    })).toMatchObject({ kind: 'page', hash: '#/erp/don-hang' });
    expect(resolveShellDestination({
      ...base, targetKind: 'page', path: '#/erp/tong-quan',
    })).toMatchObject({ kind: 'page', hash: '#/erp/tong-quan' });
    expect(resolveShellDestination({
      ...base, action: 'navigate', path: 'crm/khach-hang',
    })).toMatchObject({ kind: 'page', hash: '#/crm/khach-hang' });
  });

  it('action inbox/favorites/createCase xử lý an toàn', () => {
    expect(resolveShellDestination({ ...base, action: 'inbox' }))
      .toMatchObject({ kind: 'inbox', hash: '#/work' });
    expect(resolveShellDestination({ ...base, action: 'favorites' }))
      .toMatchObject({ kind: 'favorites' });
    expect(resolveShellDestination({ ...base, action: 'createCase' }))
      .toMatchObject({ kind: 'createCase' });
    expect(resolveShellDestination({
      ...base, targetKind: 'action', action: 'inbox',
    })).toMatchObject({ kind: 'inbox', hash: '#/work' });
  });

  it('placeholder form/report/dashboard/caseList/taskList/action -> runtime thật', () => {
    for (const targetKind of [
      'form', 'report', 'dashboard', 'caseList', 'taskList', 'action',
    ]) {
      expect(resolveShellDestination({
        ...base, targetKind, targetKey: 'x',
        targetId: 'id-x', targetVersion: 2,
        binding: { mode: 'static', fallback: {
          targetKind, targetKey: 'y', targetVersion: 1 } },
      })).toMatchObject({
        kind: 'placeholder', targetKind, targetKey: 'x',
        targetId: 'id-x', targetVersion: 2,
        fallback: { targetKey: 'y' },
      });
    }
    // caseList/taskList không targetKey dùng mặc định all/mine.
    expect(resolveShellDestination({ ...base, targetKind: 'taskList' }))
      .toMatchObject({ kind: 'placeholder', targetKey: 'mine' });
    expect(resolveShellDestination({ ...base, targetKind: 'report' }))
      .toMatchObject({ kind: 'partial', reason: 'missing-target' });
  });

  it('path ngoài / action lạ / đích mất -> partial, không mở tuỳ tiện', () => {
    expect(resolveShellDestination({
      ...base, action: 'navigate', path: 'https://example.com/x',
    })).toMatchObject({ kind: 'partial', reason: 'unsafe-path' });
    expect(resolveShellDestination({
      ...base, action: 'navigate', path: 'javascript:alert(1)',
    })).toMatchObject({ kind: 'partial', reason: 'unsafe-path' });
    expect(resolveShellDestination({ ...base, action: 'deleteAll' }))
      .toMatchObject({ kind: 'partial', reason: 'unknown-action' });
    expect(resolveShellDestination({
      ...base, targetKind: 'page', targetKey: 'khong-con',
    })).toMatchObject({ kind: 'partial', reason: 'target-not-found' });
    expect(resolveShellDestination({ ...base }))
      .toMatchObject({ kind: 'partial', reason: 'missing-target' });
  });
});

describe('filter + active của navigation shell', () => {
  const nav = pruneShellNavigation([
    {
      type: 'submenu', label: 'Bán hàng',
      children: [
        { type: 'item', label: 'Đơn hàng', targetKind: 'page', targetKey: 'donHang' },
        { type: 'item', label: 'Khách hàng', targetKind: 'page', path: 'khach-hang' },
      ],
    },
    { type: 'item', label: 'Tổng quan', targetKind: 'page', path: 'tong-quan' },
  ]);

  it('tìm kiếm không dấu giữ tổ tiên của mục khớp', () => {
    const filtered = filterShellNavigation(nav, 'don hang', 'vi');
    expect(filtered).toHaveLength(1);
    expect(filtered[0].children?.map((node) => node.label))
      .toEqual(['Đơn hàng']);
    expect(firstShellNavTarget(filtered)?.label).toBe('Đơn hàng');
    expect(filterShellNavigation(nav, 'khong-khop', 'vi')).toEqual([]);
    expect(filterShellNavigation(nav, '', 'vi')).toHaveLength(2);
  });

  it('submenu chứa route hiện tại thì active/mở mặc định', () => {
    expect(shellNavNodeContainsRoute(nav[0], 'erp', 'don-hang', pages))
      .toBe(true);
    expect(shellNavNodeContainsRoute(nav[0], 'erp', 'tong-quan', pages))
      .toBe(false);
    expect(shellNavNodeContainsRoute(nav[1], 'erp', 'tong-quan', pages))
      .toBe(true);
  });
});

describe('R108 runtime appearance + logo', () => {
  it('parses appearance + logoUrl, defaults/bad color fail-safe', () => {
    const shell = parseWorkspaceShell({ shell: {
      version: 1,
      appearance: { appbarSticky: false, accentColor: '#0F766E',
        sidebarShowIcons: false, sidebarGrouped: false },
      header: [{ type: 'logo', logoUrl: 'https://x.test/l.png' },
        { type: 'logo', logoUrl: 'javascript:alert(1)' }],
      navigation: [{ type: 'item', label: 'A', targetKind: 'page',
        targetKey: 'a', path: 'a' }],
    } });
    expect(shell?.appearance.appbarSticky).toBe(false);
    expect(shell?.appearance.accentColor).toBe('#0f766e');
    expect(shell?.appearance.sidebarShowIcons).toBe(false);
    expect(shell?.appearance.sidebarCollapsible).toBe(true);
    expect(shell?.header[0].logoUrl).toBe('https://x.test/l.png');
    expect(shell?.header[1].logoUrl).toBeUndefined();
    const legacy = parseWorkspaceShell({ shell: { version: 1,
      header: [{ type: 'title', label: 'A' }], navigation: [] } });
    expect(legacy?.appearance.appbarSticky).toBe(true);
    expect(legacy?.appearance.accentColor).toBeNull();
  });
});

describe('R109 permission menu/header + logo backend', () => {
  it('prune xét cả accessGroups lẫn accessPermissions (AND như backend)', () => {
    const nav = [
      { type: 'item' as const, label: 'Mở', targetKind: 'page', path: 'a' },
      { type: 'item' as const, label: 'Nhóm', targetKind: 'page', path: 'b',
        accessGroups: ['sales'] },
      { type: 'item' as const, label: 'Quyền', targetKind: 'page', path: 'c',
        accessPermissions: ['report:export'] },
      { type: 'item' as const, label: 'Cả hai', targetKind: 'page', path: 'd',
        accessGroups: ['sales'], accessPermissions: ['report:export'] },
      { type: 'submenu' as const, label: 'Ẩn cha', hidden: true,
        children: [{ type: 'item' as const, label: 'Con', path: 'e' }] },
    ];
    expect(pruneShellNavigation(nav, ['sales'])
      .map((n) => n.label)).toEqual(['Mở', 'Nhóm']);
    expect(pruneShellNavigation(nav, ['sales', 'report:export'])
      .map((n) => n.label)).toEqual(['Mở', 'Nhóm', 'Quyền', 'Cả hai']);
    expect(pruneShellNavigation(nav, [])
      .map((n) => n.label)).toEqual(['Mở']);
  });

  it('header item lọc theo quyền; logoUrl backend tương đối qua parser', () => {
    const shell = parseWorkspaceShell({ shell: { version: 1,
      header: [
        { type: 'logo', logoUrl: '/api/workspace-apps/duc-dung/logo' },
        { type: 'button', label: 'Xuất', accessPermissions: ['x'] },
        { type: 'logo', logoUrl: '/api/evil/logo' },
      ],
      navigation: [{ type: 'item', label: 'A', path: 'a' }] } });
    expect(shell?.header[0].logoUrl)
      .toBe('/api/workspace-apps/duc-dung/logo');
    expect(shell?.header[2].logoUrl).toBeUndefined();
    expect(visibleShellHeaderItems(shell?.header ?? [], [])
      .map((i) => i.type)).toEqual(['logo', 'logo']);
    expect(visibleShellHeaderItems(shell?.header ?? [], ['x']))
      .toHaveLength(3);
  });
});
