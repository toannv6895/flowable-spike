import { t as tr } from '../../i18n';
import { ReactNode, useCallback, useEffect, useRef, useState } from 'react';
import {
  AppstoreOutlined, BankOutlined, DashboardOutlined, FileOutlined, FolderOutlined,
  HomeOutlined, InboxOutlined, LayoutOutlined, MenuFoldOutlined,
  MenuUnfoldOutlined, PushpinFilled, PushpinOutlined, SearchOutlined,
  StarFilled, StarOutlined, TeamOutlined,
} from '@ant-design/icons';
import { Identity } from '../../api/types';
import { describeError, FormApiError } from '../../formspike/api';
import { normalizeUnifiedPageDefinition } from '../../formspike/normalize';
import { Locale, UnifiedPageSchema } from '../../formspike/schema';
import { AntdFormView } from '../AntdFormView';
import { EditorLoading, IconBtn, toastError } from '../ui';
import {
  ResolvedWorkspacePage, workspaceAppApi, WorkspaceAppList, WorkspaceAppRef,
} from './api';
import {
  fallbackPageHash, filterWorkspaceApps, groupPages, homepageHash,
  isSelected,
  landingPageUrl, normalizeWorkspaceLayout, pageHash, pageLabel, sortApps,
  WORK_HASH, workspaceTheme,
} from './logic';
import { Btn } from '../../ui';
// Work shell with Workspace App menu: favorites, then each app (level 1)
// with its pages (sub-menu). Clicking an app opens its first page; the
// hash route #/<appUrl>/<pageUrl> deep-links and survives reload. With
// no route the inbox children render, unless the user set a homepage.

const APP_ICONS: Record<string, ReactNode> = {
  appstore: <AppstoreOutlined aria-hidden />,
  dashboard: <DashboardOutlined aria-hidden />,
  layout: <LayoutOutlined aria-hidden />,
  home: <HomeOutlined aria-hidden />,
  folder: <FolderOutlined aria-hidden />,
  team: <TeamOutlined aria-hidden />,
  bank: <BankOutlined aria-hidden />,
  file: <FileOutlined aria-hidden />,
};

export function WorkspaceAppWork(props: {
  identity: Identity;
  locale: Locale;
  route: WorkspaceAppRef | null;
  onNavigate: (hash: string) => void;
  children: ReactNode;
}) {
  const { identity, locale, route } = props;
  const [list, setList] = useState<WorkspaceAppList | null>(null);
  const [resolved, setResolved] = useState<ResolvedWorkspacePage | null>(null);
  const [page, setPage] = useState<UnifiedPageSchema | null>(null);
  const [pageError, setPageError] = useState<string | null>(null);
  const [loadingPage, setLoadingPage] = useState(false);
  const [menuQuery, setMenuQuery] = useState('');
  const [collapsed, setCollapsed] = useState<boolean | null>(null);
  const homepageChecked = useRef<string>('');

  const reloadList = useCallback(async () => {
    try {
      const loaded = await workspaceAppApi.list(identity);
      setList({ ...loaded, apps: sortApps(loaded.apps) });
      return loaded;
    } catch {
      setList({ apps: [], favorites: [] });
      return null;
    }
  }, [identity]);

  useEffect(() => {
    void reloadList();
  }, [reloadList]);

  // Homepage: only when Work opens without any hash route.
  useEffect(() => {
    const key = `${identity.tenant}/${identity.user}`;
    if (!list || route || window.location.hash || homepageChecked.current === key) {
      return;
    }
    homepageChecked.current = key;
    const target = homepageHash(list);
    if (target) {
      props.onNavigate(target);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [list, route, identity.tenant, identity.user]);

  useEffect(() => {
    if (!route) {
      setResolved(null);
      setPage(null);
      setPageError(null);
      return undefined;
    }
    let cancelled = false;
    setLoadingPage(true);
    setPageError(null);
    workspaceAppApi.resolvePage(identity, route.appUrl, route.pageUrl)
      .then((loaded) => {
        if (cancelled) return;
        setResolved(loaded);
        setPage(normalizeUnifiedPageDefinition(loaded.definition, loaded.page.pageKey));
      })
      .catch((error: unknown) => {
        if (cancelled) return;
        setResolved(null);
        setPage(null);
        if (error instanceof FormApiError && error.status === 404) {
          // Mất quyền/gỡ mount giữa phiên: tải lại list theo quyền
          // mới nhất rồi về page hiện đầu tiên của app; không còn
          // page nào thì trạng thái trung tính kèm lối về hộp thư.
          void reloadList().then((loaded) => {
            if (cancelled) return;
            const target = loaded
              ? fallbackPageHash(
                { ...loaded, apps: sortApps(loaded.apps) }, route)
              : null;
            if (target) {
              props.onNavigate(target);
            } else {
              setPageError(tr('workspaceApp.pageNotFound'));
            }
          });
          return;
        }
        setPageError(error instanceof FormApiError && error.status === 403
          ? (tr('workspaceApp.noAccessToThisPage'))
          : describeError(error));
      })
      .finally(() => {
        if (!cancelled) setLoadingPage(false);
      });
    return () => {
      cancelled = true;
    };
  }, [identity, route, locale]);

  const toggleFavorite = async () => {
    if (!route || !resolved) return;
    try {
      await workspaceAppApi.setFavorite(
        identity, route.appUrl, route.pageUrl, !resolved.page.favorite);
      await reloadList();
      setResolved(await workspaceAppApi.resolvePage(identity, route.appUrl, route.pageUrl));
    } catch (error) {
      toastError(describeError(error));
    }
  };

  const toggleHomepage = async () => {
    if (!route || !resolved) return;
    try {
      if (resolved.homepage) {
        await workspaceAppApi.clearHomepage(identity);
      } else {
        await workspaceAppApi.setHomepage(identity, route);
      }
      await reloadList();
      setResolved(await workspaceAppApi.resolvePage(identity, route.appUrl, route.pageUrl));
    } catch (error) {
      toastError(describeError(error));
    }
  };

  const apps = list?.apps ?? [];
  const favorites = list?.favorites ?? [];
  const currentApp = route
    ? apps.find((app) => app.urlSegment === route.appUrl) : undefined;
  const theme = workspaceTheme(resolved?.app.theme ?? currentApp?.theme);
  const layout = normalizeWorkspaceLayout(
    resolved?.app.layout ?? currentApp?.layout);
  const collapseKey = route
    ? `wa-menu-collapsed:${identity.tenant}:${identity.user}:${route.appUrl}`
    : '';
  useEffect(() => {
    if (!route) return;
    const saved = window.localStorage.getItem(collapseKey);
    setCollapsed(saved === null ? layout.defaultCollapsed : saved === '1');
    // Chỉ đọc lại khi đổi app/người dùng; default đổi trong settings áp
    // cho lần mở app kế tiếp nếu người dùng chưa tự thu/mở.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [collapseKey]);
  const isCollapsed = collapsed ?? layout.defaultCollapsed;
  const toggleCollapsed = () => {
    const next = !isCollapsed;
    setCollapsed(next);
    window.localStorage.setItem(collapseKey, next ? '1' : '0');
  };
  const visibleApps = layout.showSearch
    ? filterWorkspaceApps(apps, menuQuery, locale) : apps;
  const visibleFavorites = layout.showSearch && menuQuery.trim()
    ? favorites.filter((favorite) => pageLabel(favorite, locale)
      .toLocaleLowerCase().includes(menuQuery.trim().toLocaleLowerCase()))
    : favorites;
  const currentTitle = resolved?.app.appName ?? currentApp?.appName;
  const header = layout.header;
  const showAppHeader = route !== null && header.enabled;
  const headerShowsAppName = showAppHeader && header.showAppName;
  const showInbox = layout.navigation.showInbox;
  const showFavorites = layout.navigation.showFavorites
    && visibleFavorites.length > 0;
  const showLeft = route !== null
    && (layout.preset === 'left' || layout.preset === 'left-top');
  const showTop = route !== null
    && (layout.preset === 'top' || layout.preset === 'left-top');
  const menuSearch = layout.showSearch && (
    <label className="workspace-app-search">
      <SearchOutlined aria-hidden />
      <input type="search" value={menuQuery}
        aria-label={tr('workspaceApp.searchMenu')}
        placeholder={tr('workspaceApp.searchMenu')}
        onChange={(event) => setMenuQuery(event.target.value)} />
    </label>
  );
  const inboxButton = (
    <Btn variant="ghost" type="button" className="workspace-app-item"
      aria-label={tr('workspaceApp.inbox')}
      title={isCollapsed && showLeft && !showTop
        ? tr('workspaceApp.inbox') : undefined}
      onClick={() => props.onNavigate(WORK_HASH)}>
      <InboxOutlined aria-hidden />
      <span className="workspace-app-item-label">
        {tr('workspaceApp.inbox')}
      </span>
    </Btn>
  );
  const pageIcon = (icon: string | undefined, label: string) => (
    icon && APP_ICONS[icon]
      ? <span className="workspace-app-item-icon" aria-hidden>{APP_ICONS[icon]}</span>
      : <span className="workspace-app-item-initial" aria-hidden>
          {label.slice(0, 1)}
        </span>
  );
  const favoriteButtons = visibleFavorites.map((favorite) => {
    return (
      <Btn variant="ghost" key={`${favorite.appUrl}/${favorite.pageUrl}`}
        type="button"
        aria-label={pageLabel(favorite, locale)}
        title={pageLabel(favorite, locale)}
        className="workspace-app-item sub"
        onClick={() => props.onNavigate(
          pageHash(favorite.appUrl ?? '', favorite.pageUrl ?? ''))}>
        {pageIcon(favorite.icon, pageLabel(favorite, locale))}
        <span className="workspace-app-item-label">
          {pageLabel(favorite, locale)}
        </span>
      </Btn>
    );
  });
  const appButtons = (mode: 'all' | 'appsOnly' | 'pagesOnly') =>
    visibleApps.map((app) => {
    if (mode === 'pagesOnly' && route?.appUrl !== app.urlSegment) return null;
    const landing = landingPageUrl(app);
    return (
      <div key={app.urlSegment} className="workspace-app-group-block">
        {mode !== 'pagesOnly' && !(showTop && layout.showTitle && visibleApps.length === 1) && (
          <Btn variant="ghost" type="button"
            className="workspace-app-item app"
            aria-label={app.appName} title={app.appName}
            disabled={!landing}
            onClick={() => landing
              && props.onNavigate(pageHash(app.urlSegment, landing))}>
            {APP_ICONS[app.icon] ?? APP_ICONS.appstore}
            <span className="workspace-app-item-label">{app.appName}</span>
          </Btn>
        )}
        {mode !== 'appsOnly' && groupPages(app.pages, locale).map((group) => (
          <div key={group.group ?? ''} className="workspace-app-menu-group">
            {group.group && !isCollapsed && (
              <div className="workspace-app-group">{group.group}</div>
            )}
            {group.pages.map((mounted) => {
              const active = isSelected(route, app.urlSegment, mounted.urlSegment);
              return (
                <Btn variant="ghost" key={mounted.urlSegment} type="button"
                  aria-current={active ? 'page' : undefined}
                  aria-label={pageLabel(mounted, locale)}
                  title={pageLabel(mounted, locale)}
                  className={`workspace-app-item sub${active ? ' active' : ''}`}
                  onClick={() => props.onNavigate(
                    pageHash(app.urlSegment, mounted.urlSegment))}>
                  {pageIcon(mounted.icon, pageLabel(mounted, locale))}
                  <span className="workspace-app-item-label">
                    {pageLabel(mounted, locale)}
                  </span>
                  {mounted.favorite && (
                    <StarFilled aria-hidden className="workspace-app-star" />
                  )}
                </Btn>
              );
            })}
          </div>
        ))}
      </div>
    );
  });

  return (
    <div data-region="workspace-app.work"
      className={`workspace-app-layout preset-${layout.preset}${
        route === null || layout.preset === 'none' ? ' no-menu' : ''}${
        isCollapsed && showLeft ? ' collapsed' : ''}${
        showAppHeader ? ' has-app-header' : ''}`}
      data-wa-theme={theme.name}
      data-wa-layout={layout.preset}
      style={{
        '--wa-accent': theme.accent,
        '--wa-menu-bg': theme.menuBg,
        '--wa-header-bg': theme.headerBg,
        '--wa-active-bg': theme.activeBg,
        '--wa-sidebar-width': `${layout.sidebarWidth}px`,
      } as React.CSSProperties}>
      {showAppHeader && (
        <header className="card workspace-app-header">
          {header.showAppName && currentTitle && (
            <Btn variant="ghost" type="button"
              className="workspace-app-header-app"
              aria-label={currentTitle} title={currentTitle}
              disabled={!currentApp || !landingPageUrl(currentApp)}
              onClick={() => {
                const target = currentApp && landingPageUrl(currentApp);
                if (currentApp && target) {
                  props.onNavigate(pageHash(currentApp.urlSegment, target));
                }
              }}>
              {APP_ICONS[resolved?.app.icon ?? currentApp?.icon ?? '']
                ?? APP_ICONS.appstore}
              <strong className="workspace-app-title">{currentTitle}</strong>
            </Btn>
          )}
          {header.showPageTitle && (
            <span className="workspace-app-header-page">
              {resolved ? pageLabel(resolved.page, locale) : route?.pageUrl}
            </span>
          )}
          {header.showUser && (
            <span className="workspace-app-header-user">{identity.user}</span>
          )}
        </header>
      )}
      {showTop && (
        <nav className="card workspace-app-topbar"
          aria-label={tr('common.workspaceApp')}>
          {layout.showTitle && !headerShowsAppName && currentTitle && (
            <strong className="workspace-app-title">{currentTitle}</strong>
          )}
          {menuSearch}
          {showInbox && inboxButton}
          {showFavorites && (
            <span className="workspace-app-top-group">
              <span className="workspace-app-group">
                <StarFilled aria-hidden /> {tr('workspaceApp.favorites')}
              </span>
              {favoriteButtons}
            </span>
          )}
          {appButtons(layout.preset === 'left-top' ? 'appsOnly' : 'all')}
        </nav>
      )}
      {showLeft && (
        <nav className="card workspace-app-menu"
          aria-label={tr('common.workspaceApp')}>
          <div className="workspace-app-menu-head">
            {layout.preset === 'left' && layout.showTitle && !headerShowsAppName && currentTitle && !isCollapsed && (
              <strong className="workspace-app-title">{currentTitle}</strong>
            )}
            <IconBtn
              label={isCollapsed
                ? tr('workspaceApp.expandMenu')
                : tr('workspaceApp.collapseMenu')}
              aria-expanded={!isCollapsed}
              onClick={toggleCollapsed}>
              {isCollapsed ? <MenuUnfoldOutlined /> : <MenuFoldOutlined />}
            </IconBtn>
          </div>
          {!isCollapsed && layout.preset === 'left' && menuSearch}
          {layout.preset === 'left' && showInbox && inboxButton}
          {layout.preset === 'left' && showFavorites && (
            <>
              {!isCollapsed && (
                <div className="workspace-app-group">
                  <StarFilled aria-hidden /> {tr('workspaceApp.favorites')}
                </div>
              )}
              {favoriteButtons}
            </>
          )}
          {appButtons(layout.preset === 'left-top' ? 'pagesOnly' : 'all')}
        </nav>
      )}
      <div className="workspace-app-main">
        {route === null && props.children}
        {route !== null && (
          <section className="card workspace-app-page-card">
            <div className="row workspace-app-page-head"
              style={{ justifyContent: 'space-between' }}>
              {showAppHeader && header.showPageTitle
                ? <span aria-hidden />
                : (
                  <h2 style={{ margin: 0 }}>
                    {resolved
                      ? pageLabel(resolved.page, locale) : route.pageUrl}
                  </h2>
                )}
              <span className="row">
                {resolved && (
                  <>
                    <IconBtn
                      label={resolved.page.favorite
                        ? (tr('workspaceApp.removeFavorite'))
                        : (tr('common.favorite'))}
                      active={Boolean(resolved.page.favorite)}
                      onClick={() => void toggleFavorite()}>
                      {resolved.page.favorite ? <StarFilled /> : <StarOutlined />}
                    </IconBtn>
                    <IconBtn
                      label={resolved.homepage
                        ? (tr('workspaceApp.clearHomepage'))
                        : (tr('workspaceApp.setHomepage'))}
                      active={resolved.homepage}
                      onClick={() => void toggleHomepage()}>
                      {resolved.homepage ? <PushpinFilled /> : <PushpinOutlined />}
                    </IconBtn>
                  </>
                )}
              </span>
            </div>
            {loadingPage && <EditorLoading centered />}
            {pageError && (
              <div className="alert error" style={{ marginTop: 12 }}>
                {pageError}{' '}
                <Btn variant="primary" type="button"
                  onClick={() => props.onNavigate(WORK_HASH)}>
                  {tr('workspaceApp.inbox')}
                </Btn>
              </div>
            )}
            {page && !pageError && (
              <div style={{ marginTop: 12 }}>
                <AntdFormView
                  key={`${route.appUrl}/${route.pageUrl}/${locale}/`
                    + `${identity.tenant}/${identity.user}/${identity.groups}`}
                  identity={identity}
                  schema={page}
                  locale={locale}
                  handlers={{ onApiError: (message) => toastError(message) }}
                  pageContext={{
                    temp: {},
                    currentUser: {
                      id: identity.user,
                      groups: identity.groups.split(',')
                        .map((g) => g.trim()).filter(Boolean),
                    },
                    route: { appUrl: route.appUrl, pageUrl: route.pageUrl },
                  }}
                />
              </div>
            )}
          </section>
        )}
      </div>
    </div>
  );
}
