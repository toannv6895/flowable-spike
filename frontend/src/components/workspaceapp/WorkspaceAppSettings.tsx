import { t as tr, useLocale, type MessageKey } from '../../i18n';
import {
  DragEvent, KeyboardEvent, MouseEvent, ReactNode, useEffect, useMemo, useRef,
  useState,
} from 'react';
import {
  AppstoreOutlined, ArrowDownOutlined, ArrowUpOutlined, BankOutlined,
  BarChartOutlined, BellOutlined, CloseOutlined, CopyOutlined,
  DashboardOutlined, DeleteOutlined, FileOutlined, FolderOutlined,
  FormOutlined, HomeOutlined, InboxOutlined, LayoutOutlined,
  DesktopOutlined, MenuOutlined, MinusOutlined, MobileOutlined,
  PlusOutlined, ProfileOutlined, TabletOutlined,
  SaveOutlined, SearchOutlined, StarOutlined,
  TeamOutlined, ToolOutlined, UndoOutlined, UserOutlined,
} from '@ant-design/icons';
import { Badge, Switch } from 'antd';
import { Identity } from '../../api/types';
import { describeError } from '../../formspike/api';
import { EditorLoading, IconBtn, toastError, toastSuccess, toastWarning } from '../ui';
import {
  AccessDirectory, AccessPolicy, EMPTY_ACCESS_DIRECTORY,
  fetchAccessDirectory, NavNode, NavTargetKind, ShellActionKind, ShellItem,
  ShellItemType, ShellLayout, ShellNavigationMode, TargetModelOption,
  workspaceAppApi,
  WorkspaceAppConfig,
  WorkspaceAppKind, WorkspaceAppLayoutPreset,
} from './api';
import {
  normalizeWorkspaceLayout, slugify, sortPages,
  WORKSPACE_THEMES, workspaceTheme,
} from './logic';
import {
  appearanceOf, applyShellTemplatePreset, canDropNav, createNavNode,
  createShellItem, deriveLegacyLayout, duplicateNode, effectiveShell,
  findNav, flattenNav, hasAppbarItem, indentNavNode, insertHeaderItem,
  insertNavNode, labelOf, moveHeaderItem, moveNavNode, outdentNavNode,
  presetShell, projectPages, publishChecklist, publishIssueLabel,
  removeNode, seedNavigationIfEmpty,
  shellTemplatePresetOf, shiftNode, toggleAppbarItem, updateHeaderItem,
  updateNavNode, validateShell, withAppearance, withNavigationMode,
  type ShellTemplatePreset,
} from './shellLogic';
import { Btn, SelectField, TextField } from '../../ui';
import { designApi } from '../../api/design';
import { workApi } from '../../formspike/api';
import { normalizeUnifiedPageDefinition } from '../../formspike/normalize';
import { UnifiedPageSchema } from '../../formspike/schema';
import { AntdFormView } from '../AntdFormView';
import { PlaceholderPanel } from './WorkspaceAppWork';
import {
  AccessEditor, accessSummarySentences, accessWarningLabels,
} from './AccessEditor';
import {
  accessFromLegacy, legacyFromAccess, normalizeAccess, serializeAccess,
  validateAccess,
} from './accessLogic';

// Application designer kéo-thả (thay form fix cứng cũ): palette trái
// (Vỏ/Menu/Đích), canvas giữa preview header + sidebar/top navigation là
// drop zone, properties phải theo node/app. HTML5 DnD native + antd sẵn
// có, không thêm dependency; mọi thao tác kéo đều có nút/bàn phím tương
// đương. Dữ liệu: layout.shell{version:1,header,navigation} + projection
// pages[] dual-write khi lưu.

export interface PageModelOption {
  key: string;
  name: string;
  refKey: string;
}

type Selection =
  | { area: 'app' }
  | { area: 'header'; id: string }
  | { area: 'navigation'; id: string };

type DragPayload =
  | { source: 'palette-header'; type: ShellItemType }
  | { source: 'palette-nav'; type: NavNode['type'] }
  | { source: 'palette-target'; kind: NavTargetKind; model?: TargetModelOption }
  | { source: 'header'; id: string }
  | { source: 'navigation'; id: string };

const NODE_ICONS = [
  'appstore', 'dashboard', 'layout', 'home', 'folder', 'team', 'bank',
  'file', 'search', 'user', 'plus', 'bell', 'star', 'inbox', 'form',
  'bar-chart', 'menu', 'tool',
] as const;

function nodeIcon(name: string | null | undefined): ReactNode {
  switch (name) {
    case 'appstore': return <AppstoreOutlined aria-hidden />;
    case 'dashboard': return <DashboardOutlined aria-hidden />;
    case 'home': return <HomeOutlined aria-hidden />;
    case 'folder': return <FolderOutlined aria-hidden />;
    case 'team': return <TeamOutlined aria-hidden />;
    case 'bank': return <BankOutlined aria-hidden />;
    case 'file': return <FileOutlined aria-hidden />;
    case 'search': return <SearchOutlined aria-hidden />;
    case 'user': return <UserOutlined aria-hidden />;
    case 'plus': return <PlusOutlined aria-hidden />;
    case 'bell': return <BellOutlined aria-hidden />;
    case 'star': return <StarOutlined aria-hidden />;
    case 'inbox': return <InboxOutlined aria-hidden />;
    case 'form': return <FormOutlined aria-hidden />;
    case 'bar-chart': return <BarChartOutlined aria-hidden />;
    case 'menu': return <MenuOutlined aria-hidden />;
    case 'tool': return <ToolOutlined aria-hidden />;
    default: return <LayoutOutlined aria-hidden />;
  }
}

const HEADER_PALETTE: { type: ShellItemType; labelKey: MessageKey }[] = [
  { type: 'toolbar', labelKey: 'workspaceApp.dToolbar' },
  { type: 'button', labelKey: 'workspaceApp.dButton' },
  { type: 'iconButton', labelKey: 'workspaceApp.dIconButton' },
  { type: 'search', labelKey: 'workspaceApp.dSearch' },
  { type: 'user', labelKey: 'workspaceApp.dUser' },
  { type: 'logo', labelKey: 'workspaceApp.dLogo' },
  { type: 'title', labelKey: 'workspaceApp.dTitle' },
  { type: 'pageTitle', labelKey: 'workspaceApp.dPageTitle' },
  { type: 'divider', labelKey: 'workspaceApp.dDivider' },
  { type: 'spacer', labelKey: 'workspaceApp.dSpacer' },
];

const NAV_PALETTE: { type: NavNode['type']; labelKey: MessageKey }[] = [
  { type: 'menu', labelKey: 'workspaceApp.dMenu' },
  { type: 'submenu', labelKey: 'workspaceApp.dSubmenu' },
  { type: 'divider', labelKey: 'workspaceApp.dDivider' },
];

const TARGET_PALETTE: { kind: NavTargetKind; labelKey: MessageKey }[] = [
  { kind: 'page', labelKey: 'workspaceApp.dTargetPage' },
  { kind: 'form', labelKey: 'workspaceApp.dTargetForm' },
  { kind: 'report', labelKey: 'workspaceApp.dTargetReport' },
  { kind: 'dashboard', labelKey: 'workspaceApp.dTargetDashboard' },
  { kind: 'caseList', labelKey: 'workspaceApp.dTargetCaseList' },
  { kind: 'taskList', labelKey: 'workspaceApp.dTargetTaskList' },
  { kind: 'action', labelKey: 'workspaceApp.dTargetAction' },
];

function csv(values: string[] | null | undefined): string {
  return (Array.isArray(values) ? values : []).join(', ');
}

function parseCsv(value: string): string[] {
  return [...new Set(value.split(',').map((v) => v.trim()).filter(Boolean))];
}


// R105: preview đích thật trong shell designer — chọn mục menu đã gắn
// Page/Form/Report thì canvas hiện nội dung thật (không skeleton).
function TargetPreview(props: {
  identity: Identity; node: NavNode; locale: 'vi' | 'en';
}) {
  const { identity, node, locale } = props;
  const [pageSchema, setPageSchema] = useState<UnifiedPageSchema | null>(null);
  const [error, setError] = useState<string | null>(null);
  const kind = node.targetKind ?? '';
  const targetKey = node.targetKey ?? '';
  useEffect(() => {
    if (kind !== 'page' || !targetKey) return undefined;
    let cancelled = false;
    setPageSchema(null); setError(null);
    designApi.getModel(identity, targetKey, 'page')
      .then(async (model) => {
        const raw = model.content ? JSON.parse(model.content) : null;
        let schema = raw ? normalizeUnifiedPageDefinition(raw, targetKey) : null;
        if (!schema) {
          // Page seed/template: definition nằm ở runtime API, model
          // design content có thể rỗng.
          const definition = await workApi.getPageDefinition(identity, targetKey);
          schema = normalizeUnifiedPageDefinition(definition, targetKey);
        }
        if (cancelled) return;
        if (!schema) throw new Error('page definition empty');
        setPageSchema(schema);
      })
      .catch((e: unknown) => { if (!cancelled) setError(describeError(e)); });
    return () => { cancelled = true; };
  }, [identity, kind, targetKey]);
  if (!targetKey || node.type !== 'item') return null;
  if (kind === 'form' || kind === 'report' || kind === 'dashboard') {
    return (
      <div className="wa-preview-target" data-target-kind={kind}
        data-target-key={targetKey}
        onClick={(e) => e.stopPropagation()}>
        <PlaceholderPanel identity={identity} locale={locale}
          destination={{ kind: 'placeholder', label: labelOf(node.label, locale),
            targetKind: kind, targetKey,
            targetId: node.targetId ?? undefined,
            targetVersion: node.targetVersion ?? undefined }}
          onNavigate={() => undefined} />
      </div>
    );
  }
  if (kind !== 'page') return null;
  return (
    <div className="wa-preview-target" data-target-kind="page"
      data-target-key={targetKey} onClick={(e) => e.stopPropagation()}>
      {error && <div className="alert error" role="alert">{error}</div>}
      {!error && !pageSchema && <EditorLoading centered />}
      {pageSchema && (
        <AntdFormView identity={identity} schema={pageSchema}
          locale={locale}
          handlers={{ onApiError: (m) => toastError(m) }}
          pageContext={{ temp: {},
            currentUser: { id: identity.user,
              groups: identity.groups.split(',').map((g) => g.trim()).filter(Boolean) },
            route: { appUrl: '', pageUrl: node.path ?? '' } }} />
      )}
    </div>
  );
}

export function WorkspaceAppSettings(props: {
  identity: Identity;
  appKey: string;
  appName: string;
  pageModels?: PageModelOption[];
  targetModels?: TargetModelOption[];
  open: boolean;
  onClose: () => void;
}) {
  const { identity, appKey, open } = props;
  const locale = useLocale();
  const [config, setConfig] = useState<WorkspaceAppConfig | null>(null);
  const [shell, setShellState] = useState<ShellLayout | null>(null);
  const [selection, setSelection] = useState<Selection>({ area: 'app' });
  const [usersAccess, setUsersAccess] = useState('');
  const [groupsAccess, setGroupsAccess] = useState('');
  const [saving, setSaving] = useState(false);
  const [loadError, setLoadError] = useState<string | null>(null);
  const [logoStatus, setLogoStatus] = useState<string | null>(null);
  // R113: chia sẻ/xuất bản/phiên bản/môi trường trong app properties.
  const [packageInfo, setPackageInfo] = useState<{
    currentVersion: number | null; status?: string;
    versions: unknown[];
  } | null>(null);
  const [packageBusy, setPackageBusy] = useState(false);
  const [shareStatus, setShareStatus] = useState<string | null>(null);
  const [environment, setEnvironment] = useState<{
    envKey?: string; displayName?: string; production?: boolean;
    resolved?: boolean;
  } | null>(null);
  useEffect(() => {
    if (!open) return undefined;
    let cancelled = false;
    designApi.getAppPackage(identity, appKey)
      .then((info) => { if (!cancelled) setPackageInfo(info); })
      .catch(() => { if (!cancelled) setPackageInfo(null); });
    fetch('/api/identity/environment/current',
      { credentials: 'same-origin' })
      .then((r) => (r.ok ? r.json() : null))
      .then((body) => {
        if (!cancelled && body) setEnvironment(body);
      })
      .catch(() => undefined);
    return () => { cancelled = true; };
  }, [identity, appKey, open]);
  const [dirty, setDirty] = useState(false);
  const [syncedJson, setSyncedJson] = useState('');
  const [directory, setDirectory] = useState<AccessDirectory>(
    EMPTY_ACCESS_DIRECTORY);

  // Danh ba quyen (nhom/vai tro/nguoi dung/don vi) cho picker;
  // loi tai khong chan thiet ke, picker chi thieu goi y.
  useEffect(() => {
    if (!open) return undefined;
    let cancelled = false;
    fetchAccessDirectory(identity, locale)
      .then((loaded) => { if (!cancelled) setDirectory(loaded); })
      .catch(() => undefined);
    return () => { cancelled = true; };
  }, [identity, open, locale]);
  const [paletteKind, setPaletteKind] = useState<NavTargetKind>('page');
  // R108: device preview của shell designer (chỉ xem, không lưu).
  const [device, setDevice] = useState<'desktop' | 'tablet' | 'mobile'>(
    'desktop');
  const [dropHint, setDropHint] = useState<string | null>(null);
  const dragRef = useRef<DragPayload | null>(null);
  const historyRef = useRef<ShellLayout[]>([]);

  const targets = useMemo<TargetModelOption[]>(() => {
    if (props.targetModels) return props.targetModels;
    return (props.pageModels ?? []).map((m) => ({ ...m, type: 'page' }));
  }, [props.targetModels, props.pageModels]);

  useEffect(() => {
    if (!open || !appKey) return undefined;
    let cancelled = false;
    setConfig(null);
    setShellState(null);
    setLoadError(null);
    setSelection({ area: 'app' });
    setDirty(false);
    historyRef.current = [];
    workspaceAppApi.getConfig(identity, appKey)
      .then((loaded) => {
        if (cancelled) return;
        const layout = normalizeWorkspaceLayout(loaded.layout);
        const pages = sortPages(loaded.pages ?? []).map((page) => ({
          ...page,
          access: page.access ? normalizeAccess(page.access)
            : accessFromLegacy([], page.accessPermissions),
        }));
        const next = {
          ...loaded, layout, pages,
          appAccess: loaded.appAccess
            ? normalizeAccess(loaded.appAccess)
            : accessFromLegacy(loaded.usersAccess ?? [], loaded.groupsAccess ?? []),
        };
        setConfig(next);
        setSyncedJson(JSON.stringify(next));
        setShellState(seedNavigationIfEmpty(effectiveShell(
          { ...layout, shell: loaded.layout?.shell ?? null },
          pages, props.appName || loaded.appName, loaded.icon),
        (props.targetModels ?? (props.pageModels ?? [])
          .map((m) => ({ ...m, type: 'page' as const })))));
        setUsersAccess(csv(loaded.usersAccess));
        setGroupsAccess(csv(loaded.groupsAccess));
      })
      .catch((error: unknown) => {
        // Loi tai (403 khong quyen, 404, mang): hien trang thai loi
        // ro rang thay vi loading vo han.
        if (!cancelled) setLoadError(describeError(error));
      });
    return () => {
      cancelled = true;
    };
    // appName chỉ dùng làm nhãn gieo ban đầu
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [identity, appKey, open]);

  const issues = useMemo(
    () => (shell ? validateShell(shell, targets) : []),
    [shell, targets]);
  const errorCount = issues.filter((i) => i.severity === 'error').length;

  if (!open) return null;

  const setShell = (next: ShellLayout) => {
    if (!shell || next === shell) return;
    historyRef.current = [...historyRef.current.slice(-49), shell];
    setShellState(next);
    setDirty(true);
  };

  const undo = () => {
    const prev = historyRef.current.pop();
    if (prev) {
      setShellState(prev);
      setDirty(true);
    }
  };

  const patchConfig = (partial: Partial<WorkspaceAppConfig>) => {
    setConfig((current) => (current ? { ...current, ...partial } : current));
    setDirty(true);
  };

  const selectedHeader: ShellItem | null = shell
    && selection.area === 'header'
    ? shell.header.find((i) => i.id === selection.id) ?? null : null;
  const selectedNav: NavNode | null = shell
    && selection.area === 'navigation'
    ? findNav(shell.navigation, selection.id)?.node ?? null : null;

  const startDrag = (event: DragEvent, payload: DragPayload) => {
    dragRef.current = payload;
    event.dataTransfer.effectAllowed = 'copyMove';
    try {
      event.dataTransfer.setData('text/plain', JSON.stringify(payload));
    } catch {
      // một số trình duyệt chặn setData ngoài dragstart thật
    }
  };

  const endDrag = () => {
    dragRef.current = null;
    setDropHint(null);
  };

  const allowDrop = (event: DragEvent, hint: string) => {
    if (!dragRef.current) return;
    event.preventDefault();
    event.dataTransfer.dropEffect =
      dragRef.current.source.startsWith('palette') ? 'copy' : 'move';
    if (dropHint !== hint) setDropHint(hint);
  };

  /** Chèn node đích/palette vào cha đích; trả id node mới hoặc null. */
  const insertFromPalette = (
    payload: DragPayload, parentId: string | null, index: number,
  ): string | null => {
    if (!shell) return null;
    if (payload.source === 'palette-nav') {
      const node = createNavNode(payload.type);
      const next = insertNavNode(shell, node, parentId, index);
      if (next === shell) {
        toastWarning(tr('workspaceApp.dDropRejected'));
        return null;
      }
      setShell(next);
      return node.id;
    }
    if (payload.source === 'palette-target') {
      // Gắn đích đã có trong menu: chọn mục sẵn có thay vì tạo trùng
      // (duplicatePageTarget chặn save), preview hiện ngay nội dung.
      if (payload.model) {
        const existing = flattenNav(shell.navigation).find(({ node }) =>
          node.type === 'item' && node.targetKind === payload.kind
          && node.targetKey === (payload.model!.refKey || payload.model!.key));
        if (existing) return existing.node.id;
      }
      const node = createNavNode('item', payload.kind, payload.model);
      if (!payload.model && payload.kind === 'caseList') {
        node.label = { vi: 'Hồ sơ', en: 'Cases' };
        node.path = uniqueNavPath(shell, 'ho-so');
      }
      if (!payload.model && payload.kind === 'taskList') {
        node.label = { vi: 'Việc của tôi', en: 'My tasks' };
        node.targetKey = 'mine';
        node.path = uniqueNavPath(shell, 'viec');
      }
      if (!payload.model && payload.kind === 'action') {
        node.label = { vi: 'Tạo hồ sơ', en: 'Create case' };
        node.path = uniqueNavPath(shell, 'tao-ho-so');
      }
      if (node.path) node.path = uniqueNavPath(shell, node.path, node.id);
      const next = insertNavNode(shell, node, parentId, index);
      if (next === shell) {
        toastWarning(tr('workspaceApp.dDropRejected'));
        return null;
      }
      setShell(next);
      return node.id;
    }
    return null;
  };

  const dropOnNav = (
    event: DragEvent, parentId: string | null, index: number,
  ) => {
    event.preventDefault();
    event.stopPropagation();
    const payload = dragRef.current;
    endDrag();
    if (!payload || !shell) return;
    if (payload.source === 'navigation') {
      const found = findNav(shell.navigation, payload.id);
      if (!found) return;
      let targetIndex = index;
      if (found.parentId === parentId && found.index < index) {
        targetIndex = index - 1;
      }
      const next = moveNavNode(shell, payload.id, parentId, targetIndex);
      if (next === shell && found.parentId !== parentId) {
        toastWarning(tr('workspaceApp.dDropRejected'));
      }
      setShell(next);
      setSelection({ area: 'navigation', id: payload.id });
      return;
    }
    const newId = insertFromPalette(payload, parentId, index);
    if (newId) setSelection({ area: 'navigation', id: newId });
  };

  const dropOnHeader = (event: DragEvent, index: number) => {
    event.preventDefault();
    event.stopPropagation();
    const payload = dragRef.current;
    endDrag();
    if (!payload || !shell) return;
    if (payload.source === 'palette-header') {
      const item = createShellItem(payload.type);
      if (payload.type === 'title') {
        item.label = { vi: props.appName, en: props.appName };
      }
      const next = insertHeaderItem(shell, item, index);
      if (next === shell) {
        toastWarning(tr('workspaceApp.dSingletonExists'));
        return;
      }
      setShell(next);
      setSelection({ area: 'header', id: item.id });
    } else if (payload.source === 'header') {
      const from = shell.header.findIndex((i) => i.id === payload.id);
      const target = from >= 0 && from < index ? index - 1 : index;
      setShell(moveHeaderItem(shell, payload.id, target));
      setSelection({ area: 'header', id: payload.id });
    }
  };

  /** Click palette = thêm nhanh (không kéo vẫn dùng được). */
  const addFromPalette = (payload: DragPayload) => {
    if (!shell) return;
    if (payload.source === 'palette-header') {
      const item = createShellItem(payload.type);
      if (payload.type === 'title') {
        item.label = { vi: props.appName, en: props.appName };
      }
      const next = insertHeaderItem(shell, item, shell.header.length);
      if (next === shell) {
        toastWarning(tr('workspaceApp.dSingletonExists'));
        return;
      }
      setShell(next);
      setSelection({ area: 'header', id: item.id });
      return;
    }
    const container = selectedNav
      && (selectedNav.type === 'menu' || selectedNav.type === 'submenu')
      ? selectedNav : null;
    if (payload.source === 'palette-nav' && payload.type === 'submenu'
      && container?.type !== 'menu') {
      toastWarning(tr('workspaceApp.dSubmenuNeedsMenu'));
      return;
    }
    const parentId = payload.source === 'palette-nav'
      && payload.type === 'menu' ? null : container?.id ?? null;
    const index = parentId
      ? container?.children.length ?? 0 : shell.navigation.length;
    const newId = insertFromPalette(payload, parentId, index);
    if (newId) setSelection({ area: 'navigation', id: newId });
  };

  const nodeKeyDown = (
    event: KeyboardEvent, area: 'header' | 'navigation', id: string,
  ) => {
    if (!shell) return;
    const handled = () => {
      event.preventDefault();
      event.stopPropagation();
    };
    if (event.key === 'ArrowUp') {
      handled();
      setShell(shiftNode(shell, area, id, -1));
    } else if (event.key === 'ArrowDown') {
      handled();
      setShell(shiftNode(shell, area, id, 1));
    } else if (event.key === 'ArrowRight' && area === 'navigation') {
      handled();
      setShell(indentNavNode(shell, id));
    } else if (event.key === 'ArrowLeft' && area === 'navigation') {
      handled();
      setShell(outdentNavNode(shell, id));
    } else if (event.key === 'Delete') {
      handled();
      setShell(removeNode(shell, area, id));
      setSelection({ area: 'app' });
    } else if ((event.ctrlKey || event.metaKey)
      && event.key.toLowerCase() === 'd') {
      handled();
      const dup = duplicateNode(shell, area, id);
      if (dup.newId) {
        setShell(dup.shell);
        setSelection({ area, id: dup.newId });
      }
    }
  };

  const requestClose = () => {
    if (dirty && !window.confirm(tr('workspaceApp.dDiscardConfirm'))) {
      return;
    }
    props.onClose();
  };

  const applyPreset = (kind: WorkspaceAppKind) => {
    if (!config || !shell) return;
    // Preset gieo lai toan bo shell: hoi truoc khi ghi de ban dang sua.
    if ((dirty || shell.navigation.length > 0)
      && !window.confirm(tr('workspaceApp.dPresetConfirm'))) {
      return;
    }
    const pages = projectPages(shell);
    setShell(presetShell(
      kind, config.layout, pages, props.appName, config.icon));
    patchConfig({
      layout: { ...config.layout, appKind: kind },
    });
    setSelection({ area: 'app' });
  };

  const save = async () => {
    if (!config || !shell || saving) return;
    if (errorCount > 0) {
      toastWarning(tr('workspaceApp.dFixErrors', [errorCount]));
      return;
    }
    const policies = [
      config.appAccess ?? accessFromLegacy([], []),
      ...config.pages.map(
        (page) => page.access ?? accessFromLegacy([], [])),
    ];
    if (policies.some((policy) => validateAccess(policy).length)) {
      toastError(tr('workspaceApp.accessInvalid'));
      return;
    }
    setSaving(true);
    try {
      const layout = deriveLegacyLayout(config.layout, shell);
      const appAccess = serializeAccess(policies[0]);
      const legacy = legacyFromAccess(appAccess);
      // Projection shell + access/rowAccess từng page đã khai ở
      // properties node page (config.pages là nơi giữ access).
      const pages = projectPages(shell).map((page) => {
        const kept = config.pages.find(
          (sent) => sent.pageKey === page.pageKey);
        const access = serializeAccess(
          kept?.access ?? accessFromLegacy([], page.accessPermissions));
        return {
          ...page, access,
          accessPermissions: legacyFromAccess(access).groups,
        };
      });
      const saved = await workspaceAppApi.saveConfig(identity, appKey, {
        ...config,
        expectedVersion: config.version,
        appAccess,
        usersAccess: legacy.users.length || appAccess.mode === 'restricted'
          ? legacy.users : parseCsv(usersAccess),
        groupsAccess: legacy.groups.length || appAccess.mode === 'restricted'
          ? legacy.groups : parseCsv(groupsAccess),
        pages,
        layout,
      });
      const savedLayout = normalizeWorkspaceLayout(saved.layout);
      const next = {
        ...saved, layout: savedLayout,
        appAccess: saved.appAccess
          ? normalizeAccess(saved.appAccess) : appAccess,
        pages: sortPages(saved.pages).map((page) => ({
          ...page,
          access: page.access ? normalizeAccess(page.access)
            : accessFromLegacy([], page.accessPermissions),
        })),
      };
      setConfig(next);
      setSyncedJson(JSON.stringify(next));
      // Backend chưa trả shell (bản cũ) thì giữ shell đang sửa, chỉ cập
      // nhật version để lần lưu sau không xung đột.
      if (saved.layout?.shell) {
        setShellState(effectiveShell(
          { ...savedLayout, shell: saved.layout.shell },
          saved.pages, props.appName, saved.icon));
      }
      historyRef.current = [];
      setDirty(false);
      toastSuccess(tr('workspaceApp.workspaceApp'));
    } catch (error) {
      toastError(describeError(error));
    } finally {
      setSaving(false);
    }
  };

  const synced = config !== null && !dirty
    && JSON.stringify(config) === syncedJson;
  const menuPages = (config?.pages ?? []).map((page) => ({
    id: page.pageKey,
    label: labelOf(page.label, locale) || page.pageKey,
  }));
  const accessSummary = (policy: AccessPolicy) => (
    <div className="wa-access-summary" aria-live="polite">
      <h4>{tr('workspaceApp.accessSummary')}</h4>
      {accessSummarySentences(policy, directory, menuPages)
        .map((sentence, index) => <p key={index}>{sentence}</p>)}
      {accessWarningLabels(policy).map((warning) => (
        <p key={warning} className="wa-access-warning">{warning}</p>
      ))}
      {synced && <p>{tr('workspaceApp.accessSynced')}</p>}
    </div>
  );
  const patchAppAccess = (appAccess: AccessPolicy) => {
    patchConfig({ appAccess });
    const legacy = legacyFromAccess(appAccess);
    setUsersAccess(csv(legacy.users));
    setGroupsAccess(csv(legacy.groups));
  };
  const patchPageAccess = (pageKey: string, access: AccessPolicy) => {
    if (!config) return;
    const exists = config.pages.some((page) => page.pageKey === pageKey);
    patchConfig({
      pages: exists
        ? config.pages.map((page) => (page.pageKey === pageKey
          ? {
            ...page, access,
            accessPermissions: legacyFromAccess(access).groups,
          } : page))
        : [...config.pages, {
          pageKey, urlSegment: slugify(pageKey),
          label: { vi: pageKey, en: pageKey },
          order: (config.pages.length + 1) * 10,
          accessPermissions: legacyFromAccess(access).groups,
          access, icon: 'layout', menuGroup: null, hidden: false,
        }],
    });
  };

  const kindTargets = targets.filter((target) => (paletteKind === 'dashboard'
    ? target.type === 'dashboardComponent'
    : target.type === paletteKind));

  return (
    <div
      className="wa-designer"
      role="dialog"
      aria-modal="true"
      aria-label={tr('workspaceApp.dDesigner')}
      data-region="workspace-app.designer"
      onKeyDown={(event) => {
        const target = event.target as HTMLElement;
        const editing = target.tagName === 'INPUT'
          || target.tagName === 'TEXTAREA'
          || target.tagName === 'SELECT'
          || target.isContentEditable;
        if ((event.ctrlKey || event.metaKey)
          && event.key.toLowerCase() === 's') {
          event.preventDefault();
          void save();
          return;
        }
        // Trong o nhap lieu, Ctrl+Z/Escape thuoc ve o nhap, khong
        // hoan tac shell hay dong designer lam mat thay doi.
        if (editing) return;
        if ((event.ctrlKey || event.metaKey)
          && event.key.toLowerCase() === 'z') {
          event.preventDefault();
          undo();
        }
        if (event.key === 'Escape') requestClose();
      }}
    >
      <header className="wa-designer-bar">
        <span className="wa-designer-title">
          {nodeIcon(config?.icon)}
          <strong>{props.appName}</strong>
          {dirty && <span className="wa-designer-dot" aria-label={tr('workspaceApp.dUnsaved')} />}
        </span>
        {/* Loại ứng dụng không còn ở UI chính: preset chỉ là mẫu
            khởi tạo khi app chưa có menu (properties của app). */}
        <span className="wa-device-switch" role="group"
          aria-label={locale === 'en' ? 'Device preview' : 'Xem theo thiết bị'}>
          {([
            ['desktop', <DesktopOutlined aria-hidden key="d" />, 'Desktop'],
            ['tablet', <TabletOutlined aria-hidden key="t" />, 'Tablet'],
            ['mobile', <MobileOutlined aria-hidden key="m" />, 'Mobile'],
          ] as const).map(([value, icon, text]) => (
            <button key={value} type="button" title={text}
              aria-label={text} aria-pressed={device === value}
              className={device === value ? 'active' : ''}
              onClick={() => setDevice(value)}>{icon}</button>
          ))}
        </span>
        <span className="wa-designer-bar-actions">
          <IconBtn label={tr('workspaceApp.dUndo')} onClick={undo}>
            <UndoOutlined aria-hidden />
          </IconBtn>
          <Btn variant="primary" size="sm" disabled={!config || saving}
            icon={<SaveOutlined aria-hidden />} dataIcon="save"
            onClick={() => void save()}>
            {tr('common.save')}
          </Btn>
          <IconBtn label={tr('common.close')} onClick={requestClose}>
            <CloseOutlined aria-hidden />
          </IconBtn>
        </span>
      </header>

      {loadError ? (
        <div className="wa-designer-load-error" role="alert">
          <p>{loadError}</p>
          <Btn variant="ghost" size="sm" onClick={props.onClose}>
            {tr('common.close')}
          </Btn>
        </div>
      ) : !config || !shell ? (
        <EditorLoading centered />
      ) : (
        <div className="wa-designer-body">
          <aside className="wa-designer-palette"
            aria-label={tr('workspaceApp.dPalette')}>
            <h3>{tr('workspaceApp.dGroupShell')}</h3>
            <div className="wa-palette-grid">
              {HEADER_PALETTE.map(({ type, labelKey }) => (
                <button key={type} type="button" draggable
                  className="wa-palette-item"
                  onDragStart={(e) => startDrag(
                    e, { source: 'palette-header', type })}
                  onDragEnd={endDrag}
                  onClick={() => addFromPalette(
                    { source: 'palette-header', type })}>
                  {nodeIcon(paletteIcon(type))}
                  <span>{tr(labelKey)}</span>
                </button>
              ))}
            </div>
            <h3>{tr('workspaceApp.dGroupMenu')}</h3>
            <div className="wa-palette-grid">
              {NAV_PALETTE.map(({ type, labelKey }) => (
                <button key={type} type="button" draggable
                  className="wa-palette-item"
                  onDragStart={(e) => startDrag(
                    e, { source: 'palette-nav', type })}
                  onDragEnd={endDrag}
                  onClick={() => addFromPalette(
                    { source: 'palette-nav', type })}>
                  {nodeIcon(type === 'divider' ? 'menu' : 'folder')}
                  <span>{tr(labelKey)}</span>
                </button>
              ))}
            </div>
            <h3>{tr('workspaceApp.dGroupTarget')}</h3>
            <p className="wa-designer-empty">
              Menu chính chỉ thêm Trang. Biểu mẫu mở bằng hành động
              “Mở biểu mẫu” trên Trang (modal/drawer), Báo cáo bằng
              hành động “Xuất báo cáo” (PDF/XLSX).
            </p>
            <div className="wa-palette-grid">
              {TARGET_PALETTE.filter(({ kind }) => kind !== 'form'
                && kind !== 'report').map(({ kind, labelKey }) => (
                <button key={kind} type="button" draggable
                  className={`wa-palette-item${paletteKind === kind ? ' active' : ''}`}
                  aria-pressed={paletteKind === kind}
                  onDragStart={(e) => startDrag(
                    e, { source: 'palette-target', kind })}
                  onDragEnd={endDrag}
                  onClick={() => {
                    setPaletteKind(kind);
                    if (kind === 'caseList' || kind === 'taskList'
                      || kind === 'action') {
                      addFromPalette({ source: 'palette-target', kind });
                    }
                  }}>
                  {nodeIcon(kind === 'report' ? 'report'
                    : kind === 'dashboard' ? 'dashboard'
                      : kind === 'form' ? 'form' : 'layout')}
                  <span>{tr(labelKey)}</span>
                </button>
              ))}
            </div>
            <details className="wa-palette-legacy">
              <summary>
                {locale === 'en'
                  ? 'Legacy menu: Form/Report'
                  : 'Menu kiểu cũ: Biểu mẫu/Báo cáo'}
              </summary>
              <p className="wa-designer-empty">
                {locale === 'en'
                  ? 'Still renders, but prefer an action on a Page.'
                  : 'Vẫn hiển thị, nhưng nên chuyển thành hành động trên Trang.'}
              </p>
              <div className="wa-palette-grid">
                {TARGET_PALETTE.filter(({ kind }) => kind === 'form'
                  || kind === 'report').map(({ kind, labelKey }) => (
                  <button key={kind} type="button" draggable
                    className={`wa-palette-item${paletteKind === kind ? ' active' : ''}`}
                    aria-pressed={paletteKind === kind}
                    onDragStart={(e) => startDrag(
                      e, { source: 'palette-target', kind })}
                    onDragEnd={endDrag}
                    onClick={() => setPaletteKind(kind)}>
                    {nodeIcon(kind === 'report' ? 'report' : 'form')}
                    <span>{tr(labelKey)} · {locale === 'en' ? 'legacy' : 'cũ'}</span>
                  </button>
                ))}
              </div>
            </details>
            {(paletteKind === 'page' || paletteKind === 'form'
              || paletteKind === 'report' || paletteKind === 'dashboard') && (
              <div className="wa-palette-detail"
                aria-label={tr('workspaceApp.dTargetDetail')}>
                {kindTargets.length === 0 && (
                  <p className="wa-designer-empty">
                    {tr('workspaceApp.dNoTargets')}
                  </p>
                )}
                {kindTargets.map((model) => (
                  <button key={`${model.type}/${model.key}`} type="button"
                    draggable className="wa-palette-model"
                    title={model.refKey || model.key}
                    onDragStart={(e) => startDrag(e, {
                      source: 'palette-target', kind: paletteKind, model,
                    })}
                    onDragEnd={endDrag}
                    onClick={() => addFromPalette({
                      source: 'palette-target', kind: paletteKind, model,
                    })}>
                    {nodeIcon(paletteKind === 'report' ? 'report'
                      : paletteKind === 'dashboard' ? 'dashboard'
                        : paletteKind === 'form' ? 'form' : 'layout')}
                    <span>{model.name}</span>
                  </button>
                ))}
              </div>
            )}
          </aside>

          <main className={`wa-designer-canvas device-${device}`}
            aria-label={tr('common.preview')}
            onClick={() => setSelection({ area: 'app' })}>
            <div className={`wa-preview device-${device}${
              appearanceOf(shell).sidebarGrouped ? '' : ' ungrouped'}${
              appearanceOf(shell).sidebarShowIcons ? '' : ' no-icons'}`}
              data-device={device} style={{
              ['--wa-accent' as string]:
                appearanceOf(shell).accentColor
                ?? workspaceTheme(config.theme).accent,
              ['--wa-menu-bg' as string]:
                workspaceTheme(config.theme).menuBg,
              ['--wa-header-bg' as string]:
                workspaceTheme(config.theme).headerBg,
              ['--wa-active-bg' as string]:
                workspaceTheme(config.theme).activeBg,
              ['--wa-text' as string]:
                workspaceTheme(config.theme).text,
              ['--wa-muted' as string]:
                workspaceTheme(config.theme).muted,
            }}>
              <div
                className={`wa-preview-header${dropHint === 'header' ? ' drop' : ''}${appearanceOf(shell).appbarSticky ? ' sticky' : ''}`}
                aria-label={tr('workspaceApp.sectionHeader')}
                onDragOver={(e) => allowDrop(e, 'header')}
                onDrop={(e) => dropOnHeader(e, shell.header.length)}
              >
                {shell.header.length === 0 && (
                  <span className="wa-designer-empty">
                    {tr('workspaceApp.dDropHeader')}
                  </span>
                )}
                {shell.header.map((item, index) => (
                  <span key={item.id} className="wa-preview-header-slot">
                    <span
                      className={`wa-drop-line vertical${dropHint === `h-${index}` ? ' on' : ''}`}
                      onDragOver={(e) => allowDrop(e, `h-${index}`)}
                      onDrop={(e) => dropOnHeader(e, index)}
                    />
                    {renderHeaderItem(item, index)}
                  </span>
                ))}
                <span
                  className={`wa-drop-line vertical${dropHint === `h-${shell.header.length}` ? ' on' : ''}`}
                  onDragOver={(e) => allowDrop(e, `h-${shell.header.length}`)}
                  onDrop={(e) => dropOnHeader(e, shell.header.length)}
                />
              </div>
              <div className={`wa-preview-body preset-${config.layout.preset}`}>
                {(config.layout.preset === 'top'
                  || config.layout.preset === 'left-top') && (
                  <nav className="wa-preview-topnav"
                    aria-label={tr('workspaceApp.sectionNavigation')}>
                    {shell.navigation.map((node) => (
                      <span key={node.id} className="wa-preview-top-item">
                        {renderNavNode(node, null, 1, true)}
                      </span>
                    ))}
                  </nav>
                )}
                {(config.layout.preset === 'left'
                  || config.layout.preset === 'left-top'
                  || config.layout.preset === 'none') && (
                  <nav className={`wa-preview-sidebar${
                      config.layout.defaultCollapsed
                      && appearanceOf(shell).sidebarCollapsible
                        ? ' collapsed' : ''}`}
                    aria-label={tr('workspaceApp.sectionNavigation')}
                    style={{ width: config.layout.defaultCollapsed
                      && appearanceOf(shell).sidebarCollapsible
                      ? 64 : Math.max(284, config.layout.sidebarWidth) }}
                    onDragOver={(e) => allowDrop(e, 'nav-root')}
                    onDrop={(e) => dropOnNav(
                      e, null, shell.navigation.length)}
                  >
                    {shell.navigation.length === 0 && (
                      <span className="wa-designer-empty">
                        {tr('workspaceApp.dDropMenu')}
                      </span>
                    )}
                    {shell.navigation.map((node, index) => (
                      <span key={node.id}>
                        <span
                          className={`wa-drop-line${dropHint === `n-root-${index}` ? ' on' : ''}`}
                          onDragOver={(e) => allowDrop(e, `n-root-${index}`)}
                          onDrop={(e) => dropOnNav(e, null, index)}
                        />
                        {renderNavNode(node, null, 1, false)}
                      </span>
                    ))}
                    <span
                      className={`wa-drop-line${dropHint === 'n-root-end' ? ' on' : ''}`}
                      onDragOver={(e) => allowDrop(e, 'n-root-end')}
                      onDrop={(e) => dropOnNav(
                        e, null, shell.navigation.length)}
                    />
                  </nav>
                )}
                <section className="wa-preview-content">
                  <div className="wa-preview-content-title">
                    {selectedNav
                      ? labelOf(selectedNav.label, locale)
                      : props.appName}
                  </div>
                  {shell.navigationMode === 'treeButtons' ? (
                    <div className="wa-preview-button-grid">
                      {flattenNav(shell.navigation)
                        .filter(({ node }) => node.type === 'item'
                          && !node.hidden)
                        .map(({ node }) => (
                          <button key={node.id} type="button"
                            className="wa-preview-button"
                            onClick={(event) => {
                              event.stopPropagation();
                              setSelection({
                                area: 'navigation', id: node.id,
                              });
                            }}>
                            {nodeIcon(node.icon)}
                            <span>{labelOf(node.label, locale)}</span>
                            {node.badge && node.badge !== 'none' && (
                              <Badge dot size="small" />
                            )}
                          </button>
                        ))}
                    </div>
                  ) : selectedNav && selectedNav.type === 'item'
                    && selectedNav.targetKey ? (
                    <TargetPreview identity={identity} node={selectedNav}
                      locale={locale} />
                  ) : (
                    <>
                      <div className="wa-skeleton wide" />
                      <div className="wa-skeleton" />
                      <div className="wa-skeleton narrow" />
                    </>
                  )}
                </section>
              </div>
            </div>
            {issues.length > 0 && (
              <div className="wa-designer-issues" role="status">
                {issues.slice(0, 6).map((issue, i) => (
                  <button key={`${issue.code}-${i}`} type="button"
                    className={`wa-issue ${issue.severity}`}
                    onClick={() => {
                      if (!issue.nodeId) return;
                      if (shell.header.some((h) => h.id === issue.nodeId)) {
                        setSelection({ area: 'header', id: issue.nodeId });
                      } else {
                        setSelection(
                          { area: 'navigation', id: issue.nodeId });
                      }
                    }}>
                    {tr(`workspaceApp.dIssue_${issue.code}` as never)}
                  </button>
                ))}
              </div>
            )}
          </main>

          <aside className="wa-designer-props"
            aria-label={tr('common.properties')}>
            {selectedHeader && renderHeaderProps(selectedHeader)}
            {selectedNav && renderNavProps(selectedNav)}
            {!selectedHeader && !selectedNav && renderAppProps()}
          </aside>
        </div>
      )}
    </div>
  );

  function paletteIcon(type: ShellItemType): string {
    switch (type) {
      case 'search': return 'search';
      case 'user': return 'user';
      case 'logo': return 'appstore';
      case 'button': return 'plus';
      case 'iconButton': return 'bell';
      case 'toolbar': return 'tool';
      case 'divider': return 'menu';
      default: return 'layout';
    }
  }

  function uniqueNavPath(
    current: ShellLayout, base: string, selfId?: string,
  ): string {
    const taken = new Set(flattenNav(current.navigation)
      .filter((f) => f.node.id !== selfId)
      .map((f) => f.node.path).filter(Boolean));
    const slug = slugify(base);
    if (!taken.has(slug)) return slug;
    let n = 2;
    while (taken.has(`${slug}-${n}`)) n += 1;
    return `${slug}-${n}`;
  }

  function renderHeaderItem(item: ShellItem, index: number): ReactNode {
    if (!shell) return null;
    const selected = selection.area === 'header'
      && selection.id === item.id;
    const labelText = labelOf(item.label, locale);
    const common = {
      draggable: true,
      tabIndex: 0,
      role: 'button' as const,
      'aria-label': labelText || tr(`workspaceApp.d${capitalize(item.type)}` as never),
      className: `wa-preview-header-item type-${item.type}${selected ? ' selected' : ''}`,
      onClick: (e: MouseEvent) => {
        e.stopPropagation();
        setSelection({ area: 'header', id: item.id });
      },
      onDragStart: (e: DragEvent) => startDrag(
        e, { source: 'header', id: item.id }),
      onDragEnd: endDrag,
      onDragOver: (e: DragEvent) => allowDrop(e, `h-${index + 1}`),
      onDrop: (e: DragEvent) => dropOnHeader(e, index + 1),
      onKeyDown: (e: KeyboardEvent) => nodeKeyDown(e, 'header', item.id),
    };
    switch (item.type) {
      case 'spacer':
        return <span key={item.id} {...common} className={`${common.className} spacer`} />;
      case 'divider':
        return <span key={item.id} {...common} className={`${common.className} divider`} />;
      case 'logo':
        return (
          <span key={item.id} {...common}>
            {item.logoUrl
              ? <img className="wa-logo-img" src={item.logoUrl}
                  alt={labelText || props.appName} />
              : nodeIcon(item.icon || 'appstore')}
            {labelText && <strong>{labelText}</strong>}
          </span>
        );
      case 'title':
        return (
          <span key={item.id} {...common}>
            <strong>{labelText || props.appName}</strong>
          </span>
        );
      case 'pageTitle':
        return (
          <span key={item.id} {...common}>
            {selectedNav ? labelOf(selectedNav.label, locale)
              : tr('workspaceApp.dPageTitle')}
          </span>
        );
      case 'search':
        return (
          <span key={item.id} {...common} className={`${common.className} search`}>
            <SearchOutlined aria-hidden />
            <span>{labelText || tr('workspaceApp.dSearch')}</span>
          </span>
        );
      case 'user':
        return (
          <span key={item.id} {...common} className={`${common.className} user`}>
            <span className="wa-avatar"><UserOutlined aria-hidden /></span>
          </span>
        );
      case 'toolbar':
        return (
          <span key={item.id} {...common} className={`${common.className} toolbar`}>
            <ToolOutlined aria-hidden />
            <span>{labelText || tr('workspaceApp.dToolbar')}</span>
          </span>
        );
      case 'iconButton':
        return (
          <span key={item.id} {...common} title={labelText}>
            <Badge dot={Boolean(item.badge)} size="small">
              <span className="wa-icon-chip">{nodeIcon(item.icon)}</span>
            </Badge>
          </span>
        );
      default:
        return (
          <span key={item.id} {...common}
            className={`${common.className} button variant-${item.variant ?? 'default'}`}>
            {item.icon && nodeIcon(item.icon)}
            <span>{labelText}</span>
            {item.badge && <Badge dot size="small" />}
          </span>
        );
    }
  }

  function renderNavNode(
    node: NavNode, parentId: string | null, depth: number, top: boolean,
  ): ReactNode {
    if (!shell) return null;
    const selected = selection.area === 'navigation'
      && selection.id === node.id;
    const isContainer = node.type === 'menu' || node.type === 'submenu';
    const labelText = labelOf(node.label, locale);
    const row = (
      <span
        draggable
        tabIndex={0}
        role="button"
        aria-label={labelText || tr('workspaceApp.dDivider')}
        aria-pressed={selected}
        className={`wa-preview-nav-item type-${node.type}${selected ? ' selected' : ''}${node.hidden ? ' hidden-node' : ''}${dropHint === `into-${node.id}` ? ' drop-into' : ''}`}
        style={top ? undefined : { paddingLeft: 8 + (depth - 1) * 18 }}
        onClick={(e) => {
          e.stopPropagation();
          setSelection({ area: 'navigation', id: node.id });
        }}
        onDragStart={(e) => startDrag(
          e, { source: 'navigation', id: node.id })}
        onDragEnd={endDrag}
        onDragOver={(e) => {
          const payload = dragRef.current;
          if (!payload) return;
          const rect = (e.currentTarget as HTMLElement)
            .getBoundingClientRect();
          const ratio = rect.height
            ? (e.clientY - rect.top) / rect.height : 0.5;
          if (isContainer && ratio > 0.3 && ratio < 0.75
            && canAcceptInto(payload, node, depth)) {
            allowDrop(e, `into-${node.id}`);
          } else if (ratio <= 0.5) {
            const siblings = parentId
              ? findNav(shell.navigation, parentId)?.node.children ?? []
              : shell.navigation;
            const index = siblings.findIndex((n) => n.id === node.id);
            allowDrop(e, `n-${parentId ?? 'root'}-${index}`);
          } else {
            const siblings = parentId
              ? findNav(shell.navigation, parentId)?.node.children ?? []
              : shell.navigation;
            const index = siblings.findIndex((n) => n.id === node.id);
            allowDrop(e, `n-${parentId ?? 'root'}-${index + 1}`);
          }
        }}
        onDrop={(e) => {
          const hint = dropHint;
          if (hint === `into-${node.id}`) {
            dropOnNav(e, node.id, node.children.length);
            return;
          }
          const siblings = parentId
            ? findNav(shell.navigation, parentId)?.node.children ?? []
            : shell.navigation;
          const index = siblings.findIndex((n) => n.id === node.id);
          const after = hint === `n-${parentId ?? 'root'}-${index + 1}`;
          dropOnNav(e, parentId, after ? index + 1 : index);
        }}
        onKeyDown={(e) => nodeKeyDown(e, 'navigation', node.id)}
      >
        {node.type === 'divider' ? (
          <span className="wa-nav-divider" />
        ) : (
          <>
            {appearanceOf(shell).sidebarShowIcons && (
              <span className="wa-nav-icon">{nodeIcon(node.icon)}</span>)}
            <span className="wa-nav-label">{labelText}</span>
            {node.type === 'item' && node.targetKind
              && node.targetKind !== 'page' && (
              <span className="wa-nav-kind"
                title={node.targetKind === 'form'
                  || node.targetKind === 'report'
                  ? (locale === 'en'
                    ? 'Legacy menu item — open from a Page action'
                    : 'Mục menu kiểu cũ — nên mở bằng hành động từ Trang')
                  : undefined}>
                {tr(TARGET_PALETTE.find(
                  (t) => t.kind === node.targetKind)?.labelKey
                  ?? 'workspaceApp.dTargetPage')}
                {(node.targetKind === 'form'
                  || node.targetKind === 'report')
                  && ` · ${locale === 'en' ? 'legacy' : 'cũ'}`}
              </span>
            )}
            {node.badge && appearanceOf(shell).sidebarShowBadges
              && <Badge dot size="small" />}
            {node.hidden && (
              <span className="wa-nav-hidden"
                title={tr('workspaceApp.hiddenPage')}>◌</span>
            )}
          </>
        )}
      </span>
    );
    if (top || !isContainer) return row;
    return (
      <span key={node.id} className="wa-preview-nav-group">
        {row}
        {node.children.map((child, index) => (
          <span key={child.id}>
            <span
              className={`wa-drop-line indent${dropHint === `n-${node.id}-${index}` ? ' on' : ''}`}
              style={{ marginLeft: depth * 18 }}
              onDragOver={(e) => allowDrop(e, `n-${node.id}-${index}`)}
              onDrop={(e) => dropOnNav(e, node.id, index)}
            />
            {renderNavNode(child, node.id, depth + 1, false)}
          </span>
        ))}
        <span
          className={`wa-drop-line indent${dropHint === `n-${node.id}-${node.children.length}` ? ' on' : ''}`}
          style={{ marginLeft: depth * 18 }}
          onDragOver={(e) => allowDrop(
            e, `n-${node.id}-${node.children.length}`)}
          onDrop={(e) => dropOnNav(e, node.id, node.children.length)}
        />
        {node.children.length === 0 && (
          <span className="wa-designer-empty indent"
            style={{ marginLeft: depth * 18 }}>
            {tr('workspaceApp.dDropHere')}
          </span>
        )}
      </span>
    );
  }

  function canAcceptInto(
    payload: DragPayload, parent: NavNode, parentDepth: number,
  ): boolean {
    if (payload.source === 'navigation' && shell) {
      const found = findNav(shell.navigation, payload.id);
      return found ? canDropNav(found.node, parent, parentDepth) : false;
    }
    if (payload.source === 'palette-nav') {
      return canDropNav(createNavNode(payload.type), parent, parentDepth);
    }
    if (payload.source === 'palette-target') {
      return canDropNav(
        createNavNode('item', payload.kind), parent, parentDepth);
    }
    return false;
  }

  function capitalize(value: string): string {
    return value.charAt(0).toUpperCase() + value.slice(1);
  }

  function nodeActions(area: 'header' | 'navigation', id: string) {
    if (!shell) return null;
    return (
      <div className="wa-node-actions" role="group"
        aria-label={tr('workspaceApp.dNodeActions')}>
        <IconBtn label={tr('common.up')}
          onClick={() => setShell(shiftNode(shell, area, id, -1))}>
          <ArrowUpOutlined aria-hidden />
        </IconBtn>
        <IconBtn label={tr('common.down')}
          onClick={() => setShell(shiftNode(shell, area, id, 1))}>
          <ArrowDownOutlined aria-hidden />
        </IconBtn>
        {area === 'navigation' && (
          <>
            <IconBtn label={tr('workspaceApp.dIndent')}
              onClick={() => setShell(indentNavNode(shell, id))}>
              <MenuOutlined aria-hidden />
            </IconBtn>
            <IconBtn label={tr('workspaceApp.dOutdent')}
              onClick={() => setShell(outdentNavNode(shell, id))}>
              <ProfileOutlined aria-hidden />
            </IconBtn>
          </>
        )}
        <IconBtn label={tr('common.duplicate')} onClick={() => {
          const dup = duplicateNode(shell, area, id);
          if (dup.newId) {
            setShell(dup.shell);
            setSelection({ area, id: dup.newId });
          } else {
            toastWarning(tr('workspaceApp.dSingletonExists'));
          }
        }}>
          <CopyOutlined aria-hidden />
        </IconBtn>
        <IconBtn label={tr('common.delete')} danger onClick={() => {
          setShell(removeNode(shell, area, id));
          setSelection({ area: 'app' });
        }}>
          <DeleteOutlined aria-hidden />
        </IconBtn>
      </div>
    );
  }

  function iconPicker(
    value: string | null, onChange: (icon: string | null) => void,
    icons: readonly string[] = NODE_ICONS,
  ) {
    return (
      <div className="field">
        <label>{tr('common.icon')}</label>
        <div className="wa-icon-picker" role="group"
          aria-label={tr('common.icon')}>
          {icons.map((icon) => (
            <button key={icon} type="button" title={icon}
              aria-label={icon} aria-pressed={value === icon}
              className={value === icon ? 'active' : ''}
              onClick={() => onChange(value === icon ? null : icon)}>
              {nodeIcon(icon)}
            </button>
          ))}
        </div>
      </div>
    );
  }

  function labelFields(
    value: { vi?: string; en?: string },
    onChange: (label: { vi: string; en: string }) => void,
  ) {
    return (
      <>
        <div className="field">
          <label htmlFor="wa-label-vi">{tr('workspaceApp.dLabelVi')}</label>
          <TextField id="wa-label-vi" value={value.vi ?? ''}
            onChange={(e) => onChange(
              { vi: e.target.value, en: value.en ?? '' })} />
        </div>
        <div className="field">
          <label htmlFor="wa-label-en">{tr('workspaceApp.dLabelEn')}</label>
          <TextField id="wa-label-en" value={value.en ?? ''}
            onChange={(e) => onChange(
              { vi: value.vi ?? '', en: e.target.value })} />
        </div>
      </>
    );
  }

  function accessFields(
    groups: string[], permissions: string[],
    onChange: (groups: string[], permissions: string[]) => void,
  ) {
    return (
      <>
        <div className="field">
          <label htmlFor="wa-access-groups">{tr('common.groups')}</label>
          <TextField id="wa-access-groups" value={csv(groups)}
            placeholder={tr('workspaceApp.managersApprovers')}
            onChange={(e) => onChange(parseCsv(e.target.value), permissions)} />
        </div>
        <div className="field">
          <label htmlFor="wa-access-perms">
            {tr('workspaceApp.dPermissions')}
          </label>
          <TextField id="wa-access-perms" value={csv(permissions)}
            placeholder="work:case:create"
            onChange={(e) => onChange(groups, parseCsv(e.target.value))} />
        </div>
      </>
    );
  }

  function renderHeaderProps(item: ShellItem) {
    if (!shell) return null;
    const patch = (partial: Partial<ShellItem>) => setShell(
      updateHeaderItem(shell, item.id, partial));
    return (
      <div className="wa-props-form">
        <h3>{tr(`workspaceApp.d${capitalize(item.type)}` as never)}</h3>
        {nodeActions('header', item.id)}
        {item.type !== 'divider' && item.type !== 'spacer'
          && item.type !== 'pageTitle' && labelFields(
          item.label as { vi?: string; en?: string },
          (label) => patch({ label }))}
        {item.type !== 'divider' && item.type !== 'spacer'
          && iconPicker(item.icon ?? null, (icon) => patch({ icon }))}
        {item.type === 'logo' && (
          <div className="field">
            <label htmlFor="wa-logo-upload">
              {tr('workspaceApp.dLogoUpload')}
            </label>
            {item.logoUrl && (
              <img className="wa-logo-preview" src={item.logoUrl}
                alt={props.appName} />
            )}
            <input id="wa-logo-upload" type="file"
              accept="image/png,image/jpeg,image/gif"
              aria-label={tr('workspaceApp.dLogoUpload')}
              onChange={(e) => {
                const file = e.target.files?.[0];
                if (!file) return;
                const reader = new FileReader();
                reader.onload = () => {
                  const dataUri = String(reader.result);
                  if (dataUri.length > 700_000) {
                    setLogoStatus(tr('workspaceApp.dLogoStoredInline'));
                    return;
                  }
                  // R109: lưu backend trước; không nối được thì
                  // fallback data URI inline + nhãn trạng thái rõ.
                  workspaceAppApi.uploadLogo(identity, appKey, dataUri)
                    .then((res) => {
                      patch({ logoUrl: res.logoUrl });
                      setLogoStatus(
                        tr('workspaceApp.dLogoStoredBackend'));
                    })
                    .catch(() => {
                      patch({ logoUrl: dataUri });
                      setLogoStatus(
                        tr('workspaceApp.dLogoStoredInline'));
                    });
                };
                reader.readAsDataURL(file);
              }} />
            {logoStatus && (
              <p className="muted" role="status">{logoStatus}</p>
            )}
            {item.logoUrl && (
              <button type="button" className="wa-logo-remove"
                onClick={() => patch({ logoUrl: null })}>
                {tr('workspaceApp.dLogoRemove')}
              </button>
            )}
          </div>
        )}
        {(item.type === 'button' || item.type === 'iconButton') && (
          <>
            <div className="field">
              <label htmlFor="wa-variant">{tr('workspaceApp.dVariant')}</label>
              <SelectField id="wa-variant" value={item.variant ?? 'default'}
                onChange={(e) => patch({ variant: e.target.value })}>
                <option value="primary">{tr('workspaceApp.dVariantPrimary')}</option>
                <option value="default">{tr('workspaceApp.dVariantDefault')}</option>
                <option value="ghost">{tr('workspaceApp.dVariantGhost')}</option>
                <option value="danger">{tr('workspaceApp.dVariantDanger')}</option>
              </SelectField>
            </div>
            <div className="field">
              <label htmlFor="wa-badge">{tr('workspaceApp.dBadge')}</label>
              <SelectField id="wa-badge" value={item.badge ?? ''}
                onChange={(e) => patch(
                  { badge: e.target.value || null })}>
                <option value="">—</option>
                <option value="myTasks">myTasks</option>
                <option value="caseCount">caseCount</option>
              </SelectField>
            </div>
          </>
        )}
        {item.type !== 'divider' && item.type !== 'spacer' && (
          <>
            <div className="field">
              <label htmlFor="wa-action-kind">
                {tr('workspaceApp.dAction')}
              </label>
              <SelectField id="wa-action-kind"
                value={item.action?.kind ?? ''}
                onChange={(e) => patch({
                  action: e.target.value ? {
                    kind: e.target.value as ShellActionKind,
                    path: item.action?.path ?? null,
                    targetKey: item.action?.targetKey ?? null,
                  } : null,
                })}>
                <option value="">{tr('workspaceApp.dActionNone')}</option>
                <option value="navigate">{tr('workspaceApp.dActionNavigate')}</option>
                <option value="createCase">{tr('workspaceApp.dActionCreateCase')}</option>
                <option value="inbox">{tr('workspaceApp.showInbox')}</option>
                <option value="favorites">{tr('workspaceApp.favorites')}</option>
                <option value="customEvent">{tr('workspaceApp.dActionCustomEvent')}</option>
              </SelectField>
            </div>
            {item.action?.kind === 'navigate' && (
              <div className="field">
                <label htmlFor="wa-action-path">Path</label>
                <TextField id="wa-action-path"
                  value={item.action.path ?? ''}
                  onChange={(e) => patch({
                    action: {
                      ...item.action!, path: e.target.value || null,
                    },
                  })} />
              </div>
            )}
            {(item.action?.kind === 'createCase'
              || item.action?.kind === 'customEvent'
              || item.action?.kind === 'navigate') && (
              <div className="field">
                <label htmlFor="wa-action-target">
                  {tr('workspaceApp.dTargetKey')}
                </label>
                <TextField id="wa-action-target"
                  value={item.action.targetKey ?? ''}
                  onChange={(e) => patch({
                    action: {
                      ...item.action!,
                      targetKey: e.target.value || null,
                    },
                  })} />
              </div>
            )}
            {accessFields(item.accessGroups, item.accessPermissions,
              (accessGroups, accessPermissions) => patch(
                { accessGroups, accessPermissions }))}
          </>
        )}
      </div>
    );
  }


  function renderBindingEditor(
    node: NavNode, patch: (partial: Partial<NavNode>) => void,
  ) {
    const binding = node.binding ?? {
      mode: 'static' as const, rules: [], fallback: null,
    };
    const kindTargets = targets.filter((t) => (node.targetKind
      === 'dashboard' ? t.type === 'dashboardComponent'
      : t.type === node.targetKind));
    const targetOptions = (value: string,
      onChange: (key: string, id: string | null) => void,
      ariaLabel: string) => (
      kindTargets.length ? (
        <SelectField aria-label={ariaLabel} value={value}
          onChange={(e) => {
            const model = kindTargets.find(
              (t) => (t.refKey || t.key) === e.target.value);
            onChange(e.target.value, model?.id ?? model?.key ?? null);
          }}>
          <option value="">{tr('workspaceApp.dChooseTarget')}</option>
          {kindTargets.map((model) => (
            <option key={`${model.type}/${model.key}`}
              value={model.refKey || model.key}>{model.name}</option>
          ))}
        </SelectField>
      ) : (
        <TextField aria-label={ariaLabel} value={value}
          onChange={(e) => onChange(e.target.value, null)} />
      )
    );
    const versionField = (value: number | null | undefined,
      onChange: (version: number | null) => void,
      ariaLabel: string) => (
      <TextField aria-label={ariaLabel} type="number" min={1}
        placeholder={tr('workspaceApp.dTargetVersionLatest')}
        value={value ?? ''}
        onChange={(e) => onChange(
          e.target.value ? Number(e.target.value) : null)} />
    );
    return (
      <fieldset className="field wa-binding">
        <legend>{tr('workspaceApp.dBinding')}</legend>
        <div className="field">
          <label htmlFor="wa-binding-mode">
            {tr('workspaceApp.dBinding')}
          </label>
          <SelectField id="wa-binding-mode" value={binding.mode}
            onChange={(e) => patch({
              binding: {
                ...binding,
                mode: e.target.value as 'static' | 'dynamic',
                rules: e.target.value === 'dynamic'
                  ? (binding.rules.length ? binding.rules : [{
                    subjectType: 'group' as const, subjectId: '',
                    targetKind: node.targetKind,
                    targetKey: node.targetKey,
                    targetId: node.targetId ?? null,
                    targetVersion: null,
                  }]) : [],
              },
            })}>
            <option value="static">
              {tr('workspaceApp.dBindingStatic')}
            </option>
            <option value="dynamic">
              {tr('workspaceApp.dBindingDynamic')}
            </option>
          </SelectField>
        </div>
        <div className="field">
          <label htmlFor="wa-target-id">
            {tr('workspaceApp.dTargetId')}
          </label>
          <TextField id="wa-target-id" value={node.targetId ?? ''}
            onChange={(e) => patch(
              { targetId: e.target.value || null })} />
        </div>
        <div className="field">
          <label htmlFor="wa-target-version">
            {tr('workspaceApp.dTargetVersion')}
          </label>
          {versionField(node.targetVersion,
            (targetVersion) => patch({ targetVersion }),
            tr('workspaceApp.dTargetVersion'))}
        </div>
        {binding.mode === 'dynamic' && binding.rules.map(
          (rule, index) => (
            <div className="field" key={index}>
              <label>
                {tr('workspaceApp.dBindingRule')} {index + 1}
              </label>
              <span className="row" style={{ gap: 6, flexWrap: 'wrap' }}>
                <SelectField
                  aria-label={tr('workspaceApp.dBindingSubject')}
                  value={rule.subjectType}
                  onChange={(e) => patch({
                    binding: { ...binding, rules: binding.rules.map(
                      (r, i) => i === index ? {
                        ...r,
                        subjectType: e.target.value as
                          'user' | 'group' | 'role',
                      } : r) },
                  })}>
                  <option value="user">user</option>
                  <option value="group">group</option>
                  <option value="role">role</option>
                </SelectField>
                <TextField
                  aria-label={tr('workspaceApp.dBindingSubject')}
                  value={rule.subjectId}
                  onChange={(e) => patch({
                    binding: { ...binding, rules: binding.rules.map(
                      (r, i) => i === index
                        ? { ...r, subjectId: e.target.value } : r) },
                  })} />
                {targetOptions(rule.targetKey ?? '', (key, id) => patch({
                  binding: { ...binding, rules: binding.rules.map(
                    (r, i) => i === index ? {
                      ...r, targetKind: node.targetKind,
                      targetKey: key || null, targetId: id,
                    } : r) },
                }), tr('workspaceApp.dTarget'))}
                {versionField(rule.targetVersion, (v) => patch({
                  binding: { ...binding, rules: binding.rules.map(
                    (r, i) => i === index
                      ? { ...r, targetVersion: v } : r) },
                }), tr('workspaceApp.dTargetVersion'))}
                <IconBtn label={tr('common.delete')}
                  onClick={() => patch({
                    binding: { ...binding, rules: binding.rules.filter(
                      (_r, i) => i !== index) },
                  })}>
                  <DeleteOutlined aria-hidden />
                </IconBtn>
              </span>
            </div>
          ))}
        {binding.mode === 'dynamic' && (
          <Btn variant="ghost" size="sm" onClick={() => patch({
            binding: { ...binding, rules: [...binding.rules, {
              subjectType: 'group' as const, subjectId: '',
              targetKind: node.targetKind,
              targetKey: node.targetKey,
              targetId: node.targetId ?? null, targetVersion: null,
            }] },
          })}>
            <PlusOutlined aria-hidden />{' '}
            {tr('workspaceApp.dBindingAddRule')}
          </Btn>
        )}
        <div className="field">
          <label>{tr('workspaceApp.dBindingFallback')}</label>
          <span className="row" style={{ gap: 6, flexWrap: 'wrap' }}>
            {targetOptions(binding.fallback?.targetKey ?? '',
              (key, id) => patch({
                binding: { ...binding, fallback: key ? {
                  targetKind: node.targetKind, targetKey: key,
                  targetId: id,
                  targetVersion: binding.fallback?.targetVersion
                    ?? null,
                } : null },
              }), tr('workspaceApp.dBindingFallback'))}
            {binding.fallback && versionField(
              binding.fallback.targetVersion, (v) => patch({
                binding: { ...binding, fallback: {
                  ...binding.fallback!, targetVersion: v,
                } },
              }), tr('workspaceApp.dTargetVersion'))}
          </span>
        </div>
      </fieldset>
    );
  }

  function renderNavProps(node: NavNode) {
    if (!shell) return null;
    const patch = (partial: Partial<NavNode>) => setShell(
      updateNavNode(shell, node.id, partial));
    const isContainer = node.type === 'menu' || node.type === 'submenu';
    // R107: nhóm menu chỉ thêm Trang (Form/Report là action của Page,
    // legacy thêm qua mục thu gọn ở palette).
    const childTargets = targets.filter(
      (t) => t.type === 'page' || t.type === 'dashboardComponent');
    return (
      <div className="wa-props-form">
        <h3>{tr(node.type === 'menu' ? 'workspaceApp.dMenu'
          : node.type === 'submenu' ? 'workspaceApp.dSubmenu'
            : node.type === 'divider' ? 'workspaceApp.dDivider'
              : 'workspaceApp.dItem')}</h3>
        {nodeActions('navigation', node.id)}
        {node.type !== 'divider' && labelFields(
          node.label as { vi?: string; en?: string },
          (label) => patch({ label }))}
        {node.type !== 'divider'
          && iconPicker(node.icon ?? null, (icon) => patch({ icon }))}
        {node.type === 'item' && (
          <>
            {(node.targetKind === 'form' || node.targetKind === 'report') && (
              <p className="wa-designer-empty" role="note">
                {locale === 'en'
                  ? 'Legacy menu item (still renders). Convert: put an '
                    + (node.targetKind === 'form'
                      ? '“Open form” action' : '“Export report” action')
                    + ' on a Page and remove this item.'
                  : 'Mục menu kiểu cũ (vẫn hiển thị). Chuyển đổi: gắn hành động '
                    + (node.targetKind === 'form'
                      ? '“Mở biểu mẫu”' : '“Xuất báo cáo”')
                    + ' trên một Trang rồi xoá mục này.'}
              </p>
            )}
            {node.targetKind === 'page' && node.path && config && (
              <div className="field row wa-toggle-row">
                <button type="button" className="wa-palette-item"
                  aria-pressed={config.layout.landingPageUrl === node.path}
                  onClick={() => patchConfig({
                    layout: normalizeWorkspaceLayout({
                      ...config.layout, landingPageUrl: node.path,
                    }),
                  })}>
                  {config.layout.landingPageUrl === node.path
                    ? (locale === 'en' ? '★ Home page' : '★ Trang chủ')
                    : (locale === 'en'
                      ? 'Set as home page' : 'Đặt làm trang chủ')}
                </button>
              </div>
            )}
            <div className="field">
              <label htmlFor="wa-nav-kind">
                {tr('workspaceApp.dTargetKind')}
              </label>
              <SelectField id="wa-nav-kind" value={node.targetKind ?? 'page'}
                onChange={(e) => patch({
                  targetKind: e.target.value as NavTargetKind,
                  targetKey: null,
                })}>
                {TARGET_PALETTE.map(({ kind, labelKey }) => (
                  <option key={kind} value={kind}>{tr(labelKey)}</option>
                ))}
              </SelectField>
            </div>
            {(node.targetKind === 'page' || node.targetKind === 'form'
              || node.targetKind === 'report'
              || node.targetKind === 'dashboard') && (
              <div className="field">
                <label htmlFor="wa-nav-target">
                  {tr('workspaceApp.dTarget')}
                </label>
                <SelectField id="wa-nav-target"
                  value={node.targetKey ?? ''}
                  onChange={(e) => {
                    const model = targets.find(
                      (t) => (t.refKey || t.key) === e.target.value);
                    patch({
                      targetKey: e.target.value || null,
                      targetId: model?.id ?? model?.key ?? null,
                      label: model && !labelOf(node.label, 'vi')
                        ? { vi: model.name, en: model.name } : node.label,
                      path: node.path
                        || (model ? uniqueNavPath(
                          shell, slugify(model.refKey || model.key), node.id)
                          : node.path),
                    });
                  }}>
                  <option value="">{tr('workspaceApp.dChooseTarget')}</option>
                  {targets.filter((t) => (node.targetKind === 'dashboard'
                    ? t.type === 'dashboardComponent'
                    : t.type === node.targetKind)).map((model) => (
                    <option key={`${model.type}/${model.key}`}
                      value={model.refKey || model.key}>
                      {model.name}
                    </option>
                  ))}
                </SelectField>
              </div>
            )}
            {(node.targetKind === 'caseList'
              || node.targetKind === 'taskList'
              || node.targetKind === 'action') && (
              <div className="field">
                <label htmlFor="wa-nav-target-key">
                  {tr('workspaceApp.dTargetKey')}
                </label>
                <TextField id="wa-nav-target-key"
                  value={node.targetKey ?? ''}
                  onChange={(e) => patch(
                    { targetKey: e.target.value || null })} />
              </div>
            )}
            <div className="field">
              <label htmlFor="wa-nav-path">Path</label>
              <TextField id="wa-nav-path" value={node.path ?? ''}
                onChange={(e) => patch(
                  { path: e.target.value || null })} />
            </div>
            {renderBindingEditor(node, patch)}
          </>
        )}
        {node.type !== 'divider' && (
          <div className="field">
            <label htmlFor="wa-nav-badge">{tr('workspaceApp.dBadge')}</label>
            <SelectField id="wa-nav-badge" value={node.badge ?? ''}
              onChange={(e) => patch({ badge: e.target.value || null })}>
              <option value="">—</option>
              <option value="myTasks">myTasks</option>
              <option value="caseCount">caseCount</option>
            </SelectField>
          </div>
        )}
        <div className="field row wa-toggle-row">
          <Switch aria-label={tr('workspaceApp.hiddenPage')}
            checked={node.hidden}
            onChange={(hidden) => patch({ hidden })} />
          <span>{tr('workspaceApp.hiddenPage')}</span>
        </div>
        {node.type !== 'divider' && accessFields(
          node.accessGroups, node.accessPermissions,
          (accessGroups, accessPermissions) => patch(
            { accessGroups, accessPermissions }))}
        {node.type === 'item' && node.targetKind === 'page'
          && node.targetKey && config && (
          <AccessEditor
            value={config.pages.find(
              (page) => page.pageKey === node.targetKey)?.access
              ?? accessFromLegacy([], node.accessGroups)}
            onChange={(access) => patchPageAccess(
              node.targetKey as string, access)}
            directory={directory}
            menuPages={menuPages}
          />
        )}
        {isContainer && (
          <div className="field">
            <label htmlFor="wa-add-child">
              {tr('workspaceApp.dAddChild')}
            </label>
            <span className="row">
              <SelectField id="wa-add-child" defaultValue=""
                onChange={(e) => {
                  const model = childTargets.find(
                    (t) => `${t.type}/${t.refKey || t.key}` === e.target.value);
                  if (!model) return;
                  const kind: NavTargetKind =
                    model.type === 'dashboardComponent'
                      ? 'dashboard' : model.type;
                  const newId = insertFromPalette(
                    { source: 'palette-target', kind, model },
                    node.id, node.children.length);
                  if (newId) {
                    setSelection({ area: 'navigation', id: newId });
                  }
                  e.target.value = '';
                }}>
                <option value="">{tr('workspaceApp.dChooseTarget')}</option>
                {childTargets.map((model) => (
                  <option key={`${model.type}/${model.key}`}
                    value={`${model.type}/${model.refKey || model.key}`}>
                    {model.name}
                  </option>
                ))}
              </SelectField>
              <IconBtn label={tr('workspaceApp.dAddSubmenu')}
                onClick={() => {
                  const newId = insertFromPalette(
                    { source: 'palette-nav', type: 'submenu' },
                    node.id, node.children.length);
                  if (newId) {
                    setSelection({ area: 'navigation', id: newId });
                  }
                }}>
                <PlusOutlined aria-hidden />
              </IconBtn>
            </span>
          </div>
        )}
      </div>
    );
  }

  function renderAppProps() {
    if (!config || !shell) return null;
    const layout = config.layout;
    const ap = appearanceOf(shell);
    const en = locale === 'en';
    const patchLayout = (
      partial: Partial<WorkspaceAppConfig['layout']>,
    ) => patchConfig({
      layout: normalizeWorkspaceLayout({ ...layout, ...partial }),
    });
    const patchAp = (partial: Parameters<typeof withAppearance>[1]) =>
      setShell(withAppearance(shell, partial));
    const projected = projectPages(shell);
    const logoItem = shell.header.find((i) => i.type === 'logo');
    const titleItem = shell.header.find((i) => i.type === 'title');
    const toggleRow = (
      label: string, checked: boolean,
      onChange: (next: boolean) => void,
    ) => (
      <div className="field row wa-toggle-row" key={label}>
        <Switch aria-label={label} checked={checked}
          onChange={onChange} />
        <span>{label}</span>
      </div>
    );
    const appbarToggle = (
      kind: 'logo' | 'title' | 'search' | 'user' | 'notification',
      vi: string, enLabel: string,
    ) => toggleRow(en ? enLabel : vi, hasAppbarItem(shell, kind),
      (on) => setShell(toggleAppbarItem(shell, kind, on, props.appName)));
    return (
      <div className="wa-props-form">
        <h3>{tr('workspaceApp.sectionApp')}</h3>
        <details className="wa-prop-group" open>
          <summary>{tr('workspaceApp.propGroupGeneral')}</summary>
          {toggleRow(
            `${tr('workspaceApp.enableWorkspaceApp')} — ${
              config.enabled ? tr('workspaceApp.enabledOn')
                : tr('workspaceApp.enabledOff')}`,
            config.enabled, (enabled) => patchConfig({ enabled }))}
          <div className="field">
            <label htmlFor="wa-url">URL</label>
            <TextField id="wa-url" value={config.urlSegment}
              onChange={(e) => patchConfig(
                { urlSegment: e.target.value })} />
          </div>
          {iconPicker(config.icon,
            (icon) => patchConfig({ icon: icon ?? 'appstore' }))}
        </details>
        <details className="wa-prop-group" open>
          <summary>{en ? 'App bar' : 'Thanh ứng dụng'}</summary>
          {appbarToggle('logo', 'Logo', 'Logo')}
          {logoItem && (
            <div className="field">
              {logoItem.logoUrl && (
                <img className="wa-logo-preview" src={logoItem.logoUrl}
                  alt={props.appName} />)}
              <Btn variant="ghost" size="sm" type="button"
                onClick={() => setSelection(
                  { area: 'header', id: logoItem.id })}>
                {en ? 'Upload logo…' : 'Tải logo lên…'}
              </Btn>
            </div>
          )}
          {appbarToggle('title', 'Tên ứng dụng', 'App name')}
          {titleItem && (
            <div className="field">
              <label htmlFor="wa-app-name">
                {en ? 'App name text' : 'Chữ tên ứng dụng'}
              </label>
              <TextField id="wa-app-name"
                value={labelOf(titleItem.label, locale)}
                onChange={(e) => setShell(updateHeaderItem(
                  shell, titleItem.id,
                  { label: { vi: e.target.value, en: e.target.value } }))} />
            </div>
          )}
          <div className="field">
            <label htmlFor="wa-theme">{tr('workspaceApp.theme')}</label>
            <span className="row">
              <SelectField id="wa-theme"
                value={workspaceTheme(config.theme).name}
                onChange={(e) => patchConfig({ theme: e.target.value })}>
                {WORKSPACE_THEMES.map((theme) => (
                  <option key={theme.name} value={theme.name}>
                    {theme.name}
                  </option>
                ))}
              </SelectField>
              <span className="wa-theme-swatch" aria-hidden
                style={{ background: ap.accentColor
                  ?? workspaceTheme(config.theme).accent }} />
            </span>
          </div>
          <div className="field">
            <label htmlFor="wa-accent">
              {en ? 'Accent color' : 'Màu nhấn'}
            </label>
            <span className="row wa-accent-row">
              <input id="wa-accent" type="color"
                value={ap.accentColor
                  ?? workspaceTheme(config.theme).accent}
                onChange={(e) => patchAp(
                  { accentColor: e.target.value })} />
              <code>{ap.accentColor ?? (en ? 'theme' : 'theo theme')}</code>
              {ap.accentColor && (
                <Btn variant="ghost" size="sm" type="button"
                  onClick={() => patchAp({ accentColor: null })}>
                  {en ? 'Reset' : 'Đặt lại'}
                </Btn>)}
            </span>
          </div>
          {toggleRow(en ? 'Sticky app bar' : 'Thanh cố định (sticky)',
            ap.appbarSticky,
            (appbarSticky) => patchAp({ appbarSticky }))}
          {appbarToggle('search', 'Tìm kiếm', 'Search')}
          {appbarToggle('notification', 'Thông báo', 'Notifications')}
          {appbarToggle('user', 'Menu người dùng', 'User menu')}
        </details>
        <details className="wa-prop-group" open>
          <summary>{en ? 'Sidebar / menu' : 'Menu điều hướng'}</summary>
          <div className="field">
            <label>{en ? 'Position' : 'Vị trí'}</label>
            <span className="row wa-segmented" role="group"
              aria-label={en ? 'Menu position' : 'Vị trí menu'}>
              {([
                ['left', 'Trái', 'Left'],
                ['top', 'Trên', 'Top'],
                ['left-top', 'Trái + trên', 'Left + top'],
                ['none', 'Ẩn', 'Hidden'],
              ] as [WorkspaceAppLayoutPreset, string, string][])
                .map(([preset, vi, enLabel]) => (
                  <Btn key={preset} size="sm"
                    variant={layout.preset === preset
                      ? 'primary' : 'ghost'}
                    aria-pressed={layout.preset === preset}
                    onClick={() => patchLayout({ preset })}>
                    {en ? enLabel : vi}
                  </Btn>
                ))}
            </span>
          </div>
          {toggleRow(en ? 'Collapsible' : 'Cho thu gọn',
            ap.sidebarCollapsible,
            (sidebarCollapsible) => patchAp({ sidebarCollapsible }))}
          {ap.sidebarCollapsible && toggleRow(
            tr('workspaceApp.defaultCollapsed'), layout.defaultCollapsed,
            (defaultCollapsed) => patchLayout({ defaultCollapsed }))}
          <div className="field">
            <label htmlFor="wa-sidebar-width">
              {tr('workspaceApp.sidebarWidth')}
            </label>
            <TextField id="wa-sidebar-width" type="number" min={180}
              max={420} step={4} value={layout.sidebarWidth}
              onChange={(e) => patchLayout({
                sidebarWidth: Number(e.target.value) || 232,
              })} />
          </div>
          {toggleRow(en ? 'Show icons' : 'Hiện icon',
            ap.sidebarShowIcons,
            (sidebarShowIcons) => patchAp({ sidebarShowIcons }))}
          {toggleRow(en ? 'Show badges' : 'Hiện badge',
            ap.sidebarShowBadges,
            (sidebarShowBadges) => patchAp({ sidebarShowBadges }))}
          {toggleRow(en ? 'Group headings' : 'Tiêu đề nhóm',
            ap.sidebarGrouped,
            (sidebarGrouped) => patchAp({ sidebarGrouped }))}
          <div className="field">
            <label htmlFor="wa-navigation-mode">
              {tr('workspaceApp.navigationMode')}
            </label>
            <SelectField id="wa-navigation-mode"
              value={shell.navigationMode ?? 'menu'}
              onChange={(e) => {
                const navigationMode = e.target.value as
                  ShellNavigationMode;
                setShell(withNavigationMode(shell, navigationMode));
                if (navigationMode === 'treeButtons') {
                  patchLayout({ preset: 'left' });
                }
              }}>
              <option value="menu">
                {tr('workspaceApp.navigationModeMenu')}
              </option>
              <option value="treeButtons">
                {tr('workspaceApp.navigationModeTreeButtons')}
              </option>
            </SelectField>
          </div>
          <div className="field">
            <label htmlFor="wa-landing">
              {tr('workspaceApp.landingPage')}
            </label>
            <SelectField id="wa-landing"
              value={layout.landingPageUrl ?? ''}
              onChange={(e) => patchLayout({
                landingPageUrl: e.target.value || null,
              })}>
              <option value="">
                {tr('workspaceApp.landingFirstPage')}
              </option>
              {projected.map((page) => (
                <option key={page.pageKey} value={page.urlSegment}>
                  {labelOf(page.label, locale) || page.pageKey}
                </option>
              ))}
            </SelectField>
          </div>
        </details>
        <details className="wa-prop-group" open>
          <summary>
            {en ? 'Shell template' : 'Mẫu vỏ ứng dụng'}
          </summary>
          <div className="field">
            <span className="row wa-segmented" role="group"
              aria-label={en
                ? 'Shell template preset' : 'Mẫu vỏ ứng dụng'}>
              {([
                ['appOnly', 'Chỉ ứng dụng', 'App only'],
                ['appWork', 'App + Work/Task', 'App + Work/Task'],
                ['workPortal', 'Cổng Work', 'Work portal'],
              ] as [ShellTemplatePreset, string, string][])
                .map(([preset, vi, enLabel]) => (
                  <Btn key={preset} size="sm"
                    variant={shellTemplatePresetOf(shell) === preset
                      ? 'primary' : 'ghost'}
                    aria-pressed={shellTemplatePresetOf(shell) === preset}
                    onClick={() => setShell(
                      applyShellTemplatePreset(shell, preset))}>
                    {en ? enLabel : vi}
                  </Btn>
                ))}
            </span>
            <p className="wa-designer-empty">
              {en
                ? 'System section (Cases/My tasks) is seeded separately '
                  + 'from the app menu; switching never touches app pages.'
                : 'Section hệ thống (Hồ sơ/Việc của tôi) gieo riêng khỏi '
                  + 'menu ứng dụng; đổi mẫu không chạm trang ứng dụng.'}
            </p>
          </div>
          <div className="field">
            <label htmlFor="wa-order">{tr('workspaceApp.order')}</label>
            <TextField id="wa-order" type="number" value={config.order}
              onChange={(e) => patchConfig(
                { order: Number(e.target.value) || 0 })} />
          </div>
          <div className="field">
            <label>{tr('workspaceApp.dTreeButtonSample')}</label>
            <Btn variant="ghost" size="sm" type="button"
              onClick={() => {
                const pages = projectPages(shell);
                const seeded = pages.length
                  ? presetShell('erp', config.layout, pages,
                    props.appName, config.icon)
                  : shell;
                setShell(withNavigationMode(seeded, 'treeButtons'));
                patchLayout({ preset: 'left', appKind: 'erp' });
                setSelection({ area: 'app' });
              }}>
              {tr('workspaceApp.dApplyTreeButtonSample')}
            </Btn>
          </div>
          {shell.navigation.length === 0 && (
            <div className="field">
              <label>{tr('workspaceApp.dPresetAtCreate')}</label>
              <span className="row" role="group"
                aria-label={tr('workspaceApp.applyPreset')}>
                {(['erp', 'case', 'hybrid'] as WorkspaceAppKind[])
                  .map((kind) => (
                    <Btn key={kind} variant="ghost" size="sm"
                      onClick={() => applyPreset(kind)}>
                      {tr(kind === 'erp' ? 'workspaceApp.appKindErp'
                        : kind === 'case' ? 'workspaceApp.appKindCase'
                          : 'workspaceApp.appKindHybrid')}
                    </Btn>
                  ))}
              </span>
            </div>
          )}
        </details>
        {(() => {
          const checklist = publishChecklist(shell, {
            enabled: config.enabled,
            urlSegment: config.urlSegment,
            landingPageUrl: layout.landingPageUrl,
            accessMode: config.appAccess?.mode,
            accessSubjectCount:
              config.appAccess?.subjects?.length ?? 0,
          }, targets);
          const checklistErrors = checklist.filter(
            (i) => i.severity === 'error');
          const landing = layout.landingPageUrl
            || projected[0]?.urlSegment || '';
          const runtimeUrl = `${window.location.origin}`
            + `${window.location.pathname}#/apps/`
            + `${config.urlSegment}${landing ? `/${landing}` : ''}`;
          const designUrl = `${window.location.origin}`
            + `${window.location.pathname}#/design/app/`
            + `${config.workspaceKey}/${appKey}`;
          const copyLink = async (url: string) => {
            try {
              await navigator.clipboard.writeText(url);
              setShareStatus(en ? 'Link copied' : 'Đã sao chép link');
            } catch {
              setShareStatus(url);
            }
          };
          const runPackage = async (
            action: 'deploy' | 'rollback') => {
            if (packageBusy) return;
            setPackageBusy(true);
            try {
              const result = action === 'deploy'
                ? await designApi.deployAppPackage(
                  identity, appKey, config.workspaceKey)
                : await designApi.rollbackAppPackage(
                  identity, appKey, config.workspaceKey);
              toastSuccess(en
                ? `Package v${result.packageVersion}`
                : `Đã xuất bản gói v${result.packageVersion}`);
              const info = await designApi.getAppPackage(
                identity, appKey, config.workspaceKey)
                .catch(() => null);
              if (info) setPackageInfo(info);
            } catch (e) {
              toastError(describeError(e));
            } finally {
              setPackageBusy(false);
            }
          };
          return (
            <>
              <details className="wa-prop-group" open>
                <summary>
                  {en ? 'Share & publish' : 'Chia sẻ & xuất bản'}
                </summary>
                <div className="field">
                  <label htmlFor="wa-runtime-url">
                    {en ? 'Runtime link' : 'Link chạy ứng dụng'}
                  </label>
                  <span className="row">
                    <TextField id="wa-runtime-url" readOnly
                      value={runtimeUrl} />
                    <Btn variant="ghost" size="sm" type="button"
                      data-share-runtime
                      onClick={() => void copyLink(runtimeUrl)}>
                      {en ? 'Copy' : 'Sao chép'}
                    </Btn>
                  </span>
                </div>
                <div className="field">
                  <label htmlFor="wa-design-url">
                    {en ? 'Design link' : 'Link thiết kế'}
                  </label>
                  <span className="row">
                    <TextField id="wa-design-url" readOnly
                      value={designUrl} />
                    <Btn variant="ghost" size="sm" type="button"
                      data-share-design
                      onClick={() => void copyLink(designUrl)}>
                      {en ? 'Copy' : 'Sao chép'}
                    </Btn>
                  </span>
                </div>
                {shareStatus && (
                  <p className="muted" role="status">{shareStatus}</p>
                )}
                <div className="field" data-publish-checklist>
                  <label>
                    {en ? 'Pre-publish checklist'
                      : 'Kiểm tra trước xuất bản'}
                  </label>
                  {checklist.length === 0 ? (
                    <p className="muted" role="status">
                      {en ? 'Ready to publish'
                        : 'Sẵn sàng xuất bản'}
                    </p>
                  ) : (
                    <ul className="wa-checklist">
                      {checklist.slice(0, 8).map((issue, i) => (
                        <li key={`${issue.code}-${i}`}
                          data-severity={issue.severity}>
                          {issue.severity === 'error' ? '✕ ' : '⚠ '}
                          {publishIssueLabel(issue.code, en)}
                        </li>
                      ))}
                    </ul>
                  )}
                  {dirty && (
                    <p className="muted" role="status">
                      {en
                        ? 'Unsaved changes — save before publishing'
                        : 'Có thay đổi chưa lưu — lưu trước khi xuất bản'}
                    </p>
                  )}
                </div>
                <div className="field">
                  <label>{en ? 'Version' : 'Phiên bản'}</label>
                  <p className="muted" role="status" data-package-status>
                    {packageInfo?.currentVersion != null
                      ? `v${packageInfo.currentVersion}`
                        + (packageInfo.status
                          ? ` · ${packageInfo.status}` : '')
                        + (packageInfo.versions.length
                          ? ` · ${packageInfo.versions.length} `
                            + (en ? 'versions' : 'phiên bản')
                          : '')
                      : (en ? 'Not published yet'
                        : 'Chưa xuất bản')}
                  </p>
                  <span className="row">
                    <Btn variant="primary" size="sm" type="button"
                      data-publish-app
                      disabled={packageBusy
                        || checklistErrors.length > 0}
                      loading={packageBusy}
                      onClick={() => void runPackage('deploy')}>
                      {en ? 'Publish' : 'Xuất bản'}
                    </Btn>
                    <Btn variant="ghost" size="sm" type="button"
                      data-rollback-app
                      disabled={packageBusy
                        || packageInfo?.currentVersion == null}
                      onClick={() => void runPackage('rollback')}>
                      {en ? 'Rollback' : 'Khôi phục bản trước'}
                    </Btn>
                  </span>
                </div>
              </details>
              <details className="wa-prop-group" open>
                <summary>
                  {en ? 'Environment & domain'
                    : 'Môi trường & tên miền'}
                </summary>
                <div className="field">
                  <label>{en ? 'Environment' : 'Môi trường'}</label>
                  <p className="muted" role="status"
                    data-environment>
                    {environment?.resolved
                      ? `${environment.displayName
                        || environment.envKey || ''}`
                        + (environment.production
                          ? ' · prod' : ' · non-prod')
                      : (en ? 'Default environment'
                        : 'Môi trường mặc định')}
                    {` · ${window.location.host}`}
                  </p>
                  <p className="wa-designer-empty">
                    {en
                      ? 'The app URL segment above is the app path '
                        + 'on this environment domain. Custom '
                        + 'domains are configured per environment '
                        + 'by an administrator.'
                      : 'Đoạn URL ứng dụng ở trên là đường dẫn app '
                        + 'trên tên miền của môi trường này. Tên '
                        + 'miền riêng cấu hình theo môi trường bởi '
                        + 'quản trị viên.'}
                  </p>
                </div>
              </details>
            </>
          );
        })()}
        <details className="wa-prop-group">
          <summary>{tr('workspaceApp.propGroupAccess')}</summary>
          <AccessEditor
            value={config.appAccess ?? accessFromLegacy([], [])}
            onChange={patchAppAccess}
            directory={directory}
            menuPages={menuPages}
          />
          {accessSummary(config.appAccess ?? accessFromLegacy([], []))}
        </details>
        <p className="wa-designer-hint">
          <MinusOutlined aria-hidden /> {tr('workspaceApp.dHint')}
        </p>
      </div>
    );
  }
}
