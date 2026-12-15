import { lazy, Suspense, useCallback, useEffect, useState } from 'react';
import { api } from './api/client';
import { ApiError, Identity, ServiceDefinition } from './api/types';
import { DataDictionaryPanel } from './components/DataDictionaryPanel';
import { DataObjectsPanel } from './components/DataObjectsPanel';
import { DefinitionDetail } from './components/DefinitionDetail';
import { DefinitionEditor, newDefinition } from './components/DefinitionEditor';
import { DefinitionList } from './components/DefinitionList';
import { IdentityBar } from './components/IdentityBar';
import { LogsPanel } from './components/LogsPanel';
import { MasterDataPanel } from './components/MasterDataPanel';
import { OpenApiImport } from './components/OpenApiImport';
import { SlaPanel } from './components/SlaPanel';
const FormSpikePanel = lazy(() =>
  import('./components/FormSpikePanel').then((m) => ({ default: m.FormSpikePanel })),
);
const EventRegistryPanel = lazy(() =>
  import('./components/eventregistry/EventRegistryPanel').then((m) => ({
    default: m.EventRegistryPanel,
  })),
);
const WorkPanel = lazy(() =>
  import('./components/WorkPanel').then((m) => ({ default: m.WorkPanel })),
);
import { TestPanel } from './components/TestPanel';

type Tab = 'definitions' | 'dictionary' | 'dataObjects' | 'masterData' | 'sla' | 'events' | 'work' | 'formSpike' | 'logs' | 'import';
type Mode = 'view' | 'edit' | 'test';

const IDENTITY_STORAGE_KEY = 'service-registry-identity';

function loadIdentity(): Identity {
  try {
    const raw = localStorage.getItem(IDENTITY_STORAGE_KEY);
    if (raw) return { tenant: 'default', user: 'olivia', groups: 'access-forms,access-slas,access-events,access-channels,approvers', ...JSON.parse(raw) };
  } catch {
    // fall through to defaults
  }
  // Mặc định khớp identity seed backend (olivia thuộc access-forms + approvers)
  // để inbox mine/claim thấy task candidateGroups=approvers ngay.
  return { tenant: 'default', user: 'olivia', groups: 'access-forms,access-slas,access-events,access-channels,approvers' };
}

export default function App() {
  const [identity, setIdentity] = useState<Identity>(loadIdentity);
  const [tab, setTab] = useState<Tab>('definitions');
  const [mode, setMode] = useState<Mode>('view');
  const [definitions, setDefinitions] = useState<ServiceDefinition[]>([]);
  const [selected, setSelected] = useState<ServiceDefinition | null>(null);
  const [editing, setEditing] = useState<ServiceDefinition | null>(null);
  const [testOperation, setTestOperation] = useState('');
  const [loading, setLoading] = useState(false);
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);

  useEffect(() => {
    localStorage.setItem(IDENTITY_STORAGE_KEY, JSON.stringify(identity));
  }, [identity]);

  const describe = (e: unknown) =>
    e instanceof ApiError ? `${e.errorCode}: ${e.message}` : String(e);

  const refresh = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const list = await api.listDefinitions(identity);
      setDefinitions(list);
      setSelected((current) =>
        current ? list.find((d) => d.key === current.key) ?? list[0] ?? null : list[0] ?? null,
      );
    } catch (e) {
      setError(describe(e));
    } finally {
      setLoading(false);
    }
  }, [identity]);

  useEffect(() => {
    const timer = setTimeout(() => void refresh(), 300);
    return () => clearTimeout(timer);
  }, [refresh]);

  const save = async (definition: ServiceDefinition) => {
    setSaving(true);
    setError(null);
    try {
      const deployed = await api.deployDefinition(identity, definition);
      setNotice(`Đã deploy ${deployed.key} version ${deployed.version}.`);
      setMode('view');
      setEditing(null);
      await refresh();
      setSelected(deployed);
    } catch (e) {
      setError(describe(e));
    } finally {
      setSaving(false);
    }
  };

  const remove = async () => {
    if (!selected) return;
    if (!window.confirm(`Xóa mọi version của ${selected.key} trong tenant ${identity.tenant}?`)) return;
    setError(null);
    try {
      await api.deleteDefinition(identity, selected.key);
      setNotice(`Đã xóa ${selected.key}.`);
      setSelected(null);
      await refresh();
    } catch (e) {
      setError(describe(e));
    }
  };

  return (
    <div className="app">
      <header className="topbar">
        <div className="brand">
          <h1>Service Registry</h1>
          <p>Service Registry, Data Dictionary, Data Object và Master Data trên Flowable Open Source</p>
        </div>
        <IdentityBar identity={identity} onChange={setIdentity} />
      </header>

      <nav className="tabs">
        <button className={`tab${tab === 'definitions' ? ' active' : ''}`} onClick={() => setTab('definitions')}>
          Definitions
        </button>
        <button className={`tab${tab === 'dictionary' ? ' active' : ''}`} onClick={() => setTab('dictionary')}>
          Data Dictionary
        </button>
        <button className={`tab${tab === 'dataObjects' ? ' active' : ''}`} onClick={() => setTab('dataObjects')}>
          Data Objects
        </button>
        <button className={`tab${tab === 'masterData' ? ' active' : ''}`} onClick={() => setTab('masterData')}>
          Master Data
        </button>
        <button className={`tab${tab === 'sla' ? ' active' : ''}`} onClick={() => setTab('sla')}>
          SLA
        </button>
        <button className={`tab${tab === 'events' ? ' active' : ''}`} onClick={() => setTab('events')}>
          Event &amp; Channel
        </button>
        <button className={`tab${tab === 'work' ? ' active' : ''}`} onClick={() => setTab('work')}>
          Work
        </button>
        <button className={`tab${tab === 'formSpike' ? ' active' : ''}`} onClick={() => setTab('formSpike')}>
          Form spike
        </button>
        <button className={`tab${tab === 'logs' ? ' active' : ''}`} onClick={() => setTab('logs')}>
          Logs &amp; metrics
        </button>
        <button className={`tab${tab === 'import' ? ' active' : ''}`} onClick={() => setTab('import')}>
          Import OpenAPI
        </button>
      </nav>

      {error && <div className="alert error">{error}</div>}
      {notice && <div className="alert success">{notice}</div>}

      {tab === 'dictionary' && <DataDictionaryPanel identity={identity} />}
      {tab === 'dataObjects' && <DataObjectsPanel identity={identity} />}
      {tab === 'masterData' && <MasterDataPanel identity={identity} />}
      {tab === 'sla' && <SlaPanel identity={identity} />}
      {tab === 'events' && (
        <Suspense fallback={<p className="muted">Loading event &amp; channel…</p>}>
          <EventRegistryPanel identity={identity} />
        </Suspense>
      )}
      {tab === 'work' && (
        <Suspense fallback={<p className="muted">Loading work…</p>}>
          <WorkPanel identity={identity} />
        </Suspense>
      )}
      {tab === 'formSpike' && (
        <Suspense fallback={<p className="muted">Loading form spike…</p>}>
          <FormSpikePanel identity={identity} />
        </Suspense>
      )}
      {tab === 'logs' && <LogsPanel identity={identity} />}
      {tab === 'import' && (
        <OpenApiImport
          identity={identity}
          onImported={(definition) => {
            setNotice(`Đã import và deploy ${definition.key} version ${definition.version}.`);
            setTab('definitions');
            void refresh().then(() => setSelected(definition));
          }}
        />
      )}
      {tab === 'definitions' && (
        <div className="layout">
          <DefinitionList
            definitions={definitions}
            selectedKey={selected?.key ?? null}
            loading={loading}
            onSelect={(definition) => {
              setSelected(definition);
              setMode('view');
              setNotice(null);
            }}
            onRefresh={() => void refresh()}
            onCreate={() => {
              setEditing(newDefinition(identity.tenant));
              setMode('edit');
            }}
          />
          <div>
            {mode === 'edit' && editing ? (
              <DefinitionEditor
                initial={editing}
                saving={saving}
                onSave={(definition) => void save(definition)}
                onCancel={() => setMode('view')}
              />
            ) : mode === 'test' && selected ? (
              <>
                <div className="row" style={{ marginBottom: 12 }}>
                  <button className="btn secondary" onClick={() => setMode('view')}>← Quay lại chi tiết</button>
                </div>
                <TestPanel identity={identity} definition={selected} initialOperation={testOperation} />
              </>
            ) : selected ? (
              <DefinitionDetail
                definition={selected}
                onEdit={() => {
                  setEditing(selected);
                  setMode('edit');
                }}
                onDelete={() => void remove()}
                onTest={(operationKey) => {
                  setTestOperation(operationKey);
                  setMode('test');
                }}
              />
            ) : (
              <section className="card">
                <h2>Chưa chọn definition</h2>
                <p className="muted">
                  Chọn một definition ở danh sách bên trái, tạo mới, hoặc import từ OpenAPI.
                  Nếu danh sách trống và có lỗi kết nối, hãy chạy backend Spring Boot ở cổng 8080 trước.
                </p>
              </section>
            )}
          </div>
        </div>
      )}
    </div>
  );
}
