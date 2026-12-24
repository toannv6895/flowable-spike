import { t as tr } from '../i18n';
import { useCallback, useEffect, useMemo, useState } from 'react';
import { masterDataApi } from '../api/client';
import { ApiError, Identity, MasterDataCollection, MasterDataItem } from '../api/types';
import { SearchOutlined, StarFilled, StarOutlined } from '@ant-design/icons';
import { Hint, IconBtn, InlineError, useToastNotice } from './ui';
import { useSaveAllRegistration } from './saveAll';
import { SelectField, TextField } from '../ui';
import {
  newMasterData, normalizeMasterData, validateMasterData,
} from './databuilder/model';
import {
  AddRowBtn, BuilderHeader, BuilderTab, DefinitionList, DeleteRowBtn,
  FieldError, IssueSummary, JsonAdvanced, useDraft,
} from './databuilder/shared';

export function MasterDataPanel({ identity, saveTabId, saveLabel, onDirtyChange }: {
  identity: Identity;
  saveTabId?: string;
  saveLabel?: string;
  onDirtyChange?: (dirty: boolean) => void;
}) {
  const [collections, setCollections] = useState<MasterDataCollection[]>([]);
  const [selectedKey, setSelectedKey] = useState<string | null>(null);
  const [tab, setTab] = useState<BuilderTab>('form');
  const [mode, setMode] = useState('replace');
  const [itemQuery, setItemQuery] = useState('');
  const [suggestions, setSuggestions] = useState<MasterDataItem[]>([]);
  const [suggestQuery, setSuggestQuery] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [loading, setLoading] = useState(false);
  const [showIssues, setShowIssues] = useState(false);
  useToastNotice(notice, null);

  const draftState = useDraft<MasterDataCollection>(newMasterData(identity.tenant));
  const { draft, dirty, jsonText, jsonError } = draftState;
  const issues = useMemo(() => validateMasterData(draft), [draft]);
  const items = draft.items ?? [];
  const visibleItems = useMemo(() => {
    const q = itemQuery.trim().toLowerCase();
    return items
      .map((item, index) => ({ item, index }))
      .filter(({ item }) => !q
        || item.id.toLowerCase().includes(q)
        || item.label.toLowerCase().includes(q)
        || (item.value ?? '').toLowerCase().includes(q));
  }, [items, itemQuery]);

  const describe = (e: unknown) => (e instanceof ApiError ? e.message : String(e));

  const load = useCallback(async (keepKey?: string) => {
    setLoading(true);
    setError(null);
    try {
      const list = await masterDataApi.list(identity);
      setCollections(list);
      const next = list.find((c) => c.key === (keepKey ?? selectedKey)) ?? list[0] ?? null;
      if (next) {
        setSelectedKey(next.key);
        draftState.reset({ ...next, version: 0 });
      } else {
        setSelectedKey(null);
        draftState.reset(newMasterData(identity.tenant));
      }
    } catch (e) {
      setError(describe(e));
    } finally {
      setLoading(false);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [identity]);

  useEffect(() => { void load(); }, [load]);
  useEffect(() => { onDirtyChange?.(dirty); }, [dirty, onDirtyChange]);

  useEffect(() => {
    if (!selectedKey) { setSuggestions([]); return; }
    const timer = setTimeout(() => {
      masterDataApi.autocomplete(identity, selectedKey, suggestQuery)
        .then(setSuggestions)
        .catch((e) => setError(describe(e)));
    }, 250);
    return () => clearTimeout(timer);
  }, [identity, selectedKey, suggestQuery]);

  const select = (key: string) => {
    const found = collections.find((c) => c.key === key);
    if (!found) return;
    setSelectedKey(key);
    draftState.reset({ ...found, version: 0 });
    setShowIssues(false);
    setItemQuery('');
  };

  const createNew = () => {
    setSelectedKey(null);
    draftState.reset(newMasterData(identity.tenant));
    setTab('form');
    setShowIssues(false);
  };

  const patch = (fn: (c: MasterDataCollection) => MasterDataCollection) =>
    draftState.setFromForm(fn);
  const patchItem = (index: number, fn: (i: MasterDataItem) => MasterDataItem) =>
    patch((c) => ({ ...c, items: c.items.map((it, i) => (i === index ? fn(it) : it)) }));

  const importCore = async () => {
    if (draftState.jsonError) throw new Error(tr('dataBuilder.jsonInvalid'));
    const currentIssues = validateMasterData(draftState.draftRef.current);
    if (currentIssues.length > 0) {
      setShowIssues(true);
      setTab('form');
      throw new Error(tr('dataBuilder.issueCount', [currentIssues.length]));
    }
    const payload = normalizeMasterData(draftState.draftRef.current);
    const imported = await masterDataApi.importCollection(identity, payload, mode);
    setNotice(tr('masterData.importedVItems', [imported.key, imported.version, imported.items.length]));
    setSelectedKey(imported.key);
    const list = await masterDataApi.list(identity);
    setCollections(list);
    const readBack = list.find((c) => c.key === imported.key) ?? imported;
    draftState.markSaved({ ...readBack, version: 0 });
  };
  useSaveAllRegistration(saveTabId, saveLabel ?? 'Master Data', dirty, importCore);
  const importCollection = async () => {
    setError(null);
    try {
      await importCore();
      setShowIssues(false);
    } catch (e) {
      if (issues.length === 0 && !jsonError) setError(describe(e));
    }
  };

  const selected = collections.find((c) => c.key === selectedKey);

  return (
    <div data-region="master-data.panel" className="db-layout">
      <div className="db-rail">
      <DefinitionList
        title={tr('common.masterData')}
        items={collections.map((c) => ({
          key: c.key, name: c.name, version: c.version,
          meta: tr('dataBuilder.itemCount', [c.items.length]),
        }))}
        selectedKey={selectedKey}
        loading={loading}
        emptyText={tr('masterData.noCollectionsYet')}
        createLabel={tr('dataBuilder.createCollection')}
        onSelect={select}
        onCreate={createNew}
        onRefresh={() => void load(selectedKey ?? undefined)}
      />
        <section className="card">
          <h2>{tr('masterData.autocomplete')}<Hint text={tr('masterData.simulateAFormSelect')} /></h2>
          {!selectedKey ? (
            <p className="db-hint" style={{ margin: 0 }}>{tr('dataBuilder.autocompleteNeedsImport')}</p>
          ) : (
            <>
              <div className="db-search">
                <SearchOutlined aria-hidden className="db-search-icon" />
                <TextField style={{ paddingLeft: 30 }} placeholder={tr('masterData.searchSuggestions')}
                  aria-label={tr('masterData.searchSuggestions')}
                  value={suggestQuery} onChange={(e) => setSuggestQuery(e.target.value)} />
              </div>
              {suggestions.length === 0 ? (
                <p className="db-hint">{tr('masterData.noSuggestions')}</p>
              ) : (
                <div className="db-table-wrap">
                  <table className="db-table">
                    <thead><tr>
                      <th style={{ width: '64%' }}>{tr('common.label')}</th>
                      <th>{tr('common.value')}</th>
                      <th aria-label={tr('common.favorite')} />
                    </tr></thead>
                    <tbody>
                      {suggestions.map((item) => (
                        <tr key={item.id}>
                          <td>{item.label}</td>
                          <td><code>{item.value ?? item.id}</code></td>
                          <td className="db-cell-action">
                            {item.favorite
                              ? <StarFilled aria-label={tr('common.favorite')} />
                              : null}
                          </td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              )}
            </>
          )}
        </section>
      </div>
      <div className="db-main">
        {error && (
          <InlineError error={error} onRetry={() => void load()}
            onDismiss={() => setError(null)} />
        )}
        <section className="card">
          <BuilderHeader
            title={draft.name?.trim() || draft.key.trim() || tr('dataBuilder.newCollection')}
            version={selected?.version ?? 0}
            dirty={dirty}
            tab={tab}
            onTab={setTab}
            jsonError={jsonError}
            actionLabel={tr('common.import')}
            actionDisabled={!!jsonError}
            onAction={() => void importCollection()}
          />
          {tab === 'json' ? (
            <JsonAdvanced
              text={jsonText}
              error={jsonError}
              onChange={draftState.setFromJson}
              onRestore={draftState.restoreJsonFromForm}
              label={tr('masterData.collectionJSON')}
            />
          ) : (
            <>
              <div className="db-form-grid">
                <div>
                  <TextField label={tr('common.key')} required value={draft.key} title={draft.key}
                    aria-label={tr('common.key')} placeholder="nhaCungCap"
                    onChange={(e) => patch((c) => ({ ...c, key: e.target.value }))} />
                  {showIssues && <FieldError issues={issues} path="key" />}
                </div>
                <TextField label={tr('dataBuilder.displayName')} value={draft.name ?? ''} title={draft.name ?? ''}
                  aria-label={tr('dataBuilder.displayName')}
                  placeholder={tr('dataBuilder.collectionNamePlaceholder')}
                  onChange={(e) => patch((c) => ({ ...c, name: e.target.value }))} />
                <SelectField label={tr('common.mode')} aria-label={tr('common.mode')} value={mode}
                  onChange={(e) => setMode(e.target.value)}>
                  <option value="replace">{tr('masterData.replace')}</option>
                  <option value="merge">{tr('masterData.merge')}</option>
                </SelectField>
              </div>
              <p className="db-hint">
                {mode === 'replace'
                  ? tr('dataBuilder.modeReplaceHint')
                  : tr('dataBuilder.modeMergeHint')}
              </p>
            </>
          )}
        </section>
        {tab === 'form' && (
        <section className="card">
              <div className="db-section-title" style={{ marginTop: 0 }}>
                {tr('common.items')}
                <span className="db-count">{items.length}</span>
                <span className="db-spacer" />
                {items.length > 3 && (
                  <div className="db-search" style={{ margin: 0, width: 220 }}>
                    <SearchOutlined aria-hidden className="db-search-icon" />
                    <TextField style={{ paddingLeft: 30 }} aria-label={tr('dataBuilder.searchItems')}
                      placeholder={tr('dataBuilder.searchItems')}
                      value={itemQuery} onChange={(e) => setItemQuery(e.target.value)} />
                  </div>
                )}
              </div>
              <div className="db-table-wrap">
                <table className="db-table" style={{ minWidth: 640 }}>
                  <thead>
                    <tr>
                      <th style={{ width: 56 }}>#</th>
                      <th style={{ width: '20%' }}>{tr('dataBuilder.itemId')}</th>
                      <th style={{ width: '38%' }}>{tr('common.label')}</th>
                      <th style={{ width: '22%' }}>{tr('common.value')}</th>
                      <th className="db-cell-center">{tr('common.favorite')}</th>
                      <th aria-label={tr('common.delete')} />
                    </tr>
                  </thead>
                  <tbody>
                    {visibleItems.map(({ item, index }) => {
                      const rowError = showIssues
                        && issues.some((i) => i.path.startsWith(`items[${index}]`));
                      return (
                        <tr key={index} className={rowError ? 'db-row-error' : undefined}>
                          <td className="db-cell-narrow">
                            <TextField type="number" aria-label={`${tr('dataBuilder.sortOrder')} ${index + 1}`}
                              value={item.sortOrder ?? ''}
                              onChange={(e) => patchItem(index, (it) => ({
                                ...it,
                                sortOrder: e.target.value === '' ? null : Number(e.target.value),
                              }))} />
                          </td>
                          <td>
                            <TextField aria-label={`${tr('dataBuilder.itemId')} ${index + 1}`}
                              value={item.id} title={item.id} placeholder="MA_01"
                              onChange={(e) => patchItem(index, (it) => ({ ...it, id: e.target.value }))} />
                            {showIssues && <FieldError issues={issues} path={`items[${index}].id`} />}
                          </td>
                          <td>
                            <TextField aria-label={`${tr('common.label')} ${index + 1}`}
                              value={item.label} title={item.label}
                              onChange={(e) => patchItem(index, (it) => ({ ...it, label: e.target.value }))} />
                            {showIssues && <FieldError issues={issues} path={`items[${index}].label`} />}
                          </td>
                          <td>
                            <TextField aria-label={`${tr('common.value')} ${index + 1}`}
                              value={item.value ?? ''} title={item.value ?? ''} placeholder="—"
                              onChange={(e) => patchItem(index, (it) => ({ ...it, value: e.target.value }))} />
                          </td>
                          <td className="db-cell-center db-cell-narrow">
                            <IconBtn
                              label={item.favorite
                                ? tr('dataBuilder.unfavoriteItem', [item.label || item.id])
                                : tr('dataBuilder.favoriteItem', [item.label || item.id])}
                              active={item.favorite}
                              onClick={() => patchItem(index, (it) => ({ ...it, favorite: !it.favorite }))}>
                              {item.favorite ? <StarFilled /> : <StarOutlined />}
                            </IconBtn>
                          </td>
                          <td className="db-cell-action">
                            <DeleteRowBtn label={tr('dataBuilder.deleteItem', [item.label || item.id || index + 1])}
                              onClick={() => patch((c) => ({
                                ...c, items: c.items.filter((_, i) => i !== index),
                              }))} />
                          </td>
                        </tr>
                      );
                    })}
                    {items.length === 0 && (
                      <tr><td colSpan={6} className="db-table-empty">
                        {tr('masterData.noItemsYet')}
                      </td></tr>
                    )}
                    {items.length > 0 && visibleItems.length === 0 && (
                      <tr><td colSpan={6} className="db-table-empty">
                        {tr('dataBuilder.noMatch', [itemQuery])}
                      </td></tr>
                    )}
                  </tbody>
                </table>
              </div>
              <div className="db-table-foot">
                <AddRowBtn label={tr('dataBuilder.addItem')} onClick={() => {
                  setItemQuery('');
                  patch((c) => ({
                    ...c,
                    items: [...c.items, {
                      id: '', label: '', value: null,
                      sortOrder: c.items.length + 1, favorite: false, attributes: {},
                    }],
                  }));
                }} />
                {itemQuery && (
                  <span className="db-hint" style={{ margin: 0 }}>
                    {tr('dataBuilder.showingItems', [visibleItems.length, items.length])}
                  </span>
                )}
              </div>
              {showIssues && <IssueSummary issues={issues} />}
        </section>
        )}

      </div>
    </div>
  );
}
