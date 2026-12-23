import { t as tr } from '../i18n';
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
import { Btn, TextAreaField, TextField } from '../ui';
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
        setNotice(tr('dataObject.saved', [editing.id]));
      } else {
        const created = await dataObjectApi.createInstance(identity, selected.key, data);
        setNotice(tr('dataObject.created', [created.externalId ?? created.id]));
      }
      setEditing(null);
      await loadInstances();
    } catch (e) {
      setError(e instanceof SyntaxError ? tr('common.invalidJSON') + e.message : describe(e));
    }
  };

  const removeInstance = async (instance: DataObjectInstance) => {
    if (!selected || instance.id == null) return;
    if (!window.confirm(tr('dataObject.deleteInstance', [instance.externalId ?? instance.id]))) return;
    setError(null);
    try {
      await dataObjectApi.deleteInstance(identity, selected.key, instance.id);
      setNotice(tr('dataObject.deleted'));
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
    setNotice(tr('common.deployedVcfec', [deployed.key, deployed.version]));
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
      setError(e instanceof SyntaxError ? tr('common.invalidJSON') + e.message : describe(e));
    }
  };

  return (
    <div data-region="data-objects.panel" className="layout">
      <section className="card">
        <div className="row" style={{ justifyContent: 'space-between' }}>
          <h2>{tr('dataObject.dataObjects')}</h2>
          <IconBtn label={tr('common.refresh')} onClick={() => void loadDefinitions()} disabled={loading}>
            <ReloadOutlined spin={loading} />
          </IconBtn>
        </div>
        {definitions.length === 0 && <p className="muted">{tr('dataObject.noDataObjectsYet')}</p>}
        {definitions.map((definition) => (
          <Btn variant="ghost"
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
              {definition.serviceKey && <span title={tr('common.service')}>{definition.serviceKey}</span>}
            </span>
          </Btn>
        ))}
        <h3>{tr('common.editorJSON')}</h3>
        <TextAreaField mono rows={14} aria-label={tr('dataObject.definitionJSON')} value={definitionEditor} onChange={(e) => setDefinitionEditor(e.target.value)} />
        <div className="row" style={{ marginTop: 12 }}>
          <Btn variant="primary" onClick={() => void deployDefinition()}>{tr('common.deploy')}</Btn>
        </div>
      </section>

      <div>
        {error && (
          <InlineError error={error} onRetry={() => void loadDefinitions()}
            onDismiss={() => setError(null)} />
        )}
        <section className="card">
          <h2>{tr('common.instances')}{selected ? ` · ${selected.key}` : ''}</h2>
          <div className="row">
            <div style={{ flex: 1 }}>
              <TextField placeholder={tr('common.search7bed')} aria-label={tr('dataObject.searchInstances')} value={query}
                onChange={(e) => { setQuery(e.target.value); setPageIndex(0); }} />
            </div>
            <IconBtn label={tr('common.search')} onClick={() => void loadInstances()}><SearchOutlined /></IconBtn>
          </div>
          {page && page.items.length === 0 && <p className="muted" style={{ marginTop: 12 }}>{tr('common.noInstancesYet')}</p>}
          {page && page.items.length > 0 && (
            <table style={{ marginTop: 12 }}>
              <thead><tr><th>ID</th><th>{tr('dataObject.extID')}</th><th>{tr('dataObject.data')}</th><th>v</th><th /></tr></thead>
              <tbody>
                {page.items.map((instance, index) => (
                  <tr key={instance.id ?? index}>
                    <td>{instance.id ?? '—'}</td>
                    <td>{instance.externalId ?? '—'}</td>
                    <td><code>{JSON.stringify(instance.data)}</code></td>
                    <td>v{instance.version}</td>
                    <td>
                      <div className="row">
                        <IconBtn label={tr('common.edit')} onClick={() => {
                          setEditing(instance);
                          setEditor(JSON.stringify(instance.data, null, 2));
                        }}><EditOutlined /></IconBtn>
                        <IconBtn label={tr('common.deletec58b')} danger onClick={() => void removeInstance(instance)}><DeleteOutlined /></IconBtn>
                      </div>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
          {page && (
            <div className="row" style={{ marginTop: 12 }}>
              <span className="muted">{page.total} {tr('dataObject.trang')} {page.page + 1}</span>
              <span style={{ flex: 1 }} />
              <IconBtn label={tr('common.previousPage')} disabled={pageIndex === 0}
                onClick={() => setPageIndex(pageIndex - 1)}><LeftOutlined /></IconBtn>
              <IconBtn label={tr('common.trangSau')}
                disabled={(pageIndex + 1) * PAGE_SIZE >= page.total}
                onClick={() => setPageIndex(pageIndex + 1)}><RightOutlined /></IconBtn>
            </div>
          )}
        </section>

        <section className="card" style={{ marginTop: 18 }}>
          <h2>{editing ? tr('dataObject.edit', [editing.id]) : tr('dataObject.createInstance')}</h2>
          <TextAreaField mono rows={8} aria-label={tr('dataObject.instanceJSON')} value={editor} onChange={(e) => setEditor(e.target.value)} />
          <div className="row" style={{ marginTop: 12 }}>
            <Btn variant="primary" onClick={() => void saveInstance()} disabled={!selected}>
              {editing ? tr('common.save') : tr('common.create')}
            </Btn>
            {editing && <IconBtn label={tr('dataObject.cancelEditing')} onClick={() => setEditing(null)}><CloseOutlined /></IconBtn>}
          </div>
          <h3>{tr('dataObject.lookup')}</h3>
          <div className="row">
            <div style={{ flex: 1 }}>
              <TextField placeholder={tr('dataObject.extID')} aria-label={tr('dataObject.externalID')} value={lookupId} onChange={(e) => setLookupId(e.target.value)} />
            </div>
            <Btn variant="secondary" onClick={() => void lookup()} disabled={!selected || !lookupId}>
              {tr('dataObject.lookup')}
            </Btn>
          </div>
          {lookupResult && <pre style={{ marginTop: 12 }}>{lookupResult}</pre>}
        </section>
      </div>
    </div>
  );
}
