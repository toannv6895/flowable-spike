import { useCallback, useEffect, useRef, useState } from 'react';
import { dataObjectApi } from '../api/client';
import {
  ApiError,
  DataObjectDefinition,
  DataObjectInstance,
  Identity,
  InstancePage,
} from '../api/types';
import { CloseOutlined, DeleteOutlined, EditOutlined, LeftOutlined, ReloadOutlined, RightOutlined, SearchOutlined } from '@ant-design/icons';
import { IconBtn, InlineError, useToastNotice } from './ui';
import { useSaveAllRegistration } from './saveAll';

const PAGE_SIZE = 10;

export function DataObjectsPanel({ identity, saveTabId, saveLabel, onDirtyChange }: {
  identity: Identity;
  saveTabId?: string;
  saveLabel?: string;
  onDirtyChange?: (dirty: boolean) => void;
}) {
  const [definitions, setDefinitions] = useState<DataObjectDefinition[]>([]);
  const [selected, setSelected] = useState<DataObjectDefinition | null>(null);
  const [page, setPage] = useState<InstancePage | null>(null);
  const [query, setQuery] = useState('');
  const [pageIndex, setPageIndex] = useState(0);
  const [editing, setEditing] = useState<DataObjectInstance | null>(null);
  const [editor, setEditor] = useState('{\n  "id": "C-100",\n  "name": "Acme Ltd"\n}');
  const [lookupId, setLookupId] = useState('');
  const [lookupResult, setLookupResult] = useState<string | null>(null);
  const [definitionEditor, setDefinitionEditor] = useState('');
  const [definitionBaseline, setDefinitionBaseline] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  useToastNotice(notice, null);
  const [loading, setLoading] = useState(false);

  const describe = (e: unknown) => (e instanceof ApiError ? `${e.errorCode}: ${e.message}` : String(e));

  const loadDefinitions = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const list = await dataObjectApi.listDefinitions(identity);
      setDefinitions(list);
      setSelected((current) => list.find((d) => d.key === current?.key) ?? list[0] ?? null);
    } catch (e) {
      setError(describe(e));
    } finally {
      setLoading(false);
    }
  }, [identity]);

  const loadInstances = useCallback(async () => {
    if (!selected) return;
    setError(null);
    try {
      setPage(await dataObjectApi.searchInstances(identity, selected.key, query, pageIndex, PAGE_SIZE));
    } catch (e) {
      setError(describe(e));
    }
  }, [identity, selected, query, pageIndex]);

  useEffect(() => { void loadDefinitions(); }, [loadDefinitions]);
  useEffect(() => { void loadInstances(); }, [loadInstances]);
  useEffect(() => {
    if (selected) {
      const text = JSON.stringify({ ...selected, version: 0 }, null, 2);
      setDefinitionEditor(text);
      setDefinitionBaseline(text);
    }
  }, [selected]);

  const saveInstance = async () => {
    if (!selected) return;
    setError(null);
    try {
      const data = JSON.parse(editor);
      if (editing?.id != null) {
        await dataObjectApi.updateInstance(identity, selected.key, editing.id, data);
        setNotice(`Đã lưu #${editing.id}.`);
      } else {
        const created = await dataObjectApi.createInstance(identity, selected.key, data);
        setNotice(`Đã tạo ${created.externalId ?? created.id}.`);
      }
      setEditing(null);
      await loadInstances();
    } catch (e) {
      setError(e instanceof SyntaxError ? 'JSON không hợp lệ: ' + e.message : describe(e));
    }
  };

  const removeInstance = async (instance: DataObjectInstance) => {
    if (!selected || instance.id == null) return;
    if (!window.confirm(`Xóa instance ${instance.externalId ?? instance.id}?`)) return;
    setError(null);
    try {
      await dataObjectApi.deleteInstance(identity, selected.key, instance.id);
      setNotice('Đã xóa.');
      await loadInstances();
    } catch (e) {
      setError(describe(e));
    }
  };

  const lookup = async () => {
    if (!selected) return;
    setError(null);
    try {
      const found = await dataObjectApi.lookup(identity, selected.key, lookupId);
      setLookupResult(JSON.stringify(found.data, null, 2));
    } catch (e) {
      setLookupResult(null);
      setError(describe(e));
    }
  };

  const dirty = definitionEditor !== definitionBaseline;
  useEffect(() => { onDirtyChange?.(dirty); }, [dirty, onDirtyChange]);
  const definitionEditorRef = useRef(definitionEditor);
  definitionEditorRef.current = definitionEditor;
  const deployCore = async () => {
    const text = definitionEditorRef.current;
    const deployed = await dataObjectApi.deployDefinition(
      identity, JSON.parse(text));
    setNotice(`Đã deploy ${deployed.key} v${deployed.version}.`);
    setDefinitionBaseline(text);
    await loadDefinitions();
    setSelected(deployed);
  };
  useSaveAllRegistration(
    saveTabId, saveLabel ?? 'Data Object', dirty, deployCore);
  const deployDefinition = async () => {
    setError(null);
    try {
      await deployCore();
    } catch (e) {
      setError(e instanceof SyntaxError ? 'JSON không hợp lệ: ' + e.message : describe(e));
    }
  };

  return (
    <div className="layout">
      <section className="card">
        <div className="row" style={{ justifyContent: 'space-between' }}>
          <h2>Data objects</h2>
          <IconBtn label="Tải lại" onClick={() => void loadDefinitions()} disabled={loading}>
            <ReloadOutlined spin={loading} />
          </IconBtn>
        </div>
        {definitions.length === 0 && <p className="muted">Chưa có data object.</p>}
        {definitions.map((definition) => (
          <button
            key={definition.key}
            className={`def-item${definition.key === selected?.key ? ' selected' : ''}`}
            onClick={() => { setSelected(definition); setPageIndex(0); setEditing(null); }}
          >
            <span className="key">{definition.key}</span>{' '}
            <span className="badge">{definition.storageType}</span>{' '}
            <span className="badge">v{definition.version}</span>
            <span className="meta">
              <span>{definition.name ?? '—'}</span>
              {definition.dictionaryKey && <span>{definition.dictionaryKey}/{definition.typeName}</span>}
              {definition.serviceKey && <span title="Service">{definition.serviceKey}</span>}
            </span>
          </button>
        ))}
        <h3>Editor JSON</h3>
        <textarea rows={14} aria-label="Definition JSON" value={definitionEditor} onChange={(e) => setDefinitionEditor(e.target.value)} />
        <div className="row" style={{ marginTop: 12 }}>
          <button className="btn" onClick={() => void deployDefinition()}>Deploy</button>
        </div>
      </section>

      <div>
        {error && (
          <InlineError error={error} onRetry={() => void loadDefinitions()}
            onDismiss={() => setError(null)} />
        )}
        <section className="card">
          <h2>Instances{selected ? ` · ${selected.key}` : ''}</h2>
          <div className="row">
            <div style={{ flex: 1 }}>
              <input placeholder="Tìm…" aria-label="Tìm instance" value={query}
                onChange={(e) => { setQuery(e.target.value); setPageIndex(0); }} />
            </div>
            <IconBtn label="Tìm" onClick={() => void loadInstances()}><SearchOutlined /></IconBtn>
          </div>
          {page && page.items.length === 0 && <p className="muted" style={{ marginTop: 12 }}>Chưa có instance.</p>}
          {page && page.items.length > 0 && (
            <table style={{ marginTop: 12 }}>
              <thead><tr><th>ID</th><th>Ext ID</th><th>Data</th><th>v</th><th /></tr></thead>
              <tbody>
                {page.items.map((instance, index) => (
                  <tr key={instance.id ?? index}>
                    <td>{instance.id ?? '—'}</td>
                    <td>{instance.externalId ?? '—'}</td>
                    <td><code>{JSON.stringify(instance.data)}</code></td>
                    <td>v{instance.version}</td>
                    <td>
                      <div className="row">
                        <IconBtn label="Sửa" onClick={() => {
                          setEditing(instance);
                          setEditor(JSON.stringify(instance.data, null, 2));
                        }}><EditOutlined /></IconBtn>
                        <IconBtn label="Xóa" danger onClick={() => void removeInstance(instance)}><DeleteOutlined /></IconBtn>
                      </div>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
          {page && (
            <div className="row" style={{ marginTop: 12 }}>
              <span className="muted">{page.total} · trang {page.page + 1}</span>
              <span style={{ flex: 1 }} />
              <IconBtn label="Trang trước" disabled={pageIndex === 0}
                onClick={() => setPageIndex(pageIndex - 1)}><LeftOutlined /></IconBtn>
              <IconBtn label="Trang sau"
                disabled={(pageIndex + 1) * PAGE_SIZE >= page.total}
                onClick={() => setPageIndex(pageIndex + 1)}><RightOutlined /></IconBtn>
            </div>
          )}
        </section>

        <section className="card" style={{ marginTop: 18 }}>
          <h2>{editing ? `Sửa #${editing.id}` : 'Tạo instance'}</h2>
          <textarea rows={8} aria-label="Instance JSON" value={editor} onChange={(e) => setEditor(e.target.value)} />
          <div className="row" style={{ marginTop: 12 }}>
            <button className="btn" onClick={() => void saveInstance()} disabled={!selected}>
              {editing ? 'Lưu' : 'Tạo'}
            </button>
            {editing && <IconBtn label="Hủy sửa" onClick={() => setEditing(null)}><CloseOutlined /></IconBtn>}
          </div>
          <h3>Lookup</h3>
          <div className="row">
            <div style={{ flex: 1 }}>
              <input placeholder="Ext ID" aria-label="External ID" value={lookupId} onChange={(e) => setLookupId(e.target.value)} />
            </div>
            <button className="btn secondary" onClick={() => void lookup()} disabled={!selected || !lookupId}>
              Lookup
            </button>
          </div>
          {lookupResult && <pre style={{ marginTop: 12 }}>{lookupResult}</pre>}
        </section>
      </div>
    </div>
  );
}
