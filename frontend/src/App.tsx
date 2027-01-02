import { t as tr } from './i18n';
import { lazy, Suspense, useEffect, useRef, useState } from 'react';
import { App as AntdApp, ConfigProvider, Spin } from 'antd';
import viVN from 'antd/locale/vi_VN';
import enUS from 'antd/locale/en_US';
import { setLocale, useLocale } from './i18n';
import { DEFAULT_TENANT_ID, Identity, normalizeTenantId } from './api/types';
import {
  PermissionsProvider, clearMyPermissionsCache, useMyPermissions,
  visibleAreas as selectVisibleAreas, visibleDesignViews,
  visibleWorkSections, runtimeShellMode, isStudioUser,
} from './api/rbacPermissions';
import type { UtilityView } from './components/DesignShell';
import { IdentityBar } from './components/IdentityBar';
import { EnvironmentBanner } from './components/EnvironmentPanel';
import {
  IdentitySession,
  loadIdentitySession,
  loginRedirectFor,
  startLogin,
  startSamlLogin,
} from './api/identitySession';
import {
  ApartmentOutlined, AppstoreOutlined, BookOutlined, CheckOutlined,
  DownOutlined,
  ExclamationCircleOutlined,
  InboxOutlined, PartitionOutlined,
  BugOutlined, DatabaseOutlined, SafetyCertificateOutlined, ToolOutlined,
  UnorderedListOutlined,
} from '@ant-design/icons';
import { parseDesignHash } from './components/designHash';
import { isHubHash } from './components/hub/logic';
import { HashRoute, landingPageUrl, pageHash, resolveHashArea, WORK_HASH } from './components/workspaceapp/logic';
import { workspaceAppApi, WorkspaceAppSummary } from './components/workspaceapp/api';
import { parseTaskHash } from './components/taskLogic';
import { parseInspectHash } from './components/inspect/logic';
import { EditorLoading, LocaleSelect, ToastHost } from './components/ui';
import { DS_ANTD_THEME } from './designSystem';
import { CanonicalIcon } from './icons';
import { Btn } from './ui';
import type { DocumentItem } from './formspike/api';

// R132 profile: DesignShell kéo toàn bộ editor/model panel vào
// initial chunk (3,77MB) dù app user chỉ mở Work/grid vài dòng.
// Lazy như Work/Hub/Inspect: chỉ tải khi vào khu Design.
const loadDesignShell = () => import('./components/DesignShell')
  .then((m) => ({ default: m.DesignShell }));
const DesignShell = lazy(loadDesignShell);

const loadWorkPanel = () => import('./components/WorkPanel')
  .then((m) => ({ default: m.WorkPanel }));
const WorkPanel = lazy(loadWorkPanel);

// R132: preload chunk khu vực theo hash ngay khi module load,
// song song parse main + gọi permissions, thay vì waterfall
// main -> permissions -> WorkPanel -> WorkspaceAppWork -> grid.
if (typeof window !== 'undefined') {
  const hash = window.location.hash;
  if (hash.startsWith('#/work') || hash.startsWith('#/app')) {
    void loadWorkPanel();
  } else if (!hash.startsWith('#/hub')
    && !hash.startsWith('#/inspect')) {
    void loadDesignShell();
  }
}

const HubShell = lazy(() =>
  import('./components/hub/HubShell').then((m) => ({ default: m.HubShell })),
);

const InspectShell = lazy(() =>
  import('./components/inspect/InspectShell')
    .then((m) => ({ default: m.InspectShell })),
);

// Orchestrate Studio shell: top navigation Design | Work. Design hosts the
// workspace/app/model registry with every existing editor embedded; Work is
// the unchanged operator inbox. Identity bar (tenant/user/groups stand-in
// for OIDC) stays visible in both.

type Area = 'design' | 'work' | 'hub' | 'inspect';

const IDENTITY_STORAGE_KEY = 'service-registry-identity';

function loadIdentity(): Identity {
  try {
    const raw = localStorage.getItem(IDENTITY_STORAGE_KEY);
    if (raw) {
      const saved = JSON.parse(raw) as Identity;
      // Identity lưu từ trước đợt Channel/Event thiếu access-events/channels:
      // bổ sung để editor event/channel mở được ngay, giữ nguyên phần còn lại.
      const groups = new Set((saved.groups ?? '').split(',').map((g) => g.trim()).filter(Boolean));
      if (saved.user === 'olivia') {
        groups.add('access-events');
        groups.add('access-channels');
        groups.add('access-hub');
        groups.add('access-inspect');
      }
      return {
        tenant: normalizeTenantId(saved.tenant),
        user: saved.user ?? 'olivia',
        groups: [...groups].join(','),
      };
    }
  } catch {
    // fall through to defaults
  }
  // Mặc định khớp identity seed backend (olivia: access-forms/slas/events/channels + approvers/managers)
  // để inbox mine/claim thấy task candidateGroups=approvers ngay.
  return { tenant: DEFAULT_TENANT_ID, user: 'olivia', groups: 'access-forms,access-slas,access-events,access-channels,access-hub,access-inspect,access-design,access-modeling-write,approvers,managers' };
}

export default function App() {
  const [identity, setIdentity] = useState<Identity>(loadIdentity);
  const locale = useLocale();
  // URL hash là nguồn sự thật cho khu vực đang hiển thị: tải màn,
  // sửa hash và back/forward đi qua cùng một bảng phân giải thuần
  // resolveHashArea, nên #/work reload ở lại Work thay vì rơi về Design.
  const [area, setArea] = useState<Area>(
    () => resolveHashArea(window.location.hash)?.area ?? 'design');
  // Toast cho link việc hỏng do WorkPanel hiện khi list đã mount; bắn ngay
  // lúc chờ session thì hết hạn trước khi người dùng thấy.
  const applyRoute = (route: HashRoute) => {
    if (route.badLink) {
      sessionStorage.setItem('badTaskLinkNotice', '1');
      window.dispatchEvent(new Event('bad-task-link'));
    }
    if (window.location.hash !== route.hash) {
      window.history.replaceState(null, '', route.hash);
    }
    setArea(route.area);
    if (route.area === 'design' && parseDesignHash(route.hash)) {
      // Deep-link dán vào tab đang mở (kể cả đang ở Work): chuyển
      // sang Design; DesignShell nghe hashchange để mở đúng model.
      // Loại bản ghi mở màn Bản ghi, model thường mở danh sách model.
      setDesignView(parseDesignHash(route.hash)?.type
        === 'recordType' ? 'records' : 'models');
    }
  };
  useEffect(() => {
    const route = resolveHashArea(window.location.hash);
    if (route) applyRoute(route);
  }, []);
  useEffect(() => {
    const onHashChange = () => {
      const route = resolveHashArea(window.location.hash);
      if (route) applyRoute(route);
    };
    window.addEventListener('hashchange', onHashChange);
    return () => window.removeEventListener('hashchange', onHashChange);
  }, []);
  const [session, setSession] = useState<IdentitySession | null>(null);
  // Tab title follows the screen; no module/parity claim in the title.
  useEffect(() => {
    const label = { design: 'Design', work: 'Work', hub: 'Hub',
      inspect: 'Inspect' }[area];
    document.title = `${label} · Orchestrate Studio`;
  }, [area]);
  // Menu Design: Models/Organization/Identity/Logs/Import OpenAPI nằm
  // trong dropdown của nút Design, không còn thanh tab riêng.
  const [designView, setDesignView] = useState<UtilityView>(() =>
    parseDesignHash(window.location.hash)?.type === 'recordType'
      ? 'records' : 'models');
  // Permission hiệu lực là nguồn sự thật cho menu; chưa tải xong
  // hoặc lỗi thì fail-closed (không render nav/nội dung khu vực).
  const [permissionReload, setPermissionReload] = useState(0);
  const permissionState = useMyPermissions(identity, permissionReload);
  const visibleAreas = selectVisibleAreas(
    permissionState.permissions, identity.groups);
  const designViews = visibleDesignViews(
    permissionState.permissions);
  // Route guard: deep-link/khu vực hiện tại không có quyền Xem
  // thì chuyển về khu vực được phép đầu tiên, không render màn
  // bị cấm dù chỉ một khung hình. URL đi theo màn: hash sửa xong
  // mới đổi area.
  useEffect(() => {
    if (permissionState.status !== 'ready') return;
    const redirect = (next: Area) => {
      setArea(next);
      const route = resolveHashArea(window.location.hash);
      const target = next === 'work' ? WORK_HASH
        : next === 'hub' ? '#/hub'
          : next === 'inspect' ? '#/inspect' : '#/design';
      if (!route || route.area !== next) {
        window.history.replaceState(null, '', target);
      }
    };
    if (!visibleAreas[area]) {
      const next = (['work', 'design', 'hub', 'inspect'] as const)
        .find((candidate) => visibleAreas[candidate]);
      if (next && next !== area) redirect(next);
    }
    if (visibleAreas.design
      && !designViews.includes(designView)
      && designViews[0]) {
      setDesignView(designViews[0]);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [permissionState.status, visibleAreas.design, visibleAreas.work,
    visibleAreas.hub, visibleAreas.inspect, area, designView]);
  // Ctrl+K document hit: Work > Documents opens its drawer.
  const [pendingDocument, setPendingDocument] =
    useState<DocumentItem | null>(null);
  const [designMenuOpen, setDesignMenuOpen] = useState(false);
  // R111 admin/dev preview runtime như app user (ẩn hệ thống).
  const [previewAppUser, setPreviewAppUser] = useState(
    () => sessionStorage.getItem('previewAppUser') === '1');
  const [appSwitcherOpen, setAppSwitcherOpen] = useState(false);
  const [switcherApps, setSwitcherApps] = useState<WorkspaceAppSummary[]>([]);
  const openAppRuntime = (app: WorkspaceAppSummary) => {
    const landing = landingPageUrl(app) ?? app.pages[0]?.urlSegment;
    if (!landing) return;
    sessionStorage.setItem('previewAppUser', '1');
    setPreviewAppUser(true);
    setAppSwitcherOpen(false);
    window.location.hash = pageHash(app.urlSegment, landing);
    setArea('work');
  };
  const togglePreviewAppUser = () => {
    setPreviewAppUser((v) => {
      sessionStorage.setItem('previewAppUser', v ? '0' : '1');
      return !v;
    });
    window.history.replaceState(null, '', WORK_HASH);
    setArea('work');
  };
  const designMenuRef = useRef<HTMLDivElement>(null);
  useEffect(() => {
    if (!designMenuOpen) return undefined;
    const onDown = (event: MouseEvent) => {
      if (!designMenuRef.current?.contains(event.target as Node)) {
        setDesignMenuOpen(false);
      }
    };
    const onKey = (event: KeyboardEvent) => {
      if (event.key === 'Escape') setDesignMenuOpen(false);
    };
    document.addEventListener('mousedown', onDown);
    document.addEventListener('keydown', onKey);
    return () => {
      document.removeEventListener('mousedown', onDown);
      document.removeEventListener('keydown', onKey);
    };
  }, [designMenuOpen]);

  // BFF session (oidc mode): current user from /api/identity/me
  // replaces the dev-header stand-in; dev-header mode is unchanged.
  useEffect(() => {
    let cancelled = false;
    void loadIdentitySession().then((loaded) => {
      if (cancelled) return;
      setSession(loaded);
      if (loaded.mode === 'oidc' && loaded.authenticated && loaded.userId) {
        setIdentity({
          tenant: normalizeTenantId(loaded.tenantId),
          user: loaded.userId,
          groups: loaded.groups.join(','),
        });
      }
      // OIDC mode without a session never enters the shell: go
      // straight to the IdP, keeping the current path as returnTo.
      const redirect = loginRedirectFor(loaded, window.location);
      if (redirect) window.location.assign(redirect);
    });
    return () => {
      cancelled = true;
    };
  }, []);

  useEffect(() => {
    // Only the dev-header stand-in is persisted; an OIDC session
    // identity must not overwrite it.
    if (session?.mode !== 'oidc') {
      localStorage.setItem(IDENTITY_STORAGE_KEY, JSON.stringify(identity));
    }
  }, [identity, session]);

  // Until identity is known (and, in OIDC mode, authenticated) the
  // shell must not render: unauthenticated users are redirected to
  // the IdP by the effect above; a failed callback lands here with
  // identity_error and gets a retry instead of a redirect loop.
  if (!session || (session.mode === 'oidc' && !session.authenticated)) {
    const failed = new URLSearchParams(window.location.search)
      .has('identity_error');
    return (
      <ConfigProvider locale={locale === 'vi' ? viVN : enUS}
        theme={DS_ANTD_THEME}>
      <div className="app" style={{
        minHeight: '100dvh', display: 'flex', alignItems: 'center',
        justifyContent: 'center', padding: 16, boxSizing: 'border-box',
      }}>
        <main style={{
          width: '100%', maxWidth: 400, boxSizing: 'border-box',
          alignSelf: 'center', height: 'fit-content',
          background: 'var(--surface)', border: '1px solid var(--border)',
          borderRadius: 16, padding: '32px 24px',
          boxShadow: '0 12px 32px rgb(15 40 50 / 10%)',
          display: 'flex', flexDirection: 'column', alignItems: 'center',
          gap: 12, textAlign: 'center',
        }}>
          <div style={{
            display: 'flex', alignItems: 'center', gap: 8,
            color: 'var(--accent)', fontWeight: 700, fontSize: 16,
            lineHeight: 1.4, marginBottom: 12,
          }}>
            <span aria-hidden style={{
              width: 36, height: 36, borderRadius: 10, flexShrink: 0,
              display: 'inline-flex', alignItems: 'center',
              justifyContent: 'center', fontSize: 18,
              background: 'var(--ds-primary-tint, var(--surface))',
            }}>
              <PartitionOutlined aria-hidden />
            </span>
            <span>{tr('app.orchestrateStudio')}</span>
          </div>
          {failed && (
            <span aria-hidden style={{
              width: 44, height: 44, borderRadius: '50%',
              display: 'inline-flex', alignItems: 'center',
              justifyContent: 'center', fontSize: 22,
              color: 'var(--danger)',
              background: 'color-mix(in srgb, var(--ds-danger-fill) 8%, var(--ds-surface))',
            }}>
              <ExclamationCircleOutlined aria-hidden />
            </span>
          )}
          <h1 style={{ margin: 0, fontSize: 20, lineHeight: 1.4 }}>
            {failed
              ? tr('app.signInFailedTitle')
              : tr('app.signInWaitingTitle')}
          </h1>
          <p className="muted" style={{
            margin: 0, fontSize: 14, lineHeight: 1.5, maxWidth: 320,
          }}>
            {failed
              ? tr('app.signInFailedHint')
              : tr('app.signInWaitingHint')}
          </p>
          {failed ? (
            <>
              <Btn variant="primary" size="lg"
                style={{ width: '100%', minHeight: 44, marginTop: 12 }}
                onClick={() => startLogin('/')}>
                {tr('app.signInAgain')}
              </Btn>
              {session?.samlLogin && (
                <Btn variant="secondary" size="lg"
                  aria-label={tr('identity.organizationSignIn')}
                  style={{ width: '100%', minHeight: 44 }}
                  onClick={() => startSamlLogin('/')}>
                  <ApartmentOutlined aria-hidden />
                  {tr('identity.organizationSignIn')}
                </Btn>
              )}
            </>
          ) : (
            <div style={{ marginTop: 12 }} role="status"
              aria-label={tr('app.signInWaitingTitle')}>
              <Spin />
            </div>
          )}
          <p className="muted" style={{
            margin: 0, fontSize: 12, lineHeight: 1.5, maxWidth: 320,
          }}>
            {failed
              ? tr('app.signInFailedNote')
              : tr('app.signInWaitingNote')}
          </p>
        </main>
      </div>
      </ConfigProvider>
    );
  }

  // Fail-closed: chưa có permission hiệu lực thì không menu, không
  // nội dung khu vực (tránh flash menu cấm theo group legacy).
  if (permissionState.status !== 'ready'
    || !Object.values(visibleAreas).some(Boolean)) {
    const failed = permissionState.status === 'error';
    const noAccess = permissionState.status === 'ready';
    return (
      <ConfigProvider locale={locale === 'vi' ? viVN : enUS}
        theme={DS_ANTD_THEME}>
      <div className="app">
        <header className="topbar" data-region="shell.topbar">
          <div className="brand">
            <h1><PartitionOutlined aria-hidden /> {tr('app.orchestrateStudio')}</h1>
          </div>
          <div className="row topbar-actions">
            <LocaleSelect value={locale} onChange={setLocale} />
            <IdentityBar identity={identity} onChange={setIdentity} session={session} />
          </div>
        </header>
        <main style={{
          display: 'flex', flexDirection: 'column', alignItems: 'center',
          gap: 12, padding: '64px 16px', textAlign: 'center',
        }} role={failed || noAccess ? 'alert' : 'status'}>
          {failed || noAccess ? (
            <>
              <SafetyCertificateOutlined aria-hidden
                style={{ fontSize: 28, color: 'var(--muted)' }} />
              <strong>{failed
                ? tr('app.permissionsLoadFailed')
                : tr('app.noAccessTitle')}</strong>
              <span className="muted">{tr('app.noAccessHint')}</span>
              {failed && (
                <Btn variant="primary" onClick={() => {
                  clearMyPermissionsCache(identity);
                  setPermissionReload((n) => n + 1);
                }}>
                  {tr('common.retry')}
                </Btn>
              )}
            </>
          ) : <Spin />}
        </main>
      </div>
      </ConfigProvider>
    );
  }

  // User thường (chỉ có Work) trong một Application: app chiếm toàn
  // UI, không header Studio/Work. Designer/admin giữ topbar như cũ.
  const shellMode = runtimeShellMode(
    permissionState.permissions, identity.groups, previewAppUser);
  const studioUser = isStudioUser(
    permissionState.permissions, identity.groups);
  const ordinaryUser = shellMode === 'app';
  const hideStudioHeader = ordinaryUser && area === 'work';
  return (
    <ConfigProvider locale={locale === 'vi' ? viVN : enUS}
        theme={DS_ANTD_THEME}>
    <PermissionsProvider value={permissionState}>
    <AntdApp component={false}
        message={{ top: 128, maxCount: 3 }}
        notification={{ top: 128, maxCount: 3 }}>
    <ToastHost />
    <div className={`app${hideStudioHeader ? ' app-fullscreen' : ''}`}>
      {!hideStudioHeader && (
      <header className="topbar" data-region="shell.topbar">
        <div className="brand">
          <h1><PartitionOutlined aria-hidden /> {tr('app.orchestrateStudio')}</h1>
          <EnvironmentBanner />
        </div>
        <nav className="tabs topbar-nav" data-region="shell.nav"
          aria-label={tr('app.mainArea')}>
          {visibleAreas.design && (
          <div className="design-menu-wrap" ref={designMenuRef}>
            <Btn variant="ghost" className={`tab${area === 'design' ? ' active' : ''}`}
              aria-haspopup="menu" aria-expanded={designMenuOpen}
              onClick={() => {
                if (area !== 'design') {
                  window.history.replaceState(null, '', '#/design');
                  setArea('design');
                }
                setDesignMenuOpen((open) => !open);
              }}>
              <AppstoreOutlined aria-hidden /> {tr('common.design')} <DownOutlined aria-hidden />
            </Btn>
            {designMenuOpen && (
              <div className="design-menu" role="menu" aria-label={tr('app.menuDesign')}>
                {([
                  ['models', tr('design.models'), <AppstoreOutlined key="m" aria-hidden />, undefined],
                  ['records', tr('design.records'), <DatabaseOutlined key="r" aria-hidden />, undefined],
                  ['graphs', tr('dataGraph.title'), <PartitionOutlined key="g" aria-hidden />, undefined],
                  ['org', tr('common.organization'), <ApartmentOutlined key="o" aria-hidden />, undefined],
                  ['identity', tr('common.identity'), <SafetyCertificateOutlined key="i" aria-hidden />, undefined],
                  ['ledger', tr('ledger.title'), <BookOutlined key="g" aria-hidden />, undefined],
                  ['logs', tr('common.logs'), <UnorderedListOutlined key="l" aria-hidden />, undefined],
                  // Đồng bộ tile Design home: Import OpenAPI là đưa
                  // nội dung lên hệ thống — icon upload (mũi tên lên).
                  ['import', tr('design.importOpenAPI'), <CanonicalIcon key="p" action="upload" />, tr('common.createServiceFromOpenAPI')],
                ] as const)
                  .filter(([view]) => designViews.includes(view))
                  .map(([view, label, icon, hint]) => (
                  <Btn variant="ghost" key={view} role="menuitem" title={hint}
                    className={designView === view ? 'active' : ''}
                    aria-current={designView === view ? 'page' : undefined}
                    onClick={() => {
                      window.history.replaceState(null, '', '#/design');
                      setArea('design');
                      setDesignView(view);
                      setDesignMenuOpen(false);
                    }}>
                    {icon} <span className="design-menu-label">{label}</span>
                    {designView === view && <CheckOutlined className="design-menu-check" aria-hidden />}
                  </Btn>
                ))}
              </div>
            )}
          </div>
          )}
          {visibleAreas.work && (
          <Btn variant="ghost" className={`tab${area === 'work' ? ' active' : ''}`}
            onClick={() => {
              setArea('work');
              // Hash theo màn: từ Design hay Application page quay về
              // inbox thì URL phải là #/work; hash việc giữ nguyên để Work
              // mở lại đúng danh sách đang xem.
              if (!parseTaskHash(window.location.hash)) {
                window.history.replaceState(null, '', WORK_HASH);
              }
            }}>
            <InboxOutlined aria-hidden /> {tr('common.work')}
          </Btn>
          )}
          {visibleAreas.hub && (
          <Btn variant="ghost" className={`tab${area === 'hub' ? ' active' : ''}`}
            onClick={() => {
              setArea('hub');
              if (!isHubHash(window.location.hash)) {
                window.history.replaceState(null, '', '#/hub');
              }
            }}>
            <ToolOutlined aria-hidden /> {tr('common.hub')}
          </Btn>
          )}
          {visibleAreas.inspect && (
          <Btn variant="ghost" className={`tab${area === 'inspect' ? ' active' : ''}`}
            onClick={() => {
              setArea('inspect');
              if (!parseInspectHash(window.location.hash)) {
                window.history.replaceState(null, '', '#/inspect');
              }
            }}>
            <BugOutlined aria-hidden /> {tr('common.inspect')}
          </Btn>
          )}
        </nav>
        <div className="row topbar-actions">
          {studioUser && (
            <span style={{ position: 'relative' }}>
              <Btn variant="ghost" size="sm" data-app-switcher
                aria-haspopup="menu" aria-expanded={appSwitcherOpen}
                onClick={() => {
                  setAppSwitcherOpen((v) => !v);
                  workspaceAppApi.list(identity)
                    .then((l) => setSwitcherApps(l.apps))
                    .catch(() => setSwitcherApps([]));
                }}>
                <AppstoreOutlined aria-hidden />
                {locale === 'en' ? 'Apps' : 'Ứng dụng'} <DownOutlined aria-hidden />
              </Btn>
              {appSwitcherOpen && (
                <span role="menu" data-app-switcher-menu style={{
                  position: 'absolute', right: 0, top: 'calc(100% + 6px)',
                  background: 'var(--surface)', border: '1px solid var(--border)',
                  borderRadius: 10, padding: 6, minWidth: 240, zIndex: 10001,
                  display: 'flex', flexDirection: 'column', gap: 2,
                  boxShadow: '0 12px 32px rgb(15 40 50 / 14%)',
                }}>
                  {switcherApps.map((app) => (
                    <Btn key={app.appKey} variant="ghost" size="sm"
                      role="menuitem" data-open-app-runtime={app.appKey}
                      style={{ justifyContent: 'flex-start' }}
                      onClick={() => openAppRuntime(app)}>
                      {app.appName}
                      <span className="muted" style={{ marginLeft: 6 }}>
                        {locale === 'en' ? 'Open runtime' : 'Mở runtime'}
                      </span>
                    </Btn>
                  ))}
                  {switcherApps.length === 0 && (
                    <span className="muted" style={{ padding: 8 }}>
                      {locale === 'en' ? 'No applications' : 'Chưa có ứng dụng'}
                    </span>
                  )}
                  <Btn variant="ghost" size="sm" data-preview-app-user
                    style={{ justifyContent: 'flex-start' }}
                    onClick={togglePreviewAppUser}>
                    {locale === 'en' ? 'Preview as app user'
                      : 'Xem như user ứng dụng'}
                  </Btn>
                </span>
              )}
            </span>
          )}
          <LocaleSelect value={locale} onChange={setLocale} />
          <IdentityBar identity={identity} onChange={setIdentity} session={session} />
        </div>
      </header>
      )}

      {hideStudioHeader && studioUser && (
        <Btn variant="secondary" size="sm" data-exit-preview
          style={{ position: 'fixed', right: 12, bottom: 12, zIndex: 10000 }}
          onClick={togglePreviewAppUser}>
          {locale === 'en' ? 'Exit app preview' : 'Thoát xem thử'}
        </Btn>
      )}
      {area === 'design' && visibleAreas.design && !ordinaryUser && (
        <Suspense fallback={<EditorLoading centered />}>
        <DesignShell identity={identity} utility={designView}
          onUtilityChange={setDesignView}
          onOpenDocument={(item) => {
            if (!visibleWorkSections(permissionState.permissions)
              .includes('documents')) return;
            setPendingDocument(item);
            window.history.replaceState(null, '', WORK_HASH);
            setArea('work');
          }} />
        </Suspense>
      )}
      {area === 'work' && visibleAreas.work && (
        <Suspense fallback={<EditorLoading centered />}>
          <WorkPanel identity={identity} locale={locale}
            ordinaryUser={ordinaryUser}
            pendingDocument={pendingDocument}
            onPendingDocumentConsumed={() => setPendingDocument(null)} />
        </Suspense>
      )}
      {area === 'hub' && visibleAreas.hub && !ordinaryUser && (
        <Suspense fallback={<EditorLoading centered />}>
          <HubShell identity={identity} />
        </Suspense>
      )}
      {area === 'inspect' && visibleAreas.inspect && !ordinaryUser && (
        <Suspense fallback={<EditorLoading centered />}>
          <InspectShell identity={identity} />
        </Suspense>
      )}
    </div>
    </AntdApp>
    </PermissionsProvider>
    </ConfigProvider>
  );
}
