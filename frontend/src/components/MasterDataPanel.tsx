import { t as tr } from '../i18n';
import { useCallback, useEffect, useRef, useState } from 'react';
import { masterDataApi } from '../api/client';
import { ApiError, Identity, MasterDataCollection, MasterDataItem } from '../api/types';
import { ReloadOutlined, StarFilled, StarOutlined } from '@ant-design/icons';
import { Hint, IconBtn, InlineError, useToastNotice } from './ui';
import { useSaveAllRegistration } from './saveAll';
import { Btn, SelectField, TextAreaField, TextField } from '../ui';
const SAMPLE_IMPORT = JSON.stringify(
  {
    key: 'loanTerms',
    name: 'Loan Terms',
    tenantId: 'default',
    version: 0,
    items: [
      { id: 'T12', get label() { return tr('masterData.msg12Months'); }, value: '12', sortOrder: 1, favorite: false, attributes: {} },
      { id: 'T24', get label() { return tr('masterData.msg24Months'); }, value: '24', sortOrder: 2, favorite: false, attributes: {} },
      { id: 'T36', get label() { return tr('masterData.msg36Months'); }, value: '36', sortOrder: 3, favorite: true, attributes: {} },
    ],
  },
  null, 2,
);

export function MasterDataPanel({ identity, saveTabId, saveLabel, onDirtyChange }: {
  identity: Identity;
  saveTabId?: string;
  saveLabel?: string;
  onDirtyChange?: (dirty: boolean) => void;
}) {
  const [collections, setCollections] = useState<MasterDataCollection[]>([]);
  const [selected, setSelected] = useState<MasterDataCollection | null>(null);
  const [suggestions, setSuggestions] = useState<MasterDataItem[]>([]);
  const [query, setQuery] = useState('');
  const [editor, setEditor] = useState(SAMPLE_IMPORT);
  const [baseline, setBaseline] = useState(SAMPLE_IMPORT);
  const [mode, setMode] = useState('replace');
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  useToastNotice(notice, null);
  const [loading, setLoading] = useState(false);

  const describe = (e: unknown) => (e instanceof ApiError ? `${e.errorCode}: ${e.message}` : String(e));

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const list = await masterDataApi.list(identity);
      setCollections(list);
      setSelected((current) => list.find((c) => c.key === current?.key) ?? list[0] ?? null);
    } catch (e) {
      setError(describe(e));
    } finally {
      setLoading(false);
    }
  }, [identity]);

  useEffect(() => { void load(); }, [load]);

  useEffect(() => {
    if (!selected) return;
    const timer = setTimeout(() => {
      masterDataApi.autocomplete(identity, selected.key, query)
        .then(setSuggestions)
        .catch((e) => setError(describe(e)));
    }, 250);
    return () => clearTimeout(timer);
  }, [identity, selected, query]);

  const dirty = editor !== baseline;
  useEffect(() => { onDirtyChange?.(dirty); }, [dirty, onDirtyChange]);
  const editorRef = useRef(editor);
  editorRef.current = editor;
  const modeRef = useRef(mode);
  modeRef.current = mode;
  const importCore = async () => {
    const text = editorRef.current;
    const imported = await masterDataApi.importCollection(
      identity, JSON.parse(text), modeRef.current);
    setNotice(tr('masterData.importedVItems', [imported.key, imported.version, imported.items.length]));
    setBaseline(text);
    await load();
    setSelected(imported);
  };
  useSaveAllRegistration(
    saveTabId, saveLabel ?? 'Master Data', dirty, importCore);
  const importCollection = async () => {
    setError(null);
    try {
      await importCore();
    } catch (e) {
      setError(e instanceof SyntaxError ? tr('common.invalidJSON') + e.message : describe(e));
    }
  };

  const toggleFavorite = async (item: MasterDataItem) => {
    if (!selected) return;
    setError(null);
    try {
      const updated = await masterDataApi.toggleFavorite(identity, selected.key, item.id);
      setSelected(updated);
      setCollections((list) => list.map((c) => (c.key === updated.key ? updated : c)));
    } catch (e) {
      setError(describe(e));
    }
  };

  return (
    <div data-region="master-data.panel" className="layout">
      <section className="card">
        <div className="row" style={{ justifyContent: 'space-between' }}>
          <h2>{tr('common.masterData')}</h2>
          <IconBtn label={tr('common.refresh')} onClick={() => void load()} disabled={loading}>
            <ReloadOutlined spin={loading} />
          </IconBtn>
        </div>
        {collections.length === 0 && <p className="muted">{tr('masterData.noCollectionsYet')}</p>}
        {collections.map((collection) => (
          <Btn variant="ghost"
            key={collection.key}
            className={`def-item${collection.key === selected?.key ? ' selected' : ''}`}
            onClick={() => setSelected(collection)}
          >
            <span className="key">{collection.key}</span> <span className="badge">v{collection.version}</span>
            <span className="meta">
              <span>{collection.name ?? '—'}</span>
              <span>{collection.items.length} item</span>
            </span>
          </Btn>
        ))}
        <h3>{tr('masterData.importJSON')}</h3>
        <div className="field">
          <label>{tr('common.mode')}<Hint text={tr('masterData.replaceReplaceAllMergeMergeById')} /></label>
          <SelectField aria-label={tr('common.mode')} value={mode} onChange={(e) => setMode(e.target.value)}>
            <option value="replace">{tr('masterData.replace')}</option>
            <option value="merge">{tr('masterData.merge')}</option>
          </SelectField>
        </div>
        <TextAreaField mono rows={14} aria-label={tr('masterData.collectionJSON')} value={editor} onChange={(e) => setEditor(e.target.value)} />
        <div className="row" style={{ marginTop: 12 }}>
          <Btn variant="primary" onClick={() => void importCollection()}>{tr('common.import')}</Btn>
        </div>
      </section>

      <div>
        {error && (
          <InlineError error={error} onRetry={() => void load()}
            onDismiss={() => setError(null)} />
        )}
        <section className="card">
          <h2>{tr('common.items')}{selected ? ` · ${selected.key}` : ''}</h2>
          {selected && selected.items.length > 0 ? (
            <table>
              <thead><tr><th>#</th><th>ID</th><th>{tr('common.label')}</th><th>{tr('common.value')}</th><th><StarOutlined aria-label={tr('common.favorite')} /></th></tr></thead>
              <tbody>
                {selected.items.map((item) => (
                  <tr key={item.id}>
                    <td>{item.sortOrder ?? '—'}</td>
                    <td><code>{item.id}</code></td>
                    <td>{item.label}</td>
                    <td>{item.value ?? '—'}</td>
                    <td>
                      <IconBtn label={item.favorite ? tr('masterData.removeFromFavorites') : tr('common.favorite')}
                        active={item.favorite} onClick={() => void toggleFavorite(item)}>
                        {item.favorite ? <StarFilled /> : <StarOutlined />}
                      </IconBtn>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          ) : (
            <p className="muted">{tr('masterData.noItemsYet')}</p>
          )}
        </section>
        <section className="card" style={{ marginTop: 18 }}>
          <h2>{tr('masterData.autocomplete')}<Hint text={tr('masterData.simulateAFormSelect')} /></h2>
          <div className="field">
            <TextField placeholder={tr('common.search7bed')} aria-label={tr('masterData.searchSuggestions')} value={query} onChange={(e) => setQuery(e.target.value)} />
          </div>
          {suggestions.length === 0 ? (
            <p className="muted">{tr('masterData.noSuggestions')}</p>
          ) : (
            <table>
              <thead><tr><th>{tr('common.label')}</th><th>{tr('common.value')}</th><th /></tr></thead>
              <tbody>
                {suggestions.map((item) => (
                  <tr key={item.id}>
                    <td>{item.label}</td>
                    <td><code>{item.value ?? item.id}</code></td>
                    <td>{item.favorite ? <StarFilled aria-label={tr('common.favorite')} title={tr('common.favorite')} /> : null}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </section>
      </div>
    </div>
  );
}
