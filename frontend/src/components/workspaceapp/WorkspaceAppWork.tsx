import { ReactNode, useCallback, useEffect, useRef, useState } from 'react';
import {
  AppstoreOutlined, BankOutlined, DashboardOutlined, FileOutlined, FolderOutlined,
  HomeOutlined, InboxOutlined, LayoutOutlined, PushpinFilled, PushpinOutlined,
  StarFilled, StarOutlined, TeamOutlined,
} from '@ant-design/icons';
import { Identity } from '../../api/types';
import { describeError, FormApiError } from '../../formspike/api';
import { normalizeUnifiedPageDefinition } from '../../formspike/normalize';
import { Locale, UnifiedPageSchema } from '../../formspike/schema';
import { AntdFormView } from '../AntdFormView';
import { IconBtn, LocaleSelect, toastError } from '../ui';
import {
  ResolvedWorkspacePage, workspaceAppApi, WorkspaceAppList, WorkspaceAppRef,
} from './api';
import {
  firstPage, homepageHash, isSelected, pageHash, pageLabel, sortApps,
  WORK_HASH, workspaceTheme,
} from './logic';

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
  onLocaleChange: (locale: Locale) => void;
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
        setPageError(error instanceof FormApiError && error.status === 403
          ? (locale === 'vi' ? 'Không có quyền xem trang này.' : 'No access to this page.')
          : error instanceof FormApiError && error.status === 404
            ? (locale === 'vi' ? 'Trang không tồn tại.' : 'Page not found.')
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

  return (
    <div className={`workspace-app-layout${route === null ? ' no-menu' : ''}`}
      data-wa-theme={theme.name}
      style={{
        '--wa-accent': theme.accent,
        '--wa-menu-bg': theme.menuBg,
        '--wa-header-bg': theme.headerBg,
        '--wa-active-bg': theme.activeBg,
      } as React.CSSProperties}>
      {route !== null && (<nav className="card workspace-app-menu" aria-label="Workspace App">
        <button type="button"
          className={`workspace-app-item${route === null ? ' active' : ''}`}
          onClick={() => props.onNavigate(WORK_HASH)}>
          <InboxOutlined aria-hidden /> Inbox
        </button>
        {favorites.length > 0 && (
          <>
            <div className="workspace-app-group">
              <StarFilled aria-hidden /> {locale === 'vi' ? 'Yêu thích' : 'Favorites'}
            </div>
            {favorites.map((favorite) => (
              <button key={`${favorite.appUrl}/${favorite.pageUrl}`} type="button"
                className={`workspace-app-item sub${
                  isSelected(route, favorite.appUrl ?? '', favorite.pageUrl ?? '')
                    ? ' active' : ''}`}
                onClick={() => props.onNavigate(
                  pageHash(favorite.appUrl ?? '', favorite.pageUrl ?? ''))}>
                {pageLabel(favorite, locale)}
              </button>
            ))}
          </>
        )}
        {apps.map((app) => {
          const first = firstPage(app);
          return (
            <div key={app.urlSegment}>
              <button type="button" className="workspace-app-item app"
                disabled={!first}
                onClick={() => first
                  && props.onNavigate(pageHash(app.urlSegment, first.urlSegment))}>
                {APP_ICONS[app.icon] ?? APP_ICONS.appstore} {app.appName}
              </button>
              {app.pages.map((mounted) => (
                <button key={mounted.urlSegment} type="button"
                  className={`workspace-app-item sub${
                    isSelected(route, app.urlSegment, mounted.urlSegment) ? ' active' : ''}`}
                  onClick={() => props.onNavigate(
                    pageHash(app.urlSegment, mounted.urlSegment))}>
                  {pageLabel(mounted, locale)}
                  {mounted.favorite && <StarFilled aria-hidden className="workspace-app-star" />}
                </button>
              ))}
            </div>
          );
        })}
      </nav>)}
      <div className="workspace-app-main">
        {route === null && props.children}
        {route !== null && (
          <section className="card workspace-app-page-card">
            <div className="row workspace-app-page-head"
              style={{ justifyContent: 'space-between' }}>
              <h2 style={{ margin: 0 }}>
                {resolved ? pageLabel(resolved.page, locale) : route.pageUrl}
              </h2>
              <span className="row">
                {resolved && (
                  <>
                    <IconBtn
                      label={resolved.page.favorite
                        ? (locale === 'vi' ? 'Bỏ yêu thích' : 'Remove favorite')
                        : (locale === 'vi' ? 'Yêu thích' : 'Favorite')}
                      active={Boolean(resolved.page.favorite)}
                      onClick={() => void toggleFavorite()}>
                      {resolved.page.favorite ? <StarFilled /> : <StarOutlined />}
                    </IconBtn>
                    <IconBtn
                      label={resolved.homepage
                        ? (locale === 'vi' ? 'Bỏ trang chủ' : 'Clear homepage')
                        : (locale === 'vi' ? 'Đặt trang chủ' : 'Set homepage')}
                      active={resolved.homepage}
                      onClick={() => void toggleHomepage()}>
                      {resolved.homepage ? <PushpinFilled /> : <PushpinOutlined />}
                    </IconBtn>
                  </>
                )}
                <LocaleSelect value={locale} onChange={props.onLocaleChange} />
              </span>
            </div>
            {loadingPage && <p className="muted">Loading…</p>}
            {pageError && (
              <div className="alert error" style={{ marginTop: 12 }}>
                {pageError}{' '}
                <button type="button" className="btn"
                  onClick={() => props.onNavigate(WORK_HASH)}>
                  Inbox
                </button>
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
