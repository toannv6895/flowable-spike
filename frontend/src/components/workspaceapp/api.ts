import { Identity } from '../../api/types';
import { requestJson } from '../../formspike/api';
import { LocalizedText } from '../../formspike/schema';

// Workspace App client: Design config + Work runtime mounting of pages.

export interface WorkspaceAppPageMount {
  pageKey: string;
  urlSegment: string;
  label: LocalizedText;
  order: number;
  accessPermissions: string[];
  icon?: string;
  menuGroup?: LocalizedText | null;
  hidden?: boolean;
  appUrl?: string;
  pageUrl?: string;
  favorite?: boolean;
}

export type WorkspaceAppLayoutPreset = 'none' | 'top' | 'left' | 'left-top';

export type WorkspaceAppKind = 'erp' | 'case' | 'hybrid';

export interface WorkspaceAppHeader {
  enabled: boolean;
  showAppName: boolean;
  showPageTitle: boolean;
  showUser: boolean;
}

export interface WorkspaceAppNavigation {
  showInbox: boolean;
  showFavorites: boolean;
}

export interface WorkspaceAppLayout {
  preset: WorkspaceAppLayoutPreset;
  sidebarWidth: number;
  defaultCollapsed: boolean;
  showTitle: boolean;
  showSearch: boolean;
  appKind: WorkspaceAppKind;
  header: WorkspaceAppHeader;
  navigation: WorkspaceAppNavigation;
  landingPageUrl: string | null;
}

export interface WorkspaceAppConfig {
  appKey: string;
  appName: string;
  workspaceKey: string;
  tenantId: string;
  enabled: boolean;
  urlSegment: string;
  icon: string;
  theme: string;
  layout: WorkspaceAppLayout;
  order: number;
  usersAccess: string[];
  groupsAccess: string[];
  pages: WorkspaceAppPageMount[];
  version: number;
  expectedVersion?: number;
  updatedAt?: string | null;
}

export interface WorkspaceAppSummary {
  appKey: string;
  appName: string;
  urlSegment: string;
  icon: string;
  theme: string;
  layout: WorkspaceAppLayout;
  order: number;
  pages: WorkspaceAppPageMount[];
}

export interface WorkspaceAppRef {
  appUrl: string;
  pageUrl: string;
}

export interface WorkspaceAppList {
  apps: WorkspaceAppSummary[];
  favorites: WorkspaceAppPageMount[];
  homepage?: WorkspaceAppRef;
}

export interface ResolvedWorkspacePage {
  app: WorkspaceAppSummary;
  page: WorkspaceAppPageMount;
  definition: unknown;
  homepage: boolean;
}

const RUNTIME_BASE = '/api/workspace-apps';

export const workspaceAppApi = {
  getConfig: (identity: Identity, appKey: string) =>
    requestJson<WorkspaceAppConfig>(
      identity, `/api/design/apps/${encodeURIComponent(appKey)}/workspace-app`),
  saveConfig: (identity: Identity, appKey: string, config: WorkspaceAppConfig) =>
    requestJson<WorkspaceAppConfig>(
      identity, `/api/design/apps/${encodeURIComponent(appKey)}/workspace-app`, {
        method: 'PUT',
        body: JSON.stringify(config),
      }),
  list: (identity: Identity) =>
    requestJson<WorkspaceAppList>(identity, RUNTIME_BASE),
  resolvePage: (identity: Identity, appUrl: string, pageUrl: string) =>
    requestJson<ResolvedWorkspacePage>(
      identity,
      `${RUNTIME_BASE}/${encodeURIComponent(appUrl)}/pages/${encodeURIComponent(pageUrl)}`),
  setFavorite: (identity: Identity, appUrl: string, pageUrl: string, favorite: boolean) =>
    requestJson<{ favorite: boolean; favorites: WorkspaceAppPageMount[] }>(
      identity,
      `${RUNTIME_BASE}/${encodeURIComponent(appUrl)}/pages/${encodeURIComponent(pageUrl)}/favorite`,
      { method: 'POST', body: JSON.stringify({ favorite }) }),
  setHomepage: (identity: Identity, ref: WorkspaceAppRef) =>
    requestJson<{ homepage: WorkspaceAppRef }>(identity, `${RUNTIME_BASE}/homepage`, {
      method: 'PUT',
      body: JSON.stringify(ref),
    }),
  clearHomepage: (identity: Identity) =>
    requestJson<{ homepage: null }>(identity, `${RUNTIME_BASE}/homepage`, {
      method: 'DELETE',
    }),
};
