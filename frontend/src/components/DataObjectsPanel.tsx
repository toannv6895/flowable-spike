import { t as tr } from '../i18n';
import { useCallback, useEffect, useMemo, useState } from 'react';
import { dataObjectApi, dictionaryApi } from '../api/client';
import {
  ApiError, DataDictionaryDefinition, DataObjectDefinition, DataObjectInstance,
  Identity, InstancePage,
} from '../api/types';
import {
  CloseOutlined, DeleteOutlined, EditOutlined, LeftOutlined, RightOutlined, SearchOutlined,
} from '@ant-design/icons';
import { IconBtn, InlineError, useToastNotice } from './ui';
import { useSaveAllRegistration } from './saveAll';
import { Btn, SelectField, TextField } from '../ui';
import {
  coerceInstanceValue, instanceValueToText, newDataObject,
  normalizeDataObject, validateDataObject,
} from './databuilder/model';
import {
  AddRowBtn, BuilderHeader, BuilderTab, DefinitionList, DeleteRowBtn,
  FieldError, IssueSummary, JsonAdvanced, useDraft,
} from './databuilder/shared';

const PAGE_SIZE = 10;

export function DataObjectsPanel({ identity, saveTabId, saveLabel, onDirtyChange }: {
  identity: Identity;
  saveTabId?: string;
  saveLabel?: string;
  onDirtyChange?: (dirty: boolean) => void;
}) {
  const [definitions, setDefinitions] = useState<DataObjectDefinition[]>([]);
  const [dictionaries, setDictionaries] = useState<DataDictionaryDefinition[]>([]);
  const [selectedKey, setSelectedKey] = useState<string | null>(null);
  const [tab, setTab] = useState<BuilderTab>('form');
  const [page, setPage] = useState<InstancePage | null>(null);
  const [query, setQuery] = useState('');
  const [pageIndex, setPageIndex] = useState(0);
  const [editing, setEditing] = useState<DataObjectInstance | null>(null);
  const [instanceValues, setInstanceValues] = useState<Record<string, string>>({});
  const [extraValues, setExtraValues] = useState<{ name: string; value: string }[]>([]);
  const [lookupId, setLookupId] = useState('');
  const [lookupResult, setLookupResult] = useState<Record<string, unknown> | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [loading, setLoading] = useState(false);
  const [showIssues, setShowIssues] = useState(false);
  useToastNotice(notice, null);

  const draftState = useDraft<DataObjectDefinition>(newDataObject(identity.tenant));
  const { draft, dirty, jsonText, jsonError } = draftState;
  const issues = useMemo(() => validateDataObject(draft), [draft]);
  const selected = definitions.find((d) => d.key === selectedKey) ?? null;
  const dictionary = dictionaries.find((d) => d.key === draft.dictionaryKey);
  const typeDef = dictionary?.types.find((t) => t.name === draft.typeName);
  const fields = typeDef?.fields ?? [];
  const operationRows = Object.entries(draft.operations ?? {});

  const describe = (e: unknown) => (e instanceof ApiError ? e.message : String(e));

  const loadInstances = useCallback(async (key: string | null, q: string, idx: number) => {
    if (!key) { setPage(null); return; }
    try {
      setPage(await dataObjectApi.searchInstances(identity, key, q, idx, PAGE_SIZE));
    } catch (e) {
      setError(describe(e));
    }
  }, [identity]);

  const load = useCallback(async (keepKey?: string) => {
    setLoading(true);
    setError(null);
    try {
      const [list, dicts] = await Promise.all([
        dataObjectApi.listDefinitions(identity),
        dictionaryApi.list(identity).catch(() => [] as DataDictionaryDefinition[]),
      ]);
      setDefinitions(list);
      setDictionaries(dicts);
      const next = list.find((d) => d.key === (keepKey ?? selectedKey)) ?? list[0] ?? null;
      if (next) {
        setSelectedKey(next.key);
        draftState.reset({ ...next, version: 0 });
        void loadInstances(next.key, '', 0);
      } else {
        setSelectedKey(null);
        draftState.reset(newDataObject(identity.tenant));
        setPage(null);
      }
    } catch (e) {
      setError(describe(e));
    } finally {
      setLoading(false);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [identity, loadInstances]);

  useEffect(() => { void load(); }, [load]);
  useEffect(() => { onDirtyChange?.(dirty); }, [dirty, onDirtyChange]);
  useEffect(() => {
    if (selectedKey) void loadInstances(selectedKey, query, pageIndex);
    // query đổi qua nút tìm/Enter, không gọi mỗi phím.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [selectedKey, pageIndex, loadInstances]);

  const resetInstanceForm = (instance: DataObjectInstance | null) => {
    setEditing(instance);
    const values: Record<string, string> = {};
    const extras: { name: string; value: string }[] = [];
    const known = new Set(fields.map((f) => f.name));
    for (const [k, v] of Object.entries(instance?.data ?? {})) {
      if (known.has(k)) values[k] = instanceValueToText(v);
      else extras.push({ name: k, value: instanceValueToText(v) });
    }
    if (!instance) {
      for (const f of fields) {
        if (f.defaultExpression) values[f.name] = f.defaultExpression;
      }
    }
    setInstanceValues(values);
    setExtraValues(extras);
  };

  const select = (key: string) => {
    const found = definitions.find((d) => d.key === key);
    if (!found) return;
    setSelectedKey(key);
    draftState.reset({ ...found, version: 0 });
    setPageIndex(0);
    setQuery('');
    setShowIssues(false);
    setLookupResult(null);
    resetInstanceForm(null);
  };

  const createNew = () => {
    setSelectedKey(null);
    draftState.reset(newDataObject(identity.tenant));
    setTab('form');
    setShowIssues(false);
    setPage(null);
    resetInstanceForm(null);
  };

  const patch = (fn: (d: DataObjectDefinition) => DataObjectDefinition) =>
    draftState.setFromForm(fn);

  const deployCore = async () => {
    if (draftState.jsonError) throw new Error(tr('dataBuilder.jsonInvalid'));
    const currentIssues = validateDataObject(draftState.draftRef.current);
    if (currentIssues.length > 0) {
      setShowIssues(true);
      setTab('form');
      throw new Error(tr('dataBuilder.issueCount', [currentIssues.length]));
    }
    const payload = normalizeDataObject(draftState.draftRef.current);
    const deployed = await dataObjectApi.deployDefinition(identity, payload);
    setNotice(tr('common.deployedVcfec', [deployed.key, deployed.version]));
    setSelectedKey(deployed.key);
    const list = await dataObjectApi.listDefinitions(identity);
    setDefinitions(list);
    const readBack = list.find((d) => d.key === deployed.key) ?? deployed;
    draftState.markSaved({ ...readBack, version: 0 });
    void loadInstances(deployed.key, query, pageIndex);
  };
  useSaveAllRegistration(saveTabId, saveLabel ?? 'Data Object', dirty, deployCore);
  const deploy = async () => {
    setError(null);
    try {
      await deployCore();
      setShowIssues(false);
    } catch (e) {
      if (issues.length === 0 && !jsonError) setError(describe(e));
    }
  };

  const saveInstance = async () => {
    if (!selected) return;
    setError(null);
    const missing = fields.filter((f) => f.required && !(instanceValues[f.name] ?? '').trim());
    if (missing.length > 0) {
      setError(tr('dataBuilder.instanceMissingRequired',
        [missing.map((f) => f.labels?.vi || f.name).join(', ')]));
      return;
    }
    const data: Record<string, unknown> = {};
    for (const f of fields) {
      const coerced = coerceInstanceValue(f.typeRef, instanceValues[f.name] ?? '');
      if (coerced !== undefined) data[f.name] = coerced;
    }
    for (const extra of extraValues) {
      if (extra.name.trim()) data[extra.name.trim()] = coerceInstanceValue('string', extra.value);
    }
    try {
      if (editing?.id != null) {
        await dataObjectApi.updateInstance(identity, selected.key, editing.id, data);
        setNotice(tr('dataObject.saved', [editing.id]));
      } else {
        const created = await dataObjectApi.createInstance(identity, selected.key, data);
        setNotice(tr('dataObject.created', [created.externalId ?? created.id]));
      }
      resetInstanceForm(null);
      await loadInstances(selected.key, query, pageIndex);
    } catch (e) {
      setError(describe(e));
    }
  };

  const removeInstance = async (instance: DataObjectInstance) => {
    if (!selected || instance.id == null) return;
    if (!window.confirm(tr('dataObject.deleteInstance', [instance.externalId ?? instance.id]))) return;
    setError(null);
    try {
      await dataObjectApi.deleteInstance(identity, selected.key, instance.id);
      setNotice(tr('dataObject.deleted'));
      await loadInstances(selected.key, query, pageIndex);
    } catch (e) {
      setError(describe(e));
    }
  };

  const lookup = async () => {
    if (!selected) return;
    setError(null);
    try {
      const found = await dataObjectApi.lookup(identity, selected.key, lookupId);
      setLookupResult(found.data);
    } catch (e) {
      setLookupResult(null);
      setError(describe(e));
    }
  };

  const storage = (draft.storageType || 'INTERNAL').toUpperCase();

  return (
    <div data-region="data-objects.panel" className="db-layout">
      <DefinitionList
        title={tr('dataObject.dataObjects')}
        items={definitions.map((d) => ({
          key: d.key, name: d.name, version: d.version,
          meta: d.dictionaryKey && d.typeName
            ? `${d.dictionaryKey}/${d.typeName}`
            : tr((d.storageType || 'INTERNAL').toUpperCase() === 'SERVICE' ? 'dataBuilder.storageService' : 'dataBuilder.storageInternal' as never),
        }))}
        selectedKey={selectedKey}
        loading={loading}
        emptyText={tr('dataObject.noDataObjectsYet')}
        createLabel={tr('dataBuilder.createDataObject')}
        onSelect={select}
        onCreate={createNew}
        onRefresh={() => void load(selectedKey ?? undefined)}
      />
      <div className="db-main">
        {error && (
          <InlineError error={error} onRetry={() => void load()}
            onDismiss={() => setError(null)} />
        )}
        <section className="card">
          <BuilderHeader
            title={draft.name?.trim() || draft.key.trim() || tr('dataBuilder.newDataObject')}
            version={selected?.version ?? 0}
            dirty={dirty}
            tab={tab}
            onTab={setTab}
            jsonError={jsonError}
            actionLabel={tr('common.deploy')}
            actionDisabled={!!jsonError}
            onAction={() => void deploy()}
          />
          {tab === 'json' ? (
            <JsonAdvanced
              text={jsonText}
              error={jsonError}
              onChange={draftState.setFromJson}
              onRestore={draftState.restoreJsonFromForm}
              label={tr('dataObject.definitionJSON')}
            />
          ) : (
            <>
              <div className="db-form-grid">
                <div>
                  <TextField label={tr('common.key')} required value={draft.key}
                    aria-label={tr('common.key')} placeholder="donHang"
                    onChange={(e) => patch((d) => ({ ...d, key: e.target.value }))} />
                  {showIssues && <FieldError issues={issues} path="key" />}
                </div>
                <TextField label={tr('dataBuilder.displayName')} value={draft.name ?? ''}
                  aria-label={tr('dataBuilder.displayName')}
                  placeholder={tr('dataBuilder.dataObjectNamePlaceholder')}
                  onChange={(e) => patch((d) => ({ ...d, name: e.target.value }))} />
                <SelectField label={tr('dataBuilder.storage')} value={storage}
                  aria-label={tr('dataBuilder.storage')}
                  onChange={(e) => patch((d) => ({ ...d, storageType: e.target.value }))}>
                  <option value="INTERNAL">{tr('dataBuilder.storageInternal')}</option>
                  <option value="SERVICE">{tr('dataBuilder.storageService')}</option>
                  {storage !== 'INTERNAL' && storage !== 'SERVICE' && (
                    <option value={storage}>{storage}</option>
                  )}
                </SelectField>
                <div>
                  <SelectField label={tr('dataBuilder.dictionary')}
                    value={draft.dictionaryKey ?? ''}
                    aria-label={tr('dataBuilder.dictionary')}
                    onChange={(e) => patch((d) => ({
                      ...d, dictionaryKey: e.target.value || null, typeName: null,
                    }))}>
                    <option value="">{tr('dataBuilder.noDictionary')}</option>
                    {dictionaries.map((d) => (
                      <option key={d.key} value={d.key}>{d.name || d.key}</option>
                    ))}
                    {draft.dictionaryKey
                      && !dictionaries.some((d) => d.key === draft.dictionaryKey) && (
                      <option value={draft.dictionaryKey}>{draft.dictionaryKey}</option>
                    )}
                  </SelectField>
                  {showIssues && <FieldError issues={issues} path="dictionaryKey" />}
                </div>
                <SelectField label={tr('dataBuilder.recordType')}
                  value={draft.typeName ?? ''}
                  aria-label={tr('dataBuilder.recordType')}
                  disabled={!dictionary}
                  onChange={(e) => patch((d) => ({ ...d, typeName: e.target.value || null }))}>
                  <option value="">{tr('dataBuilder.chooseType')}</option>
                  {(dictionary?.types ?? []).map((t) => (
                    <option key={t.name} value={t.name}>{t.name}</option>
                  ))}
                  {draft.typeName
                    && !(dictionary?.types ?? []).some((t) => t.name === draft.typeName) && (
                    <option value={draft.typeName}>{draft.typeName}</option>
                  )}
                </SelectField>
                {storage === 'SERVICE' ? (
                  <div>
                    <TextField label={tr('common.service')} required
                      value={draft.serviceKey ?? ''}
                      aria-label={tr('common.service')} placeholder="erpDonHang"
                      onChange={(e) => patch((d) => ({ ...d, serviceKey: e.target.value }))} />
                    {showIssues && <FieldError issues={issues} path="serviceKey" />}
                  </div>
                ) : (
                  <TextField label={tr('dataBuilder.allowedGroups')}
                    value={(draft.allowedGroups ?? []).join(', ')}
                    aria-label={tr('dataBuilder.allowedGroups')}
                    placeholder={tr('dataBuilder.allowedGroupsPlaceholder')}
                    onChange={(e) => patch((d) => ({
                      ...d,
                      allowedGroups: e.target.value.split(',').map((g) => g.trim()).filter(Boolean),
                    }))} />
                )}
                <SelectField label={tr('dataBuilder.lookupField')}
                  value={draft.lookupKeyField ?? ''}
                  aria-label={tr('dataBuilder.lookupField')}
                  onChange={(e) => patch((d) => ({ ...d, lookupKeyField: e.target.value || null }))}>
                  <option value="">—</option>
                  {fields.map((f) => <option key={f.name} value={f.name}>{f.name}</option>)}
                  {draft.lookupKeyField && !fields.some((f) => f.name === draft.lookupKeyField) && (
                    <option value={draft.lookupKeyField}>{draft.lookupKeyField}</option>
                  )}
                </SelectField>
                <SelectField label={tr('dataBuilder.externalIdField')}
                  value={draft.externalIdField ?? ''}
                  aria-label={tr('dataBuilder.externalIdField')}
                  onChange={(e) => patch((d) => ({ ...d, externalIdField: e.target.value || null }))}>
                  <option value="">—</option>
                  {fields.map((f) => <option key={f.name} value={f.name}>{f.name}</option>)}
                  {draft.externalIdField && !fields.some((f) => f.name === draft.externalIdField) && (
                    <option value={draft.externalIdField}>{draft.externalIdField}</option>
                  )}
                </SelectField>
                {storage === 'SERVICE' && (
                  <TextField label={tr('dataBuilder.allowedGroups')}
                    value={(draft.allowedGroups ?? []).join(', ')}
                    aria-label={tr('dataBuilder.allowedGroups')}
                    placeholder={tr('dataBuilder.allowedGroupsPlaceholder')}
                    onChange={(e) => patch((d) => ({
                      ...d,
                      allowedGroups: e.target.value.split(',').map((g) => g.trim()).filter(Boolean),
                    }))} />
                )}
              </div>

              {typeDef && fields.length > 0 && (
                <>
                  <div className="db-section-title">
                    {tr('dataBuilder.recordFields')}
                    <span className="db-count">{fields.length}</span>
                    <span className="db-hint" style={{ margin: 0 }}>
                      {draft.dictionaryKey}/{draft.typeName}
                    </span>
                  </div>
                  <div className="db-table-wrap">
                    <table className="db-table" style={{ minWidth: 640 }}>
                      <thead><tr>
                        <th>{tr('dataBuilder.field')}</th>
                        <th>{tr('common.label')}</th>
                        <th>{tr('common.type')}</th>
                        <th className="db-cell-center">{tr('common.required')}</th>
                        <th>{tr('dataBuilder.defaultValue')}</th>
                        <th>{tr('dataBuilder.relation')}</th>
                      </tr></thead>
                      <tbody>
                        {fields.map((f) => (
                          <tr key={f.name}>
                            <td><code>{f.name}</code></td>
                            <td>{f.labels?.vi || '—'}</td>
                            <td>{f.typeRef}</td>
                            <td className="db-cell-center">
                              {f.required
                                ? <span className="db-required-mark" aria-label={tr('common.required')}>*</span>
                                : '—'}
                            </td>
                            <td>{f.defaultExpression || '—'}</td>
                            <td>{f.referenceType || '—'}</td>
                          </tr>
                        ))}
                      </tbody>
                    </table>
                  </div>
                </>
              )}
              {!typeDef && (
                <p className="db-hint">{tr('dataBuilder.pickDictionaryHint')}</p>
              )}

              <div className="db-section-title">
                {tr('dataBuilder.fieldMappings')}
                <span className="db-count">{(draft.fieldMappings ?? []).length}</span>
              </div>
              <div className="db-table-wrap">
                <table className="db-table" style={{ minWidth: 520 }}>
                  <thead><tr>
                    <th>{tr('dataBuilder.field')}</th>
                    <th>{tr('dataBuilder.mappingPath')}</th>
                    <th aria-label={tr('common.delete')} />
                  </tr></thead>
                  <tbody>
                    {(draft.fieldMappings ?? []).map((m, i) => (
                      <tr key={i}>
                        <td>
                          <TextField aria-label={`${tr('dataBuilder.field')} ${i + 1}`}
                            value={m.name} placeholder="ma"
                            onChange={(e) => patch((d) => ({
                              ...d,
                              fieldMappings: d.fieldMappings.map((x, xi) =>
                                (xi === i ? { ...x, name: e.target.value } : x)),
                            }))} />
                          {showIssues && <FieldError issues={issues} path={`fieldMappings[${i}].name`} />}
                        </td>
                        <td>
                          <TextField aria-label={`${tr('dataBuilder.mappingPath')} ${i + 1}`}
                            value={m.path} placeholder="id"
                            onChange={(e) => patch((d) => ({
                              ...d,
                              fieldMappings: d.fieldMappings.map((x, xi) =>
                                (xi === i ? { ...x, path: e.target.value } : x)),
                            }))} />
                          {showIssues && <FieldError issues={issues} path={`fieldMappings[${i}].path`} />}
                        </td>
                        <td className="db-cell-action">
                          <DeleteRowBtn label={tr('dataBuilder.deleteMappingNamed', [m.name || i + 1])}
                            onClick={() => patch((d) => ({
                              ...d, fieldMappings: d.fieldMappings.filter((_, xi) => xi !== i),
                            }))} />
                        </td>
                      </tr>
                    ))}
                    {(draft.fieldMappings ?? []).length === 0 && (
                      <tr><td colSpan={3} className="db-table-empty">
                        {tr('dataBuilder.noMappings')}
                      </td></tr>
                    )}
                  </tbody>
                </table>
              </div>
              <div className="db-table-foot">
                <AddRowBtn label={tr('dataBuilder.addMapping')} onClick={() =>
                  patch((d) => ({ ...d, fieldMappings: [...d.fieldMappings, { name: '', path: '' }] }))} />
                {fields.length > 0 && (
                  <Btn variant="ghost" size="sm" onClick={() =>
                    patch((d) => ({
                      ...d,
                      fieldMappings: fields.map((f) => ({ name: f.name, path: f.name })),
                    }))}>
                    {tr('dataBuilder.mapAllFields')}
                  </Btn>
                )}
              </div>

              {storage === 'SERVICE' && (
                <>
                  <div className="db-section-title">
                    {tr('dataBuilder.operations')}
                    <span className="db-count">{operationRows.length}</span>
                  </div>
                  <div className="db-table-wrap">
                    <table className="db-table" style={{ minWidth: 520 }}>
                      <thead><tr>
                        <th>{tr('dataBuilder.operationAction')}</th>
                        <th>{tr('dataBuilder.operationName')}</th>
                        <th aria-label={tr('common.delete')} />
                      </tr></thead>
                      <tbody>
                        {operationRows.map(([action, operation], i) => (
                          <tr key={i}>
                            <td>
                              <TextField aria-label={`${tr('dataBuilder.operationAction')} ${i + 1}`}
                                value={action} placeholder="get"
                                onChange={(e) => patch((d) => {
                                  const rows = Object.entries(d.operations ?? {});
                                  rows[i] = [e.target.value, operation];
                                  return { ...d, operations: Object.fromEntries(rows) };
                                })} />
                            </td>
                            <td>
                              <TextField aria-label={`${tr('dataBuilder.operationName')} ${i + 1}`}
                                value={operation}
                                onChange={(e) => patch((d) => ({
                                  ...d,
                                  operations: { ...d.operations, [action]: e.target.value },
                                }))} />
                            </td>
                            <td className="db-cell-action">
                              <DeleteRowBtn label={tr('dataBuilder.deleteOperation', [action])}
                                onClick={() => patch((d) => {
                                  const next = { ...d.operations };
                                  delete next[action];
                                  return { ...d, operations: next };
                                })} />
                            </td>
                          </tr>
                        ))}
                        {operationRows.length === 0 && (
                          <tr><td colSpan={3} className="db-table-empty">
                            {tr('dataBuilder.noOperations')}
                          </td></tr>
                        )}
                      </tbody>
                    </table>
                  </div>
                  <div className="db-table-foot">
                    <AddRowBtn label={tr('dataBuilder.addOperation')} onClick={() =>
                      patch((d) => ({ ...d, operations: { ...d.operations, '': '' } }))} />
                  </div>
                </>
              )}
              {showIssues && <IssueSummary issues={issues} />}
            </>
          )}
        </section>

        <section className="card">
          <div className="db-toolbar">
            <h2>{tr('common.instances')}{selected ? ` · ${selected.name || selected.key}` : ''}</h2>
            {page && <span className="db-count">{page.total}</span>}
            <span className="db-spacer" />
            <div className="db-search" style={{ margin: 0, width: 240 }}>
              <SearchOutlined aria-hidden className="db-search-icon" />
              <TextField style={{ paddingLeft: 30 }} placeholder={tr('dataObject.searchInstances')}
                aria-label={tr('dataObject.searchInstances')} value={query}
                onChange={(e) => setQuery(e.target.value)}
                onKeyDown={(e) => {
                  if (e.key === 'Enter' && selectedKey) {
                    setPageIndex(0);
                    void loadInstances(selectedKey, query, 0);
                  }
                }} />
            </div>
            <IconBtn label={tr('common.search')} disabled={!selectedKey}
              onClick={() => { setPageIndex(0); void loadInstances(selectedKey, query, 0); }}>
              <SearchOutlined />
            </IconBtn>
          </div>
          {!selected && <p className="db-hint" style={{ margin: 0 }}>{tr('dataBuilder.instancesNeedDeploy')}</p>}
          {selected && page && page.items.length === 0 && (
            <p className="db-hint" style={{ margin: 0 }}>{tr('common.noInstancesYet')}</p>
          )}
          {selected && page && page.items.length > 0 && (
            <div className="db-table-wrap">
              <table className="db-table" style={{ minWidth: 640 }}>
                <thead><tr>
                  <th className="db-instance-ext">{tr('dataObject.extID')}</th>
                  <th>{tr('dataObject.data')}</th>
                  <th className="db-instance-ver">v</th>
                  <th aria-label={tr('common.edit')} />
                </tr></thead>
                <tbody>
                  {page.items.map((instance, index) => (
                    <tr key={instance.id ?? index}>
                      <td className="db-instance-ext"><code>{instance.externalId ?? instance.id ?? '—'}</code></td>
                      <td>
                        <div className="db-kv">
                          {Object.entries(instance.data ?? {}).slice(0, 6).map(([k, v]) => (
                            <span key={k} title={`${k}: ${instanceValueToText(v)}`}>
                              <b>{fields.find((f) => f.name === k)?.labels?.vi || k}</b> {instanceValueToText(v)}
                            </span>
                          ))}
                          {Object.keys(instance.data ?? {}).length > 6 && (
                            <span>+{Object.keys(instance.data ?? {}).length - 6}</span>
                          )}
                        </div>
                      </td>
                      <td className="db-instance-ver">v{instance.version}</td>
                      <td className="db-cell-action">
                        <div className="db-row-actions">
                          <IconBtn label={tr('dataBuilder.editNamed', [`${instance.externalId ?? ''} #${instance.id ?? index}`])}
                            onClick={() => resetInstanceForm(instance)}>
                            <EditOutlined />
                          </IconBtn>
                          <IconBtn label={tr('dataBuilder.deleteNamed', [`${instance.externalId ?? ''} #${instance.id ?? index}`])} danger
                            onClick={() => void removeInstance(instance)}>
                            <DeleteOutlined />
                          </IconBtn>
                        </div>
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
          {selected && page && page.total > PAGE_SIZE && (
            <div className="db-pager">
              <span>{tr('dataBuilder.pageOf', [page.page + 1, Math.ceil(page.total / PAGE_SIZE)])}</span>
              <span className="db-spacer" />
              <IconBtn label={tr('common.previousPage')} disabled={pageIndex === 0}
                onClick={() => setPageIndex(pageIndex - 1)}><LeftOutlined /></IconBtn>
              <IconBtn label={tr('common.trangSau')}
                disabled={(pageIndex + 1) * PAGE_SIZE >= page.total}
                onClick={() => setPageIndex(pageIndex + 1)}><RightOutlined /></IconBtn>
            </div>
          )}
        </section>

        <section className="card">
          <div className="db-toolbar">
            <h2>{editing
              ? tr('dataBuilder.editInstance', [editing.externalId ?? editing.id])
              : tr('dataObject.createInstance')}</h2>
            <span className="db-spacer" />
            {editing && (
              <IconBtn label={tr('dataObject.cancelEditing')}
                onClick={() => resetInstanceForm(null)}><CloseOutlined /></IconBtn>
            )}
            <Btn variant="secondary" onClick={() => void saveInstance()} disabled={!selected}>
              {editing ? tr('common.save') : tr('common.create')}
            </Btn>
          </div>
          {!selected ? (
            <p className="db-hint" style={{ margin: 0 }}>{tr('dataBuilder.instancesNeedDeploy')}</p>
          ) : (
            <>
              {fields.length > 0 ? (
                <div className="db-form-grid">
                  {fields.map((f) => (
                    f.typeRef === 'boolean' ? (
                      <SelectField key={f.name}
                        label={`${f.labels?.vi || f.name}${f.required ? ' *' : ''}`}
                        aria-label={f.name}
                        value={instanceValues[f.name] ?? ''}
                        onChange={(e) => setInstanceValues((v) => ({ ...v, [f.name]: e.target.value }))}>
                        <option value="">—</option>
                        <option value="true">{tr('dataBuilder.yes')}</option>
                        <option value="false">{tr('dataBuilder.no')}</option>
                      </SelectField>
                    ) : (
                      <TextField key={f.name}
                        label={`${f.labels?.vi || f.name}${f.required ? ' *' : ''}`}
                        aria-label={f.name}
                        type={f.typeRef === 'date' ? 'date'
                          : ['integer', 'long', 'double', 'decimal', 'float'].includes(f.typeRef)
                            ? 'number' : 'text'}
                        value={instanceValues[f.name] ?? ''}
                        onChange={(e) => setInstanceValues((v) => ({ ...v, [f.name]: e.target.value }))} />
                    )
                  ))}
                </div>
              ) : (
                <p className="db-hint" style={{ margin: 0 }}>{tr('dataBuilder.instanceNoFields')}</p>
              )}
              <div className="db-section-title">{tr('dataBuilder.extraFields')}</div>
              <div className="db-table-wrap">
                <table className="db-table" style={{ minWidth: 520 }}>
                  <thead><tr>
                    <th>{tr('dataBuilder.field')}</th>
                    <th>{tr('common.value')}</th>
                    <th aria-label={tr('common.delete')} />
                  </tr></thead>
                  <tbody>
                    {extraValues.map((extra, i) => (
                      <tr key={i}>
                        <td>
                          <TextField aria-label={`${tr('dataBuilder.field')} ${i + 1}`}
                            value={extra.name}
                            onChange={(e) => setExtraValues((rows) => rows.map((r, ri) =>
                              (ri === i ? { ...r, name: e.target.value } : r)))} />
                        </td>
                        <td>
                          <TextField aria-label={`${tr('common.value')} ${i + 1}`}
                            value={extra.value}
                            onChange={(e) => setExtraValues((rows) => rows.map((r, ri) =>
                              (ri === i ? { ...r, value: e.target.value } : r)))} />
                        </td>
                        <td className="db-cell-action">
                          <DeleteRowBtn label={tr('dataBuilder.deleteField', [extra.name || i + 1])}
                            onClick={() => setExtraValues((rows) => rows.filter((_, ri) => ri !== i))} />
                        </td>
                      </tr>
                    ))}
                    {extraValues.length === 0 && (
                      <tr><td colSpan={3} className="db-table-empty">{tr('dataBuilder.noExtraFields')}</td></tr>
                    )}
                  </tbody>
                </table>
              </div>
              <div className="db-table-foot">
                <AddRowBtn label={tr('dataBuilder.addField')} onClick={() =>
                  setExtraValues((rows) => [...rows, { name: '', value: '' }])} />
              </div>

              <div className="db-section-title">{tr('dataObject.lookup')}</div>
              <div className="db-toolbar" style={{ margin: 0 }}>
                <div className="db-grow">
                  <TextField placeholder={tr('dataObject.extID')}
                    aria-label={tr('dataObject.externalID')} value={lookupId}
                    onChange={(e) => setLookupId(e.target.value)} />
                </div>
                <Btn variant="secondary" onClick={() => void lookup()} disabled={!lookupId}>
                  {tr('dataObject.lookup')}
                </Btn>
              </div>
              {lookupResult && (
                <div className="db-kv" style={{ marginTop: 10 }}>
                  {Object.entries(lookupResult).map(([k, v]) => (
                    <span key={k}><b>{k}</b> {instanceValueToText(v)}</span>
                  ))}
                </div>
              )}
            </>
          )}
        </section>
      </div>
    </div>
  );
}
