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
  workspaceAppApi, WorkspaceAppConfig, WorkspaceAppLayout,
  WorkspaceAppLayoutPreset, WorkspaceAppPageMount,
} from './api';
import {
  normalizeWorkspaceLayout, slugify, sortPages, WORKSPACE_THEMES,
  workspaceTheme,
} from './logic';
import { SelectField, TextField } from '../../ui';
// Design-side Workspace App settings for one app: enable, url, icon,
// theme, order, app access, and the mounted pages (add from page
// models, edit url/label/order/groups, reorder, remove). Short labels,
// icon actions with tooltips.

const ICONS = ['appstore', 'dashboard', 'layout', 'home', 'folder', 'team', 'bank', 'file'];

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

  useEffect(() => {
    if (!open || !appKey) {
      return undefined;
    }
    let cancelled = false;
    workspaceAppApi.getConfig(identity, appKey)
      .then((loaded) => {
        if (cancelled) return;
        setConfig({
          ...loaded,
          layout: normalizeWorkspaceLayout(loaded.layout),
          pages: sortPages(loaded.pages),
        });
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
      return { ...current, pages };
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
      }],
    });
    setAddKey('');
  };

  const save = async () => {
    if (!config || saving) return;
    setSaving(true);
    try {
      const saved = await workspaceAppApi.saveConfig(identity, appKey, {
        ...config,
        usersAccess: parseCsv(usersAccess),
        groupsAccess: parseCsv(groupsAccess),
        pages: sortPages(config.pages),
      });
      setConfig({
        ...saved,
        layout: normalizeWorkspaceLayout(saved.layout),
        pages: sortPages(saved.pages),
      });
      toastSuccess(tr('workspaceApp.workspaceApp'));
    } catch (error) {
      toastError(describeError(error));
    } finally {
      setSaving(false);
    }
  };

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
      {config && (
        <div data-region="workspace-app.settings" className="workspace-app-settings">
          <div className="field row" style={{ gap: 10, alignItems: 'center' }}>
            <Switch
              aria-label={tr('workspaceApp.enableWorkspaceApp')}
              checked={config.enabled}
              onChange={(enabled) => patch({ enabled })}
            />
            <span>{config.enabled ? 'On' : 'Off'}</span>
          </div>
          <div className="props-grid">
            <div className="field">
              <label htmlFor="wa-url">URL</label>
              <TextField id="wa-url" value={config.urlSegment}
                onChange={(e) => patch({ urlSegment: e.target.value })} />
            </div>
            <div className="field">
              <label htmlFor="wa-icon">{tr('common.icon')}</label>
              <SelectField id="wa-icon" value={config.icon}
                onChange={(e) => patch({ icon: e.target.value })}>
                {ICONS.map((icon) => <option key={icon} value={icon}>{icon}</option>)}
              </SelectField>
            </div>
            <div className="field">
              <label htmlFor="wa-theme">{tr('workspaceApp.theme')}</label>
              <span className="row">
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
              <SelectField id="wa-layout" value={config.layout.preset}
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
                max={420} step={4} value={config.layout.sidebarWidth}
                onChange={(e) => patchLayout({
                  sidebarWidth: Number(e.target.value) || 232,
                })} />
            </div>
            <div className="field row" style={{ gap: 8, alignItems: 'center' }}>
              <Switch aria-label={tr('workspaceApp.defaultCollapsed')}
                checked={config.layout.defaultCollapsed}
                onChange={(defaultCollapsed) =>
                  patchLayout({ defaultCollapsed })} />
              <span>{tr('workspaceApp.defaultCollapsed')}</span>
            </div>
            <div className="field row" style={{ gap: 8, alignItems: 'center' }}>
              <Switch aria-label={tr('workspaceApp.showTitle')}
                checked={config.layout.showTitle}
                onChange={(showTitle) => patchLayout({ showTitle })} />
              <span>{tr('workspaceApp.showTitle')}</span>
            </div>
            <div className="field row" style={{ gap: 8, alignItems: 'center' }}>
              <Switch aria-label={tr('workspaceApp.showSearch')}
                checked={config.layout.showSearch}
                onChange={(showSearch) => patchLayout({ showSearch })} />
              <span>{tr('workspaceApp.showSearch')}</span>
            </div>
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

          <h3>{tr('workspaceApp.pages')}</h3>
          {config.pages.map((page, index) => (
            <div key={page.pageKey} className="workspace-app-page-row">
              <code title={page.pageKey}>{page.pageKey}</code>
              <TextField aria-label={`URL ${page.pageKey}`} title="URL" value={page.urlSegment}
                onChange={(e) => patchPage(index, { urlSegment: e.target.value })} />
              <TextField aria-label={`Label VI ${page.pageKey}`} title={tr('common.labelVI')}
                value={typeof page.label === 'string' ? page.label : page.label.vi ?? ''}
                onChange={(e) => patchPage(index, {
                  label: {
                    vi: e.target.value,
                    en: typeof page.label === 'string' ? page.label : page.label.en ?? '',
                  },
                })} />
              <TextField aria-label={`Label EN ${page.pageKey}`} title={tr('common.labelEN')}
                value={typeof page.label === 'string' ? page.label : page.label.en ?? ''}
                onChange={(e) => patchPage(index, {
                  label: {
                    vi: typeof page.label === 'string' ? page.label : page.label.vi ?? '',
                    en: e.target.value,
                  },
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
                  onClick={() => patch({
                    pages: config.pages.filter((_, i) => i !== index),
                  })}><DeleteOutlined /></IconBtn>
              </span>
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
        </div>
      )}
    </Drawer>
  );
}
