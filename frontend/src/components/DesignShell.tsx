import { lazy, Suspense, useCallback, useEffect, useMemo, useState } from 'react';
import { api, slaApi } from '../api/client';
import {
  AppPackageInfo, designApi, DesignApp, DesignModel, DesignWorkspace,
  MODEL_TYPES, ModelType,
} from '../api/design';
import { ApiError, Identity, ServiceDefinition } from '../api/types';
import {
  defaultTemplateModelInput, describeError, documentsApi, FormApiError,
  templatesApi, workApi, type DocumentItem,
} from '../formspike/api';
import {
  formatDocDate, normalizeSearchResult, scopeLabel,
} from './documents/logic';
import { DataDictionaryPanel } from './DataDictionaryPanel';
import { DataObjectsPanel } from './DataObjectsPanel';
import { DefinitionDetail } from './DefinitionDetail';
import { DefinitionEditor, newDefinition } from './DefinitionEditor';
import { LogsPanel } from './LogsPanel';
import { MasterDataPanel } from './MasterDataPanel';
import { OpenApiImport } from './OpenApiImport';
import { SlaPanel } from './SlaPanel';
import { EventRegistryPanel } from './eventregistry/EventRegistryPanel';
import { DocumentModelEditor } from './documents/DocumentModelEditor';
import { TemplateModelEditor } from './documents/TemplateModelEditor';
import { ActionModelEditor } from './modeltypes/ActionModelEditor';
import { QueryModelEditor } from './modeltypes/QueryModelEditor';
import { SecurityModelEditor } from './modeltypes/SecurityModelEditor';
import { SequenceModelEditor } from './modeltypes/SequenceModelEditor';
import { DashboardComponentModelEditor } from './modeltypes/DashboardComponentModelEditor';
import { NotificationModelEditor } from './modeltypes/NotificationModelEditor';
import { DecisionServiceModelEditor } from './modeltypes/DecisionServiceModelEditor';
import { modelTypesApi } from './modeltypes/api';
import { defaultContent } from './modeltypes/logic';
import { eventApi } from './eventregistry/api';
import { newChannel, newEvent } from './eventregistry/logic';
import { TestPanel } from './TestPanel';
import {
  ApiOutlined, AppstoreOutlined, BookOutlined, BranchesOutlined,
  ClockCircleOutlined, DatabaseOutlined, FormOutlined, LayoutOutlined,
  ArrowLeftOutlined, CloseOutlined, HomeOutlined, NodeIndexOutlined, PlusOutlined,
  RightOutlined, SaveOutlined,
  ProfileOutlined, ReloadOutlined, RocketOutlined, RollbackOutlined,
  HistoryOutlined, LinkOutlined, SafetyCertificateOutlined, SearchOutlined,
  ThunderboltOutlined, UnorderedListOutlined, ApartmentOutlined,
  ImportOutlined, FileTextOutlined, SnippetsOutlined, NumberOutlined,
  InfoCircleOutlined, BarChartOutlined, BellOutlined, SwapOutlined,
} from '@ant-design/icons';
import {
  EditorLoading, Hint, IconBtn, InlineError, toastApiError, toastError,
  toastSuccess, toastWarning,
} from './ui';
import { useEditorVersion, usePublishEditorVersion } from './editorVersion';
import {
  hasSaveHandler, saveAllDirty, saveAllDirtyIds, subscribeSaveAll,
} from './saveAll';
import { paletteFor } from '../formspike/builder';
import {
  fetchAppContents, normalizeVersionRows, VersionRow, whereUsedInApp,
  WhereUsedHit,
} from './whereUsed';
import { isNotFound, modelingApi, ModelingType } from '../api/modeling';
import { resolveLabel } from '../formspike/schema';
import { WorkspaceAppSettings } from './workspaceapp/WorkspaceAppSettings';

const TYPE_ICON: Record<string, React.ReactNode> = {
  form: <FormOutlined />, page: <LayoutOutlined />, service: <ApiOutlined />,
  dataDictionary: <BookOutlined />, dataObject: <DatabaseOutlined />,
  masterData: <UnorderedListOutlined />, sla: <SafetyCertificateOutlined />,
  bpmn: <NodeIndexOutlined />, cmmn: <BranchesOutlined />,
  dmn: <ProfileOutlined />, event: <ThunderboltOutlined />,
  channel: <ApiOutlined />, document: <FileTextOutlined />,
  template: <SnippetsOutlined />, action: <ThunderboltOutlined />,
  query: <SearchOutlined />, security: <SafetyCertificateOutlined />,
  sequence: <NumberOutlined />,
  dashboardComponent: <BarChartOutlined />,
  notification: <BellOutlined />,
  decisionService: <SwapOutlined />,
};

const FormSpikePanel = lazy(() =>
  import('./FormSpikePanel').then((m) => ({ default: m.FormSpikePanel })),
);

// BPMN kéo theo diagram-js/bpmn-moddle nên lazy để không nặng bundle chính.
const BpmnEditor = lazy(() =>
  import('./bpmn/BpmnEditor').then((m) => ({ default: m.BpmnEditor })),
);
const DmnEditor = lazy(() =>
  import('./dmn/DmnEditor').then((m) => ({ default: m.DmnEditor })),
);
const CmmnEditor = lazy(() =>
  import('./cmmn/CmmnEditor').then((m) => ({ default: m.CmmnEditor })),
);
const OrgPanel = lazy(() =>
  import('./org/OrgPanel').then((m) => ({ default: m.OrgPanel })),
);
const IdentityAdminPanel = lazy(() =>
  import('./IdentityAdminPanel').then((m) => ({ default: m.IdentityAdminPanel })),
);

// Design shell v1: workspace/app selector + unified model list (filter by
// type, search) + unified properties panel; clicking a model opens its
// existing editor embedded in the shell. event/channel open the
// EventRegistryPanel focused on the model's definition; bpmn/dmn open
// visual editors (diagram-js canvas / decision table).
// Logs & OpenAPI import stay reachable as utility views inside Design.

export type UtilityView = 'models' | 'org' | 'identity' | 'logs' | 'import';

const TYPE_LABEL = new Map(MODEL_TYPES.map((t) => [t.type, t.label]));

type Screen = 'home' | 'scope' | 'app' | 'editor';

interface RecentEntry {
  kind: 'workspace' | 'app' | 'model';
  label: string;
  workspaceKey: string;
  appKey?: string;
  model?: DesignModel;
  at: number;
}

const recentId = (e: RecentEntry) => e.kind === 'model' && e.model
  ? `model/${e.model.type}/${e.model.key}`
  : `${e.kind}/${e.workspaceKey}/${e.appKey ?? ''}`;

const QUICK_CREATE: { type: ModelType; label: string }[] = [
  { type: 'bpmn', label: 'BPMN' },
  { type: 'cmmn', label: 'CMMN' },
  { type: 'dmn', label: 'DMN' },
  { type: 'form', label: 'Form' },
  { type: 'page', label: 'Page' },
  { type: 'service', label: 'Service' },
];

function describe(e: unknown): string {
  return e instanceof ApiError ? `${e.errorCode}: ${e.message}` : describeError(e);
}

export function DesignShell({ identity, utility, onUtilityChange,
  onOpenDocument }: {
  identity: Identity;
  utility: UtilityView;
  onUtilityChange: (view: UtilityView) => void;
  /** Ctrl+K document hit: App switches to Work > Documents. */
  onOpenDocument?: (item: DocumentItem) => void;
}) {
  const [workspaces, setWorkspaces] = useState<DesignWorkspace[]>([]);
  const [apps, setApps] = useState<DesignApp[]>([]);
  const [models, setModels] = useState<DesignModel[]>([]);
  const [workspaceKey, setWorkspaceKey] = useState('');
  const [appKey, setAppKey] = useState('');
  // App package của app đang chọn (deploy/rollback toàn app).
  const [packageInfo, setPackageInfo] = useState<AppPackageInfo | null>(null);
  const [workspaceAppOpen, setWorkspaceAppOpen] = useState(false);
  const [packageBusy, setPackageBusy] = useState(false);
  useEffect(() => {
    if (!appKey) { setPackageInfo(null); return; }
    let cancelled = false;
    designApi.getAppPackage(identity, appKey, workspaceKey || undefined)
      .then((info) => { if (!cancelled) setPackageInfo(info); })
      .catch(() => { if (!cancelled) setPackageInfo(null); });
    return () => { cancelled = true; };
  }, [identity, appKey, workspaceKey]);
  const runPackageAction = async (action: 'deploy' | 'rollback') => {
    if (!appKey || packageBusy) return;
    setPackageBusy(true);
    try {
      const result = action === 'deploy'
        ? await designApi.deployAppPackage(identity, appKey, workspaceKey)
        : await designApi.rollbackAppPackage(identity, appKey, workspaceKey);
      const count = result.deployed?.length;
      toastSuccess(action === 'deploy'
        ? `Đã deploy app package v${result.packageVersion}`
          + (count != null ? ` (${count} model)` : '')
        : `Đã rollback app package về v${result.packageVersion}`);
      setPackageInfo((current) => ({
        currentVersion: result.packageVersion,
        versions: current?.versions ?? [],
      }));
      const info = await designApi.getAppPackage(
        identity, appKey, workspaceKey || undefined,
      ).catch(() => null);
      if (info) setPackageInfo(info);
    } catch (e) {
      // 403 = thiếu quyền deploy/rollback: toast riêng, không nuốt lỗi.
      if (e instanceof FormApiError && e.status === 403) {
        toastError(`Không có quyền ${action === 'deploy' ? 'deploy' : 'rollback'}`
          + ` app package (403): ${e.message}`);
      } else {
        toastError(describe(e));
      }
    } finally {
      setPackageBusy(false);
    }
  };
  const [typeFilter, setTypeFilter] = useState<string>('all');
  const [query, setQuery] = useState('');
  const [selected, setSelected] = useState<DesignModel | null>(null);
  // Hướng A: mỗi màn hình một việc, không panel trái luôn hiện.
  const [screen, setScreen] = useState<Screen>('home');
  const recentStorageKey = `design-recent:${identity.tenant}:${identity.user}`;
  const [recent, setRecent] = useState<RecentEntry[]>(() => {
    try {
      const raw = localStorage.getItem(recentStorageKey);
      return raw ? JSON.parse(raw) as RecentEntry[] : [];
    } catch { return []; }
  });
  const recordRecent = useCallback((entry: Omit<RecentEntry, 'at'>) => {
    setRecent((list) => {
      const next = [{ ...entry, at: Date.now() },
        ...list.filter((e) => recentId(e) !== recentId({ ...entry, at: 0 }))]
        .slice(0, 8);
      try { localStorage.setItem(recentStorageKey, JSON.stringify(next)); }
      catch { /* localStorage đầy/bị chặn: bỏ qua */ }
      return next;
    });
  }, [recentStorageKey]);
  const setUtility = onUtilityChange;
  const [loading, setLoading] = useState(false);
  // Chỉ lỗi tải danh sách mới ở lại panel (InlineError + retry); mọi
  // notice/lỗi thao tác đi toast tự tắt, không banner thường trực.
  const [loadError, setLoadError] = useState<string | null>(null);
  const [creating, setCreating] = useState(false);
  // Tạo workspace/app: form ngắn ngay dưới select tương ứng.
  const [creatingScope, setCreatingScope] = useState<'workspace' | 'app' | null>(null);
  const [scopeKey, setScopeKey] = useState('');
  const [scopeName, setScopeName] = useState('');
  const [scopeBusy, setScopeBusy] = useState(false);
  const [newType, setNewType] = useState<ModelType>('form');
  const [newKey, setNewKey] = useState('');
  const [newName, setNewName] = useState('');
  // Tab model mở nhiều: editor giữ mounted (ẩn) để không mất bản sửa dở.
  const [openTabs, setOpenTabs] = useState<DesignModel[]>([]);
  const tabId = (m: DesignModel) => `${m.type}/${m.key}`;
  const [dirtyTabs, setDirtyTabs] = useState<Record<string, boolean>>({});
  const [quickOpen, setQuickOpen] = useState(false);
  const [saveAllTick, setSaveAllTick] = useState(0);
  const [savingAll, setSavingAll] = useState(false);
  useEffect(() => subscribeSaveAll(() => setSaveAllTick((t) => t + 1)), []);
  // saveAllTick chỉ để re-render đếm tab dirty đã đăng ký handler.
  void saveAllTick;
  const registeredDirty = saveAllDirtyIds();
  const unregisteredDirty = openTabs.filter(
    (m) => dirtyTabs[tabId(m)] && !hasSaveHandler(tabId(m)),
  );
  const onSaveAll = async () => {
    setSavingAll(true);
    try {
      const result = await saveAllDirty();
      const parts: string[] = [];
      if (result.saved.length) parts.push(`Đã lưu ${result.saved.length} tab`);
      if (result.failed.length) {
        parts.push(`lỗi: ${result.failed.map((f) => `${f.label} (${f.message})`).join('; ')}`);
      }
      if (unregisteredDirty.length) {
        parts.push(`chưa save-all được: ${unregisteredDirty.map((m) => m.name).join(', ')}`);
      }
      if (result.failed.length) toastError(parts.join(' · '));
      else toastSuccess(parts.join(' · ') || 'Không có tab dirty.');
    } finally {
      setSavingAll(false);
    }
  };


  const openModel = useCallback((model: DesignModel) => {
    setOpenTabs((tabs) => tabs.some((t) => tabId(t) === tabId(model))
      ? tabs.map((t) => (tabId(t) === tabId(model) ? model : t))
      : [...tabs, model]);
    setSelected(model);
    setScreen('editor');
    recordRecent({
      kind: 'model', label: model.name,
      workspaceKey: model.workspaceKey, appKey: model.appKey, model,
    });
  }, [recordRecent]);
  const closeTab = (model: DesignModel) => {
    if (dirtyTabs[tabId(model)]
      && !window.confirm(`Model ${model.name} có thay đổi chưa deploy. Đóng tab?`)) {
      return;
    }
    setOpenTabs((tabs) => {
      const next = tabs.filter((t) => tabId(t) !== tabId(model));
      if (selected && tabId(selected) === tabId(model)) {
        setSelected(next[next.length - 1] ?? null);
      }
      return next;
    });
    setDirtyTabs((dirty) => ({ ...dirty, [tabId(model)]: false }));
  };

  useEffect(() => {
    const onKey = (event: KeyboardEvent) => {
      if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 'k') {
        event.preventDefault();
        setQuickOpen(true);
      }
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, []);

  const refresh = useCallback(async () => {
    setLoading(true);
    setLoadError(null);
    try {
      const [ws, appList] = await Promise.all([
        designApi.listWorkspaces(identity),
        designApi.listApps(identity),
      ]);
      setWorkspaces(ws);
      setApps(appList);
      const wsKey = workspaceKey || ws[0]?.key || '';
      const scopedApps = appList.filter((a) => !wsKey || a.workspaceKey === wsKey);
      const aKey = appKey && scopedApps.some((a) => a.key === appKey)
        ? appKey : scopedApps[0]?.key || '';
      if (wsKey !== workspaceKey) setWorkspaceKey(wsKey);
      if (aKey !== appKey) setAppKey(aKey);
      const list = await designApi.listModels(identity, {
        workspaceKey: wsKey || undefined,
        appKey: aKey || undefined,
      });
      setModels(list);
      setSelected((current) => current
        ? list.find((m) => m.key === current.key && m.type === current.type) ?? current
        : null);
    } catch (e) {
      setLoadError(describe(e));
    } finally {
      setLoading(false);
    }
    // workspaceKey/appKey intentionally read as current selection seeds.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [identity]);

  useEffect(() => {
    const timer = setTimeout(() => void refresh(), 250);
    return () => clearTimeout(timer);
  }, [refresh]);

  const visibleApps = useMemo(
    () => apps.filter((a) => !workspaceKey || a.workspaceKey === workspaceKey),
    [apps, workspaceKey],
  );

  const visibleModels = useMemo(() => {
    const needle = query.trim().toLowerCase();
    return models.filter((m) =>
      (typeFilter === 'all' || m.type === typeFilter)
      && (!needle || m.key.toLowerCase().includes(needle)
        || m.name.toLowerCase().includes(needle)));
  }, [models, typeFilter, query]);

  const recentModels = useMemo(() => [...models]
    .sort((a, b) => (Date.parse(b.updatedAt) || 0) - (Date.parse(a.updatedAt) || 0))
    .slice(0, 6), [models]);

  const startCreate = (type: ModelType) => {
    setNewType(type);
    setCreating(true);
    setScreen('app');
    window.setTimeout(() => document.getElementById('new-model-key')?.focus(), 0);
  };

  const selectWorkspace = async (key: string, go: Screen = 'scope') => {
    setWorkspaceKey(key);
    const firstApp = apps.find((a) => a.workspaceKey === key);
    setAppKey(firstApp?.key ?? '');
    const ws = workspaces.find((w) => w.key === key);
    if (ws) recordRecent({ kind: 'workspace', label: ws.name, workspaceKey: key });
    setScreen(go);
    await reloadModels(key, firstApp?.key ?? '');
  };

  const createScope = async () => {
    const key = scopeKey.trim();
    const name = scopeName.trim() || key;
    if (!key) { toastWarning('Nhập key.'); return; }
    if (creatingScope === 'workspace'
      && workspaces.some((w) => w.key === key)) {
      toastWarning(`Workspace "${key}" đã tồn tại.`); return;
    }
    if (creatingScope === 'app' && apps.some((a) => a.key === key)) {
      toastWarning(`Application "${key}" đã tồn tại.`); return;
    }
    setScopeBusy(true);
    try {
      if (creatingScope === 'workspace') {
        const created = await designApi.createWorkspace(identity, { key, name });
        setWorkspaces((list) => [...list, created]);
        setWorkspaceKey(created.key); setAppKey('');
        setModels([]); setSelected(null); setOpenTabs([]);
        toastSuccess(`Workspace ${created.name}`);
      } else {
        const created = await designApi.createApp(identity,
          { key, name, workspaceKey });
        setApps((list) => [...list, created]);
        setAppKey(created.key);
        await reloadModels(workspaceKey, created.key);
        toastSuccess(`Application ${created.name}`);
      }
      setCreatingScope(null); setScopeKey(''); setScopeName('');
      setScreen(creatingScope === 'workspace' ? 'scope' : 'app');
    } catch (e) {
      toastApiError(e);
    } finally { setScopeBusy(false); }
  };

  const selectApp = async (key: string, wsKey = workspaceKey) => {
    setWorkspaceKey(wsKey);
    setAppKey(key);
    const app = apps.find((a) => a.key === key);
    if (app) {
      recordRecent({
        kind: 'app', label: app.name, workspaceKey: wsKey, appKey: key,
      });
    }
    setScreen('app');
    await reloadModels(wsKey, key);
  };

  const openRecent = async (entry: RecentEntry) => {
    if (entry.kind === 'workspace') {
      await selectWorkspace(entry.workspaceKey);
    } else if (entry.kind === 'app' && entry.appKey) {
      await selectApp(entry.appKey, entry.workspaceKey);
    } else if (entry.kind === 'model' && entry.model) {
      const model = entry.model;
      if (model.workspaceKey !== workspaceKey || model.appKey !== appKey) {
        setWorkspaceKey(model.workspaceKey);
        setAppKey(model.appKey);
        await reloadModels(model.workspaceKey, model.appKey);
      }
      openModel(model);
    }
  };

  const reloadModels = async (wsKey: string, aKey: string) => {
    setLoadError(null);
    try {
      const list = await designApi.listModels(identity, {
        workspaceKey: wsKey || undefined,
        appKey: aKey || undefined,
      });
      setModels(list);
    } catch (e) {
      setLoadError(describe(e));
    }
  };

  const createModel = async () => {
    const key = newKey.trim();
    const name = newName.trim() || key;
    if (!key || !workspaceKey || !appKey) {
      toastWarning('Thiếu workspace/app/key.');
      return;
    }
    try {
      const created = await designApi.createModel(identity, {
        key, name, type: newType, workspaceKey, appKey,
      });
      const warning = await createUnderlyingDefinition(identity, newType, key, name);
      setCreating(false);
      setNewKey('');
      setNewName('');
      setTypeFilter('all');
      setQuery('');
      await reloadModels(workspaceKey, appKey);
      openModel(created);
      setCreating(false);
      if (warning) toastWarning(`${key} · ${warning}`);
      else toastSuccess(`Đã tạo ${name}`);
    } catch (e) {
      toastApiError(e);
    }
  };

  return (
    <div>
      <div className="row" style={{ justifyContent: 'flex-end', marginBottom: 8 }}>
        <IconBtn label="Tải lại" disabled={loading} onClick={() => void refresh()}>
          <ReloadOutlined spin={loading} />
        </IconBtn>
      </div>

      {loadError && (
        <InlineError error={loadError}
          onRetry={() => void refresh()}
          onDismiss={() => setLoadError(null)} />
      )}

      {utility !== 'models' && (
        <div className="design-breadcrumb" aria-label="Breadcrumb">
          <button type="button" onClick={() => { setUtility('models'); setScreen('home'); }}>
            <HomeOutlined aria-hidden /> Home
          </button>
          <span aria-hidden>/</span>
          <button type="button" className="current">
            {{ org: 'Organization', identity: 'Identity', logs: 'Logs', import: 'Import OpenAPI' }[utility]}
          </button>
          <span className="design-quick-btn">
            <IconBtn label="Quick Search (Ctrl+K)" onClick={() => setQuickOpen(true)}>
              <SearchOutlined />
            </IconBtn>
          </span>
        </div>
      )}
      {utility === 'org' && (
        <Suspense fallback={<EditorLoading />}>
          <OrgPanel identity={identity} />
        </Suspense>
      )}
      {utility === 'identity' && (
        <Suspense fallback={<EditorLoading />}>
          <IdentityAdminPanel identity={identity} />
        </Suspense>
      )}
      {utility === 'logs' && <LogsPanel identity={identity} />}
      {utility === 'import' && (
        <OpenApiImport
          identity={identity}
          onImported={(definition) => {
            toastSuccess(`${definition.key} v${definition.version} · tạo model service cùng key ở Models.`);
            setUtility('models');
            setScreen('app');
          }}
        />
      )}

      {utility === 'models' && (
        <>
        <WorkspaceAppSettings
          identity={identity}
          appKey={appKey}
          appName={apps.find((a) => a.key === appKey)?.name ?? appKey}
          pageModels={models.filter((m) => m.type === 'page')
            .map((m) => ({ key: m.key, name: m.name, refKey: m.refKey }))}
          open={workspaceAppOpen}
          onClose={() => setWorkspaceAppOpen(false)}
        />
        <div className="design-breadcrumb" aria-label="Breadcrumb">
          <button type="button" aria-label="Home" title="Home"
            className={screen === 'home' ? 'current' : ''}
            onClick={() => setScreen('home')}><HomeOutlined aria-hidden /> Home</button>
          {screen !== 'home' && (<>
            <span aria-hidden>/</span>
            <button type="button" className={screen === 'scope' ? 'current' : ''}
              onClick={() => setScreen('scope')}>
              {workspaces.find((w) => w.key === workspaceKey)?.name ?? workspaceKey}
            </button>
          </>)}
          {(screen === 'app' || screen === 'editor') && (<>
            <span aria-hidden>/</span>
            <button type="button" className={screen === 'app' ? 'current' : ''}
              onClick={() => setScreen('app')}>
              {apps.find((a) => a.key === appKey)?.name ?? appKey}
            </button>
          </>)}
          <span className="design-quick-btn">
            <IconBtn label="Quick Search (Ctrl+K)" onClick={() => setQuickOpen(true)}>
              <SearchOutlined />
            </IconBtn>
          </span>
        </div>

        {screen === 'home' && (
          <section className="design-home" aria-label="Design Home">
            <div className="design-home-grid">
              <button type="button" className="design-home-tile"
                onClick={() => setScreen('scope')}>
                <AppstoreOutlined aria-hidden />
                <span>Workspace</span>
                <small>{workspaces.length} workspace · {apps.length} application</small>
              </button>
              <button type="button" className="design-home-tile"
                onClick={() => setUtility('org')}>
                <ApartmentOutlined aria-hidden /><span>Organization</span>
              </button>
              <button type="button" className="design-home-tile"
                onClick={() => setUtility('identity')}>
                <SafetyCertificateOutlined aria-hidden /><span>Identity</span>
              </button>
              <button type="button" className="design-home-tile"
                onClick={() => setUtility('logs')}>
                <UnorderedListOutlined aria-hidden /><span>Logs</span>
              </button>
              <button type="button" className="design-home-tile"
                title="Tạo Service từ OpenAPI"
                onClick={() => setUtility('import')}>
                <ImportOutlined aria-hidden /><span>Import OpenAPI</span>
              </button>
              <button type="button" className="design-home-tile"
                onClick={() => setQuickOpen(true)}>
                <SearchOutlined aria-hidden /><span>Tìm nhanh</span>
                <small>Ctrl K</small>
              </button>
            </div>
            <div className="design-empty-section">
              <div className="design-empty-label">
                <ClockCircleOutlined aria-hidden /> Gần đây
              </div>
              <div className="design-recent-models">
                {(recent.length > 0 ? recent : recentModels.map((model) => ({
                  kind: 'model' as const, label: model.name,
                  workspaceKey: model.workspaceKey, appKey: model.appKey,
                  model, at: 0,
                }))).map((entry) => (
                  <button key={recentId(entry)} type="button"
                    title={entry.label}
                    onClick={() => void openRecent(entry)}>
                    <span className="design-recent-icon" aria-hidden>
                      {entry.kind === 'model' && entry.model
                        ? TYPE_ICON[entry.model.type] ?? <AppstoreOutlined />
                        : entry.kind === 'app' ? <LayoutOutlined /> : <AppstoreOutlined />}
                    </span>
                    <span className="design-recent-main">
                      <strong>{entry.label}</strong>
                      <span>{entry.kind === 'model' && entry.model
                        ? `${TYPE_LABEL.get(entry.model.type) ?? entry.model.type} · ${entry.model.key}`
                        : entry.kind === 'app' ? 'Application' : 'Workspace'}</span>
                    </span>
                    <RightOutlined aria-hidden />
                  </button>
                ))}
                {recent.length === 0 && recentModels.length === 0 && (
                  <p className="muted">{loading ? 'Đang tải…' : 'Chưa có mục nào.'}</p>
                )}
              </div>
            </div>
          </section>
        )}

        {screen === 'scope' && (
          <section className="design-scope" aria-label="Workspace và Application">
            <div className="design-scope-head">
              <h2>Workspace</h2>
              <button type="button" className="btn"
                onClick={() => { setCreatingScope('workspace'); setScopeKey(''); setScopeName(''); }}>
                <PlusOutlined aria-hidden /> Workspace
              </button>
            </div>
            <div className="design-home-grid">
              {workspaces.map((w) => (
                <button key={w.key} type="button"
                  className={`design-home-tile${w.key === workspaceKey ? ' active' : ''}`}
                  aria-pressed={w.key === workspaceKey}
                  onClick={() => void selectWorkspace(w.key)}>
                  <AppstoreOutlined aria-hidden />
                  <span>{w.name}</span>
                  <small>{apps.filter((a) => a.workspaceKey === w.key).length} application</small>
                </button>
              ))}
            </div>
            <div className="design-scope-head">
              <h2>Application</h2>
              <button type="button" className="btn" disabled={!workspaceKey}
                onClick={() => { setCreatingScope('app'); setScopeKey(''); setScopeName(''); }}>
                <PlusOutlined aria-hidden /> Application
              </button>
            </div>
            <div className="design-home-grid">
              {visibleApps.map((a) => (
                <button key={a.key} type="button" className="design-home-tile"
                  onClick={() => void selectApp(a.key)}>
                  <LayoutOutlined aria-hidden />
                  <span>{a.name}</span>
                  <small>{a.key}</small>
                </button>
              ))}
              {visibleApps.length === 0 && (
                <p className="muted">Chưa có application.</p>
              )}
            </div>
            {creatingScope && (
              <div className="field design-scope-create">
                <input aria-label={creatingScope === 'workspace'
                  ? 'Key workspace mới' : 'Key application mới'}
                  placeholder="Key" value={scopeKey} autoFocus
                  onChange={(e) => setScopeKey(e.target.value)} />
                <input aria-label={creatingScope === 'workspace'
                  ? 'Tên workspace mới' : 'Tên application mới'}
                  placeholder="Tên" value={scopeName}
                  onChange={(e) => setScopeName(e.target.value)}
                  onKeyDown={(e) => { if (e.key === 'Enter') void createScope(); }} />
                <button type="button" className="btn" disabled={scopeBusy}
                  onClick={() => void createScope()}>Tạo</button>
                <IconBtn label="Hủy tạo" onClick={() => setCreatingScope(null)}>
                  <CloseOutlined /></IconBtn>
              </div>
            )}
          </section>
        )}

        {screen === 'app' && (
          <div className="design-app-screen">
          <section className="card design-models">
            <div className="design-models-head">
              <strong>Models</strong>
              {!creating && (
                <button type="button" className="btn design-add-model"
                  onClick={() => setCreating(true)}>
                  <PlusOutlined aria-hidden /> Model
                </button>
              )}
            </div>
            {creating && (
              <div style={{ marginTop: 8 }}>
                <div className="field">
                  <div className="create-type-grid" role="radiogroup"
                    aria-label="Loại model">
                    {MODEL_TYPES.map(({ type, label }) => (
                      <button key={type} type="button" role="radio"
                        aria-checked={newType === type}
                        aria-label={`Tạo ${label}`}
                        className={`create-type-tile${newType === type ? ' active' : ''}`}
                        onClick={() => setNewType(type)}>
                        <span className="create-type-icon" aria-hidden>
                          {TYPE_ICON[type] ?? <AppstoreOutlined />}
                        </span>
                        <span>{label}</span>
                      </button>
                    ))}
                  </div>
                  <Hint text="Form và Page phân biệt ngay lúc tạo; vào edit không chuyển type." />
                </div>
                <div className="field">
                  <input id="new-model-key" aria-label="Key" value={newKey}
                    placeholder="Key · vd: creditCheckForm"
                    onChange={(e) => setNewKey(e.target.value)} />
                </div>
                <div className="field">
                  <input id="new-model-name" aria-label="Tên" value={newName}
                    placeholder="Tên"
                    onChange={(e) => setNewName(e.target.value)} />
                </div>
                <div className="row">
                  <button type="button" className="btn" onClick={() => void createModel()}>
                    Tạo
                  </button>
                  <IconBtn label="Hủy" onClick={() => setCreating(false)}>
                    <CloseOutlined />
                  </IconBtn>
                </div>
                <Hint text="Form/Page/Service/SLA/Event/Channel/BPMN/CMMN/DMN/Document/Template/Action/Query/Security/Sequence tạo kèm definition tối thiểu ở module gốc." />
              </div>
            )}
            
            <div className="field design-package-actions">
              <IconBtn label="Deploy app package"
                disabled={!appKey || packageBusy}
                onClick={() => void runPackageAction('deploy')}>
                <RocketOutlined /></IconBtn>
              <IconBtn label="Rollback app package"
                disabled={!appKey || packageBusy
                  || (packageInfo !== null
                    && packageInfo.currentVersion == null)}
                onClick={() => void runPackageAction('rollback')}>
                <RollbackOutlined /></IconBtn>
              <IconBtn label="Workspace App"
                disabled={!appKey}
                onClick={() => setWorkspaceAppOpen(true)}>
                <LayoutOutlined /></IconBtn>
              <span className="muted" aria-label="App package version">
                {packageInfo?.currentVersion != null
                  ? `package v${packageInfo.currentVersion}` : 'package —'}
              </span>
              <Hint text="Deploy toàn bộ model của app thành một package version; rollback về version trước. Thiếu quyền sẽ báo 403." />
            </div>
            <div className="field">
              <input id="design-search" aria-label="Tìm model" value={query}
                placeholder="Tìm model…"
                onChange={(e) => setQuery(e.target.value)} />
            </div>
            <div className="field">
              <select id="design-type-filter" aria-label="Loại model" title="Loại model"
                value={typeFilter}
                onChange={(e) => setTypeFilter(e.target.value)}>
                <option value="all">Tất cả ({models.length})</option>
                {MODEL_TYPES.map(({ type, label }) => (
                  <option key={type} value={type}>
                    {label} ({models.filter((m) => m.type === type).length})
                  </option>
                ))}
              </select>
            </div>

            <div className="design-model-list">
              {visibleModels.length === 0 && (
                <p className="muted">{loading ? 'Đang tải…' : 'Không có model.'}</p>
              )}
              {visibleModels.map((model) => (
                <button key={`${model.type}/${model.key}`} type="button"
                  title={`${TYPE_LABEL.get(model.type) ?? model.type} · ${model.key} · v${model.version}`}
                  className={`def-item${selected?.key === model.key
                    && selected?.type === model.type ? ' selected' : ''}`}
                  onClick={() => openModel(model)}>
                  <span className="def-icon" aria-hidden>{TYPE_ICON[model.type] ?? <AppstoreOutlined />}</span>
                  <span className="def-main">
                    <span className="key">{model.name}</span>
                    <span className="meta">
                      <code>{model.key}</code><span>v{model.version}</span>
                    </span>
                  </span>
                </button>
              ))}
            </div>
          </section>
          </div>
        )}

        {screen === 'editor' && openTabs.length > 0 && (
          <div className="design-model-tabs" role="tablist" aria-label="Model đang mở">
            <IconBtn
              label={`Save-all tab dirty (${registeredDirty.length})${unregisteredDirty.length ? ` · ${unregisteredDirty.length} tab chưa hỗ trợ` : ''}`}
              disabled={savingAll || registeredDirty.length === 0}
              onClick={() => void onSaveAll()}>
              <SaveOutlined />
            </IconBtn>
            {openTabs.map((model) => (
              <span key={tabId(model)}
                className={`design-model-tab${selected && tabId(selected) === tabId(model) ? ' active' : ''}`}>
                <button type="button" role="tab"
                  aria-selected={Boolean(selected && tabId(selected) === tabId(model))}
                  onClick={() => openModel(model)}>
                  <span aria-hidden>{TYPE_ICON[model.type] ?? <AppstoreOutlined />}</span>
                  {model.name}
                  <span aria-hidden className={`status-dot ${dirtyTabs[tabId(model)] ? 'dirty' : 'clean'}`}
                    title={dirtyTabs[tabId(model)] ? 'Chưa deploy' : 'Đã lưu'} />
                </button>
                <button type="button" aria-label={`Đóng tab ${model.name}`}
                  title={`Đóng tab ${model.name}`}
                  onClick={() => closeTab(model)}><CloseOutlined aria-hidden /></button>
              </span>
            ))}
          </div>
        )}
        {/* Editor giữ mounted (ẩn ngoài màn hình editor) để không mất bản sửa dở. */}
        <div hidden={screen !== 'editor'}>
          <div className="design-editor">
            {openTabs.length > 0 ? openTabs.map((model) => (
              <div key={`${tabId(model)}/${identity.tenant}`}
                hidden={!selected || tabId(selected) !== tabId(model)}>
                <EditorShellHeader identity={identity} model={model} models={models}
                  appName={apps.find((a) => a.key === appKey)?.name ?? appKey}
                  onOpen={openModel} />
                <ModelEditor identity={identity} model={model} models={models}
                  onOpenModel={openModel}
                  onDirtyChange={(dirty) => setDirtyTabs((current) => (
                    current[tabId(model)] === dirty ? current
                      : { ...current, [tabId(model)]: dirty }))} />
              </div>
            )) : (
              <section className="card empty-state design-empty-state"
                aria-label="Chọn model">
                <div className="design-empty-panel">
                  <div className="design-empty-head">
                    <span className="design-empty-mark" aria-hidden>
                      <AppstoreOutlined />
                    </span>
                    <span className="design-empty-title">
                      <strong>{apps.find((a) => a.key === appKey)?.name ?? 'Chọn model'}</strong>
                      <span>{loading && models.length === 0
                        ? 'Đang tải…'
                        : `${models.length} model`}</span>
                    </span>
                    <button type="button" className="design-empty-search"
                      aria-label="Tìm model (Ctrl+K)" title="Tìm model (Ctrl+K)"
                      onClick={() => setQuickOpen(true)}>
                      <SearchOutlined aria-hidden /><kbd>Ctrl K</kbd>
                    </button>
                  </div>

                  <div className="design-empty-section">
                    <div className="design-empty-label">
                      <PlusOutlined aria-hidden /> Tạo mới
                    </div>
                    <div className="design-quick-create">
                      {QUICK_CREATE.map(({ type, label }) => (
                        <button key={type} type="button"
                          aria-label={`Tạo ${TYPE_LABEL.get(type) ?? label}`}
                          disabled={!workspaceKey || !appKey}
                          onClick={() => startCreate(type)}>
                          <span aria-hidden>{TYPE_ICON[type]}</span>
                          <span>{label}</span>
                        </button>
                      ))}
                    </div>
                  </div>

                  {recentModels.length > 0 && (
                    <div className="design-empty-section">
                      <div className="design-empty-label">
                        <ClockCircleOutlined aria-hidden /> Gần đây
                      </div>
                      <div className="design-recent-models">
                        {recentModels.map((model) => (
                          <button key={`${model.type}/${model.key}`} type="button"
                            title={`${model.name} · ${model.key}`}
                            onClick={() => openModel(model)}>
                            <span className="design-recent-icon" aria-hidden>
                              {TYPE_ICON[model.type] ?? <AppstoreOutlined />}
                            </span>
                            <span className="design-recent-main">
                              <strong>{model.name}</strong>
                              <span>{TYPE_LABEL.get(model.type) ?? model.type} · v{model.version}</span>
                            </span>
                            <RightOutlined aria-hidden />
                          </button>
                        ))}
                      </div>
                    </div>
                  )}
                </div>
              </section>
            )}
          </div>
        </div>
        </>
      )}
      {quickOpen && (
        <QuickSearch identity={identity} models={models}
          workspaces={workspaces} apps={apps} activeType={selected?.type}
          onClose={() => setQuickOpen(false)}
          onOpenDocument={(item) => {
            setQuickOpen(false);
            onOpenDocument?.(item);
          }}
          onOpenSection={(view) => {
            setQuickOpen(false);
            if (view === 'home') { setUtility('models'); setScreen('home'); }
            else setUtility(view);
          }}
          onOpenWorkspace={(key) => { setQuickOpen(false); setUtility('models'); void selectWorkspace(key); }}
          onOpenApp={(app) => { setQuickOpen(false); setUtility('models'); void selectApp(app.key, app.workspaceKey); }}
          onOpenModel={(model) => {
            setQuickOpen(false);
            setUtility('models');
            void openRecent({
              kind: 'model', label: model.name,
              workspaceKey: model.workspaceKey, appKey: model.appKey,
              model, at: 0,
            });
          }} />
      )}
    </div>
  );
}

// Type có editor con báo version definition lên header (nguồn sự thật
// duy nhất). Type còn lại (data*/event/channel/masterData) chưa báo nên
// header tạm hiện registry version; không hiện cả hai cùng lúc.
const DEFINITION_VERSION_TYPES = new Set([
  'bpmn', 'cmmn', 'dmn', 'form', 'page', 'document', 'template',
  'action', 'query', 'security', 'sequence', 'sla', 'service',
  'dashboardComponent', 'notification', 'decisionService',
]);

/**
 * Shell header editor thống nhất mọi model type: icon type + tên model
 * (một lần) + key + version definition, icon where-used/versions/chi
 * tiết. Editor con không lặp lại tên/key/version; chi tiết phụ
 * (hierarchy, updated, where-used, versions) gập sau icon info.
 */
function EditorShellHeader({ identity, model, models, appName, onOpen }: {
  identity: Identity;
  model: DesignModel; models: DesignModel[]; appName: string;
  onOpen: (model: DesignModel) => void;
}) {
  const definitionVersion = useEditorVersion(`${model.type}/${model.key}`);
  const version = definitionVersion
    ?? (DEFINITION_VERSION_TYPES.has(model.type) ? null : model.version);
  const [detailsOpen, setDetailsOpen] = useState(false);
  const [whereUsed, setWhereUsed] = useState<
    { hits: WhereUsedHit[]; errors: string[] } | null>(null);
  const [versions, setVersions] = useState<VersionRow[] | null>(null);
  const [panelBusy, setPanelBusy] = useState<'where' | 'versions' | null>(null);
  const loadWhereUsed = async () => {
    setDetailsOpen(true);
    setPanelBusy('where');
    try {
      const { contents, errors } = await fetchAppContents(identity, models);
      setWhereUsed({ hits: whereUsedInApp(model, models, contents), errors });
    } finally {
      setPanelBusy(null);
    }
  };
  const loadVersions = async () => {
    setDetailsOpen(true);
    setPanelBusy('versions');
    try {
      if (['bpmn', 'cmmn', 'dmn'].includes(model.type)) {
        const list = await modelingApi.listVersions(
          identity, model.type as ModelingType, model.refKey)
          .catch((e: unknown) => {
            // Không nuốt im lặng: 404 nghĩa là model chưa có definition
            // trên server (Save trong editor để tạo), lỗi khác báo rõ.
            toastWarning(isNotFound(e)
              ? 'Chưa có definition trên server — chưa có version nào. '
                + 'Save trong editor để tạo mới.'
              : `Không tải được danh sách version: ${describeError(e)}`);
            return null;
          });
        // list null = chưa có definition/lỗi tải: bảng rỗng, không bịa
        // version registry (nguồn lệch với header).
        setVersions(list === null ? [] : normalizeVersionRows(list, {
          version: version ?? model.version, updatedAt: model.updatedAt,
        }));
      } else {
        // Type khác chưa có versions API ở client: chỉ version definition
        // hiện tại (cùng nguồn với header), không phải registry version.
        setVersions(version == null ? [] : normalizeVersionRows(null, {
          version, updatedAt: model.updatedAt,
        }));
      }
    } finally {
      setPanelBusy(null);
    }
  };
  const rows: [string, string][] = [
    ['Type', TYPE_LABEL.get(model.type) ?? model.type],
    ['Updated', model.updatedAt],
    ...(model.refKey !== model.key
      ? [['Ref key', model.refKey] as [string, string]] : []),
  ];
  return (
    <>
      <div className="editor-shell-header">
        <span className="editor-shell-icon" aria-hidden
          title={TYPE_LABEL.get(model.type) ?? model.type}>
          {TYPE_ICON[model.type] ?? <AppstoreOutlined />}
        </span>
        <strong title={model.name}>{model.name}</strong>
        <code title={model.key}>{model.key}</code>
        {version != null && (
          <span className="badge" title="Version definition">v{version}</span>
        )}
        <span className="editor-shell-spacer" />
        <IconBtn label="Where-used trong app" active={whereUsed !== null}
          disabled={panelBusy !== null}
          onClick={() => void loadWhereUsed()}>
          <LinkOutlined /></IconBtn>
        <IconBtn label="Versions" active={versions !== null}
          disabled={panelBusy !== null}
          onClick={() => void loadVersions()}>
          <HistoryOutlined /></IconBtn>
        <IconBtn label="Chi tiết model" active={detailsOpen}
          onClick={() => setDetailsOpen((open) => !open)}>
          <InfoCircleOutlined /></IconBtn>
      </div>
      {detailsOpen && (
        <section className="card editor-shell-details" aria-label="Chi tiết model">
          <div className="props-grid">
            {rows.map(([label, value]) => (
              <div key={label}>
                <label>{label}</label>
                <div><code>{value}</code></div>
              </div>
            ))}
          </div>
          {model.description && <p className="muted">{model.description}</p>}
          <div className="model-hierarchy" aria-label="Model hierarchy">
            <div className="model-hierarchy-head">Hierarchy</div>
            <div className="model-hierarchy-app">{appName}</div>
            {MODEL_TYPES.filter(({ type }) => models.some((m) => m.type === type))
              .map(({ type, label }) => (
                <div key={type} className="model-hierarchy-group">
                  <span className="model-hierarchy-type">{label}</span>
                  {models.filter((m) => m.type === type).map((m) => (
                    <button key={`${m.type}/${m.key}`} type="button"
                      className={`model-hierarchy-item${m.type === model.type && m.key === model.key ? ' current' : ''}`}
                      onClick={() => onOpen(m)}>
                      <span aria-hidden>{TYPE_ICON[m.type] ?? <AppstoreOutlined />}</span>
                      {m.name}
                    </button>
                  ))}
                </div>
              ))}
          </div>
          <div className="model-refs">
            {panelBusy && <EditorLoading label="Đang quét…" />}
            {whereUsed && (
              <div aria-label="Where-used">
                {whereUsed.hits.length === 0 && (
                  <p className="muted">Không model nào tham chiếu.</p>)}
                {whereUsed.hits.map((hit) => (
                  <button key={`${hit.model.type}/${hit.model.key}`} type="button"
                    className="model-hierarchy-item"
                    title={hit.refs.join(', ')}
                    onClick={() => onOpen(hit.model)}>
                    <span aria-hidden>{TYPE_ICON[hit.model.type]
                      ?? <AppstoreOutlined />}</span>
                    {hit.model.name}
                    <span className="muted"> {hit.model.type} · {hit.refs.length}</span>
                  </button>
                ))}
                {whereUsed.errors.length > 0 && (
                  <p className="muted" title={whereUsed.errors.join(', ')}>
                    Chưa quét được: {whereUsed.errors.join(', ')}
                  </p>)}
              </div>
            )}
            {versions && versions.length === 0 && (
              <p className="muted">Chưa có version.</p>)}
            {versions && versions.length > 0 && (
              <table aria-label="Versions">
                <thead><tr><th>v</th><th>Tác giả</th><th>Thời gian</th></tr></thead>
                <tbody>
                  {versions.map((row) => (
                    <tr key={row.version}>
                      <td>v{row.version}</td>
                      <td>{row.author}</td>
                      <td>{row.time === '—' ? '—'
                        : new Date(row.time).toLocaleString()}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            )}
          </div>
        </section>
      )}
    </>
  );
}

function ModelEditor({ identity, model, onDirtyChange, models, onOpenModel }: {
  identity: Identity; model: DesignModel;
  onDirtyChange?: (dirty: boolean) => void;
  models?: DesignModel[];
  onOpenModel?: (model: DesignModel) => void;
}) {
  switch (model.type) {
    case 'form':
      return (
        <Suspense fallback={<EditorLoading />}>
          <FormSpikePanel identity={identity} initialMode="builder" formKey={model.refKey} onDirtyChange={onDirtyChange} saveTabId={`${model.type}/${model.key}`} />
        </Suspense>
      );
    case 'page':
      return (
        <Suspense fallback={<EditorLoading />}>
          <FormSpikePanel identity={identity} initialMode="page" pageKey={model.refKey} onDirtyChange={onDirtyChange} saveTabId={`${model.type}/${model.key}`} />
        </Suspense>
      );
    case 'service':
      return <ServiceModelEditor identity={identity} model={model} onDirtyChange={onDirtyChange} />;
    case 'document':
      return (
        <DocumentModelEditor identity={identity} modelKey={model.refKey}
          modelName={model.name} saveTabId={`${model.type}/${model.key}`}
          onDirtyChange={onDirtyChange} />
      );
    case 'template':
      return (
        <TemplateModelEditor identity={identity} modelKey={model.refKey}
          modelName={model.name} saveTabId={`${model.type}/${model.key}`}
          onDirtyChange={onDirtyChange} />
      );
    case 'action':
      return (
        <ActionModelEditor identity={identity} modelKey={model.refKey}
          modelName={model.name} saveTabId={`${model.type}/${model.key}`}
          onDirtyChange={onDirtyChange} />
      );
    case 'query':
      return (
        <QueryModelEditor identity={identity} modelKey={model.refKey}
          modelName={model.name} saveTabId={`${model.type}/${model.key}`}
          onDirtyChange={onDirtyChange} />
      );
    case 'security':
      return (
        <SecurityModelEditor identity={identity} modelKey={model.refKey}
          modelName={model.name} saveTabId={`${model.type}/${model.key}`}
          onDirtyChange={onDirtyChange} />
      );
    case 'sequence':
      return (
        <SequenceModelEditor identity={identity} modelKey={model.refKey}
          modelName={model.name} saveTabId={`${model.type}/${model.key}`}
          onDirtyChange={onDirtyChange} />
      );
    case 'dashboardComponent':
      return (
        <DashboardComponentModelEditor identity={identity}
          modelKey={model.refKey} modelName={model.name}
          saveTabId={`${model.type}/${model.key}`}
          onDirtyChange={onDirtyChange} />
      );
    case 'notification':
      return (
        <NotificationModelEditor identity={identity}
          modelKey={model.refKey} modelName={model.name}
          saveTabId={`${model.type}/${model.key}`}
          onDirtyChange={onDirtyChange} />
      );
    case 'decisionService':
      return (
        <DecisionServiceModelEditor identity={identity}
          modelKey={model.refKey} modelName={model.name}
          saveTabId={`${model.type}/${model.key}`}
          onDirtyChange={onDirtyChange} />
      );
    case 'dataDictionary':
      return <DataDictionaryPanel identity={identity} saveTabId={`${model.type}/${model.key}`} saveLabel={model.name} onDirtyChange={onDirtyChange} />;
    case 'dataObject':
      return <DataObjectsPanel identity={identity} saveTabId={`${model.type}/${model.key}`} saveLabel={model.name} onDirtyChange={onDirtyChange} />;
    case 'masterData':
      return <MasterDataPanel identity={identity} saveTabId={`${model.type}/${model.key}`} saveLabel={model.name} onDirtyChange={onDirtyChange} />;
    case 'sla':
      return <SlaPanel identity={identity} saveTabId={`${model.type}/${model.key}`} saveLabel={model.name} onDirtyChange={onDirtyChange} />;
    case 'event':
      return (
        <EventRegistryPanel identity={identity} initialTab="events"
          focusKey={model.refKey} onDirtyChange={onDirtyChange}
          saveTabId={`${model.type}/${model.key}`} saveLabel={model.name} />
      );
    case 'channel':
      return (
        <EventRegistryPanel identity={identity} initialTab="channels"
          focusKey={model.refKey} onDirtyChange={onDirtyChange}
          saveTabId={`${model.type}/${model.key}`} saveLabel={model.name} />
      );
    case 'bpmn':
      return (
        <Suspense fallback={<EditorLoading />}>
          <BpmnEditor identity={identity} model={model} onDirtyChange={onDirtyChange} />
        </Suspense>
      );
    case 'dmn':
      return (
        <Suspense fallback={<EditorLoading />}>
          <DmnEditor identity={identity} model={model} onDirtyChange={onDirtyChange} />
        </Suspense>
      );
    case 'cmmn':
      return (
        <Suspense fallback={<EditorLoading />}>
          <CmmnEditor identity={identity} model={model} onDirtyChange={onDirtyChange}
            onOpenForm={(formKey) => {
              const formModel = models?.find((m) => m.type === 'form'
                && (m.refKey === formKey || m.key === formKey));
              if (formModel) onOpenModel?.(formModel);
            }} />
        </Suspense>
      );
    default:
      return <PlaceholderEditor identity={identity} model={model} />;
  }
}

/** Service Registry editor embedded for one service model. */
function ServiceModelEditor({ identity, model, onDirtyChange }: {
  identity: Identity; model: DesignModel;
  onDirtyChange?: (dirty: boolean) => void;
}) {
  const [definition, setDefinition] = useState<ServiceDefinition | null>(null);
  const [mode, setMode] = useState<'view' | 'edit' | 'test'>('view');
  const [testOperation, setTestOperation] = useState('');
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState<string | null>(null);
  usePublishEditorVersion(`${model.type}/${model.key}`, definition?.version);

  const load = useCallback(async () => {
    setError(null);
    try {
      setDefinition(await api.getDefinition(identity, model.refKey));
    } catch (e) {
      setDefinition(null);
      setError(describe(e));
    }
  }, [identity, model.refKey]);

  useEffect(() => { void load(); }, [load]);

  const save = async (next: ServiceDefinition) => {
    setSaving(true);
    setError(null);
    try {
      const deployed = await api.deployDefinition(identity, next);
      setDefinition(deployed);
      setMode('view');
      onDirtyChange?.(false);
      toastSuccess(`Đã lưu ${deployed.key} v${deployed.version}`);
    } catch (e) {
      setError(describe(e));
      throw e;
    } finally {
      setSaving(false);
    }
  };

  const remove = async () => {
    if (!definition) return;
    if (!window.confirm(`Xóa mọi version của ${definition.key} trong tenant ${identity.tenant}?`)) return;
    try {
      await api.deleteDefinition(identity, definition.key);
      setDefinition(null);
      toastSuccess(`Đã xóa ${definition.key} · model vẫn còn.`);
    } catch (e) {
      setError(describe(e));
    }
  };

  return (
    <div>
      {error && (
        <InlineError error={error} onRetry={() => void load()}
          onDismiss={() => setError(null)} />
      )}
      {mode === 'edit' && definition ? (
        <DefinitionEditor initial={definition} saving={saving}
          saveTabId={`${model.type}/${model.key}`} saveLabel={model.name}
          onDirtyChange={onDirtyChange}
          onSave={save}
          onCancel={() => { setMode('view'); onDirtyChange?.(false); }} />
      ) : mode === 'test' && definition ? (
        <>
          <div className="row" style={{ marginBottom: 12 }}>
            <IconBtn label="Quay lại" onClick={() => setMode('view')}>
              <ArrowLeftOutlined />
            </IconBtn>
          </div>
          <TestPanel identity={identity} definition={definition} initialOperation={testOperation} />
        </>
      ) : definition ? (
        <DefinitionDetail definition={definition}
          onEdit={() => setMode('edit')}
          onDelete={() => void remove()}
          onTest={(operationKey) => { setTestOperation(operationKey); setMode('test'); }} />
      ) : (
        <section className="card empty-state">
          <ApiOutlined aria-hidden /><span>Chưa có definition <code>{model.refKey}</code></span>
          <IconBtn label="Tải lại" onClick={() => void load()}><ReloadOutlined /></IconBtn>
        </section>
      )}
    </div>
  );
}

/** Placeholder for model types without a visual editor yet. */
function PlaceholderEditor({ identity, model }: { identity: Identity; model: DesignModel }) {
  const [content, setContent] = useState<string | null>(model.content ?? null);
  const [error, setError] = useState<string | null>(null);
  const [loadTick, setLoadTick] = useState(0);

  useEffect(() => {
    let cancelled = false;
    designApi.getModel(identity, model.key, model.type)
      .then((full) => { if (!cancelled) setContent(full.content ?? null); })
      .catch((e: unknown) => { if (!cancelled) setError(describe(e)); });
    return () => { cancelled = true; };
  }, [identity, model.key, model.type, loadTick]);

  return (
    <section className="card">
      <Hint text="Chưa có visual editor; chỉ xem metadata/nội dung seed. Runtime chạy definition đã deploy." />
      {error && (
        <InlineError error={error}
          onRetry={() => { setError(null); setLoadTick((t) => t + 1); }}
          onDismiss={() => setError(null)} />
      )}
      {content ? <pre>{content}</pre>
        : !error && <p className="muted">Chưa có nội dung.</p>}
    </section>
  );
}

/**
 * Creates a minimal real definition in the owning module for the types that
 * already have editors. Returns a warning string when that step fails (the
 * registry model itself was still created).
 */
async function createUnderlyingDefinition(
  identity: Identity, type: ModelType, key: string, name: string,
): Promise<string | null> {
  try {
    if (type === 'form') {
      await workApi.deployFormDefinition(identity, {
        key,
        name: { vi: name, en: name },
        components: [{
          id: 'title', type: 'text', variable: 'title',
          label: { vi: 'Tiêu đề', en: 'Title' },
        }],
        outcomes: [{ value: 'submit', label: { vi: 'Gửi', en: 'Submit' }, primary: true }],
      } as never);
    } else if (type === 'page') {
      await workApi.deployPageDefinition(identity, {
        key,
        name: { vi: name, en: name },
        datasource: { type: 'slaDefinitions', url: `/api/pages/${key}/data` },
        filterField: 'keyword',
        columns: [
          { name: 'key', label: 'Key', sortable: true },
          { name: 'name', label: { vi: 'Tên', en: 'Name' }, sortable: true },
        ],
      } as never);
    } else if (type === 'service') {
      const definition = newDefinition(identity.tenant);
      definition.key = key;
      definition.name = name;
      definition.baseUrl = 'http://localhost:18080';
      await api.deployDefinition(identity, definition);
    } else if (type === 'document') {
      await documentsApi.deployModel(identity, key, { name });
    } else if (type === 'template') {
      // Backend bắt buộc >= 1 variation: seed variation text mặc định.
      await templatesApi.deploy(
        identity, key, defaultTemplateModelInput(key, name));
    } else if (type === 'action' || type === 'query'
      || type === 'security' || type === 'sequence'
      || type === 'dashboardComponent' || type === 'notification'
      || type === 'decisionService') {
      await modelTypesApi.deploy(
        identity, type, key, defaultContent(type, key, name));
    } else if (type === 'event') {
      await eventApi.deployEvent(identity, {
        ...newEvent(), key, name,
      });
    } else if (type === 'channel') {
      await eventApi.deployChannel(identity, {
        ...newChannel(), key, name,
      });
    } else if (type === 'bpmn' || type === 'dmn' || type === 'cmmn') {
      // Dynamic import: bpmn kéo bpmn-moddle, chỉ nạp khi tạo model loại này.
      const [{ modelingApi }, dmn, bpmnModel, bpmnXml, cmmnModel, cmmnXml] = await Promise.all([
        import('../api/modeling'),
        import('./dmn/dmnLogic'),
        import('./bpmn/model'),
        import('./bpmn/xml'),
        import('./cmmn/model'),
        import('./cmmn/xml'),
      ]);
      if (type === 'dmn') {
        const content = dmn.defaultDmnContent();
        await modelingApi.saveDefinition(identity, {
          type, key, name, content,
          xml: dmn.dmnContentToXml(content, key, name),
        });
      } else if (type === 'cmmn') {
        const content = cmmnModel.defaultCmmnGraph();
        await modelingApi.saveDefinition(identity, {
          type, key, name, content,
          xml: await cmmnXml.cmmnGraphToXml(content, key, name),
        });
      } else {
        const content = bpmnModel.defaultBpmnGraph();
        await modelingApi.saveDefinition(identity, {
          type, key, name, content,
          xml: await bpmnXml.bpmnGraphToXml(content, key, name),
        });
      }
    } else if (type === 'sla') {
      await slaApi.deployDefinition(identity, {
        key,
        name,
        slaType: 'completion',
        businessCalendarType: 'working_week',
        businessCalendarValue: 'standard',
        completionDueDateValue: '4',
        completionDueDateTimeUnit: 'hour',
        initializationDefinitions: [],
        assignmentDefinitions: [],
        escalationDefinitions: [],
        completionDefinitions: [],
      });
    }
    return null;
  } catch (e) {
    return `chưa có definition gốc (${describe(e)}) · mở editor tạo thủ công, kiểm tra groups.`;
  }
}

const PROPERTY_ITEMS = [
  'Label', 'Variable', 'Placeholder', 'Required', 'Visible when',
  'Enabled when', 'Outcomes', 'Form Settings', 'Datasource', 'Validation',
];

/** Quick search Ctrl+K: phần / workspace / application / model mọi app,
 *  document (DOC-10 query theo tên file), cộng component palette /
 *  property khi đang sửa form/page. */
function QuickSearch({ identity, models, workspaces, apps, activeType, onClose,
  onOpenModel, onOpenWorkspace, onOpenApp, onOpenSection, onOpenDocument }: {
  identity: Identity;
  models: DesignModel[];
  workspaces: DesignWorkspace[];
  apps: DesignApp[];
  activeType?: string;
  onClose: () => void;
  onOpenModel: (model: DesignModel) => void;
  onOpenWorkspace: (key: string) => void;
  onOpenApp: (app: DesignApp) => void;
  onOpenSection: (view: UtilityView | 'home') => void;
  onOpenDocument: (item: DocumentItem) => void;
}) {
  const [query, setQuery] = useState('');
  const [index, setIndex] = useState(0);
  const [allModels, setAllModels] = useState<DesignModel[]>(models);
  const [documents, setDocuments] = useState<DocumentItem[]>([]);
  useEffect(() => {
    let cancelled = false;
    designApi.listModels(identity)
      .then((list) => { if (!cancelled && list.length) setAllModels(list); })
      .catch(() => { /* giữ model của app hiện tại */ });
    return () => { cancelled = true; };
  }, [identity]);
  // DOC-10: document theo tên file, debounce, từ 2 ký tự.
  useEffect(() => {
    const nameLike = query.trim();
    if (nameLike.length < 2) {
      setDocuments([]);
      return undefined;
    }
    let cancelled = false;
    const timer = setTimeout(() => {
      documentsApi.search(identity, {
        nameLike, page: 0, size: 8, sort: 'lastModifiedAt', order: 'desc',
      })
        .then((raw) => {
          if (!cancelled) setDocuments(normalizeSearchResult(raw).items);
        })
        .catch(() => { if (!cancelled) setDocuments([]); });
    }, 300);
    return () => { cancelled = true; clearTimeout(timer); };
  }, [identity, query]);
  const needle = query.trim().toLowerCase()
    .normalize('NFD').replace(/[\u0300-\u036f]/g, '');
  const match = (text: string) => !needle || text.toLowerCase()
    .normalize('NFD').replace(/[\u0300-\u036f]/g, '').includes(needle);
  type Item = { kind: string; label: string; hint: string; run: () => void };
  const sections: { view: UtilityView | 'home'; label: string }[] = [
    { view: 'home', label: 'Home' },
    { view: 'org', label: 'Organization' },
    { view: 'identity', label: 'Identity' },
    { view: 'logs', label: 'Logs' },
    { view: 'import', label: 'Import OpenAPI' },
  ];
  const items: Item[] = [
    ...sections.filter((sec) => match(sec.label)).map((sec) => ({
      kind: 'Phần', label: sec.label, hint: 'Design',
      run: () => onOpenSection(sec.view),
    })),
    ...workspaces.filter((w) => match(`${w.name} ${w.key}`)).map((w) => ({
      kind: 'Workspace', label: w.name, hint: w.key,
      run: () => onOpenWorkspace(w.key),
    })),
    ...apps.filter((a) => match(`${a.name} ${a.key}`)).map((a) => ({
      kind: 'Application', label: a.name, hint: `${a.workspaceKey} · ${a.key}`,
      run: () => onOpenApp(a),
    })),
    ...allModels.filter((m) => match(`${m.name} ${m.key} ${m.type}`)).map((m) => ({
      kind: 'Model', label: m.name, hint: `${m.type} · ${m.key}`,
      run: () => onOpenModel(m),
    })),
    ...documents.map((doc) => ({
      kind: 'Document', label: doc.name,
      hint: [scopeLabel(doc.scopeType), doc.definitionName,
        formatDocDate(doc.lastModified)].filter(Boolean).join(' · '),
      run: () => onOpenDocument(doc),
    })),
    ...((activeType === 'form' || activeType === 'page')
      ? paletteFor(activeType)
      .filter((item) => match(`${resolveLabel(item.label, 'vi')} ${item.type}`))
      .map((item) => ({
        kind: 'Component', label: resolveLabel(item.label, 'vi'),
        hint: item.type,
        run: () => {
          window.dispatchEvent(new CustomEvent('orchestrate:add-component',
            { detail: item.type }));
          onClose();
        },
      })) : []),
    ...(activeType === 'form' ? PROPERTY_ITEMS.filter(match).map((label) => ({
      kind: 'Property', label,
      hint: label === 'Outcomes' || label === 'Form Settings'
        ? 'Settings' : 'Property',
      run: () => {
        if (label === 'Outcomes' || label === 'Form Settings') {
          window.dispatchEvent(new CustomEvent('orchestrate:open-form-settings'));
        } else {
          window.dispatchEvent(new CustomEvent('orchestrate:property-search',
            { detail: label }));
        }
        onClose();
      },
    })) : []),
  ].slice(0, 30);

  return (
    <div className="quick-search-backdrop" role="presentation"
      onClick={onClose}>
      <div className="quick-search" role="dialog" aria-label="Quick Search"
        onClick={(event) => event.stopPropagation()}>
        <input autoFocus aria-label="Quick Search" value={query}
          placeholder="Workspace, application, model, document…"
          onChange={(event) => { setQuery(event.target.value); setIndex(0); }}
          onKeyDown={(event) => {
            if (event.key === 'Escape') onClose();
            if (event.key === 'ArrowDown') {
              event.preventDefault();
              setIndex((i) => Math.min(i + 1, items.length - 1));
            }
            if (event.key === 'ArrowUp') {
              event.preventDefault();
              setIndex((i) => Math.max(i - 1, 0));
            }
            if (event.key === 'Enter' && items[index]) items[index].run();
          }} />
        <div className="quick-search-list">
          {items.length === 0 && <p className="muted">Không thấy.</p>}
          {items.map((item, i) => (
            <button key={`${item.kind}/${item.label}/${item.hint}/${i}`} type="button"
              className={`quick-search-item${i === index ? ' active' : ''}`}
              onMouseEnter={() => setIndex(i)}
              onClick={item.run}>
              <span className="badge">{item.kind}</span>
              <span>{item.label}</span>
              <span className="muted">{item.hint}</span>
            </button>
          ))}
        </div>
      </div>
    </div>
  );
}
