import { formatDateTime, t as tr } from '../i18n';
import { Fragment, lazy, Suspense, useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { api, slaApi } from '../api/client';
import {
  AppPackageInfo, designApi, DesignApp, DesignModel, DesignWorkspace,
  MODEL_TYPES, ModelType,
} from '../api/design';
import { ApiError, Identity, ServiceDefinition } from '../api/types';
import {
  errorDetailForConsole, sanitizeApiErrorMessage, sanitizeErrorForUi,
} from '../api/errorSanitize';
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
import { LedgerClosePanel } from './ledger/LedgerClosePanel';
import { MasterDataPanel } from './MasterDataPanel';
import { DataGraphPanel } from './DataGraphPanel';
import { OpenApiImport } from './OpenApiImport';
import { SlaPanel } from './SlaPanel';
import {
  can, usePermissions, useSlaAllowed, visibleDesignViews,
  visibleWorkSections, type DesignView,
} from '../api/rbacPermissions';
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
import { UserModelEditor } from './modeltypes/UserModelEditor';
import { BusinessApiModelEditor } from './modeltypes/BusinessApiModelEditor';
import { TestModelEditor } from './modeltypes/TestModelEditor';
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
  ProfileOutlined, RocketOutlined, RollbackOutlined,
  HistoryOutlined, LinkOutlined, SafetyCertificateOutlined, SearchOutlined,
  ThunderboltOutlined, UnorderedListOutlined, ApartmentOutlined,
  FileTextOutlined, SnippetsOutlined, NumberOutlined,
  InfoCircleOutlined, BarChartOutlined, BellOutlined, SwapOutlined,
  UserOutlined, ExperimentOutlined, ShareAltOutlined, ToolOutlined,
  DownloadOutlined, UploadOutlined, StopOutlined, FilePdfOutlined,
} from '@ant-design/icons';
import {
  EditorLoading, Hint, InlineError, toastApiError, toastError,
  toastSuccess, toastWarning,
} from './ui';
import {
  Btn, IconBtn as DsIconBtn, SelectField, TextField,
} from '../ui';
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
import { recordBuilderApi } from '../api/recordBuilder';
import { resolveLabel } from '../formspike/schema';
import { WorkspaceAppSettings } from './workspaceapp/WorkspaceAppSettings';
import {
  APP_TEMPLATES, templateCustomerFormDefinition, templateFormDefinition,
  templateKeys,
  templatePageDefinition, templateRecordTypeDefinitions,
  templateReportDefinition, templateShell,
  type AppTemplateKind,
} from './appTemplateLogic';
import { workspaceAppApi } from './workspaceapp/api';
import {
  deriveLegacyLayout, projectPages,
} from './workspaceapp/shellLogic';
import { CanonicalIcon } from '../icons';
import { ModelExplorer } from './ModelExplorer';
import { GovernancePanel } from './GovernancePanel';
import { breadcrumbSegments, showBreadcrumb } from './breadcrumb';
import {
  RECORD_TYPE_LINK_TYPE, designModelHash, parseDesignHash,
} from './designHash';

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
  user: <UserOutlined />,
  businessApi: <ApiOutlined />,
  test: <ExperimentOutlined />,
  report: <FilePdfOutlined />,
};

const FormSpikePanel = lazy(() =>
  import('./FormSpikePanel').then((m) => ({ default: m.FormSpikePanel })),
);

// BPMN kéo theo diagram-js/bpmn-moddle nên lazy để không nặng bundle chính.
import { EngineModelWithContract } from './contract/TypedContractPanel';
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
// Bản ghi GĐ6: builder/danh sách/báo cáo/in/Excel/mẫu sẵn một cửa.
const ReportModelEditor = lazy(() =>
  import('../reportdesigner/ReportModelEditor')
    .then((m) => ({ default: m.ReportModelEditor })),
);
const SchedulePanel = lazy(() =>
  import('./SchedulePanel').then((m) => ({ default: m.SchedulePanel })),
);
const RecordHomePanel = lazy(() =>
  import('./recordhome/RecordHomePanel')
    .then((m) => ({ default: m.RecordHomePanel })),
);

// Design shell v1: workspace/app selector + unified model list (filter by
// type, search) + unified properties panel; clicking a model opens its
// existing editor embedded in the shell. event/channel open the
// EventRegistryPanel focused on the model's definition; bpmn/dmn open
// visual editors (diagram-js canvas / decision table).
// Logs & OpenAPI import stay reachable as utility views inside Design.

export type UtilityView = 'models' | 'records' | 'graphs' | 'org' | 'identity' | 'ledger' | 'logs' | 'import' | 'schedule';

// Đọc label mỗi lần gọi để đổi VI/EN không bị đóng băng lúc load module.
/** Key tự sinh từ tên (docs: key automatically filled from name):
 * bỏ dấu, camelCase, bắt đầu bằng chữ cái. */
export function modelKeyFromName(name: string): string {
  const plain = name.normalize('NFD').replace(/[\u0300-\u036f]/g, '')
    .replace(/đ/g, 'd').replace(/Đ/g, 'D');
  const words = plain.split(/[^A-Za-z0-9]+/).filter(Boolean);
  if (words.length === 0) return '';
  const key = words.map((word, index) => index === 0
    ? word.charAt(0).toLowerCase() + word.slice(1)
    : word.charAt(0).toUpperCase() + word.slice(1)).join('');
  return /^[A-Za-z]/.test(key) ? key : `model${key}`;
}

/** Nhóm loại model khi tạo: 24 tile phẳng đẩy danh sách xuống. */
const CREATE_TYPE_GROUPS: { labelKey: string; types: ModelType[] }[] = [
  { labelKey: 'design.groupModels', types: ['bpmn', 'cmmn', 'dmn', 'sla'] },
  { labelKey: 'design.groupForms', types: ['form', 'page', 'dashboardComponent', 'report'] },
  { labelKey: 'design.groupData',
    types: ['dataDictionary', 'dataObject', 'masterData', 'document', 'template'] },
  { labelKey: 'design.groupIntegration',
    types: ['service', 'event', 'channel', 'businessApi', 'decisionService',
      'notification', 'action', 'query'] },
  { labelKey: 'design.groupOther',
    types: ['security', 'sequence', 'user', 'test'] },
];

const TYPE_LABEL = {
  get: (type: ModelType) => MODEL_TYPES.find((t) => t.type === type)?.label,
};

/** Seed workspace keeps its stored name; only the default label localizes. */
function workspaceLabel(name: string): string {
  return name === 'Default Workspace' ? tr('design.defaultWorkspace') : name;
}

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

function readRecent(storageKey: string): RecentEntry[] {
  try {
    const raw = localStorage.getItem(storageKey);
    const parsed: unknown = raw ? JSON.parse(raw) : [];
    return Array.isArray(parsed) ? parsed as RecentEntry[] : [];
  } catch { return []; }
}

/**
 * Gần đây ở Design home: mục vừa mở trên máy này trước, rồi lấp đầy
 * bằng model sửa gần nhất của TOÀN tenant. Trước đây fallback lấy từ
 * `models` — danh sách scope theo workspace/app đầu tiên — nên tenant
 * nhiều model nhưng app đầu rỗng (hoặc model mới nằm app khác) thì
 * Gần đây hiện rỗng/thưa dù API có dữ liệu.
 */
export function mergeHomeRecent(
  recent: RecentEntry[], tenantModels: DesignModel[],
): RecentEntry[] {
  const seen = new Set(recent.map(recentId));
  const fill = [...tenantModels]
    .sort((a, b) => (Date.parse(b.updatedAt) || 0)
      - (Date.parse(a.updatedAt) || 0))
    .filter((model) => {
      const id = recentId({ kind: 'model', label: model.name,
        workspaceKey: model.workspaceKey, appKey: model.appKey,
        model, at: 0 });
      if (seen.has(id)) return false;
      seen.add(id);
      return true;
    })
    .map((model): RecentEntry => ({
      kind: 'model', label: model.name,
      workspaceKey: model.workspaceKey, appKey: model.appKey,
      model, at: Date.parse(model.updatedAt) || 0,
    }));
  return [...recent, ...fill].slice(0, 8);
}

const QUICK_CREATE: { type: ModelType; label: string }[] = [
  { type: 'bpmn', label: 'BPMN' },
  { type: 'cmmn', label: 'CMMN' },
  { type: 'dmn', label: 'DMN' },
  { type: 'form', get label() { return tr('common.form'); } },
  { type: 'page', get label() { return tr('common.page'); } },
  { type: 'service', get label() { return tr('common.service'); } },
  { type: 'report', get label() { return tr('api.report'); } },
];

function describe(e: unknown): string {
  // Mọi đường lỗi của Design shell (banner loadError + toast) qua
  // sanitization tập trung: HTML 404 khi backend vắng, JSON dump,
  // errorCode/HTTP status/UUID không lên UI; chi tiết gốc chỉ
  // console. ApiError trước đây trả e.message thô — chính là
  // đường phơi HTML/mã 404 trên banner Design home (F5-B).
  const status = (e as { status?: unknown } | null)?.status;
  const base = e instanceof ApiError
    ? sanitizeErrorForUi(e) : describeError(e);
  const safe = sanitizeApiErrorMessage(
    base, typeof status === 'number' ? status : undefined);
  const raw = e instanceof Error ? e.message : String(e);
  if (safe !== raw) console.debug('[design-error]', errorDetailForConsole(e));
  return safe;
}

export function DesignShell({ identity, utility, onUtilityChange,
  onOpenDocument }: {
  identity: Identity;
  utility: UtilityView;
  onUtilityChange: (view: UtilityView) => void;
  /** Ctrl+K document hit: App switches to Work > Documents. */
  onOpenDocument?: (item: DocumentItem) => void;
}) {
  const slaAllowed = useSlaAllowed(identity);
  const { permissions } = usePermissions(identity);
  const designViews = visibleDesignViews(permissions);
  const canDesignWrite = can(permissions, 'designWrite');
  const canPublish = can(permissions, 'designPublish');
  const canGovernance = can(permissions, 'governanceView');
  const canDocuments = visibleWorkSections(permissions)
    .includes('documents');
  // Deep-link/utility không có quyền Xem: chuyển về view được
  // phép đầu tiên, không render panel bị cấm.
  useEffect(() => {
    if (designViews.length > 0 && !designViews.includes(utility)) {
      onUtilityChange(designViews[0]);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [designViews.join(','), utility]);
  const [workspaces, setWorkspaces] = useState<DesignWorkspace[]>([]);
  const [apps, setApps] = useState<DesignApp[]>([]);
  const [models, setModels] = useState<DesignModel[]>([]);
  // EXP-W5-4: app tiles count models of EVERY app in the workspace,
  // but `models` is scoped to the selected app, so other apps read
  // "0 models". Counts come from a workspace-wide model list
  // (latest per type/key, every status), keyed by workspace.
  const [appModelCounts, setAppModelCounts] = useState<{
    workspaceKey: string; counts: Record<string, number>;
  } | null>(null);
  const refreshAppModelCounts = useCallback(async (wsKey: string) => {
    if (!wsKey) { setAppModelCounts(null); return; }
    try {
      const all = await designApi.listModels(identity, {
        workspaceKey: wsKey,
      });
      const counts: Record<string, number> = {};
      for (const m of all) {
        if (m.workspaceKey === wsKey) {
          counts[m.appKey] = (counts[m.appKey] ?? 0) + 1;
        }
      }
      setAppModelCounts({ workspaceKey: wsKey, counts });
    } catch {
      // Keep the previous counts; the scoped list error surfaces
      // through loadError/refresh paths.
    }
  }, [identity]);
  const [workspaceKey, setWorkspaceKey] = useState('');
  const [appKey, setAppKey] = useState('');
  // App package của app đang chọn (deploy/rollback toàn app).
  const [packageInfo, setPackageInfo] = useState<AppPackageInfo | null>(null);
  const [workspaceAppOpen, setWorkspaceAppOpen] = useState(false);
  const [governanceOpen, setGovernanceOpen] = useState(false);
  const [governanceModel, setGovernanceModel] =
    useState<DesignModel | null>(null);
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
        ? tr('design.appPackageDeployedV', [result.packageVersion])
          + (count != null ? ` (${count} model)` : '')
        // R1: "rolled back to vX" names the source version restored,
        // not the new package version just stored.
        : tr('design.appPackageRolledBackToV', [
            (result as { sourceVersion?: number }).sourceVersion
              ?? result.packageVersion]));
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
        toastError(tr('design.noPermission', [action === 'deploy'
          ? tr('design.packageDeployShort')
          : tr('design.packageRollbackShort')]) + `: ${describe(e)}`);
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
  // Lối mở nhanh loại bản ghi từ element form/page (#/design/recordType/<key>).
  const [recordTypeKey, setRecordTypeKey] = useState<string | null>(null);
  // Bogus/cross-tenant deep-link: neutral empty state under the
  // wrong URL, never the previous model still editable.
  const [linkNotFound, setLinkNotFound] = useState<string | null>(null);
  const recentStorageKey = `design-recent:${identity.tenant}:${identity.user}`;
  const [recent, setRecent] = useState<RecentEntry[]>(
    () => readRecent(recentStorageKey));
  // Đổi tenant/user mà shell không remount: đọc lại đúng khoá của
  // tenant mới, không giữ (và không ghi đè) Gần đây của tenant cũ.
  useEffect(() => {
    setRecent(readRecent(recentStorageKey));
  }, [recentStorageKey]);
  // Model toàn tenant cho Gần đây ở home (listModels không scope:
  // backend trả latest theo type/key của tenant, đã lọc quyền app).
  // `models: null` = tải hỏng (fallback danh sách app đang chọn);
  // scope lệch tenant hiện tại = chưa tải xong, không hiện dữ liệu cũ.
  const [homeRecent, setHomeRecent] = useState<{
    scope: string; models: DesignModel[] | null;
  } | null>(null);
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
  const [loading, setLoading] = useState(true);
  // Chỉ lỗi tải danh sách mới ở lại panel (InlineError + retry); mọi
  // notice/lỗi thao tác đi toast tự tắt, không banner thường trực.
  const [loadError, setLoadError] = useState<string | null>(null);
  const [creating, setCreating] = useState(false);
  // Tạo workspace/app: form ngắn ngay dưới select tương ứng.
  const [creatingScope, setCreatingScope] = useState<'workspace' | 'app' | null>(null);
  const [scopeKey, setScopeKey] = useState('');
  const [scopeName, setScopeName] = useState('');
  const [scopeBusy, setScopeBusy] = useState(false);
  const [appTemplate, setAppTemplate] = useState<AppTemplateKind>('blank');
  const [newType, setNewType] = useState<ModelType>('form');
  const [newKey, setNewKey] = useState('');
  const [keyTouched, setKeyTouched] = useState(false);
  // Key tự sinh từ tên tới khi người dùng tự sửa key.
  const [keyEdited, setKeyEdited] = useState(false);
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
      if (result.saved.length) parts.push(tr('design.savedTabs', [result.saved.length]));
      if (result.failed.length) {
        parts.push(tr('design.error', [result.failed.map((f) => `${f.label} (${sanitizeApiErrorMessage(f.message)})`).join('; ')]));
      }
      if (unregisteredDirty.length) {
        parts.push(tr('design.couldNotSaveAll', [unregisteredDirty.map((m) => m.name).join(', ')]));
      }
      if (result.failed.length) toastError(parts.join(' · '));
      else toastSuccess(parts.join(' · ') || tr('design.noDirtyTabs'));
    } finally {
      setSavingAll(false);
    }
  };


  const openModel = useCallback((model: DesignModel) => {
    setLinkNotFound(null);
    setOpenTabs((tabs) => tabs.some((t) => tabId(t) === tabId(model))
      ? tabs.map((t) => (tabId(t) === tabId(model) ? model : t))
      : [...tabs, model]);
    setSelected(model);
    setScreen('editor');
    // Deep-link: hash always names the open model. Push (not replace)
    // when it changes so back/forward walk the opened models; the
    // hashchange handler below reopens the target model.
    const hash = designModelHash(model.type, model.key);
    if (window.location.hash !== hash) {
      window.history.pushState(null, '', hash);
    }
    recordRecent({
      kind: 'model', label: model.name,
      workspaceKey: model.workspaceKey, appKey: model.appKey, model,
    });
  }, [recordRecent]);
  const closeTab = (model: DesignModel) => {
    if (dirtyTabs[tabId(model)]
      && !window.confirm(tr('design.modelHasUndeployedChangesCloseTheTab', [model.name]))) {
      return;
    }
    setOpenTabs((tabs) => {
      const next = tabs.filter((t) => tabId(t) !== tabId(model));
      if (selected && tabId(selected) === tabId(model)) {
        const fallback = next[next.length - 1] ?? null;
        setSelected(fallback);
        // Hash must not keep naming the closed model.
        window.history.replaceState(null, '', fallback
          ? designModelHash(fallback.type, fallback.key)
          : window.location.pathname + window.location.search);
        if (!fallback) setScreen('home');
      }
      return next;
    });
    setDirtyTabs((dirty) => ({ ...dirty, [tabId(model)]: false }));
  };

  useEffect(() => {
    const onKey = (event: KeyboardEvent) => {
      if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 'k') {
        // R7: Ctrl+K inside the report designer belongs to the
        // designer finder, never the app-shell quick search.
        if ((event.target as HTMLElement)?.closest?.('.rd-root')) {
          return;
        }
        event.preventDefault();
        if (!creating) setQuickOpen(true);
      }
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [creating]);

  // Hash đổi trong tab đang mở (dán deep-link, sửa tay, back/forward):
  // mở đúng model hash chỉ tới, không đứng yên màn cũ (§5.7). Model
  // ngoài app đang chọn thì tải theo key và chuyển scope theo nó.
  const hashRouteSeq = useRef(0);
  useEffect(() => {
    const onHashChange = () => {
      const link = parseDesignHash(window.location.hash);
      if (!link) return;
      if (link.type === RECORD_TYPE_LINK_TYPE) {
        setRecordTypeKey(link.key);
        onUtilityChange('records');
        return;
      }
      if (screen === 'editor' && selected
        && selected.type === link.type && selected.key === link.key) return;
      const known = openTabs.find((m) => m.type === link.type
        && m.key === link.key)
        ?? models.find((m) => m.type === link.type && m.key === link.key);
      if (known) {
        if (known.workspaceKey !== workspaceKey
          || known.appKey !== appKey) {
          setWorkspaceKey(known.workspaceKey);
          setAppKey(known.appKey);
        }
        openModel(known);
        return;
      }
      const seq = ++hashRouteSeq.current;
      void designApi.getModel(identity, link.key, link.type)
        .then(async (model) => {
          if (hashRouteSeq.current !== seq) return;
          setWorkspaceKey(model.workspaceKey);
          setAppKey(model.appKey);
          const list = await designApi.listModels(identity, {
            workspaceKey: model.workspaceKey, appKey: model.appKey,
          }).catch(() => null);
          if (hashRouteSeq.current !== seq) return;
          if (list) setModels(list);
          openModel(model);
        })
        .catch(() => {
          if (hashRouteSeq.current !== seq) return;
          setLinkNotFound(link.key);
          setScreen('editor');
        });
    };
    window.addEventListener('hashchange', onHashChange);
    return () => window.removeEventListener('hashchange', onHashChange);
  }, [identity, models, openTabs, selected, screen, workspaceKey, appKey,
    openModel]);

  const refresh = useCallback(async () => {
    setLoading(true);
    setLoadError(null);
    // Gần đây home cần model toàn tenant, không phải app đầu tiên:
    // tải song song, hỏng thì fallback `models` scope app (merge ở
    // dưới); không chặn loading của cả home — riêng khối Gần đây
    // hiện trạng thái tải tới khi danh sách này về.
    void designApi.listModels(identity)
      .then((list) => {
        setHomeRecent({ scope: recentStorageKey, models: list });
      })
      .catch(() => {
        setHomeRecent({ scope: recentStorageKey, models: null });
      });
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
      void refreshAppModelCounts(wsKey);
      setSelected((current) => current
        ? list.find((m) => m.key === current.key && m.type === current.type) ?? current
        : null);
      // Cold open / reload on #/design/<type>/<key>: reopen that model,
      // even when it lives outside the first workspace/app scope.
      const deepRaw = parseDesignHash(window.location.hash);
      const deep = deepRaw?.type === RECORD_TYPE_LINK_TYPE
        ? null : deepRaw;
      if (deepRaw?.type === RECORD_TYPE_LINK_TYPE) {
        setRecordTypeKey(deepRaw.key);
        onUtilityChange('records');
      }
      if (deep) {
        const target = list.find((m) => m.type === deep.type
          && m.key === deep.key)
          ?? await designApi.getModel(identity, deep.key, deep.type)
            .catch(() => null);
        if (target) {
          if (target.workspaceKey !== wsKey || target.appKey !== aKey) {
            setWorkspaceKey(target.workspaceKey);
            setAppKey(target.appKey);
            setModels(await designApi.listModels(identity, {
              workspaceKey: target.workspaceKey, appKey: target.appKey,
            }).catch(() => list));
          }
          setOpenTabs((tabs) => tabs.some((t) => tabId(t) === tabId(target))
            ? tabs : [...tabs, target]);
          setSelected(target);
          setScreen('editor');
        } else {
          setLinkNotFound(deep.key);
          setScreen('editor');
        }
      }
    } catch (e) {
      setLoadError(describe(e));
    } finally {
      setLoading(false);
    }
    // workspaceKey/appKey intentionally read as current selection seeds.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [identity]);

  useEffect(() => { void refresh(); }, [refresh]);

  // DES-04/EVT-05: export/import zip + undeploy, cùng nhóm nút package.
  const importFileRef = useRef<HTMLInputElement | null>(null);
  const refreshPackageInfo = async () => {
    if (!appKey) return;
    const info = await designApi.getAppPackage(
      identity, appKey, workspaceKey || undefined).catch(() => null);
    if (info) setPackageInfo(info);
  };
  const exportPackageZip = async () => {
    if (!appKey || packageBusy) return;
    setPackageBusy(true);
    try {
      await designApi.exportAppPackage(
        identity, appKey, workspaceKey || undefined);
      toastSuccess(tr('design.appPackageExported'));
    } catch (e) {
      toastError(describe(e));
    } finally {
      setPackageBusy(false);
    }
  };
  const importPackageZip = async (file: File) => {
    if (packageBusy) return;
    setPackageBusy(true);
    try {
      let result;
      try {
        result = await designApi.importAppPackage(identity, file, false);
      } catch (e) {
        // App đã tồn tại: chỉ ghi đè khi người dùng xác nhận rõ ràng.
        if (e instanceof FormApiError && e.status === 409
          && e.errorCode === 'DESIGN_PACKAGE_ARCHIVE_CONFLICT'
          && window.confirm(tr('design.confirmImportOverwrite'))) {
          result = await designApi.importAppPackage(identity, file, true);
        } else {
          throw e;
        }
      }
      if (result.status === 'DEPLOYED') {
        toastSuccess(tr('design.appPackageImportedV',
          [result.packageVersion]));
      } else {
        toastError(tr('design.packageDeployShort')
          + `: ${result.status ?? ''}`);
      }
      await refresh();
      await refreshPackageInfo();
    } catch (e) {
      toastError(describe(e));
    } finally {
      setPackageBusy(false);
    }
  };
  const undeployPackage = async () => {
    if (!appKey || packageBusy) return;
    if (!window.confirm(
      tr('design.confirmUndeployAppPackage', [appKey]))) return;
    setPackageBusy(true);
    try {
      const result = await designApi.undeployAppPackage(
        identity, appKey, workspaceKey) as {
          packageVersion: number; idempotent?: boolean;
        };
      toastSuccess(result.idempotent
        ? tr('design.appPackageAlreadyUndeployed')
        : tr('design.appPackageUndeployedV', [result.packageVersion]));
      await refreshPackageInfo();
    } catch (e) {
      if (e instanceof FormApiError && e.status === 403) {
        toastError(tr('design.noPermission',
          [tr('design.packageUndeployShort')]) + `: ${describe(e)}`);
      } else {
        toastError(describe(e));
      }
    } finally {
      setPackageBusy(false);
    }
  };

  const visibleApps = useMemo(
    () => apps.filter((a) => !workspaceKey || a.workspaceKey === workspaceKey),
    [apps, workspaceKey],
  );

  const visibleModels = useMemo(() => {
    // R109: tim khong dau (Ho so ~ hồ sơ), khop ca key/nguoi sua.
    const fold = (v: string) => v.normalize('NFD')
      .replace(/[\u0300-\u036f]/g, '').replace(/đ/g, 'd')
      .replace(/Đ/g, 'D').toLowerCase();
    const needle = fold(query.trim());
    return models.filter((m) =>
      (typeFilter === 'all' || m.type === typeFilter)
      && (!needle || fold(m.key).includes(needle)
        || fold(m.name).includes(needle)
        || fold(m.updatedBy ?? '').includes(needle)));
  }, [models, typeFilter, query]);

  const recentModels = useMemo(() => [...models]
    .sort((a, b) => (Date.parse(b.updatedAt) || 0) - (Date.parse(a.updatedAt) || 0))
    .slice(0, 6), [models]);

  // Gần đây home: toàn tenant khi đã tải; chưa tải/hỏng thì tạm
  // dùng model của app đang chọn thay vì hiện rỗng.
  const homeRecentLoaded = homeRecent?.scope === recentStorageKey;
  const homeRecentEntries = useMemo(() => mergeHomeRecent(
    recent,
    homeRecentLoaded && homeRecent.models
      ? homeRecent.models : recentModels,
  ), [recent, homeRecent, homeRecentLoaded, recentModels]);
  const recentSubLabel = (entry: RecentEntry): string => {
    if (entry.kind !== 'model' || !entry.model) {
      return entry.kind === 'app'
        ? tr('design.application') : tr('design.workspace');
    }
    const type = TYPE_LABEL.get(entry.model.type) ?? entry.model.type;
    // Model đến từ app khác trong tenant: ghi app để phân biệt.
    const appName = apps.find((a) => a.key === entry.appKey
      && a.workspaceKey === entry.workspaceKey)?.name;
    return appName ? `${type} · ${appName}` : type;
  };

  const startCreate = (type: ModelType) => {
    setNewType(type);
    setKeyTouched(false);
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
    if (!key) { toastWarning(tr('design.enterAKey')); return; }
    if (creatingScope === 'workspace'
      && workspaces.some((w) => w.key === key)) {
      toastWarning(tr('design.workspaceAlreadyExists', [key])); return;
    }
    if (creatingScope === 'app' && apps.some((a) => a.key === key)) {
      toastWarning(tr('design.applicationAlreadyExists', [key])); return;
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
        {
          // R108: mọi template (kể cả Trống) seed Page + Form action +
          // Report action đúng model R107, trường/preset theo loại.
          const spec = APP_TEMPLATES[appTemplate];
          const keys = templateKeys(key);
          const seed: [ModelType, string, string][] = [
            ['page', keys.pageKey, `${name} — ${spec.pageVi}`],
            ['form', keys.formKey, `${name} — ${spec.formVi}`],
            ['report', keys.reportKey, `${name} — ${spec.reportVi}`],
          ];
          for (const [type, mKey, mName] of seed) {
            try {
              await designApi.createModel(identity, {
                key: mKey, name: mName, type, workspaceKey,
                appKey: created.key,
              });
            } catch { /* mẫu là best-effort, app vẫn tạo được */ }
          }
          try {
            // R112: loại bản ghi của app trước — bảng Page + dataset
            // Report gắn vào đây; lỗi (đã tồn tại/thiếu quyền) thì
            // Page vẫn seed, bảng hiện trạng thái lỗi có thử lại.
            try {
              for (const def of templateRecordTypeDefinitions(
                spec, key, name)) {
                await recordBuilderApi.createTypeDraft(
                  identity, def as never);
                await recordBuilderApi.publishType(
                  identity, (def as { typeKey: string }).typeKey);
              }
            } catch { /* loại bản ghi best-effort */ }
            await workApi.deployFormDefinition(identity,
              templateFormDefinition(spec, keys.formKey, name,
                keys.reportKey) as never);
            if (spec.kind === 'invoice') {
              await workApi.deployFormDefinition(identity,
                templateCustomerFormDefinition(
                  keys.customerFormKey, name) as never);
            }
            await workApi.deployPageDefinition(identity,
              templatePageDefinition(spec, keys.pageKey, keys.formKey,
                keys.reportKey, name, keys.recordTypeKey) as never);
            const reportModel = await designApi.getModel(
              identity, keys.reportKey, 'report');
            await designApi.saveModelContent(identity, reportModel,
              JSON.stringify(templateReportDefinition(
                spec, keys.reportKey, name, keys.recordTypeKey)),
              reportModel.version);
          } catch { /* definition mẫu best-effort */ }
          try {
            // Gieo vỏ: menu chỉ Page + preset hệ thống mặc định.
            const shell = templateShell(spec, name, keys.pageKey);
            const cfg = await workspaceAppApi.getConfig(
              identity, created.key);
            await workspaceAppApi.saveConfig(identity, created.key, {
              ...cfg, enabled: true, appName: name,
              pages: projectPages(shell),
              layout: deriveLegacyLayout(
                { ...cfg.layout, preset: 'left' }, shell),
              expectedVersion: cfg.version,
            });
          } catch { /* shell designer tự seed khi mở lần đầu */ }
          setAppTemplate('blank');
        }
        await reloadModels(workspaceKey, created.key);
        toastSuccess(`Application ${created.name}`);
      }
      setCreatingScope(null); setScopeKey(''); setScopeName('');
      setScreen(creatingScope === 'workspace' ? 'scope' : 'app');
    } catch (e) {
      toastApiError(e);
    } finally { setScopeBusy(false); }
  };

  const shareApp = async (a: DesignApp) => {
    const url = `${window.location.origin}${window.location.pathname}#/design/app/${a.workspaceKey}/${a.key}`;
    try { await navigator.clipboard.writeText(url); toastSuccess(tr('design.linkCopied')); }
    catch { toastWarning(url); }
  };
  // R108 app card: version/publish/rollback nối API package sẵn có.
  const [cardPackages, setCardPackages] = useState<
    Record<string, AppPackageInfo | null>>({});
  useEffect(() => {
    let cancelled = false;
    apps.slice(0, 9).forEach((a) => {
      designApi.getAppPackage(identity, a.key, a.workspaceKey)
        .then((info) => {
          if (!cancelled) {
            setCardPackages((m) => ({ ...m, [a.key]: info }));
          }
        })
        .catch(() => {
          if (!cancelled) {
            setCardPackages((m) => ({ ...m, [a.key]: null }));
          }
        });
    });
    return () => { cancelled = true; };
    // Chỉ nạp lại khi danh sách app đổi.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [identity, apps.map((a) => a.key).join(',')]);
  const refreshCardPackage = async (a: DesignApp) => {
    const info = await designApi.getAppPackage(
      identity, a.key, a.workspaceKey).catch(() => null);
    setCardPackages((m) => ({ ...m, [a.key]: info }));
  };
  const publishApp = async (a: DesignApp) => {
    try {
      const result = await designApi.deployAppPackage(
        identity, a.key, a.workspaceKey);
      toastSuccess(tr('design.appPackageDeployedV',
        [result.packageVersion]));
      await refreshCardPackage(a);
    } catch (e) { toastApiError(e); }
  };
  const rollbackCardApp = async (a: DesignApp) => {
    try {
      const result = await designApi.rollbackAppPackage(
        identity, a.key, a.workspaceKey);
      toastSuccess(tr('design.appPackageRolledBackToV', [
        (result as { sourceVersion?: number }).sourceVersion
          ?? result.packageVersion]));
      await refreshCardPackage(a);
    } catch (e) { toastApiError(e); }
  };
  const appThumb = (a: DesignApp) => {
    let h = 0; for (const c of a.key) h = (h * 31 + c.charCodeAt(0)) % 360;
    const count = appModelCounts?.workspaceKey === a.workspaceKey
      ? appModelCounts.counts[a.key] : undefined;
    return (
      <span className="design-app-thumb" aria-hidden
        style={{ ['--thumb-hue' as string]: h }}>
        <i className="thumb-bar">
          <em>{a.name.trim().charAt(0).toUpperCase() || 'A'}</em>
          <u>{a.name}</u><s /><s />
        </i>
        <i className="thumb-side"><s className="on" /><s /><s /><s /></i>
        <i className="thumb-line w70" /><i className="thumb-line w50" />
        <i className="thumb-cards"><s /><s /><s /></i>
        {count !== undefined && (
          <b>{count} model</b>)}
      </span>
    );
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
      void refreshAppModelCounts(wsKey);
    } catch (e) {
      setLoadError(describe(e));
    }
  };

  const createModel = async () => {
    const key = newKey.trim();
    const name = newName.trim() || key;
    if (!key || !workspaceKey || !appKey) {
      toastWarning(tr('design.missingWorkspaceAppKey'));
      return;
    }
    try {
      const created = await designApi.createModel(identity, {
        key, name, type: newType, workspaceKey, appKey,
      });
      const warning = await createUnderlyingDefinition(identity, newType, key, name);
      setCreating(false);
      setNewKey(''); setKeyEdited(false);
      setNewName('');
      setTypeFilter('all');
      setQuery('');
      await reloadModels(workspaceKey, appKey);
      openModel(created);
      setCreating(false);
      if (warning) toastWarning(`${key} · ${warning}`);
      else toastSuccess(tr('design.created', [name]));
    } catch (e) {
      toastApiError(e);
    }
  };

  return (
    <div>
      {loadError && (
        <InlineError error={loadError}
          onRetry={() => void refresh()}
          onDismiss={() => setLoadError(null)} />
      )}

      {utility !== 'models' && (
        <div className="design-breadcrumb" aria-label={tr('design.breadcrumb')}>
          <Btn variant="ghost" size="sm" onClick={() => { setUtility('models'); setScreen('home'); }}>
            <HomeOutlined aria-hidden /> {tr('common.home')}
          </Btn>
          <span aria-hidden>/</span>
          <Btn variant="ghost" size="sm" className="current">
            {{ records: tr('design.records'),
              graphs: tr('dataGraph.title'),
              org: tr('common.organization'), identity: tr('common.identity'),
              ledger: tr('ledger.title'),
              logs: tr('common.logs'), import: tr('design.importOpenAPI'),
              schedule: tr('schedule.title') }[utility]}
          </Btn>
          <span className="design-quick-btn">
            <DsIconBtn label={tr('design.quickSearchCtrlK')}
              icon={<SearchOutlined aria-hidden />} dataIcon="search"
              onClick={() => setQuickOpen(true)} />
          </span>
        </div>
      )}
      {utility === 'org' && designViews.includes('org') && (
        <Suspense fallback={<EditorLoading centered />}>
          <OrgPanel identity={identity} />
        </Suspense>
      )}
      {utility === 'identity' && designViews.includes('identity') && (
        <Suspense fallback={<EditorLoading centered />}>
          <IdentityAdminPanel identity={identity} />
        </Suspense>
      )}
      {utility === 'records' && designViews.includes('records') && (
        <Suspense fallback={<EditorLoading centered />}>
          <RecordHomePanel identity={identity}
            key={recordTypeKey ?? 'records'}
            initialTypeKey={recordTypeKey ?? undefined} />
        </Suspense>
      )}
      {utility === 'ledger' && designViews.includes('ledger') && <LedgerClosePanel identity={identity} />}
      {utility === 'graphs' && designViews.includes('graphs') && (
        <DataGraphPanel identity={identity} />
      )}
      {utility === 'logs' && designViews.includes('logs') && <LogsPanel identity={identity} />}
      {utility === 'schedule' && designViews.includes('schedule') && (
        <Suspense fallback={<EditorLoading centered />}>
          <SchedulePanel identity={identity} />
        </Suspense>
      )}
      {utility === 'import' && designViews.includes('import') && (
        <OpenApiImport
          identity={identity}
          onImported={(definition) => {
            toastSuccess(tr('design.vCreateAServiceModelWithThe', [definition.key, definition.version]));
            setUtility('models');
            setScreen('app');
          }}
        />
      )}

      {utility === 'models' && designViews.includes('models') && (
        <>
        <WorkspaceAppSettings
          identity={identity}
          appKey={appKey}
          appName={apps.find((a) => a.key === appKey)?.name ?? appKey}
          targetModels={models.filter((m) => m.type === 'page'
            || m.type === 'form' || m.type === 'report'
            || m.type === 'dashboardComponent')
            .map((m) => ({
              key: m.key, name: m.name, refKey: m.refKey,
              id: m.key, version: m.version,
              type: m.type as 'page' | 'form' | 'report'
                | 'dashboardComponent',
            }))}
          open={workspaceAppOpen}
          onClose={() => setWorkspaceAppOpen(false)}
        />
        <GovernancePanel
          identity={identity}
          workspaceKey={workspaceKey}
          appKey={appKey}
          appName={apps.find((a) => a.key === appKey)?.name ?? appKey}
          models={models}
          initialModel={governanceModel}
          open={governanceOpen}
          onClose={() => setGovernanceOpen(false)}
        />
        {screen !== 'home' && !(screen === 'editor' && openTabs.length > 0)
          && showBreadcrumb([
          { key: 'home', label: tr('common.home') },
          { key: 'workspace', label: workspaces.find((w) => w.key === workspaceKey)?.name ?? workspaceKey },
          ...((screen === 'app' || screen === 'editor')
            ? [{ key: 'app', label: apps.find((a) => a.key === appKey)?.name ?? appKey }] : []),
        ]) && (
        <div className="design-breadcrumb" aria-label={tr('design.breadcrumb')}>
          {breadcrumbSegments([
            { key: 'home', label: tr('common.home') },
            { key: 'workspace', label: workspaceLabel(workspaces.find((w) => w.key === workspaceKey)?.name ?? workspaceKey) },
            ...((screen === 'app' || screen === 'editor')
              ? [{ key: 'app', label: apps.find((a) => a.key === appKey)?.name ?? appKey }] : []),
          ]).map((segment, index) => (
            <Fragment key={segment.key}>
              {index > 0 && <span aria-hidden>/</span>}
              <Btn variant="ghost"
                aria-label={segment.key === 'home' ? tr('common.home') : undefined}
                title={segment.label}
                className={`design-crumb-seg${(segment.key === 'workspace' && screen === 'scope')
                  || (segment.key === 'app' && screen === 'app') ? ' current' : ''}`}
                onClick={() => setScreen(segment.key === 'home' ? 'home'
                  : segment.key === 'workspace' ? 'scope' : 'app')}>
                {segment.key === 'home' && <HomeOutlined aria-hidden />}
                <span className="design-crumb-label">{segment.label}</span>
              </Btn>
            </Fragment>
          ))}
          <span className="design-quick-btn">
            <DsIconBtn label={tr('design.quickSearchCtrlK')}
              icon={<SearchOutlined aria-hidden />} dataIcon="search"
              onClick={() => setQuickOpen(true)} />
          </span>
        </div>
        )}

        {screen === 'home' && (() => {
          const canDesign = !loadError && canDesignWrite;
          return (
          <section className="design-home" data-region="design.home"
            aria-label={tr('design.designHome')}>
            <div className="design-home-head">
              <h2>{tr('design.designHome')}</h2>
              {/* Tenant rỗng: bước 1 ở khối Bắt đầu là lối vào duy
                  nhất của "tạo workspace" — không lặp nút ở đầu trang. */}
              {canDesign && (loading || workspaces.length > 0 || apps.length > 0) && (
              <span className="row design-home-actions">
                <Btn variant="primary" disabled={workspaces.length === 0}
                  onClick={() => {
                    setScreen('scope'); setCreatingScope('app');
                    setAppTemplate('blank'); setScopeKey(''); setScopeName('');
                  }}>
                  <PlusOutlined aria-hidden /> {tr('design.application')}
                </Btn>
                <Btn variant="secondary" disabled={workspaces.length === 0}
                  onClick={() => {
                    setScreen('scope'); setCreatingScope('app');
                    setAppTemplate('loan'); setScopeKey(''); setScopeName('');
                  }}>
                  <SnippetsOutlined aria-hidden /> {tr('design.fromTemplate')}
                </Btn>
                <Btn variant="ghost"
                  onClick={() => {
                    setScreen('scope'); setCreatingScope('workspace');
                    setScopeKey(''); setScopeName('');
                  }}>
                  <PlusOutlined aria-hidden /> {tr('design.workspace')}
                </Btn>
              </span>
              )}
            </div>
            {apps.length > 0 && (
              <section aria-label={tr('design.application')}>
                <div className="design-empty-label">
                  <LayoutOutlined aria-hidden /> {tr('design.application')}
                  <span className="muted">{apps.length}</span>
                </div>
                <div className="design-app-cards">
                  {apps.slice(0, 9).map((a) => (
                    <div className="design-app-card" key={a.key} data-row="design.appCard">
                      <Btn variant="ghost" className="design-app-card-main"
                        title={a.name}
                        onClick={() => void selectApp(a.key, a.workspaceKey)}>
                        {appThumb(a)}
                        <span className="design-recent-main">
                          <strong title={a.name}>{a.name}</strong>
                          <span>{workspaceLabel(workspaces.find(
                            (w) => w.key === a.workspaceKey)?.name
                            ?? a.workspaceKey)}</span>
                          <span className="design-app-version"
                            data-package-version={
                              cardPackages[a.key]?.currentVersion ?? ''}>
                            {cardPackages[a.key]?.currentVersion != null
                              ? `v${cardPackages[a.key]?.currentVersion}`
                                + (cardPackages[a.key]?.status
                                  ? ` · ${cardPackages[a.key]?.status}`
                                  : '')
                              : cardPackages[a.key] === null
                                ? '—'
                                : tr('design.appNotPublished')}
                          </span>
                        </span>
                      </Btn>
                      <span className="design-app-card-actions">
                        <DsIconBtn label={tr('design.shareApp')} size="sm"
                          icon={<ShareAltOutlined aria-hidden />} dataIcon="share"
                          onClick={() => void shareApp(a)} />
                        <DsIconBtn label={tr('design.publishApp')} size="sm"
                          icon={<RocketOutlined aria-hidden />} dataIcon="publish"
                          onClick={() => void publishApp(a)} />
                        <DsIconBtn label={tr('design.rollbackAppPackage')}
                          size="sm"
                          icon={<RollbackOutlined aria-hidden />}
                          dataIcon="undo"
                          disabled={cardPackages[a.key]?.currentVersion
                            == null}
                          onClick={() => void rollbackCardApp(a)} />
                      </span>
                    </div>
                  ))}
                </div>
              </section>
            )}
            <div className="design-empty-label design-admin-label">
              <ToolOutlined aria-hidden /> {tr('design.adminTools')}
            </div>
            <div className="design-home-grid">
              {designViews.includes('models') && (
              <Btn variant="ghost" className="design-home-tile"
                onClick={() => setScreen('scope')}>
                <AppstoreOutlined aria-hidden />
                <span>{tr('design.workspace')}</span>
                <small aria-busy={loading && workspaces.length === 0}>
                  {loading && workspaces.length === 0
                    ? tr('common.loading01fc')
                    : loadError ? '—'
                    : `${workspaces.length} ${tr('design.workspaceec4f')} ${apps.length} ${tr('design.application').toLowerCase()}`}
                </small>
              </Btn>
              )}
              {designViews.includes('org') && (
              <Btn variant="ghost" className="design-home-tile"
                onClick={() => setUtility('org')}>
                <ApartmentOutlined aria-hidden /><span>{tr('common.organization')}</span>
                <small>{tr('design.tileOrgSub')}</small>
              </Btn>
              )}
              {designViews.includes('identity') && (<>
              <Btn variant="ghost" className="design-home-tile"
                aria-label={tr('gov.title')}
                disabled={apps.length === 0}
                title={apps.length === 0
                  ? tr('design.noApplicationsYet') : tr('gov.title')}
                onClick={() => {
                  const first = apps[0];
                  if (!first) return;
                  void selectApp(first.key, first.workspaceKey)
                    .then(() => {
                      setGovernanceModel(null);
                      setGovernanceOpen(true);
                    });
                }}>
                <SafetyCertificateOutlined aria-hidden />
                <span>{tr('gov.title')}</span>
                <small>{apps.length > 0
                  ? apps[0].name : tr('design.noApplicationsYet')}</small>
              </Btn>
              <Btn variant="ghost" className="design-home-tile"
                onClick={() => setUtility('identity')}>
                <SafetyCertificateOutlined aria-hidden /><span>{tr('common.identity')}</span>
                <small>{tr('design.tileIdentitySub')}</small>
              </Btn>
              </>)}
              {designViews.includes('ledger') && (
              <Btn variant="ghost" className="design-home-tile"
                onClick={() => setUtility('ledger')}>
                <BookOutlined aria-hidden /><span>{tr('ledger.title')}</span>
                <small>{tr('ledger.tileSub')}</small>
              </Btn>
              )}
              {designViews.includes('logs') && (
              <Btn variant="ghost" className="design-home-tile"
                onClick={() => setUtility('logs')}>
                <UnorderedListOutlined aria-hidden /><span>{tr('common.logs')}</span>
                <small>{tr('design.tileLogsSub')}</small>
              </Btn>
              )}
              {designViews.includes('import') && (
              <Btn variant="ghost" className="design-home-tile"
                title={tr('common.createServiceFromOpenAPI')}
                onClick={() => setUtility('import')}>
                {/* Import OpenAPI là đưa file/nội dung lên hệ thống:
                    mũi tên hướng lên (upload), đoán được không cần nhãn. */}
                <CanonicalIcon action="upload" /><span>{tr('design.importOpenAPI')}</span>
                <small>{tr('design.tileImportSub')}</small>
              </Btn>
              )}
              <Btn variant="ghost" className="design-home-tile"
                onClick={() => setQuickOpen(true)}>
                <SearchOutlined aria-hidden /><span>{tr('design.quickSearch')}</span>
                <small>{tr('common.ctrlK')}</small>
              </Btn>
            </div>
            <div className="design-empty-section">
              <div className="design-empty-label">
                <ClockCircleOutlined aria-hidden /> {tr('design.recent')}
              </div>
              <div className="design-recent-models">
                {homeRecentEntries.map((entry) => (
                  <Btn variant="ghost" key={recentId(entry)}
                    data-row="design.recent" title={entry.label}
                    onClick={() => void openRecent(entry)}>
                    <span className="design-recent-icon" aria-hidden>
                      {entry.kind === 'model' && entry.model
                        ? TYPE_ICON[entry.model.type] ?? <AppstoreOutlined />
                        : entry.kind === 'app' ? <LayoutOutlined /> : <AppstoreOutlined />}
                    </span>
                    <span className="design-recent-main">
                      <strong title={entry.label}>{entry.label}</strong>
                      <span title={recentSubLabel(entry)}>
                        {recentSubLabel(entry)}</span>
                    </span>
                    <RightOutlined aria-hidden />
                  </Btn>
                ))}
                {homeRecentEntries.length === 0 && (
                  <div className="design-recent-empty" role="status">
                    <ClockCircleOutlined aria-hidden className="editor-empty-icon" />
                    <p className="muted">{loading || !homeRecentLoaded
                      ? tr('common.loading01fc') : tr('common.noItemsYet')}</p>
                    {/* Không CTA ở đây: tạo workspace chỉ ở bước 1
                        khi tenant rỗng (nút đầu trang khi đã có dữ
                        liệu) — một hành động một lối vào. */}
                  </div>
                )}
              </div>
            {(workspaces.length > 0 || apps.length > 0) && (
              <div className="design-home-lower">
                <section className="design-home-panel"
                  aria-label={tr('design.workspace')}>
                  <div className="design-empty-label">
                    <AppstoreOutlined aria-hidden /> {tr('design.workspace')}
                    <span className="muted">{workspaces.length}</span>
                  </div>
                  <div className="design-recent-models design-home-list">
                    {workspaces.slice(0, 8).map((w) => (
                      <Btn variant="ghost" key={w.key} data-row="design.workspace"
                        title={w.name}
                        onClick={() => void selectWorkspace(w.key)}>
                        <span className="design-recent-icon" aria-hidden>
                          <AppstoreOutlined /></span>
                        <span className="design-recent-main">
                          <strong title={w.name}>{w.name}</strong>
                          <span>{apps.filter(
                            (a) => a.workspaceKey === w.key).length}
                            {' '}{tr('design.application').toLowerCase()}</span>
                        </span>
                        <RightOutlined aria-hidden />
                      </Btn>
                    ))}
                  </div>
                </section>
              </div>
            )}
            {!loading && !canDesign && !loadError && workspaces.length === 0 && apps.length === 0 && (
              <div className="design-recent-empty" role="status">
                <p className="muted">{tr('design.noDesignPermission')}</p>
              </div>
            )}
            {!loading && canDesign && workspaces.length === 0 && apps.length === 0 && (
              <section className="design-home-start"
                aria-label={tr('common.start')}>
                <div className="design-empty-label">
                  <RocketOutlined aria-hidden /> {tr('common.start')}
                </div>
                <ol className="design-home-steps">
                  <li>
                    <span className="design-home-step-num" aria-hidden>1</span>
                    <span className="design-recent-main">
                      <strong>{tr('design.create', [tr('design.workspace')])}</strong>
                    </span>
                    <Btn variant="primary"
                      onClick={() => {
                        setScreen('scope');
                        setCreatingScope('workspace');
                        setScopeKey(''); setScopeName('');
                      }}>
                      <PlusOutlined aria-hidden /> {tr('design.workspace')}
                    </Btn>
                  </li>
                  <li aria-disabled="true">
                    <span className="design-home-step-num" aria-hidden>2</span>
                    <span className="design-recent-main">
                      <strong>{tr('design.create', [tr('design.application')])}</strong>
                    </span>
                  </li>
                  <li aria-disabled="true">
                    <span className="design-home-step-num" aria-hidden>3</span>
                    <span className="design-recent-main">
                      <strong>{tr('design.create', [tr('design.model')])}</strong>
                      <span>{tr('design.missingWorkspaceAppKey')}</span>
                    </span>
                  </li>
                </ol>
              </section>
            )}
            </div>
          </section>
          );
        })()}

        {screen === 'scope' && (
          <section className="design-scope" data-region="design.scope"
            aria-label={tr('design.workspacesAndApplications')}>
            <div className="design-scope-head">
              <h2>{tr('design.workspace')}</h2>
              {canDesignWrite && (
              <Btn variant="secondary"
                onClick={() => { setCreatingScope('workspace'); setScopeKey(''); setScopeName(''); }}>
                <PlusOutlined aria-hidden /> {tr('design.workspace')}
              </Btn>
              )}
            </div>
            <div className="design-home-grid">
              {workspaces.map((w) => (
                <Btn variant="ghost" key={w.key}
                  className={`design-home-tile${w.key === workspaceKey ? ' active' : ''}`}
                  aria-pressed={w.key === workspaceKey}
                  onClick={() => void selectWorkspace(w.key)}>
                  <AppstoreOutlined aria-hidden />
                  <span>{w.name}</span>
                  <small>{loading && apps.length === 0
                    ? tr('common.loading01fc')
                    : `${apps.filter((a) => a.workspaceKey === w.key).length} ${tr('design.application').toLowerCase()}`}</small>
                </Btn>
              ))}
            </div>
            <div className="design-scope-head">
              <h2>{tr('design.application')}</h2>
              {canDesignWrite && (
              <Btn variant="primary" disabled={!workspaceKey}
                onClick={() => { setCreatingScope('app'); setScopeKey(''); setScopeName(''); }}>
                <PlusOutlined aria-hidden /> {tr('design.application')}
              </Btn>
              )}
            </div>
            <div className="design-home-grid">
              {visibleApps.map((a) => (
                <Btn variant="ghost" key={a.key} className="design-home-tile"
                  onClick={() => void selectApp(a.key)}>
                  <LayoutOutlined aria-hidden />
                  <span>{a.name}</span>
                  <small>{appModelCounts?.workspaceKey === workspaceKey
                    ? (appModelCounts.counts[a.key] ?? 0)
                    : models.filter((m) => m.appKey === a.key).length} {tr('design.model').toLowerCase()}</small>
                </Btn>
              ))}
              {visibleApps.length === 0 && (
                <p className="muted">{tr('design.noApplicationsYet')}</p>
              )}
            </div>
            {creatingScope === 'app' && canDesignWrite && (
              <div className="field design-template-row" role="radiogroup"
                aria-label={tr('design.startTemplate')}>
                <span className="muted">{tr('design.startTemplate')}</span>
                {([['blank','design.templateBlank'],['loan','design.templateLoan'],
                  ['crm','design.templateCrm'],['ticket','design.templateTicket'],
                  ['invoice','design.templateInvoice']] as const)
                  .map(([tpl,labelKey]) => (
                  <Btn key={tpl} variant="ghost" size="sm" role="radio"
                    aria-checked={appTemplate === tpl}
                    className={`design-template-chip${appTemplate === tpl ? ' active' : ''}`}
                    onClick={() => {
                      setAppTemplate(tpl);
                      if (tpl !== 'blank' && !scopeName) {
                        setScopeName(tr(labelKey));
                        if (!scopeKey) setScopeKey(tpl + 'App');
                      }
                    }}>{tr(labelKey)}</Btn>
                ))}
              </div>
            )}
            {creatingScope && canDesignWrite && (
              <div className="field design-scope-create">
                <TextField aria-label={creatingScope === 'workspace'
                  ? tr('design.newWorkspaceKey') : tr('design.newApplicationKey')}
                  placeholder={tr('design.vdScopeKey')} value={scopeKey} autoFocus
                  onChange={(e) => setScopeKey(e.target.value)} />
                <TextField aria-label={creatingScope === 'workspace'
                  ? tr('design.newWorkspaceName') : tr('design.newApplicationName')}
                  placeholder={tr('design.vdScopeName')} value={scopeName}
                  onChange={(e) => setScopeName(e.target.value)}
                  onKeyDown={(e) => { if (e.key === 'Enter') void createScope(); }} />
                <Btn variant="primary"
                  disabled={scopeBusy || !scopeKey.trim()}
                  onClick={() => void createScope()}>{tr('common.create')}</Btn>
                <DsIconBtn label={tr('design.cancelCreation')}
                  icon={<CloseOutlined aria-hidden />} dataIcon="close"
                  onClick={() => setCreatingScope(null)} />
              </div>
            )}
          </section>
        )}

        {screen === 'app' && (
          <div className="design-app-screen">
          <section className="card design-models" data-region="design.models">
            <div className="design-models-head">
              <strong>{tr('design.models')}</strong>
              {!creating && canDesignWrite && (
                <Btn variant="primary" className="design-add-model"
                  onClick={() => { setKeyTouched(false); setKeyEdited(false); setCreating(true); }}>
                  <PlusOutlined aria-hidden /> {tr('design.model')}
                </Btn>
              )}
            </div>
            {creating && canDesignWrite && (
              <div style={{ marginTop: 8 }}
                onKeyDown={(e) => {
                  if (e.key === 'Escape') {
                    e.stopPropagation();
                    setCreating(false);
                  }
                }}>
                <TextField id="new-model-name" label={tr('common.name60f6')}
                  required value={newName} autoFocus
                  onChange={(e) => {
                    setNewName(e.target.value);
                    if (!keyEdited) {
                      setNewKey(modelKeyFromName(e.target.value));
                    }
                  }} />
                <TextField id="new-model-key" label={tr('common.key')}
                  required value={newKey}
                  error={keyTouched
                    && !/^[A-Za-z][\w.-]*$/.test(newKey.trim())
                    ? tr('design.keyInvalid') : undefined}
                  placeholder={tr('design.keyVdCreditCheckForm')}
                  onBlur={() => setKeyTouched(true)}
                  onChange={(e) => {
                    setKeyEdited(true);
                    setNewKey(e.target.value);
                  }} />
                <div className="field">
                  <div role="radiogroup" aria-label={tr('design.modelType')}>
                    {CREATE_TYPE_GROUPS.map((group) => (
                      <div key={group.labelKey} className="create-type-group">
                        <p className="create-type-group-label">
                          {tr(group.labelKey as never)}</p>
                        <div className="create-type-grid">
                          {group.types.filter((type) => slaAllowed || type !== 'sla').map((type) => {
                            const label = TYPE_LABEL.get(type) ?? type;
                            return (
                              <Btn variant="ghost" key={type} role="radio"
                                aria-checked={newType === type}
                                aria-label={tr('design.create', [label])}
                                className={`create-type-tile${newType === type ? ' active' : ''}`}
                                onClick={() => setNewType(type)}>
                                <span className="create-type-icon" aria-hidden>
                                  {TYPE_ICON[type] ?? <AppstoreOutlined />}
                                </span>
                                <span>{label}</span>
                              </Btn>
                            );
                          })}
                        </div>
                      </div>
                    ))}
                  </div>
                </div>
                <div className="row">
                  <Btn variant="primary"
                    disabled={!newName.trim() || !newKey.trim()
                      || !workspaceKey || !appKey}
                    onClick={() => void createModel()}>
                    {tr('common.create')}
                  </Btn>
                  <DsIconBtn label={tr('common.cancel')}
                    icon={<CloseOutlined aria-hidden />} dataIcon="close"
                    onClick={() => setCreating(false)} />
                </div>
              </div>
            )}
            
            {(canDesignWrite || canPublish || canGovernance) && (
            <div className="field design-package-actions"
              role="group" aria-label={tr('design.appPackageVersion')}>
              <span className="design-package-label">
                {tr('design.appPackageVersion')}
              </span>
              <Btn variant="secondary" size="sm"
                title={tr('design.deployAppPackage')}
                disabled={!appKey || packageBusy}
                onClick={() => void runPackageAction('deploy')}>
                <RocketOutlined aria-hidden />
                {tr('design.packageDeployShort')}</Btn>
              <Btn variant="secondary" size="sm"
                title={tr('design.rollbackAppPackage')}
                disabled={!appKey || packageBusy
                  || (packageInfo !== null
                    && packageInfo.currentVersion == null)}
                onClick={() => void runPackageAction('rollback')}>
                <RollbackOutlined aria-hidden />
                {tr('design.packageRollbackShort')}</Btn>
              <Btn variant="secondary" size="sm"
                title={tr('design.exportAppPackage')}
                disabled={!appKey || packageBusy}
                onClick={() => void exportPackageZip()}>
                <DownloadOutlined aria-hidden />
                {tr('design.packageExportShort')}</Btn>
              <Btn variant="secondary" size="sm"
                title={tr('design.importAppPackage')}
                disabled={packageBusy}
                onClick={() => importFileRef.current?.click()}>
                <UploadOutlined aria-hidden />
                {tr('design.packageImportShort')}</Btn>
              <input ref={importFileRef} type="file" accept=".zip"
                aria-label={tr('design.importAppPackage')}
                style={{ display: 'none' }}
                onChange={(e) => {
                  const file = e.target.files?.[0];
                  e.target.value = '';
                  if (file) void importPackageZip(file);
                }} />
              <Btn variant="secondary" size="sm"
                title={tr('design.undeployAppPackage')}
                disabled={!appKey || packageBusy
                  || packageInfo?.status !== 'DEPLOYED'}
                onClick={() => void undeployPackage()}>
                <StopOutlined aria-hidden />
                {tr('design.packageUndeployShort')}</Btn>
              {canGovernance && (
              <Btn variant="secondary" size="sm"
                title={tr('gov.title')} aria-label={tr('gov.title')}
                disabled={!appKey}
                onClick={() => {
                  setGovernanceModel(null);
                  setGovernanceOpen(true);
                }}>
                <SafetyCertificateOutlined aria-hidden />
                {tr('design.packageGovernanceShort')}</Btn>
              )}
              {canDesignWrite && (
              <Btn variant="secondary" size="sm"
                title={tr('common.workspaceApp')}
                disabled={!appKey}
                onClick={() => setWorkspaceAppOpen(true)}>
                <LayoutOutlined aria-hidden />
                {tr('design.packageWorkspaceAppShort')}</Btn>
              )}
              <span className="muted" role="status">
                {packageInfo == null
                  ? tr('common.loading01fc')
                  : packageInfo.status === 'UNDEPLOYED'
                    ? `${tr('design.packageUndeployedStatus')} v${packageInfo.currentVersion}`
                    : packageInfo.currentVersion != null
                      ? `v${packageInfo.currentVersion}`
                      : tr('design.notDeployed')}
              </span>
              <Hint text={tr('design.deployAllAppModelsAsOnePackage')} />
            </div>
            )}
            <TextField id="design-search" type="search"
              className="design-model-search"
              aria-label={tr('design.searchModels')} value={query}
              placeholder={tr('design.searchModels9c81')}
              onChange={(e) => setQuery(e.target.value)} />
            <SelectField id="design-type-filter"
              className="design-model-typefilter"
              aria-label={tr('design.modelType')} title={tr('design.modelType')}
              value={typeFilter}
              onChange={(e) => setTypeFilter(e.target.value)}>
                <option value="all">{tr('design.allTypes')}</option>
              {MODEL_TYPES
                .filter(({ type }) => slaAllowed || type !== 'sla')
                .map(({ type, label }) => (
                <option key={type} value={type}>
                  {label} ({models.filter((m) => m.type === type).length})
                </option>
              ))}
            </SelectField>

            <span className="muted" role="status" aria-live="polite"
              data-testid="design-model-count">
              {visibleModels.length}/{models.length}
            </span>
            {visibleModels.length === 0 && models.length > 0 ? (
              <div className="work-empty-state" role="status">
                <p className="muted">
                  {query.trim()
                    ? tr('work.noResultsFor', [query.trim()])
                    : tr('design.noModels')}
                </p>
                <Btn variant="secondary" size="sm"
                  onClick={() => { setQuery(''); setTypeFilter('all'); }}>
                  {tr('work.clearSearch')}
                </Btn>
              </div>
            ) : (
              <ModelExplorer models={visibleModels} user={identity.user}
                typeIcon={(model) => TYPE_ICON[model.type]
                  ?? <AppstoreOutlined />}
                onOpen={openModel}
                onHistory={(model) => {
                  setGovernanceModel(model);
                  setGovernanceOpen(true);
                }}
                onToggleStar={(model) => {
                  void designApi.starModel(
                    identity, model, !model.starred)
                    .then((updated) => setModels((list) => list.map(
                      (m) => (m.type === updated.type
                        && m.key === updated.key ? updated : m))))
                    .catch((e) => toastError(describe(e)));
                }}
                onToggleLock={(model) => {
                  void designApi.lockModel(
                    identity, model, !model.lockedBy)
                    .then((updated) => setModels((list) => list.map(
                      (m) => (m.type === updated.type
                        && m.key === updated.key ? updated : m))))
                    .catch((e) => toastError(describe(e)));
                }} />
            )}
          </section>
          </div>
        )}

        {screen === 'editor' && linkNotFound && (
          <section className="card empty-state design-empty-state"
            role="status" aria-label={tr('design.modelLinkNotFound')}>
            <p className="muted">{tr('design.modelLinkNotFound')}</p>
            <Btn variant="primary" size="sm"
              onClick={() => {
                setLinkNotFound(null);
                setScreen('app');
                window.history.replaceState(null, '',
                  window.location.pathname + window.location.search);
              }}>
              {tr('design.backToModels')}
            </Btn>
          </section>
        )}
        {screen === 'editor' && !linkNotFound && openTabs.length > 0 && (
          <div className="design-editor-chrome" data-region="design.editorChrome">
          <div className="design-model-tabs">
            <span className="design-breadcrumb-inline"
              aria-label={tr('design.breadcrumb')}>
              <DsIconBtn label={tr('common.home')} size="sm"
                icon={<HomeOutlined aria-hidden />} dataIcon="home"
                onClick={() => setScreen('home')} />
              <span aria-hidden className="design-crumb-sep">/</span>
              <Btn variant="ghost" className="design-crumb-seg"
                title={workspaceLabel(workspaces.find(
                  (w) => w.key === workspaceKey)?.name ?? workspaceKey)}
                onClick={() => setScreen('scope')}>
                <span className="design-crumb-label">
                  {workspaceLabel(workspaces.find(
                    (w) => w.key === workspaceKey)?.name ?? workspaceKey)}
                </span>
              </Btn>
              <span aria-hidden className="design-crumb-sep">/</span>
              <Btn variant="ghost" className="design-crumb-seg"
                title={apps.find((a) => a.key === appKey)?.name ?? appKey}
                onClick={() => setScreen('app')}>
                <span className="design-crumb-label">
                  {apps.find((a) => a.key === appKey)?.name ?? appKey}
                </span>
              </Btn>
            </span>
            <span className="design-model-tablist" role="group"
              aria-label={tr('design.openModels')}>
            {openTabs.map((model) => (
              <span key={tabId(model)}
                className={`design-model-tab${selected && tabId(selected) === tabId(model) ? ' active' : ''}`}>
                <Btn variant="ghost" title={model.name}
                  aria-label={model.name}
                  aria-current={Boolean(selected && tabId(selected) === tabId(model)) || undefined}
                  onClick={() => openModel(model)}>
                  <span aria-hidden>{TYPE_ICON[model.type] ?? <AppstoreOutlined />}</span>
                  <span className="design-model-tab-name">{model.name}</span>
                  <span aria-hidden className={`status-dot ${dirtyTabs[tabId(model)] ? 'dirty' : 'clean'}`}
                    title={dirtyTabs[tabId(model)] ? tr('design.notDeployed') : tr('common.saved')} />
                </Btn>
                <DsIconBtn label={tr('design.closeTab', [model.name])}
                  size="sm" icon={<CloseOutlined aria-hidden />}
                  dataIcon="close" onClick={() => closeTab(model)} />
              </span>
            ))}
            </span>
            {selected && (
              <EditorShellHeader key={tabId(selected)} identity={identity}
                model={selected} models={models}
                appName={apps.find((a) => a.key === appKey)?.name ?? appKey}
                onOpen={openModel} />
            )}
            {canDesignWrite && (
            <DsIconBtn
              label={`${tr('design.saveAllDirty', [registeredDirty.length])}${unregisteredDirty.length ? tr('design.unsupportedTabs', [unregisteredDirty.length]) : ''}`}
              icon={<SaveOutlined aria-hidden />} dataIcon="save"
              disabled={savingAll || registeredDirty.length === 0}
              onClick={() => void onSaveAll()} />
            )}
            {canGovernance && (
            <DsIconBtn label={tr('gov.diff')} disabled={!selected}
              icon={<HistoryOutlined aria-hidden />}
              dataIcon="domain:history"
              onClick={() => {
                setGovernanceModel(selected);
                setGovernanceOpen(true);
              }} />
            )}
            <DsIconBtn label={tr('design.quickSearchCtrlK')}
              icon={<SearchOutlined aria-hidden />} dataIcon="search"
              onClick={() => setQuickOpen(true)} />
          </div>
          </div>
        )}
        {/* Editor giữ mounted (ẩn ngoài màn hình editor) để không mất bản sửa dở. */}
        <div hidden={screen !== 'editor' || Boolean(linkNotFound)}>
          <div className="design-editor">
            {openTabs.length > 0 ? openTabs.map((model) => (
              <div key={`${tabId(model)}/${identity.tenant}`}
                hidden={!selected || tabId(selected) !== tabId(model)}>
                <ModelEditor identity={identity} model={model} models={models}
                  active={Boolean(selected && tabId(selected) === tabId(model))}
                  onOpenModel={openModel}
                  onCreateDataSource={() => setUtility('records')}
                  onDirtyChange={(dirty) => setDirtyTabs((current) => (
                    current[tabId(model)] === dirty ? current
                      : { ...current, [tabId(model)]: dirty }))} />
              </div>
            )) : (
              <section className="card empty-state design-empty-state"
                aria-label={tr('design.selectAModel')}>
                <div className="design-empty-panel">
                  <div className="design-empty-head">
                    <span className="design-empty-mark" aria-hidden>
                      <AppstoreOutlined />
                    </span>
                    <span className="design-empty-title">
                      <strong>{apps.find((a) => a.key === appKey)?.name ?? tr('design.selectAModel')}</strong>
                      <span>{loading && models.length === 0
                        ? tr('common.loading01fc')
                        : `${models.length} model`}</span>
                    </span>
                    <Btn variant="ghost" className="design-empty-search"
                      aria-label={tr('design.searchModelsCtrlK')} title={tr('design.searchModelsCtrlK')}
                      onClick={() => setQuickOpen(true)}>
                      <SearchOutlined aria-hidden /><kbd>{tr('common.ctrlK')}</kbd>
                    </Btn>
                  </div>

                  <div className="design-empty-section">
                    <div className="design-empty-label">
                      <PlusOutlined aria-hidden /> {tr('design.createNew')}
                    </div>
                    <div className="design-quick-create">
                      {QUICK_CREATE.map(({ type, label }) => (
                        <Btn variant="ghost" key={type}
                          aria-label={tr('design.create', [TYPE_LABEL.get(type) ?? label])}
                          disabled={!workspaceKey || !appKey}
                          onClick={() => startCreate(type)}>
                          <span aria-hidden>{TYPE_ICON[type]}</span>
                          <span>{label}</span>
                        </Btn>
                      ))}
                    </div>
                  </div>

                  {recentModels.length > 0 && (
                    <div className="design-empty-section">
                      <div className="design-empty-label">
                        <ClockCircleOutlined aria-hidden /> {tr('design.recent')}
                      </div>
                      <div className="design-recent-models">
                        {recentModels.map((model) => (
                          <Btn variant="ghost" key={`${model.type}/${model.key}`}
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
                          </Btn>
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
          designViews={designViews} canDesignWrite={canDesignWrite}
          canDocuments={canDocuments}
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
  'user', 'businessApi', 'test',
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
              ? tr('design.noDefinitionOnTheServerNoVersions')
                + tr('design.saveInTheEditorToCreateNew')
              : tr('design.couldNotLoadVersionList', [describe(e)]));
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
    [tr('common.type'), TYPE_LABEL.get(model.type) ?? model.type],
    ...(version != null ? [[tr('design.versionDefinition'), `v${version}`] as [string, string]] : []),
    [tr('editorDepth.updated'), model.updatedAt],
    ...(model.refKey !== model.key
      ? [['Ref key', model.refKey] as [string, string]] : []),
  ];
  return (
    <span className="editor-shell-inline">
      <span className="editor-shell-header">
        <span className="editor-shell-icon" aria-hidden
          title={TYPE_LABEL.get(model.type) ?? model.type}>
          {TYPE_ICON[model.type] ?? <AppstoreOutlined />}
        </span>
        {/* Model name lives on its tab only; repeating it here made
            tab + header + breadcrumb say the same thing (ui-8). */}
        <span className="muted editor-shell-type">
          {TYPE_LABEL.get(model.type) ?? model.type}</span>
        {/* Nhãn ngắn cạnh icon: đoán được không cần hover (§8.2),
            nhóm cùng ngữ cảnh model ở cuối hàng header. */}
        <span className="editor-shell-actions">
          <Btn variant="ghost" className="editor-shell-action"
            aria-label={tr('design.whereUsedTrongApp')}
            title={tr('design.whereUsedTrongApp')}
            aria-pressed={whereUsed !== null}
            disabled={panelBusy !== null}
            onClick={() => void loadWhereUsed()}>
            <LinkOutlined aria-hidden /> <span className="editor-shell-action-label">{tr('design.whereUsedShort')}</span>
          </Btn>
          <Btn variant="ghost" className="editor-shell-action"
            aria-label={tr('common.versions')}
            title={tr('common.versions')}
            aria-pressed={versions !== null}
            disabled={panelBusy !== null}
            onClick={() => void loadVersions()}>
            <HistoryOutlined aria-hidden /> <span className="editor-shell-action-label">{tr('common.versions')}</span>
          </Btn>
          <Btn variant="ghost" className="editor-shell-action"
            aria-label={tr('design.modelDetails')}
            title={tr('design.modelDetails')}
            aria-pressed={detailsOpen}
            onClick={() => setDetailsOpen((open) => !open)}>
            <InfoCircleOutlined aria-hidden /> <span className="editor-shell-action-label">{tr('design.detailsShort')}</span>
          </Btn>
        </span>
      </span>
      {detailsOpen && (
        <section className="card editor-shell-details" aria-label={tr('design.modelDetails')}>
          <div className="props-grid">
            {rows.map(([label, value]) => (
              <div key={label}>
                <label>{label}</label>
                <div><code>{value}</code></div>
              </div>
            ))}
          </div>
          {model.description && <p className="muted">{model.description}</p>}
          <div className="model-hierarchy" aria-label={tr('design.modelHierarchy')}>
            <div className="model-hierarchy-head">{tr('design.hierarchy')}</div>
            <div className="model-hierarchy-app">{appName}</div>
            {MODEL_TYPES.filter(({ type }) => models.some((m) => m.type === type))
              .map(({ type, label }) => (
                <div key={type} className="model-hierarchy-group">
                  <span className="model-hierarchy-type">{label}</span>
                  {models.filter((m) => m.type === type).map((m) => (
                    <Btn variant="ghost" key={`${m.type}/${m.key}`}
                      className={`model-hierarchy-item${m.type === model.type && m.key === model.key ? ' current' : ''}`}
                      onClick={() => onOpen(m)}>
                      <span aria-hidden>{TYPE_ICON[m.type] ?? <AppstoreOutlined />}</span>
                      {m.name}
                    </Btn>
                  ))}
                </div>
              ))}
          </div>
          <div className="model-refs">
            {panelBusy && <EditorLoading label={tr('design.scanning')} />}
            {whereUsed && (
              <div aria-label={tr('common.whereUsed')}>
                {whereUsed.hits.length === 0 && (
                  <p className="muted">{tr('design.noModelsReferenceIt')}</p>)}
                {whereUsed.hits.map((hit) => (
                  <Btn variant="ghost" key={`${hit.model.type}/${hit.model.key}`}
                    className="model-hierarchy-item"
                    title={hit.refs.join(', ')}
                    onClick={() => onOpen(hit.model)}>
                    <span aria-hidden>{TYPE_ICON[hit.model.type]
                      ?? <AppstoreOutlined />}</span>
                    {hit.model.name}
                    <span className="muted"> {hit.model.type} · {hit.refs.length}</span>
                  </Btn>
                ))}
                {whereUsed.errors.length > 0 && (
                  <p className="muted" title={whereUsed.errors.join(', ')}>
                    {tr('design.couldNotScan')} {whereUsed.errors.join(', ')}
                  </p>)}
              </div>
            )}
            {versions && versions.length === 0 && (
              <p className="muted">{tr('design.noVersionsYet')}</p>)}
            {versions && versions.length > 0 && (
              <table aria-label={tr('common.versions')}>
                <thead><tr><th>v</th><th>{tr('design.author')}</th><th>{tr('common.time')}</th></tr></thead>
                <tbody>
                  {versions.map((row) => (
                    <tr key={row.version}>
                      <td>v{row.version}</td>
                      <td>{row.author}</td>
                      <td>{row.time === '—' ? '—'
                        : formatDateTime(row.time)}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            )}
          </div>
        </section>
      )}
    </span>
  );
}

function ModelEditor({ identity, model, onDirtyChange, models, onOpenModel, active, onCreateDataSource }: {
  identity: Identity; model: DesignModel;
  onDirtyChange?: (dirty: boolean) => void;
  models?: DesignModel[];
  onOpenModel?: (model: DesignModel) => void;
  onCreateDataSource?: () => void;
  /** Tab đang hiển thị; editor tab ẩn không được deploy/save (ui-1). */
  active?: boolean;
}) {
  switch (model.type) {
    case 'form':
      return (
        <Suspense fallback={<EditorLoading centered />}>
          <FormSpikePanel identity={identity} initialMode="builder" formKey={model.refKey} onDirtyChange={onDirtyChange} saveTabId={`${model.type}/${model.key}`} />
        </Suspense>
      );
    case 'page':
      return (
        <Suspense fallback={<EditorLoading centered />}>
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
    case 'user':
      return (
        <UserModelEditor identity={identity}
          modelKey={model.refKey} modelName={model.name}
          saveTabId={`${model.type}/${model.key}`}
          onDirtyChange={onDirtyChange} />
      );
    case 'businessApi':
      return (
        <BusinessApiModelEditor identity={identity}
          modelKey={model.refKey} modelName={model.name}
          saveTabId={`${model.type}/${model.key}`}
          onDirtyChange={onDirtyChange} />
      );
    case 'test':
      return (
        <TestModelEditor identity={identity}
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
        <EngineModelWithContract identity={identity}
          modelType="bpmn" modelKey={model.refKey}>
          <Suspense fallback={<EditorLoading centered />}>
            <BpmnEditor key={`${model.type}/${model.key}/${model.refKey}`}
              identity={identity} model={model} active={active}
              onDirtyChange={onDirtyChange} />
          </Suspense>
        </EngineModelWithContract>
      );
    case 'dmn':
      return (
        <EngineModelWithContract identity={identity}
          modelType="dmn" modelKey={model.refKey}>
          <Suspense fallback={<EditorLoading centered />}>
            <DmnEditor identity={identity} model={model} onDirtyChange={onDirtyChange} />
          </Suspense>
        </EngineModelWithContract>
      );
    case 'cmmn':
      return (
        <EngineModelWithContract identity={identity}
          modelType="cmmn" modelKey={model.refKey}>
          <Suspense fallback={<EditorLoading centered />}>
            <CmmnEditor identity={identity} model={model} onDirtyChange={onDirtyChange}
            onOpenForm={(formKey) => {
              const formModel = models?.find((m) => m.type === 'form'
                && (m.refKey === formKey || m.key === formKey));
              if (formModel) onOpenModel?.(formModel);
            }} />
          </Suspense>
        </EngineModelWithContract>
      );
    case 'report':
      return (
        <Suspense fallback={<EditorLoading centered />}>
          <ReportModelEditor identity={identity} model={model}
            saveTabId={model.type + "/" + model.key}
            onCreateDataSource={onCreateDataSource}
            onDirtyChange={onDirtyChange} />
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

  const [notFound, setNotFound] = useState(false);
  const load = useCallback(async () => {
    setError(null);
    try {
      setDefinition(await api.getDefinition(identity, model.refKey));
      setNotFound(false);
    } catch (e) {
      setDefinition(null);
      // Chua co definition la trang thai trong binh thuong cua model
      // moi, khong phai loi: hien CTA tao thay banner do + key tho.
      if (e instanceof ApiError && e.status === 404) {
        setNotFound(true);
      } else {
        setNotFound(false);
        setError(describe(e));
      }
    }
  }, [identity, model.refKey]);

  useEffect(() => { void load(); }, [load]);

  const save = async (next: ServiceDefinition) => {
    setSaving(true);
    setError(null);
    try {
      const deployed = await api.deployDefinition(identity, next);
      setDefinition(deployed);
      setNotFound(false);
      setMode('view');
      onDirtyChange?.(false);
      toastSuccess(tr('design.savedV', [deployed.key, deployed.version]));
    } catch (e) {
      setError(describe(e));
      throw e;
    } finally {
      setSaving(false);
    }
  };

  const remove = async () => {
    if (!definition) return;
    if (!window.confirm(tr('design.deleteAllVersionsOfInTenant', [definition.key, identity.tenant]))) return;
    try {
      await api.deleteDefinition(identity, definition.key);
      setDefinition(null);
      toastSuccess(tr('design.deletedTheModelRemains', [definition.key]));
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
      {mode === 'edit' && (definition || notFound) ? (
        <DefinitionEditor
          initial={definition ?? {
            ...newDefinition(identity.tenant),
            key: model.refKey, name: model.name,
          }}
          saving={saving}
          saveTabId={`${model.type}/${model.key}`} saveLabel={model.name}
          onDirtyChange={onDirtyChange}
          onSave={save}
          onCancel={() => { setMode('view'); onDirtyChange?.(false); }} />
      ) : mode === 'test' && definition ? (
        <>
          <div className="row" style={{ marginBottom: 12 }}>
            <DsIconBtn label={tr('common.back')}
              icon={<ArrowLeftOutlined aria-hidden />}
              dataIcon="chevronLeft"
              onClick={() => setMode('view')} />
          </div>
          <TestPanel identity={identity} definition={definition} initialOperation={testOperation} />
        </>
      ) : definition ? (
        <DefinitionDetail definition={definition}
          onEdit={() => setMode('edit')}
          onDelete={() => void remove()}
          onTest={(operationKey) => { setTestOperation(operationKey); setMode('test'); }} />
      ) : (
        <section className="card empty-state design-service-empty"
          role="status">
          <ApiOutlined aria-hidden />
          <p className="muted">{tr('design.noDefinitionYet')}</p>
          <div className="row">
            <Btn variant="primary" size="sm"
              onClick={() => setMode('edit')}>
              <PlusOutlined aria-hidden />
              {tr('design.createDefinition')}
            </Btn>
            <Btn variant="secondary" size="sm"
              onClick={() => void load()}>
              <CanonicalIcon action="refresh" />
              {tr('common.refresh')}
            </Btn>
          </div>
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
      <Hint text={tr('design.noVisualEditorYetViewSeedMetadata')} />
      {error && (
        <InlineError error={error}
          onRetry={() => { setError(null); setLoadTick((t) => t + 1); }}
          onDismiss={() => setError(null)} />
      )}
      {content ? <pre>{content}</pre>
        : !error && <p className="muted">{tr('design.noContentYet')}</p>}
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
  templateLinks?: { formKey: string; reportKey: string },
): Promise<string | null> {
  try {
    if (type === 'form') {
      await workApi.deployFormDefinition(identity, {
        key,
        name: { vi: name, en: name },
        expressionSemanticsVersion: 2,
        components: [
          { id: 'heading', type: 'heading', variable: 'heading',
            label: { vi: name, en: name } },
          { id: 'customerName', type: 'text', variable: 'customerName',
            label: { vi: 'Tên khách hàng', en: 'Customer name' },
            required: true },
          { id: 'amount', type: 'number', variable: 'amount',
            label: { vi: 'Số tiền', en: 'Amount' } },
          { id: 'note', type: 'text', variable: 'note',
            label: { vi: 'Ghi chú', en: 'Note' } },
        ],
        outcomes: [{ value: 'submit', label: { vi: 'Gửi', en: 'Submit' }, primary: true }],
      } as never);
    } else if (type === 'page') {
      await workApi.deployPageDefinition(identity, {
        key,
        name: { vi: name, en: name },
        expressionSemanticsVersion: 2,
        // R107: template Page chứa filter + action mở Form/xuất Report
        // (menu chính là Page; Form/Report không seed ngang menu).
        // modelType page để không bị convert legacy datatable.
        ...(templateLinks
          ? { modelType: 'page', outcomes: [] }
          : {
            datasource: { type: 'slaDefinitions', url: `/api/pages/${key}/data` },
            filterField: 'keyword',
            columns: [
              { name: 'key', label: tr('common.key'), sortable: true },
              { name: 'name', label: { vi: 'Tên', en: 'Name' }, sortable: true },
            ],
          }),
        ...(templateLinks ? {
          components: [
            { id: 'heading', type: 'heading', variable: 'heading',
              label: { vi: name, en: name } },
            { id: 'recordId', type: 'text', variable: 'recordId',
              label: { vi: 'Mã hồ sơ', en: 'Record id' } },
            { id: 'branch', type: 'text', variable: 'branch',
              label: { vi: 'Chi nhánh', en: 'Branch' } },
            { id: 'status', type: 'text', variable: 'status',
              label: { vi: 'Trạng thái', en: 'Status' } },
            { id: 'openFormBtn', type: 'button',
              label: { vi: 'Mở biểu mẫu', en: 'Open form' },
              actions: [{ kind: 'openForm',
                formKey: templateLinks.formKey, presentation: 'modal',
                parameters: { recordId: '{{recordId}}',
                  branch: '{{branch}}', status: '{{status}}' } }] },
            { id: 'exportPdfBtn', type: 'button',
              label: { vi: 'Xuất báo cáo PDF', en: 'Export PDF report' },
              actions: [{ kind: 'exportReport',
                reportKey: templateLinks.reportKey, exportFormat: 'PDF',
                parameters: { recordId: '{{recordId}}',
                  branch: '{{branch}}', status: '{{status}}' } }] },
            { id: 'exportXlsxBtn', type: 'button',
              label: { vi: 'Xuất Excel', en: 'Export Excel' },
              actions: [{ kind: 'exportReport',
                reportKey: templateLinks.reportKey, exportFormat: 'XLSX',
                parameters: { branch: '{{branch}}',
                  status: '{{status}}' } }] },
          ],
        } : {}),
      } as never);
    } else if (type === 'report') {
      const mm = (value: number) => ({ value, unit: 'mm' });
      const definition = {
        schemaVersion: 1, layout: { version: 2, mode: 'FLOW' },
        key, name, locale: 'vi-VN',
        page: { size: 'A4', orientation: 'PORTRAIT',
          margins: { top: mm(12), right: mm(12), bottom: mm(12), left: mm(12) } },
        parameters: [],
        dataset: { sourceType: 'RECORD_TYPE', sourceKey: 'loanApplicationRecord',
          maxRows: 10000, sort: [],
          fields: [
            { key: 'branch', label: 'Chi nhánh', type: 'STRING', sortable: true },
            { key: 'amount', label: 'Số tiền', type: 'NUMBER', sortable: true },
          ] },
        groups: [], variables: [],
        bands: [
          { key: 'title', type: 'TITLE', height: mm(14), elements: [
            { key: 'titleText', type: 'TEXT', text: name,
              x: mm(0), y: mm(0), width: mm(170), height: mm(10) }] },
          { key: 'detail', type: 'DETAIL', height: mm(40), elements: [
            { key: 'tbl', type: 'TABLE', x: mm(0), y: mm(0),
              width: mm(186), height: mm(38),
              table: { repeatHeader: true,
                style: { borderPreset: 'GRID', zebra: true,
                  headerBackgroundColor: '#0f766e', headerColor: '#ffffff' },
                columns: [
                  { key: 'branch', label: 'Chi nhánh', width: mm(90),
                    field: 'branch' },
                  { key: 'amount', label: 'Số tiền', width: mm(80),
                    field: 'amount', format: '#,##0', align: 'RIGHT' },
                ] } }] },
          { key: 'pageFooter', type: 'PAGE_FOOTER', height: mm(8), elements: [
            { key: 'footText', type: 'TEXT', text: 'Trang',
              x: mm(0), y: mm(1), width: mm(60), height: mm(6) },
            { key: 'pageNo', type: 'PAGE_NUMBER',
              x: mm(150), y: mm(1), width: mm(25), height: mm(6) }] },
        ],
      };
      const model = await designApi.getModel(identity, key, 'report');
      await designApi.saveModelContent(
        identity, model, JSON.stringify(definition), model.version);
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
      || type === 'decisionService' || type === 'user'
      || type === 'businessApi' || type === 'test') {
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
        const content = cmmnModel.emptyCmmnGraph();
        await modelingApi.saveDefinition(identity, {
          type, key, name, content,
          xml: await cmmnXml.cmmnGraphToXml(content, key, name, identity.tenant),
        });
      } else {
        // Model mới: graph khởi đầu Bắt đầu → Kết thúc, không
        // graph mẫu khoản vay (ui-4).
        const content = bpmnModel.starterBpmnGraph();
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
    return tr('design.noRootDefinitionYetOpenTheEditor', [describe(e)]);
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
  onOpenModel, onOpenWorkspace, onOpenApp, onOpenSection, onOpenDocument,
  designViews, canDesignWrite, canDocuments }: {
  identity: Identity;
  designViews: DesignView[];
  canDesignWrite: boolean;
  canDocuments: boolean;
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
    Promise.allSettled([designApi.listModels(identity),
      modelingApi.listDefinitions(identity)])
      .then(([registry, definitions]) => {
        if (cancelled) return;
        const base = registry.status === 'fulfilled' && registry.value.length
          ? registry.value : models;
        if (definitions.status !== 'fulfilled') { setAllModels(base); return; }
        // Definition lưu qua modeling API trước khi có đăng ký registry
        // vẫn phải tìm/mở được từ Ctrl+K.
        const known = new Set(base.map((m) => `${m.type}/${m.key}`));
        const orphans = definitions.value
          .filter((d) => !known.has(`${d.type}/${d.key}`))
          .map((d) => ({
            key: d.key, name: d.name || d.key, type: d.type,
            workspaceKey: 'default', appKey: 'loanApp', refKey: d.key,
            version: d.version, updatedAt: d.updatedAt ?? '',
          } as DesignModel));
        setAllModels([...base, ...orphans]);
      });
    return () => { cancelled = true; };
  }, [identity]);
  // DOC-10: document theo tên file, debounce, từ 2 ký tự.
  useEffect(() => {
    if (!canDocuments) { setDocuments([]); return undefined; }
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
  }, [identity, query, canDocuments]);
  const needle = query.trim().toLowerCase()
    .normalize('NFD').replace(/[\u0300-\u036f]/g, '');
  const match = (text: string) => !needle || text.toLowerCase()
    .normalize('NFD').replace(/[\u0300-\u036f]/g, '').includes(needle);
  type Item = { kind: string; label: string; hint: string; run: () => void };
  const sections: { view: UtilityView | 'home'; label: string }[] = [
    { view: 'home', get label() { return tr('common.home'); } },
    { view: 'org', get label() { return tr('common.organization'); } },
    { view: 'identity', get label() { return tr('common.identity'); } },
    { view: 'ledger', get label() { return tr('ledger.title'); } },
    { view: 'logs', get label() { return tr('common.logs'); } },
    { view: 'import', get label() { return tr('design.importOpenAPI'); } },
    { view: 'schedule', get label() { return tr('schedule.title'); } },
  ];
  const canModels = designViews.includes('models');
  const items: Item[] = [
    ...sections
      .filter((sec) => sec.view === 'home'
        ? canModels : designViews.includes(sec.view))
      .filter((sec) => match(sec.label)).map((sec) => ({
      kind: tr('design.section'), label: sec.label, hint: tr('common.design'),
      run: () => onOpenSection(sec.view),
    })),
    ...(canModels ? workspaces : [])
      .filter((w) => match(`${w.name} ${w.key}`)).map((w) => ({
      kind: tr('design.workspace'), label: w.name, hint: '',
      run: () => onOpenWorkspace(w.key),
    })),
    ...(canModels ? apps : [])
      .filter((a) => match(`${a.name} ${a.key}`)).map((a) => ({
      kind: tr('design.application'), label: a.name,
      hint: workspaces.find((w) => w.key === a.workspaceKey)?.name ?? '',
      run: () => onOpenApp(a),
    })),
    ...(canModels ? allModels : [])
      .filter((m) => match(`${m.name} ${m.key} ${m.type}`)).map((m) => ({
      kind: tr('design.model'), label: m.name,
      hint: TYPE_LABEL.get(m.type) ?? '',
      run: () => onOpenModel(m),
    })),
    ...(canDocuments ? documents : []).map((doc) => ({
      kind: tr('common.documents'), label: doc.name,
      hint: [scopeLabel(doc.scopeType), doc.definitionName,
        formatDocDate(doc.lastModified)].filter(Boolean).join(' · '),
      run: () => onOpenDocument(doc),
    })),
    ...((canDesignWrite
      && (activeType === 'form' || activeType === 'page'))
      ? paletteFor(activeType)
      .filter((item) => match(`${resolveLabel(item.label, 'vi')} ${item.type}`))
      .map((item) => ({
        kind: tr('common.component'),
        label: resolveLabel(item.label, 'vi'), hint: '',
        run: () => {
          window.dispatchEvent(new CustomEvent('orchestrate:add-component',
            { detail: item.type }));
          onClose();
        },
      })) : []),
    ...(canDesignWrite && activeType === 'form'
      ? PROPERTY_ITEMS.filter(match).map((label) => ({
      kind: tr('design.quickProperty'), label,
      hint: label === 'Outcomes' || label === 'Form Settings'
        ? tr('design.quickSettings') : tr('design.quickProperty'),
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
      <div className="quick-search" role="dialog" aria-label={tr('design.quickSearch99cc')}
        onClick={(event) => event.stopPropagation()}>
        <TextField autoFocus type="search"
          aria-label={tr('design.quickSearch99cc')} value={query}
          placeholder={tr('design.workspaceApplicationModelDocument')}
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
          {items.length === 0 && (
            <div className="quick-search-empty" role="status">
              <p className="muted">
                {query.trim()
                  ? tr('work.noResultsFor', [query.trim()])
                  : tr('design.notFound')}
              </p>
              <p className="muted">{tr('design.quickSearchEmptyHint')}</p>
              {query.trim() && (
                <Btn variant="secondary" size="sm"
                  onClick={() => { setQuery(''); setIndex(0); }}>
                  {tr('work.clearSearch')}
                </Btn>
              )}
            </div>
          )}
          {items.map((item, i) => (
            <Btn variant="ghost" key={`${item.kind}/${item.label}/${item.hint}/${i}`}
              className={`quick-search-item${i === index ? ' active' : ''}`}
              title={`${item.label} — ${item.hint}`}
              onMouseEnter={() => setIndex(i)}
              onClick={item.run}>
              <span className="badge">{item.kind}</span>
              <span>{item.label}</span>
              <span className="muted">{item.hint}</span>
            </Btn>
          ))}
        </div>
      </div>
    </div>
  );
}
