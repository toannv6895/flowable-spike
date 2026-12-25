import { t as tr, useLocale } from '../../i18n';
import { useEffect, useMemo, useState } from 'react';
import {
  AppstoreOutlined, ArrowDownOutlined, ArrowUpOutlined,
  CheckCircleOutlined, CloseCircleOutlined, DeleteOutlined,
  LayoutOutlined, PlusOutlined, WarningOutlined,
} from '@ant-design/icons';
import { Drawer, Modal, Switch } from 'antd';
import { Identity } from '../../api/types';
import { describeError } from '../../formspike/api';
import { resolveLabel } from '../../formspike/schema';
import { EditorLoading, IconBtn, toastError, toastSuccess } from '../ui';
import {
  workspaceAppApi, AccessDirectory, AccessPolicy, EMPTY_ACCESS_DIRECTORY,
  fetchAccessDirectory, WorkspaceAppConfig, WorkspaceAppKind,
  WorkspaceAppLayout, WorkspaceAppLayoutPreset, WorkspaceAppPageMount,
} from './api';
import {
  AccessEditor, accessSummarySentences, accessWarningLabels,
} from './AccessEditor';
import {
  accessFromLegacy, legacyFromAccess, matchesSearch, normalizeAccess,
  serializeAccess, validateAccess,
} from './accessLogic';
import {
  applyAppKindPreset, normalizePageMount, normalizeWorkspaceLayout,
  slugify, sortPages, WORKSPACE_APP_ICONS, WORKSPACE_THEMES, workspaceTheme,
} from './logic';
import { Btn, SelectField, TextField } from '../../ui';
// Application designer (desktop): cây Ứng dụng/Trang mẫu trái, editor
// node đang chọn ở giữa, tóm tắt hiệu lực + đồng bộ dính phải, footer
// Huỷ/Lưu dính đáy. Quyền app/page sửa tại đúng node, không lặp
// editor cho mọi trang trong một cột cuộn dài.

export interface PageModelOption {
  key: string;
  name: string;
  refKey: string;
}

function csv(values: string[]): string {
  return values.join(', ');
}

function parseCsv(value: string): string[] {
  return [...new Set(value.split(',').map((v) => v.trim()).filter(Boolean))];
}

function labelText(value: WorkspaceAppPageMount['label'], locale: 'vi' | 'en'): string {
  if (typeof value === 'string') return value;
  return value?.[locale] ?? '';
}

function groupText(page: WorkspaceAppPageMount, locale: 'vi' | 'en'): string {
  const group = page.menuGroup;
  if (!group) return '';
  if (typeof group === 'string') return group;
  return group[locale] ?? '';
}

type NodeId = 'app' | string;

export function WorkspaceAppSettings(props: {
  identity: Identity;
  appKey: string;
  appName: string;
  pageModels: PageModelOption[];
  open: boolean;
  onClose: () => void;
}) {
  const { identity, appKey, open } = props;
  const locale = useLocale();
  const [config, setConfig] = useState<WorkspaceAppConfig | null>(null);
  const [usersAccess, setUsersAccess] = useState('');
  const [groupsAccess, setGroupsAccess] = useState('');
  const [addKey, setAddKey] = useState('');
  const [saving, setSaving] = useState(false);
  const [saveError, setSaveError] = useState('');
  const [selected, setSelected] = useState<NodeId>('app');
  const [treeQuery, setTreeQuery] = useState('');
  const [directory, setDirectory] = useState<AccessDirectory>(
    EMPTY_ACCESS_DIRECTORY);
  // Ảnh chụp lần tải/lưu gần nhất: khác nhau = chưa lưu, sẽ đồng bộ khi lưu.
  const [syncedJson, setSyncedJson] = useState('');

  useEffect(() => {
    if (!open || !appKey) {
      return undefined;
    }
    let cancelled = false;
    workspaceAppApi.getConfig(identity, appKey)
      .then((loaded) => {
        if (cancelled) return;
        const next = {
          ...loaded,
          layout: normalizeWorkspaceLayout(loaded.layout),
          appAccess: loaded.appAccess
            ? normalizeAccess(loaded.appAccess)
            : accessFromLegacy(loaded.usersAccess, loaded.groupsAccess),
          pages: sortPages(loaded.pages).map((page) => ({
            ...normalizePageMount(page),
            access: page.access
              ? normalizeAccess(page.access)
              : accessFromLegacy([], page.accessPermissions),
          })),
        };
        setConfig(next);
        setSyncedJson(JSON.stringify(next));
        setUsersAccess(csv(loaded.usersAccess));
        setGroupsAccess(csv(loaded.groupsAccess));
        setSelected('app');
        setSaveError('');
      })
      .catch((error: unknown) => {
        if (!cancelled) toastError(describeError(error));
      });
    fetchAccessDirectory(identity, locale)
      .then((loaded) => { if (!cancelled) setDirectory(loaded); })
      .catch(() => undefined);
    return () => {
      cancelled = true;
    };
  }, [identity, appKey, open, locale]);

  const patch = (partial: Partial<WorkspaceAppConfig>) =>
    setConfig((current) => (current ? { ...current, ...partial } : current));

  const patchLayout = (partial: Partial<WorkspaceAppLayout>) =>
    setConfig((current) => (current ? {
      ...current,
      layout: normalizeWorkspaceLayout({ ...current.layout, ...partial }),
    } : current));

  const patchPage = (index: number, partial: Partial<WorkspaceAppPageMount>) =>
    setConfig((current) => {
      if (!current) return current;
      const pages = current.pages.map((page, i) =>
        (i === index ? { ...page, ...partial } : page));
      // Đổi url của page đang là landing thì landing đi theo.
      const oldUrl = current.pages[index]?.urlSegment;
      const layout = partial.urlSegment && oldUrl
        && current.layout.landingPageUrl === oldUrl
        ? { ...current.layout, landingPageUrl: partial.urlSegment }
        : current.layout;
      return { ...current, pages, layout };
    });

  const removePage = (index: number) =>
    setConfig((current) => {
      if (!current) return current;
      const removed = current.pages[index];
      if (removed && selected === removed.pageKey) setSelected('app');
      return {
        ...current,
        pages: current.pages.filter((_, i) => i !== index),
        layout: removed
          && current.layout.landingPageUrl === removed.urlSegment
          ? { ...current.layout, landingPageUrl: null }
          : current.layout,
      };
    });

  const movePage = (index: number, delta: number) =>
    setConfig((current) => {
      if (!current) return current;
      const pages = [...current.pages];
      const target = index + delta;
      if (target < 0 || target >= pages.length) return current;
      [pages[index], pages[target]] = [pages[target], pages[index]];
      return {
        ...current,
        pages: pages.map((page, i) => ({ ...page, order: (i + 1) * 10 })),
      };
    });

  const available = props.pageModels.filter(
    (model) => !config?.pages.some((page) => page.pageKey === (model.refKey || model.key)));

  const addPage = () => {
    const model = available.find((m) => (m.refKey || m.key) === addKey) ?? available[0];
    if (!model || !config) return;
    const pageKey = model.refKey || model.key;
    patch({
      pages: [...config.pages, {
        pageKey,
        urlSegment: slugify(pageKey),
        label: { vi: model.name, en: model.name },
        order: (config.pages.length + 1) * 10,
        accessPermissions: [],
        access: accessFromLegacy([], []),
        icon: 'layout',
        menuGroup: null,
        hidden: false,
      }],
    });
    setAddKey('');
    setSelected(pageKey);
  };

  const pageLabel = (page: WorkspaceAppPageMount) =>
    labelText(page.label, locale)
    || labelText(page.label, locale === 'vi' ? 'en' : 'vi')
    || page.pageKey;

  const nodeErrors = useMemo(() => {
    if (!config) return [] as { node: NodeId; label: string; count: number }[];
    const entries: { node: NodeId; label: string; count: number }[] = [];
    const appCount = validateAccess(
      config.appAccess ?? accessFromLegacy([], [])).length;
    if (appCount) {
      entries.push({ node: 'app', label: props.appName, count: appCount });
    }
    for (const page of config.pages) {
      const count = validateAccess(
        page.access ?? accessFromLegacy([], [])).length;
      if (count) entries.push({ node: page.pageKey, label: pageLabel(page), count });
    }
    return entries;
    // pageLabel phụ thuộc locale; config đổi là đủ để tính lại.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [config, locale, props.appName]);
  const errorCount = nodeErrors.reduce((sum, entry) => sum + entry.count, 0);
  const dirty = config !== null && JSON.stringify(config) !== syncedJson;

  const save = async () => {
    if (!config || saving || errorCount > 0) return;
    const policies = [
      config.appAccess ?? accessFromLegacy([], []),
      ...config.pages.map(
        (page) => page.access ?? accessFromLegacy([], [])),
    ];
    setSaving(true);
    setSaveError('');
    try {
      const appAccess = serializeAccess(policies[0]);
      const legacy = legacyFromAccess(appAccess);
      const saved = await workspaceAppApi.saveConfig(identity, appKey, {
        ...config,
        expectedVersion: config.version,
        appAccess,
        // Trường cũ đi theo subject để backend cũ vẫn enforce.
        usersAccess: legacy.users.length || appAccess.mode === 'restricted'
          ? legacy.users : parseCsv(usersAccess),
        groupsAccess: legacy.groups.length || appAccess.mode === 'restricted'
          ? legacy.groups : parseCsv(groupsAccess),
        pages: sortPages(config.pages).map((page) => {
          const access = serializeAccess(
            page.access ?? accessFromLegacy([], []));
          return {
            ...normalizePageMount(page),
            access,
            accessPermissions: legacyFromAccess(access).groups,
          };
        }),
      });
      const next = {
        ...saved,
        layout: normalizeWorkspaceLayout(saved.layout),
        appAccess: saved.appAccess
          ? normalizeAccess(saved.appAccess) : appAccess,
        pages: sortPages(saved.pages).map((page) => ({
          ...normalizePageMount(page),
          access: page.access ? normalizeAccess(page.access)
            : accessFromLegacy([], page.accessPermissions),
        })),
      };
      setConfig(next);
      setSyncedJson(JSON.stringify(next));
      setUsersAccess(csv(next.usersAccess));
      setGroupsAccess(csv(next.groupsAccess));
      toastSuccess(tr('workspaceApp.workspaceApp'));
    } catch (error) {
      const message = describeError(error);
      setSaveError(message);
      toastError(message);
    } finally {
      setSaving(false);
    }
  };

  useEffect(() => {
    if (!open) return undefined;
    const onKeyDown = (event: KeyboardEvent) => {
      if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 's') {
        event.preventDefault();
        void save();
      }
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
    // save đọc state mới nhất qua closure mỗi lần render.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open, config, saving, errorCount]);

  const requestClose = () => {
    if (!dirty) {
      props.onClose();
      return;
    }
    Modal.confirm({
      title: tr('workspaceApp.accessUnsavedConfirm'),
      okText: tr('common.close'),
      cancelText: tr('common.cancel'),
      onOk: props.onClose,
    });
  };

  const patchAppAccess = (appAccess: AccessPolicy) => {
    patch({ appAccess });
    const legacy = legacyFromAccess(appAccess);
    setUsersAccess(csv(legacy.users));
    setGroupsAccess(csv(legacy.groups));
  };
  const patchPageAccess = (index: number, access: AccessPolicy) =>
    patchPage(index, {
      access,
      accessPermissions: legacyFromAccess(access).groups,
    });

  const layout = config?.layout;
  const selectedPageIndex = config
    ? config.pages.findIndex((page) => page.pageKey === selected) : -1;
  const selectedPage = selectedPageIndex >= 0
    ? config?.pages[selectedPageIndex] : undefined;
  const selectedPolicy: AccessPolicy = selectedPage
    ? selectedPage.access ?? accessFromLegacy([], [])
    : config?.appAccess ?? accessFromLegacy([], []);
  const menuPages = (config?.pages ?? []).map((page) => ({
    id: page.pageKey,
    label: pageLabel(page),
    sub: groupText(page, locale) || undefined,
  }));
  const warnings = accessWarningLabels(selectedPolicy);
  const visiblePages = (config?.pages ?? []).filter((page) =>
    matchesSearch(treeQuery, pageLabel(page), page.pageKey,
      groupText(page, locale)));

  const toggle = (
    label: string, checked: boolean, onChange: (value: boolean) => void,
  ) => (
    <div className="field row wa-toggle-field"
      style={{ gap: 8, alignItems: 'center' }}>
      <Switch aria-label={label} checked={checked} onChange={onChange} />
      <span>{label}</span>
    </div>
  );

  const modeBadge = (policy: AccessPolicy) => (
    <span className={`wa-access-badge${policy.mode === 'restricted' ? ' is-restricted' : ''}`}>
      {tr(policy.mode === 'restricted'
        ? 'workspaceApp.accessRestricted' : 'workspaceApp.accessInherit')}
      {policy.mode === 'restricted' && ` · ${policy.subjects.length}`}
    </span>
  );

  const syncState = saveError ? 'error' : dirty ? 'pending' : 'synced';

  return (
    <Drawer
      title={tr('workspaceApp.accessBreadcrumb', [props.appName])}
      open={open}
      onClose={requestClose}
      size="min(1380px, 100vw)"
      className="wa-settings-drawer"
      footer={(
        <div className="wa-settings-footer">
          <span className="wa-settings-footer-state" role="status">
            {errorCount > 0 ? (
              <span className="wa-access-error-count">
                <WarningOutlined aria-hidden />
                {tr('workspaceApp.accessErrorCount', [errorCount])}
              </span>
            ) : dirty ? (
              <>
                <span className="wa-dirty-dot" aria-hidden />
                {tr('workspaceApp.accessUnsaved')}
              </>
            ) : tr('workspaceApp.accessNoChanges')}
          </span>
          <span className="wa-settings-footer-actions">
            <Btn type="button" variant="ghost" onClick={requestClose}>
              {tr('common.cancel')}
            </Btn>
            <Btn type="button" variant="primary"
              disabled={!config || !dirty || errorCount > 0}
              loading={saving}
              title={errorCount > 0
                ? tr('workspaceApp.accessInvalid') : undefined}
              onClick={() => void save()}>
              {tr('common.save')}
            </Btn>
          </span>
        </div>
      )}
    >
      {!config && <EditorLoading centered />}
      {config && layout && (
        <div data-region="workspace-app.settings" className="wa-settings-layout">
          <nav className="wa-settings-tree"
            aria-label={tr('workspaceApp.pages')}>
            {config.pages.length > 6 && (
              <TextField type="search"
                aria-label={tr('common.search')}
                placeholder={tr('common.search')}
                value={treeQuery}
                onChange={(event) => setTreeQuery(event.target.value)} />
            )}
            <button type="button"
              className={`wa-tree-node${selected === 'app' ? ' is-selected' : ''}`}
              aria-current={selected === 'app' || undefined}
              onClick={() => setSelected('app')}>
              <AppstoreOutlined aria-hidden />
              <span className="wa-tree-node-name" title={props.appName}>
                {props.appName}
              </span>
              {modeBadge(config.appAccess ?? accessFromLegacy([], []))}
              {nodeErrors.some((entry) => entry.node === 'app') && (
                <span className="wa-tree-error-dot" role="img"
                  aria-label={tr('workspaceApp.accessErrors')} />
              )}
            </button>
            <div className="wa-tree-pages" role="list">
              {visiblePages.map((page) => {
                const policy = page.access ?? accessFromLegacy([], []);
                const group = groupText(page, locale);
                return (
                  <button key={page.pageKey} type="button" role="listitem"
                    className={`wa-tree-node is-page${selected === page.pageKey ? ' is-selected' : ''}`}
                    aria-current={selected === page.pageKey || undefined}
                    onClick={() => setSelected(page.pageKey)}>
                    <LayoutOutlined aria-hidden />
                    <span className="wa-tree-node-main">
                      <span className="wa-tree-node-name" title={pageLabel(page)}>
                        {pageLabel(page)}
                      </span>
                      {group && (
                        <span className="wa-tree-node-sub">{group}</span>
                      )}
                    </span>
                    {modeBadge(policy)}
                    {nodeErrors.some((entry) => entry.node === page.pageKey) && (
                      <span className="wa-tree-error-dot" role="img"
                        aria-label={tr('workspaceApp.accessErrors')} />
                    )}
                  </button>
                );
              })}
              {!visiblePages.length && (
                <p className="wa-access-empty">
                  {tr('workspaceApp.accessNoResults')}
                </p>
              )}
            </div>
          </nav>

          <div className="wa-settings-editor">
            {selectedPage ? (
              <>
                <section className="wa-settings-section"
                  aria-label={pageLabel(selectedPage)}>
                  <h3>{pageLabel(selectedPage)}</h3>
                  <div className="props-grid">
                    <div className="field">
                      <label htmlFor="wa-page-url">URL</label>
                      <TextField id="wa-page-url" value={selectedPage.urlSegment}
                        onChange={(e) => patchPage(selectedPageIndex,
                          { urlSegment: e.target.value })} />
                    </div>
                    <div className="field">
                      <label htmlFor="wa-page-label-vi">
                        {tr('common.labelVI')}
                      </label>
                      <TextField id="wa-page-label-vi"
                        value={labelText(selectedPage.label, 'vi')}
                        onChange={(e) => patchPage(selectedPageIndex, {
                          label: {
                            vi: e.target.value,
                            en: labelText(selectedPage.label, 'en'),
                          },
                        })} />
                    </div>
                    <div className="field">
                      <label htmlFor="wa-page-label-en">
                        {tr('common.labelEN')}
                      </label>
                      <TextField id="wa-page-label-en"
                        value={labelText(selectedPage.label, 'en')}
                        onChange={(e) => patchPage(selectedPageIndex, {
                          label: {
                            vi: labelText(selectedPage.label, 'vi'),
                            en: e.target.value,
                          },
                        })} />
                    </div>
                    <div className="field">
                      <label htmlFor="wa-page-order">
                        {tr('workspaceApp.order')}
                      </label>
                      <TextField id="wa-page-order" type="number"
                        value={selectedPage.order}
                        onChange={(e) => patchPage(selectedPageIndex,
                          { order: Number(e.target.value) || 0 })} />
                    </div>
                    <div className="field">
                      <label htmlFor="wa-page-icon">{tr('common.icon')}</label>
                      <SelectField id="wa-page-icon"
                        value={selectedPage.icon ?? 'layout'}
                        onChange={(e) => patchPage(selectedPageIndex,
                          { icon: e.target.value })}>
                        {WORKSPACE_APP_ICONS.map((icon) => (
                          <option key={icon} value={icon}>{icon}</option>
                        ))}
                      </SelectField>
                    </div>
                    <div className="field">
                      <label htmlFor="wa-page-group-vi">
                        {`${tr('workspaceApp.menuGroup')} VI`}
                      </label>
                      <TextField id="wa-page-group-vi"
                        value={groupText(selectedPage, 'vi')}
                        onChange={(e) => patchPage(selectedPageIndex, {
                          menuGroup: e.target.value
                            || groupText(selectedPage, 'en')
                            ? {
                              vi: e.target.value,
                              en: groupText(selectedPage, 'en'),
                            } : null,
                        })} />
                    </div>
                    <div className="field">
                      <label htmlFor="wa-page-group-en">
                        {`${tr('workspaceApp.menuGroup')} EN`}
                      </label>
                      <TextField id="wa-page-group-en"
                        value={groupText(selectedPage, 'en')}
                        onChange={(e) => patchPage(selectedPageIndex, {
                          menuGroup: e.target.value
                            || groupText(selectedPage, 'vi')
                            ? {
                              vi: groupText(selectedPage, 'vi'),
                              en: e.target.value,
                            } : null,
                        })} />
                    </div>
                    {toggle(tr('workspaceApp.hiddenPage'),
                      selectedPage.hidden === true,
                      (hidden) => patchPage(selectedPageIndex, { hidden }))}
                  </div>
                </section>
                <section className="wa-settings-section"
                  aria-label={tr('workspaceApp.access')}>
                  <h3>{tr('workspaceApp.access')}</h3>
                  <AccessEditor
                    value={selectedPolicy}
                    onChange={(access) => patchPageAccess(
                      selectedPageIndex, access)}
                    directory={directory}
                    menuPages={menuPages}
                  />
                </section>
              </>
            ) : (
              <>
                <section className="wa-settings-section"
                  aria-label={tr('workspaceApp.access')}>
                  <h3>{tr('workspaceApp.access')}</h3>
                  <AccessEditor
                    value={selectedPolicy}
                    onChange={patchAppAccess}
                    directory={directory}
                    menuPages={menuPages}
                  />
                </section>

                <section className="wa-settings-section" aria-label={tr('workspaceApp.sectionApp')}>
                  <h3>{tr('workspaceApp.sectionApp')}</h3>
                  <div className="field row" style={{ gap: 10, alignItems: 'center' }}>
                    <Switch
                      aria-label={tr('workspaceApp.enableWorkspaceApp')}
                      checked={config.enabled}
                      onChange={(enabled) => patch({ enabled })}
                    />
                    <span>{config.enabled
                      ? tr('common.on') : tr('common.off')}</span>
                  </div>
                  <div className="props-grid">
                    <div className="field">
                      <label>{tr('workspaceApp.appKind')}</label>
                      <span className="row wa-kind-preset" style={{ gap: 6 }}>
                        {(['erp', 'case', 'hybrid'] as WorkspaceAppKind[]).map((kind) => (
                          <Btn key={kind} type="button"
                            variant={layout.appKind === kind ? 'primary' : 'ghost'}
                            aria-pressed={layout.appKind === kind}
                            onClick={() => patch({
                              layout: applyAppKindPreset(layout, kind),
                            })}>
                            {tr(kind === 'erp' ? 'workspaceApp.appKindErp'
                              : kind === 'case' ? 'workspaceApp.appKindCase'
                                : 'workspaceApp.appKindHybrid')}
                          </Btn>
                        ))}
                      </span>
                    </div>
                    <div className="field">
                      <label htmlFor="wa-url">URL</label>
                      <TextField id="wa-url" value={config.urlSegment}
                        onChange={(e) => patch({ urlSegment: e.target.value })} />
                    </div>
                    <div className="field">
                      <label htmlFor="wa-icon">{tr('common.icon')}</label>
                      <SelectField id="wa-icon" value={config.icon}
                        onChange={(e) => patch({ icon: e.target.value })}>
                        {WORKSPACE_APP_ICONS.map((icon) => (
                          <option key={icon} value={icon}>{icon}</option>
                        ))}
                      </SelectField>
                    </div>
                    <div className="field">
                      <label htmlFor="wa-theme">{tr('workspaceApp.theme')}</label>
                      <span className="row wa-theme-row">
                        <SelectField id="wa-theme" value={workspaceTheme(config.theme).name}
                          onChange={(e) => patch({ theme: e.target.value })}>
                          {WORKSPACE_THEMES.map((theme) => (
                            <option key={theme.name} value={theme.name}>{theme.name}</option>
                          ))}
                        </SelectField>
                        <span className="wa-theme-swatch" aria-hidden
                          style={{ background: workspaceTheme(config.theme).accent }} />
                      </span>
                    </div>
                    <div className="field">
                      <label htmlFor="wa-layout">{tr('workspaceApp.layout')}</label>
                      <SelectField id="wa-layout" value={layout.preset}
                        onChange={(e) => patchLayout({
                          preset: e.target.value as WorkspaceAppLayoutPreset,
                        })}>
                        <option value="left">{tr('workspaceApp.layoutLeft')}</option>
                        <option value="top">{tr('workspaceApp.layoutTop')}</option>
                        <option value="left-top">
                          {tr('workspaceApp.layoutLeftTop')}
                        </option>
                        <option value="none">{tr('workspaceApp.layoutNone')}</option>
                      </SelectField>
                    </div>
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
                    {toggle(tr('workspaceApp.defaultCollapsed'), layout.defaultCollapsed,
                      (defaultCollapsed) => patchLayout({ defaultCollapsed }))}
                    {toggle(tr('workspaceApp.showTitle'), layout.showTitle,
                      (showTitle) => patchLayout({ showTitle }))}
                    {toggle(tr('workspaceApp.showSearch'), layout.showSearch,
                      (showSearch) => patchLayout({ showSearch }))}
                    <div className="field">
                      <label htmlFor="wa-order">{tr('workspaceApp.order')}</label>
                      <TextField id="wa-order" type="number" value={config.order}
                        onChange={(e) => patch({ order: Number(e.target.value) || 0 })} />
                    </div>
                  </div>
                </section>

                <section className="wa-settings-section" aria-label={tr('workspaceApp.sectionHeader')}>
                  <h3>{tr('workspaceApp.sectionHeader')}</h3>
                  <div className="props-grid">
                    {toggle(tr('workspaceApp.headerEnabled'), layout.header.enabled,
                      (enabled) => patchLayout({
                        header: { ...layout.header, enabled },
                      }))}
                    {toggle(tr('workspaceApp.showAppName'), layout.header.showAppName,
                      (showAppName) => patchLayout({
                        header: { ...layout.header, showAppName },
                      }))}
                    {toggle(tr('workspaceApp.showPageTitle'), layout.header.showPageTitle,
                      (showPageTitle) => patchLayout({
                        header: { ...layout.header, showPageTitle },
                      }))}
                    {toggle(tr('workspaceApp.showUser'), layout.header.showUser,
                      (showUser) => patchLayout({
                        header: { ...layout.header, showUser },
                      }))}
                  </div>
                </section>

                <section className="wa-settings-section" aria-label={tr('workspaceApp.sectionNavigation')}>
                  <h3>{tr('workspaceApp.sectionNavigation')}</h3>
                  <div className="props-grid">
                    {toggle(tr('workspaceApp.showInbox'), layout.navigation.showInbox,
                      (showInbox) => patchLayout({
                        navigation: { ...layout.navigation, showInbox },
                      }))}
                    {toggle(tr('workspaceApp.showFavorites'), layout.navigation.showFavorites,
                      (showFavorites) => patchLayout({
                        navigation: { ...layout.navigation, showFavorites },
                      }))}
                    <div className="field">
                      <label htmlFor="wa-landing">{tr('workspaceApp.landingPage')}</label>
                      <SelectField id="wa-landing" value={layout.landingPageUrl ?? ''}
                        onChange={(e) => patchLayout({
                          landingPageUrl: e.target.value || null,
                        })}>
                        <option value="">{tr('workspaceApp.landingFirstPage')}</option>
                        {config.pages.map((page) => (
                          <option key={page.pageKey} value={page.urlSegment}>
                            {pageLabel(page)}
                          </option>
                        ))}
                      </SelectField>
                    </div>
                  </div>
                </section>

                <section className="wa-settings-section" aria-label={tr('workspaceApp.pages')}>
                  <h3>{tr('workspaceApp.pages')}</h3>
                  {config.pages.map((page, index) => (
                    <div key={page.pageKey} className="wa-page-row">
                      <button type="button" className="wa-page-row-main"
                        onClick={() => setSelected(page.pageKey)}>
                        <LayoutOutlined aria-hidden />
                        <span className="wa-tree-node-name" title={pageLabel(page)}>
                          {pageLabel(page)}
                        </span>
                        <span className="wa-access-key">{page.pageKey}</span>
                        {modeBadge(page.access ?? accessFromLegacy([], []))}
                      </button>
                      <span className="row">
                        <IconBtn label={tr('common.up')} disabled={index === 0}
                          onClick={() => movePage(index, -1)}><ArrowUpOutlined /></IconBtn>
                        <IconBtn label={tr('common.down')} disabled={index === config.pages.length - 1}
                          onClick={() => movePage(index, 1)}><ArrowDownOutlined /></IconBtn>
                        <IconBtn label={tr('workspaceApp.remove')}
                          onClick={() => removePage(index)}><DeleteOutlined /></IconBtn>
                      </span>
                    </div>
                  ))}
                  {available.length > 0 && (
                    <div className="row" style={{ marginTop: 10 }}>
                      <SelectField aria-label={tr('common.page')} title={tr('common.page')} value={addKey}
                        onChange={(e) => setAddKey(e.target.value)}>
                        <option value="">{resolveLabel(
                          { vi: 'Chọn trang mẫu', en: 'Select page' }, locale)}</option>
                        {available.map((model) => (
                          <option key={model.key} value={model.refKey || model.key}>
                            {model.name} ({model.refKey || model.key})
                          </option>
                        ))}
                      </SelectField>
                      <IconBtn label={tr('workspaceApp.addPage')} onClick={addPage}><PlusOutlined /></IconBtn>
                    </div>
                  )}
                </section>
              </>
            )}
          </div>

          <aside className="wa-settings-summary"
            aria-label={tr('workspaceApp.accessSummary')}>
            <h3>{tr('workspaceApp.accessSummary')}</h3>
            <p className="wa-summary-node">
              {selectedPage ? pageLabel(selectedPage) : props.appName}
              {modeBadge(selectedPolicy)}
            </p>
            <div aria-live="polite">
              {accessSummarySentences(selectedPolicy, directory, menuPages)
                .map((sentence, index) => (
                  <p key={index} className="wa-summary-sentence">{sentence}</p>
                ))}
            </div>
            {warnings.length > 0 && (
              <div className="wa-summary-block is-warning">
                <h4>{tr('workspaceApp.accessWarnings')}</h4>
                {warnings.map((warning) => (
                  <p key={warning}>
                    <WarningOutlined aria-hidden /> {warning}
                  </p>
                ))}
              </div>
            )}
            {nodeErrors.length > 0 && (
              <div className="wa-summary-block is-error">
                <h4>{tr('workspaceApp.accessErrors')}</h4>
                {nodeErrors.map((entry) => (
                  <button key={entry.node} type="button"
                    className="wa-summary-error-link"
                    onClick={() => setSelected(entry.node)}>
                    {entry.label}
                    <span>
                      {tr('workspaceApp.accessErrorCount', [entry.count])}
                    </span>
                  </button>
                ))}
              </div>
            )}
            <div className="wa-summary-block">
              <h4>{tr('workspaceApp.accessSyncTitle')}</h4>
              <p className={`wa-access-sync is-${syncState}`} role="status">
                {syncState === 'synced' && <CheckCircleOutlined aria-hidden />}
                {syncState === 'error' && <CloseCircleOutlined aria-hidden />}
                {syncState === 'pending' && (
                  <span className="wa-dirty-dot" aria-hidden />
                )}
                {tr(syncState === 'synced'
                  ? 'workspaceApp.accessSynced'
                  : syncState === 'error'
                    ? 'workspaceApp.accessSyncError'
                    : 'workspaceApp.accessPending')}
              </p>
              {saveError && (
                <>
                  <p className="wa-access-error">{saveError}</p>
                  <Btn type="button" size="sm" variant="secondary"
                    loading={saving} disabled={errorCount > 0}
                    onClick={() => void save()}>
                    {tr('workspaceApp.accessRetry')}
                  </Btn>
                </>
              )}
            </div>
          </aside>
        </div>
      )}
    </Drawer>
  );
}
