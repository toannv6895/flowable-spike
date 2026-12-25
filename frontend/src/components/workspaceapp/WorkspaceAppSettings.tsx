import { t as tr } from '../../i18n';
import { useEffect, useState } from 'react';
import {
  ArrowDownOutlined, ArrowUpOutlined, DeleteOutlined, PlusOutlined, SaveOutlined,
} from '@ant-design/icons';
import { Drawer, Switch } from 'antd';
import { Identity } from '../../api/types';
import { describeError } from '../../formspike/api';
import { resolveLabel } from '../../formspike/schema';
import { EditorLoading, IconBtn, toastError, toastSuccess } from '../ui';
import {
  workspaceAppApi, AccessPolicy, WorkspaceAppConfig, WorkspaceAppKind,
  WorkspaceAppLayout, WorkspaceAppLayoutPreset, WorkspaceAppPageMount,
} from './api';
import { AccessEditor } from './AccessEditor';
import {
  accessFromLegacy, legacyFromAccess, normalizeAccess, serializeAccess,
  validateAccess,
} from './accessLogic';
import {
  applyAppKindPreset, normalizePageMount, normalizeWorkspaceLayout,
  slugify, sortPages, WORKSPACE_APP_ICONS, WORKSPACE_THEMES, workspaceTheme,
} from './logic';
import { Btn, SelectField, TextField } from '../../ui';
// Design-side Application designer for one app (mở rộng Workspace App):
// section Ứng dụng (loại ERP/Case/Hybrid + preset, url/icon/theme/layout),
// Header, Điều hướng (inbox/favorites/landing) và Trang (icon/nhóm/ẩn).
// Ít text, nhãn ngắn, action icon có tooltip.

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

export function WorkspaceAppSettings(props: {
  identity: Identity;
  appKey: string;
  appName: string;
  pageModels: PageModelOption[];
  open: boolean;
  onClose: () => void;
}) {
  const { identity, appKey, open } = props;
  const [config, setConfig] = useState<WorkspaceAppConfig | null>(null);
  const [usersAccess, setUsersAccess] = useState('');
  const [groupsAccess, setGroupsAccess] = useState('');
  const [addKey, setAddKey] = useState('');
  const [saving, setSaving] = useState(false);
  // Ảnh chụp lần tải/lưu gần nhất: khác nhau = chưa đồng bộ Permissions.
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
      })
      .catch((error: unknown) => {
        if (!cancelled) toastError(describeError(error));
      });
    return () => {
      cancelled = true;
    };
  }, [identity, appKey, open]);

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
  };

  const save = async () => {
    if (!config || saving) return;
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
      const appAccess = serializeAccess(policies[0]);
      const legacy = legacyFromAccess(appAccess);
      const saved = await workspaceAppApi.saveConfig(identity, appKey, {
        ...config,
        expectedVersion: config.version,
        appAccess,
        // Trường cũ đi theo subject để backend cũ vẫn enforce;
        // ô nhập cũ chỉ còn là đường tương thích khi chưa chạm editor.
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
      toastError(describeError(error));
    } finally {
      setSaving(false);
    }
  };

  const synced = config !== null
    && JSON.stringify(config) === syncedJson;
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
  const toggle = (
    label: string, checked: boolean, onChange: (value: boolean) => void,
  ) => (
    <div className="field row wa-toggle-field"
      style={{ gap: 8, alignItems: 'center' }}>
      <Switch aria-label={label} checked={checked} onChange={onChange} />
      <span>{label}</span>
    </div>
  );

  return (
    <Drawer
      title={`Workspace App · ${props.appName}`}
      open={open}
      onClose={props.onClose}
      size="min(840px, 100vw)"
      extra={(
        <IconBtn label={tr('common.save')} disabled={!config || saving} onClick={() => void save()}>
          <SaveOutlined />
        </IconBtn>
      )}
    >
      {!config && <EditorLoading centered />}
      {config && layout && (
        <div data-region="workspace-app.settings" className="workspace-app-settings">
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
              <div className="field">
                <label htmlFor="wa-users">{tr('common.users')}</label>
                <TextField id="wa-users" value={usersAccess} placeholder={tr('workspaceApp.user1User2')}
                  onChange={(e) => setUsersAccess(e.target.value)} />
              </div>
              <div className="field">
                <label htmlFor="wa-groups">{tr('common.groups')}</label>
                <TextField id="wa-groups" value={groupsAccess} placeholder={tr('workspaceApp.managersApprovers')}
                  onChange={(e) => setGroupsAccess(e.target.value)} />
              </div>
            </div>
          </section>

          <section className="wa-settings-section" aria-label={tr('workspaceApp.access')}>
            <h3>{tr('workspaceApp.access')}</h3>
            <AccessEditor
              value={config.appAccess ?? accessFromLegacy([], [])}
              onChange={patchAppAccess}
              synced={synced}
              showSync
            />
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
                      {labelText(page.label, 'vi') || page.pageKey}
                    </option>
                  ))}
                </SelectField>
              </div>
            </div>
          </section>

          <section className="wa-settings-section" aria-label={tr('workspaceApp.pages')}>
            <h3>{tr('workspaceApp.pages')}</h3>
            {config.pages.map((page, index) => (
              <div key={page.pageKey} className="wa-page-block">
                <div className="workspace-app-page-row">
                  <code title={page.pageKey}>{page.pageKey}</code>
                  <TextField aria-label={`URL ${page.pageKey}`} title="URL" value={page.urlSegment}
                    onChange={(e) => patchPage(index, { urlSegment: e.target.value })} />
                  <TextField aria-label={`Label VI ${page.pageKey}`} title={tr('common.labelVI')}
                    value={labelText(page.label, 'vi')}
                    onChange={(e) => patchPage(index, {
                      label: { vi: e.target.value, en: labelText(page.label, 'en') },
                    })} />
                  <TextField aria-label={`Label EN ${page.pageKey}`} title={tr('common.labelEN')}
                    value={labelText(page.label, 'en')}
                    onChange={(e) => patchPage(index, {
                      label: { vi: labelText(page.label, 'vi'), en: e.target.value },
                    })} />
                  <TextField aria-label={`Order ${page.pageKey}`} title={tr('workspaceApp.order')} type="number"
                    value={page.order}
                    onChange={(e) => patchPage(index, { order: Number(e.target.value) || 0 })} />
                  <TextField aria-label={`Groups ${page.pageKey}`} title={tr('common.groups')}
                    value={csv(page.accessPermissions)} placeholder="groups"
                    onChange={(e) => patchPage(index, {
                      accessPermissions: parseCsv(e.target.value),
                    })} />
                  <span className="row">
                    <IconBtn label={tr('common.up')} disabled={index === 0}
                      onClick={() => movePage(index, -1)}><ArrowUpOutlined /></IconBtn>
                    <IconBtn label={tr('common.down')} disabled={index === config.pages.length - 1}
                      onClick={() => movePage(index, 1)}><ArrowDownOutlined /></IconBtn>
                    <IconBtn label={tr('workspaceApp.remove')} danger
                      onClick={() => removePage(index)}><DeleteOutlined /></IconBtn>
                  </span>
                </div>
                <div className="wa-page-extra">
                  <SelectField aria-label={`${tr('common.icon')} ${page.pageKey}`}
                    title={tr('common.icon')} value={page.icon ?? 'layout'}
                    onChange={(e) => patchPage(index, { icon: e.target.value })}>
                    {WORKSPACE_APP_ICONS.map((icon) => (
                      <option key={icon} value={icon}>{icon}</option>
                    ))}
                  </SelectField>
                  <TextField aria-label={`${tr('workspaceApp.menuGroup')} VI ${page.pageKey}`}
                    title={`${tr('workspaceApp.menuGroup')} VI`}
                    placeholder={`${tr('workspaceApp.menuGroup')} VI`}
                    value={groupText(page, 'vi')}
                    onChange={(e) => patchPage(index, {
                      menuGroup: e.target.value || groupText(page, 'en')
                        ? { vi: e.target.value, en: groupText(page, 'en') }
                        : null,
                    })} />
                  <TextField aria-label={`${tr('workspaceApp.menuGroup')} EN ${page.pageKey}`}
                    title={`${tr('workspaceApp.menuGroup')} EN`}
                    placeholder={`${tr('workspaceApp.menuGroup')} EN`}
                    value={groupText(page, 'en')}
                    onChange={(e) => patchPage(index, {
                      menuGroup: e.target.value || groupText(page, 'vi')
                        ? { vi: groupText(page, 'vi'), en: e.target.value }
                        : null,
                    })} />
                  <span className="row" style={{ gap: 6, alignItems: 'center' }}>
                    <Switch aria-label={`${tr('workspaceApp.hiddenPage')} ${page.pageKey}`}
                      checked={page.hidden === true}
                      onChange={(hidden) => patchPage(index, { hidden })} />
                    <span>{tr('workspaceApp.hiddenPage')}</span>
                  </span>
                </div>
                <details className="wa-page-access"
                  open={validateAccess(
                    page.access ?? accessFromLegacy([], [])).length > 0
                    || undefined}>
                  <summary>
                    {tr('workspaceApp.access')}
                    {' · '}
                    {tr((page.access?.mode ?? 'inherit') === 'restricted'
                      ? 'workspaceApp.accessRestricted'
                      : 'workspaceApp.accessInherit')}
                  </summary>
                  <AccessEditor
                    value={page.access ?? accessFromLegacy([], [])}
                    onChange={(access) => patchPageAccess(index, access)}
                    synced={synced}
                  />
                </details>
              </div>
            ))}
            {available.length > 0 && (
              <div className="row" style={{ marginTop: 10 }}>
                <SelectField aria-label={tr('common.page')} title={tr('common.page')} value={addKey}
                  onChange={(e) => setAddKey(e.target.value)}>
                  <option value="">{resolveLabel(
                    { vi: 'Chọn trang mẫu', en: 'Select page' }, 'vi')}</option>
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
        </div>
      )}
    </Drawer>
  );
}
