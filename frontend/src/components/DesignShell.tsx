import { lazy, Suspense, useCallback, useEffect, useMemo, useState } from 'react';
import { api, slaApi } from '../api/client';
import {
  designApi, DesignApp, DesignModel, DesignWorkspace, MODEL_TYPES, ModelType,
} from '../api/design';
import { ApiError, Identity, ServiceDefinition } from '../api/types';
import { describeError, workApi } from '../formspike/api';
import { DataDictionaryPanel } from './DataDictionaryPanel';
import { DataObjectsPanel } from './DataObjectsPanel';
import { DefinitionDetail } from './DefinitionDetail';
import { DefinitionEditor, newDefinition } from './DefinitionEditor';
import { LogsPanel } from './LogsPanel';
import { MasterDataPanel } from './MasterDataPanel';
import { OpenApiImport } from './OpenApiImport';
import { SlaPanel } from './SlaPanel';
import { TestPanel } from './TestPanel';
import {
  ApiOutlined, AppstoreOutlined, BookOutlined, BranchesOutlined,
  DatabaseOutlined, FormOutlined, ImportOutlined, LayoutOutlined,
  NodeIndexOutlined, PlusOutlined, ProfileOutlined, ReloadOutlined,
  SafetyCertificateOutlined, ThunderboltOutlined, UnorderedListOutlined,
} from '@ant-design/icons';
import { BuilderPanelRail, Hint, IconBtn } from './ui';

const TYPE_ICON: Record<string, React.ReactNode> = {
  form: <FormOutlined />, page: <LayoutOutlined />, service: <ApiOutlined />,
  dataDictionary: <BookOutlined />, dataObject: <DatabaseOutlined />,
  masterData: <UnorderedListOutlined />, sla: <SafetyCertificateOutlined />,
  bpmn: <NodeIndexOutlined />, cmmn: <BranchesOutlined />,
  dmn: <ProfileOutlined />, channel: <ThunderboltOutlined />,
};

const FormSpikePanel = lazy(() =>
  import('./FormSpikePanel').then((m) => ({ default: m.FormSpikePanel })),
);

// Design shell v1: workspace/app selector + unified model list (filter by
// type, search) + unified properties panel; clicking a model opens its
// existing editor embedded in the shell. bpmn/cmmn/dmn/channel open a
// placeholder that shows the seed XML/JSON until visual editors land.
// Logs & OpenAPI import stay reachable as utility views inside Design.

type UtilityView = 'models' | 'logs' | 'import';

const TYPE_LABEL = new Map(MODEL_TYPES.map((t) => [t.type, t.label]));

function describe(e: unknown): string {
  return e instanceof ApiError ? `${e.errorCode}: ${e.message}` : describeError(e);
}

export function DesignShell({ identity }: { identity: Identity }) {
  const [workspaces, setWorkspaces] = useState<DesignWorkspace[]>([]);
  const [apps, setApps] = useState<DesignApp[]>([]);
  const [models, setModels] = useState<DesignModel[]>([]);
  const [workspaceKey, setWorkspaceKey] = useState('');
  const [appKey, setAppKey] = useState('');
  const [typeFilter, setTypeFilter] = useState<string>('all');
  const [query, setQuery] = useState('');
  const [selected, setSelected] = useState<DesignModel | null>(null);
  // Mở form/page editor thì thu cột model list để canvas thoáng.
  const [modelsCollapsed, setModelsCollapsed] = useState(false);
  const [utility, setUtility] = useState<UtilityView>('models');
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [creating, setCreating] = useState(false);
  const [newType, setNewType] = useState<ModelType>('form');
  const [newKey, setNewKey] = useState('');
  const [newName, setNewName] = useState('');

  const refresh = useCallback(async () => {
    setLoading(true);
    setError(null);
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
      setSelected((current) => {
        if (current) {
          const again = list.find((m) => m.key === current.key && m.type === current.type);
          if (again) return again;
        }
        return list.find((m) => m.type === 'form') ?? list[0] ?? null;
      });
    } catch (e) {
      setError(describe(e));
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

  const selectWorkspace = async (key: string) => {
    setWorkspaceKey(key);
    const firstApp = apps.find((a) => a.workspaceKey === key);
    setAppKey(firstApp?.key ?? '');
    await reloadModels(key, firstApp?.key ?? '');
  };

  const selectApp = async (key: string) => {
    setAppKey(key);
    await reloadModels(workspaceKey, key);
  };

  const reloadModels = async (wsKey: string, aKey: string) => {
    setError(null);
    try {
      const list = await designApi.listModels(identity, {
        workspaceKey: wsKey || undefined,
        appKey: aKey || undefined,
      });
      setModels(list);
      setSelected(list[0] ?? null);
    } catch (e) {
      setError(describe(e));
    }
  };

  const createModel = async () => {
    const key = newKey.trim();
    const name = newName.trim() || key;
    if (!key || !workspaceKey || !appKey) {
      setError('Cần chọn workspace/app và nhập key cho model mới.');
      return;
    }
    setError(null);
    setNotice(null);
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
      setSelected(created);
      if (newType === 'form' || newType === 'page') setModelsCollapsed(true);
      setCreating(false);
      setNotice(warning
        ? `Đã tạo model ${key} (${newType}) v${created.version}. Lưu ý: ${warning}`
        : `Đã tạo model ${key} (${newType}) v${created.version} và definition tối thiểu ở module gốc.`);
    } catch (e) {
      setError(describe(e));
    }
  };

  return (
    <div>
      <div className="row" style={{ justifyContent: 'space-between', marginBottom: 14 }}>
        <div className="tabs" style={{ marginBottom: 0 }}>
          <button type="button" className={`tab${utility === 'models' ? ' active' : ''}`}
            onClick={() => setUtility('models')}><AppstoreOutlined aria-hidden /> Models</button>
          <button type="button" className={`tab${utility === 'logs' ? ' active' : ''}`}
            onClick={() => setUtility('logs')}><UnorderedListOutlined aria-hidden /> Logs</button>
          <button type="button" className={`tab${utility === 'import' ? ' active' : ''}`}
            onClick={() => setUtility('import')}><ImportOutlined aria-hidden /> OpenAPI</button>
        </div>
        <IconBtn label="Tải lại" disabled={loading} onClick={() => void refresh()}>
          <ReloadOutlined spin={loading} />
        </IconBtn>
      </div>

      {error && <div className="alert error">{error}</div>}
      {notice && <div className="alert success">{notice}</div>}

      {utility === 'logs' && <LogsPanel identity={identity} />}
      {utility === 'import' && (
        <OpenApiImport
          identity={identity}
          onImported={(definition) => {
            setNotice(`Đã import và deploy service ${definition.key} version ${definition.version}. `
              + 'Tạo model type=service cùng key trong Models để đưa vào app.');
            setUtility('models');
          }}
        />
      )}

      {utility === 'models' && (
        <div className={`layout design-layout${modelsCollapsed ? ' models-collapsed' : ''}`}>
          {modelsCollapsed ? (
            <BuilderPanelRail label="Mở danh sách model"
              onExpand={() => setModelsCollapsed(false)} />
          ) : (
          <section className="card design-models">
            
            <div className="field">
              <label htmlFor="design-workspace">Workspace</label>
              <select id="design-workspace" value={workspaceKey}
                onChange={(e) => void selectWorkspace(e.target.value)}>
                {workspaces.length === 0 && <option value="">(chưa có workspace)</option>}
                {workspaces.map((w) => (
                  <option key={w.key} value={w.key}>{w.name} ({w.key})</option>
                ))}
              </select>
            </div>
            <div className="field">
              <label htmlFor="design-app">App</label>
              <select id="design-app" value={appKey}
                onChange={(e) => void selectApp(e.target.value)}>
                {visibleApps.length === 0 && <option value="">(chưa có app)</option>}
                {visibleApps.map((a) => (
                  <option key={a.key} value={a.key}>{a.name} ({a.key})</option>
                ))}
              </select>
            </div>
            <div className="field">
              <label htmlFor="design-search">Tìm model</label>
              <input id="design-search" value={query} placeholder="key hoặc tên…"
                onChange={(e) => setQuery(e.target.value)} />
            </div>
            <div className="field">
              <label htmlFor="design-type-filter">Loại model</label>
              <select id="design-type-filter" value={typeFilter}
                onChange={(e) => setTypeFilter(e.target.value)}>
                <option value="all">Tất cả ({models.length})</option>
                {MODEL_TYPES.map(({ type, label }) => (
                  <option key={type} value={type}>
                    {label} ({models.filter((m) => m.type === type).length})
                  </option>
                ))}
              </select>
            </div>

            <div>
              {visibleModels.length === 0 && (
                <p className="muted">{loading ? 'Đang tải…' : 'Không có model.'}</p>
              )}
              {visibleModels.map((model) => (
                <button key={`${model.type}/${model.key}`} type="button"
                  className={`def-item${selected?.key === model.key
                    && selected?.type === model.type ? ' selected' : ''}`}
                  onClick={() => {
                    setSelected(model);
                    if (model.type === 'form' || model.type === 'page') {
                      setModelsCollapsed(true);
                    }
                  }}>
                  <span className="def-icon" aria-hidden>{TYPE_ICON[model.type] ?? <AppstoreOutlined />}</span>
                  <span className="def-main">
                    <span className="key">{model.name}</span>
                    <span className="meta">
                      <span>{TYPE_LABEL.get(model.type) ?? model.type}</span>
                      <code>{model.key}</code><span>v{model.version}</span>
                    </span>
                  </span>
                </button>
              ))}
            </div>

            {!creating ? (
              <button type="button" className="btn" onClick={() => setCreating(true)}>
                <PlusOutlined aria-hidden /> Model
              </button>
            ) : (
              <div style={{ marginTop: 8 }}>
                <div className="field">
                  <label>Loại model</label>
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
                  <label htmlFor="new-model-key">Key</label>
                  <input id="new-model-key" value={newKey} placeholder="vd: creditCheckForm"
                    onChange={(e) => setNewKey(e.target.value)} />
                </div>
                <div className="field">
                  <label htmlFor="new-model-name">Tên</label>
                  <input id="new-model-name" value={newName} placeholder="Tên hiển thị"
                    onChange={(e) => setNewName(e.target.value)} />
                </div>
                <div className="row">
                  <button type="button" className="btn" onClick={() => void createModel()}>
                    Tạo model
                  </button>
                  <button type="button" className="btn secondary"
                    onClick={() => setCreating(false)}>Hủy</button>
                </div>
                <Hint text="Form/Page/Service/SLA tạo kèm definition tối thiểu ở module gốc; loại khác tạo metadata registry." />
              </div>
            )}
          </section>
          )}

          <div className="design-editor">
            {selected ? (
              <>
                <PropertiesPanel model={selected} />
                <ModelEditor key={`${selected.type}/${selected.key}/${identity.tenant}`}
                  identity={identity} model={selected} />
              </>
            ) : (
              <section className="card empty-state">
                <AppstoreOutlined aria-hidden /><span>Chọn model</span>
              </section>
            )}
          </div>
        </div>
      )}
    </div>
  );
}

/** Unified properties panel shown for every model type. */
function PropertiesPanel({ model }: { model: DesignModel }) {
  const rows: [string, string][] = [
    ['Key', model.key],
    ['Name', model.name],
    ['Type', `${TYPE_LABEL.get(model.type) ?? model.type} (${model.type})`],
    ['Version', String(model.version)],
    ['Updated', model.updatedAt],
    ['Workspace', model.workspaceKey],
    ['App', model.appKey],
    ['Ref key', model.refKey],
    ['Tenant', model.tenantId],
  ];
  return (
    <details className="card" style={{ marginBottom: 12 }}>
      <summary style={{ cursor: 'pointer', fontWeight: 700 }}>{model.name}
        <span className="badge" style={{ marginLeft: 8 }}>v{model.version}</span>
      </summary>
      <div className="props-grid">
        {rows.map(([label, value]) => (
          <div key={label}>
            <label>{label}</label>
            <div><code>{value}</code></div>
          </div>
        ))}
      </div>
      {model.description && <p className="muted">{model.description}</p>}
    </details>
  );
}

function ModelEditor({ identity, model }: { identity: Identity; model: DesignModel }) {
  switch (model.type) {
    case 'form':
      return (
        <Suspense fallback={<p className="muted">Loading form editor…</p>}>
          <FormSpikePanel identity={identity} initialMode="builder" formKey={model.refKey} />
        </Suspense>
      );
    case 'page':
      return (
        <Suspense fallback={<p className="muted">Loading page editor…</p>}>
          <FormSpikePanel identity={identity} initialMode="page" pageKey={model.refKey} />
        </Suspense>
      );
    case 'service':
      return <ServiceModelEditor identity={identity} model={model} />;
    case 'dataDictionary':
      return <DataDictionaryPanel identity={identity} />;
    case 'dataObject':
      return <DataObjectsPanel identity={identity} />;
    case 'masterData':
      return <MasterDataPanel identity={identity} />;
    case 'sla':
      return <SlaPanel identity={identity} />;
    default:
      return <PlaceholderEditor identity={identity} model={model} />;
  }
}

/** Service Registry editor embedded for one service model. */
function ServiceModelEditor({ identity, model }: { identity: Identity; model: DesignModel }) {
  const [definition, setDefinition] = useState<ServiceDefinition | null>(null);
  const [mode, setMode] = useState<'view' | 'edit' | 'test'>('view');
  const [testOperation, setTestOperation] = useState('');
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);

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
      setNotice(`Đã deploy ${deployed.key} version ${deployed.version}.`);
    } catch (e) {
      setError(describe(e));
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
      setNotice(`Đã xóa definition ${definition.key} (model trong registry vẫn còn).`);
    } catch (e) {
      setError(describe(e));
    }
  };

  return (
    <div>
      {error && <div className="alert error">{error}</div>}
      {notice && <div className="alert success">{notice}</div>}
      {mode === 'edit' && definition ? (
        <DefinitionEditor initial={definition} saving={saving}
          onSave={(next) => void save(next)} onCancel={() => setMode('view')} />
      ) : mode === 'test' && definition ? (
        <>
          <div className="row" style={{ marginBottom: 12 }}>
            <button type="button" className="btn secondary" onClick={() => setMode('view')}>
              ←
            </button>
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

/** Placeholder for model types without a visual editor yet (bpmn/cmmn/dmn/channel). */
function PlaceholderEditor({ identity, model }: { identity: Identity; model: DesignModel }) {
  const [content, setContent] = useState<string | null>(model.content ?? null);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    let cancelled = false;
    designApi.getModel(identity, model.key, model.type)
      .then((full) => { if (!cancelled) setContent(full.content ?? null); })
      .catch((e: unknown) => { if (!cancelled) setError(describe(e)); });
    return () => { cancelled = true; };
  }, [identity, model.key, model.type]);

  return (
    <section className="card">
      <h2>{TYPE_LABEL.get(model.type) ?? model.type}
        <Hint text="Chưa có visual editor; chỉ xem metadata/nội dung seed. Runtime chạy definition đã deploy." />
      </h2>
      {error && <div className="alert error">{error}</div>}
      {content && <pre>{content}</pre>}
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
    return `chưa tạo được definition tối thiểu ở module gốc (${describe(e)}). `
      + 'Mở editor của model để tạo thủ công (kiểm tra groups ở identity bar nếu thiếu quyền).';
  }
}
