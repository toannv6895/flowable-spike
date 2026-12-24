import { t as tr } from '../i18n';
import { useCallback, useEffect, useMemo, useState } from 'react';
import { dictionaryApi } from '../api/client';
import { ApiError, DataDictionaryDefinition, DictionaryFieldDef, Identity } from '../api/types';
import { InlineError, useToastNotice } from './ui';
import { useSaveAllRegistration } from './saveAll';
import { Btn, CheckboxField, SelectField, TextField } from '../ui';
import {
  PRIMITIVE_TYPES, TYPE_KINDS, coerceInstanceValue, emptyField, emptyType,
  newDictionary, normalizeDictionary, validateDictionary,
} from './databuilder/model';
import {
  AddRowBtn, BuilderHeader, BuilderTab, DefinitionList, DeleteRowBtn,
  FieldError, IssueSummary, JsonAdvanced, useDraft,
} from './databuilder/shared';

export function DataDictionaryPanel({ identity, saveTabId, saveLabel, onDirtyChange }: {
  identity: Identity;
  saveTabId?: string;
  saveLabel?: string;
  onDirtyChange?: (dirty: boolean) => void;
}) {
  const [definitions, setDefinitions] = useState<DataDictionaryDefinition[]>([]);
  const [selectedKey, setSelectedKey] = useState<string | null>(null);
  const [tab, setTab] = useState<BuilderTab>('form');
  const [typeIndex, setTypeIndex] = useState(0);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [loading, setLoading] = useState(false);
  const [showIssues, setShowIssues] = useState(false);
  const [validateType, setValidateType] = useState('');
  const [validateValues, setValidateValues] = useState<Record<string, string>>({});
  const [validateResult, setValidateResult] = useState<string | null>(null);
  useToastNotice(notice, null);

  const draftState = useDraft<DataDictionaryDefinition>(newDictionary(identity.tenant));
  const { draft, dirty, jsonText, jsonError } = draftState;
  const issues = useMemo(() => validateDictionary(draft), [draft]);
  const types = draft.types ?? [];
  const activeType = types[Math.min(typeIndex, Math.max(types.length - 1, 0))];
  const typeOptions = useMemo(() => {
    const names = types.map((t) => t.name.trim()).filter(Boolean);
    return [...PRIMITIVE_TYPES, ...names.filter((n) => !(PRIMITIVE_TYPES as readonly string[]).includes(n))];
  }, [types]);

  const describe = (e: unknown) => (e instanceof ApiError ? e.message : String(e));

  const load = useCallback(async (keepKey?: string) => {
    setLoading(true);
    setError(null);
    try {
      const list = await dictionaryApi.list(identity);
      setDefinitions(list);
      const next = list.find((d) => d.key === (keepKey ?? selectedKey)) ?? list[0] ?? null;
      if (next) {
        setSelectedKey(next.key);
        draftState.reset({ ...next, version: 0 });
        setTypeIndex(0);
      } else {
        setSelectedKey(null);
        draftState.reset(newDictionary(identity.tenant));
      }
    } catch (e) {
      setError(describe(e));
    } finally {
      setLoading(false);
    }
    // draftState.reset ổn định; selectedKey đọc lúc gọi.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [identity]);

  useEffect(() => { void load(); }, [load]);
  useEffect(() => { onDirtyChange?.(dirty); }, [dirty, onDirtyChange]);

  const select = (key: string) => {
    const found = definitions.find((d) => d.key === key);
    if (!found) return;
    setSelectedKey(key);
    draftState.reset({ ...found, version: 0 });
    setTypeIndex(0);
    setShowIssues(false);
    setValidateResult(null);
  };

  const createNew = () => {
    setSelectedKey(null);
    draftState.reset(newDictionary(identity.tenant));
    setTypeIndex(0);
    setTab('form');
    setShowIssues(false);
  };

  const patch = (fn: (d: DataDictionaryDefinition) => DataDictionaryDefinition) =>
    draftState.setFromForm(fn);
  const patchType = (fn: (t: DataDictionaryDefinition['types'][number]) =>
    DataDictionaryDefinition['types'][number]) =>
    patch((d) => ({ ...d, types: d.types.map((t, i) => (i === typeIndex ? fn(t) : t)) }));
  const patchField = (fi: number, fn: (f: DictionaryFieldDef) => DictionaryFieldDef) =>
    patchType((t) => ({ ...t, fields: (t.fields ?? []).map((f, i) => (i === fi ? fn(f) : f)) }));

  const deployCore = async () => {
    if (draftState.jsonError) throw new Error(tr('dataBuilder.jsonInvalid'));
    const currentIssues = validateDictionary(draftState.draftRef.current);
    if (currentIssues.length > 0) {
      setShowIssues(true);
      setTab('form');
      throw new Error(tr('dataBuilder.issueCount', [currentIssues.length]));
    }
    const payload = normalizeDictionary(draftState.draftRef.current);
    const deployed = await dictionaryApi.deploy(identity, payload);
    setNotice(tr('common.deployedVcfec', [deployed.key, deployed.version]));
    setSelectedKey(deployed.key);
    draftState.markSaved({ ...deployed, version: 0 });
    const list = await dictionaryApi.list(identity);
    setDefinitions(list);
    const readBack = list.find((d) => d.key === deployed.key);
    if (readBack) draftState.markSaved({ ...readBack, version: 0 });
  };
  useSaveAllRegistration(saveTabId, saveLabel ?? 'Data Dictionary', dirty, deployCore);
  const deploy = async () => {
    setError(null);
    try {
      await deployCore();
      setShowIssues(false);
    } catch (e) {
      if (issues.length === 0 && !jsonError) setError(describe(e));
    }
  };

  const validate = async () => {
    const typeName = validateType || activeType?.name || '';
    if (!selectedKey || !typeName) return;
    setError(null);
    try {
      const type = types.find((t) => t.name === typeName);
      const value: Record<string, unknown> = {};
      for (const f of type?.fields ?? []) {
        const coerced = coerceInstanceValue(f.typeRef, validateValues[f.name] ?? '');
        if (coerced !== undefined) value[f.name] = coerced;
      }
      const outcome = await dictionaryApi.validate(identity, selectedKey, typeName, value);
      setValidateResult(outcome.valid
        ? tr('common.valid')
        : tr('dataDictionary.invalidN') + outcome.errors.join('\n'));
    } catch (e) {
      setError(describe(e));
    }
  };

  const selected = definitions.find((d) => d.key === selectedKey);
  const validateTypeDef = types.find((t) => t.name === (validateType || activeType?.name));

  return (
    <div data-region="data-dictionary.panel" className="db-layout">
      <div className="db-rail">
      <DefinitionList
        title={tr('dataDictionary.dictionaries')}
        items={definitions.map((d) => ({
          key: d.key, name: d.name, version: d.version,
          meta: tr('dataBuilder.typeCount', [d.types.length]),
        }))}
        selectedKey={selectedKey}
        loading={loading}
        emptyText={tr('dataDictionary.noDictionariesYet')}
        createLabel={tr('dataBuilder.createDictionary')}
        onSelect={select}
        onCreate={createNew}
        onRefresh={() => void load(selectedKey ?? undefined)}
      />
        <section className="card">
          <div className="db-toolbar">
            <h2>{tr('common.validate')}</h2>
            <span className="db-spacer" />
            <Btn variant="secondary" onClick={() => void validate()}
              disabled={!selectedKey || !validateTypeDef}>
              {tr('common.validate')}
            </Btn>
          </div>
          {!selectedKey ? (
            <p className="db-hint" style={{ margin: 0 }}>{tr('dataBuilder.validateNeedsDeploy')}</p>
          ) : (
            <>
              <div className="db-rail-form">
                <SelectField label={tr('common.type')}
                  value={validateType || activeType?.name || ''}
                  aria-label={tr('common.type')}
                  onChange={(e) => { setValidateType(e.target.value); setValidateResult(null); }}>
                  {types.map((t) => (
                    <option key={t.name} value={t.name}>{t.name}</option>
                  ))}
                </SelectField>
              </div>
              {(validateTypeDef?.fields ?? []).length > 0 && (
                <div className="db-rail-form-2" style={{ marginTop: 10 }}>
                  {(validateTypeDef?.fields ?? []).map((f) => (
                    <TextField key={f.name}
                      label={`${f.labels?.vi || f.name}${f.required ? ' *' : ''}`}
                      aria-label={f.name}
                      value={validateValues[f.name] ?? ''}
                      onChange={(e) => setValidateValues((v) => ({ ...v, [f.name]: e.target.value }))} />
                  ))}
                </div>
              )}
              {validateResult && <pre style={{ marginTop: 12 }}>{validateResult}</pre>}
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
            title={draft.name?.trim() || draft.key.trim() || tr('dataBuilder.newDictionary')}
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
              label={tr('dataDictionary.dictionaryJSON')}
            />
          ) : (
            <>
              <div className="db-form-grid-2">
                <div>
                  <TextField label={tr('common.key')} required value={draft.key} title={draft.key}
                    aria-label={tr('common.key')}
                    placeholder="donHang"
                    onChange={(e) => patch((d) => ({ ...d, key: e.target.value }))} />
                  {showIssues && <FieldError issues={issues} path="key" />}
                </div>
                <TextField label={tr('dataBuilder.displayName')} value={draft.name ?? ''} title={draft.name ?? ''}
                  aria-label={tr('dataBuilder.displayName')}
                  placeholder={tr('dataBuilder.dictionaryNamePlaceholder')}
                  onChange={(e) => patch((d) => ({ ...d, name: e.target.value }))} />
              </div>

              <div className="db-section-title">
                {tr('dataBuilder.types')}
                <span className="db-count">{types.length}</span>
                <span className="db-spacer" />
                <AddRowBtn label={tr('dataBuilder.addType')} onClick={() => {
                  patch((d) => ({ ...d, types: [...d.types, emptyType()] }));
                  setTypeIndex(types.length);
                }} />
              </div>
              <div className="db-type-bar" role="tablist" aria-label={tr('dataBuilder.types')}>
                {types.map((t, i) => (
                  <button type="button" key={i} role="tab" aria-selected={i === typeIndex}
                    className={`db-type-chip${i === typeIndex ? ' selected' : ''}`}
                    title={t.name || undefined}
                    onClick={() => setTypeIndex(i)}>
                    <span>{t.name.trim() || tr('dataBuilder.unnamedType', [i + 1])}</span>
                    <span className="db-chip-kind">{tr(`dataBuilder.kind${(t.kind || 'object')[0].toUpperCase()}${(t.kind || 'object').slice(1)}` as never)}</span>
                  </button>
                ))}
                {types.length === 0 && <p className="db-hint">{tr('dataBuilder.noTypes')}</p>}
              </div>

              {activeType && (
                <>
                  <div className="db-form-grid">
                    <div>
                      <TextField label={tr('dataBuilder.typeName')} required value={activeType.name}
                        aria-label={tr('dataBuilder.typeName')} placeholder="DonHang"
                        onChange={(e) => patchType((t) => ({ ...t, name: e.target.value }))} />
                      {showIssues && <FieldError issues={issues} path={`types[${typeIndex}].name`} />}
                    </div>
                    <SelectField label={tr('common.kind')} value={activeType.kind || 'object'}
                      aria-label={tr('common.kind')}
                      onChange={(e) => patchType((t) => ({ ...t, kind: e.target.value }))}>
                      {TYPE_KINDS.map((k) => (
                        <option key={k} value={k}>{tr(`dataBuilder.kind${k[0].toUpperCase()}${k.slice(1)}` as never)}</option>
                      ))}
                    </SelectField>
                    <div className="db-table-foot" style={{ marginTop: 22 }}>
                      <Btn variant="danger" size="sm" disabled={types.length <= 1}
                        onClick={() => {
                          patch((d) => ({ ...d, types: d.types.filter((_, i) => i !== typeIndex) }));
                          setTypeIndex(Math.max(0, typeIndex - 1));
                        }}>
                        {tr('dataBuilder.deleteType')}
                      </Btn>
                    </div>
                  </div>

                  {(activeType.kind || 'object') === 'object' && (
                    <>
                      <div className="db-table-wrap" style={{ marginTop: 12 }}>
                        <table className="db-table">
                          <thead>
                            <tr>
                              <th style={{ width: '19.5%' }}>{tr('dataBuilder.field')}</th>
                              <th style={{ width: '23.5%' }}>{tr('common.label')}</th>
                              <th style={{ width: '12%' }}>{tr('common.type')}</th>
                              <th className="db-cell-center" style={{ width: '6%' }}>{tr('common.required')}</th>
                              <th style={{ width: '9%' }}>{tr('dataBuilder.defaultValue')}</th>
                              <th style={{ width: '12%' }}>{tr('dataBuilder.relation')}</th>
                              <th style={{ width: '11%' }}>{tr('dataBuilder.pattern')}</th>
                              <th aria-label={tr('common.delete')} />
                            </tr>
                          </thead>
                          <tbody>
                            {(activeType.fields ?? []).map((f, fi) => {
                              const base = `types[${typeIndex}].fields[${fi}]`;
                              const rowError = showIssues
                                && issues.some((i) => i.path.startsWith(base));
                              return (
                                <tr key={fi} className={rowError ? 'db-row-error' : undefined}>
                                  <td>
                                    <TextField aria-label={`${tr('dataBuilder.field')} ${fi + 1}`}
                                      value={f.name} title={f.name} placeholder="tenTruong"
                                      onChange={(e) => patchField(fi, (x) => ({ ...x, name: e.target.value }))} />
                                    {showIssues && <FieldError issues={issues} path={`${base}.name`} />}
                                  </td>
                                  <td>
                                    <TextField aria-label={`${tr('common.label')} ${fi + 1}`}
                                      value={f.labels?.vi ?? ''} title={f.labels?.vi ?? ''}
                                      onChange={(e) => patchField(fi, (x) => ({
                                        ...x,
                                        labels: { ...(x.labels ?? {}), vi: e.target.value },
                                      }))} />
                                  </td>
                                  <td>
                                    <SelectField aria-label={`${tr('common.type')} ${fi + 1}`}
                                      value={f.typeRef} title={f.typeRef}
                                      onChange={(e) => patchField(fi, (x) => ({ ...x, typeRef: e.target.value }))}>
                                      {!typeOptions.includes(f.typeRef) && f.typeRef && (
                                        <option value={f.typeRef}>{f.typeRef}</option>
                                      )}
                                      {typeOptions.map((o) => <option key={o} value={o}>{o}</option>)}
                                    </SelectField>
                                    {showIssues && <FieldError issues={issues} path={`${base}.typeRef`} />}
                                  </td>
                                  <td className="db-cell-center db-cell-narrow">
                                    <CheckboxField label="" aria-label={`${tr('common.required')} ${fi + 1}`}
                                      checked={!!f.required}
                                      onChange={(e) => patchField(fi, (x) => ({ ...x, required: e.target.checked }))} />
                                  </td>
                                  <td>
                                    <TextField aria-label={`${tr('dataBuilder.defaultValue')} ${fi + 1}`}
                                      value={f.defaultExpression ?? ''} title={f.defaultExpression ?? ''} placeholder="—"
                                      onChange={(e) => patchField(fi, (x) => ({ ...x, defaultExpression: e.target.value }))} />
                                  </td>
                                  <td>
                                    <SelectField aria-label={`${tr('dataBuilder.relation')} ${fi + 1}`}
                                      value={f.referenceType ?? ''} title={f.referenceType ?? ''}
                                      onChange={(e) => patchField(fi, (x) => ({
                                        ...x, referenceType: e.target.value || null,
                                      }))}>
                                      <option value="">{tr('dataBuilder.noRelation')}</option>
                                      {types.map((t) => t.name.trim()).filter(Boolean)
                                        .map((n) => <option key={n} value={n}>{n}</option>)}
                                      {f.referenceType
                                        && !types.some((t) => t.name.trim() === f.referenceType) && (
                                        <option value={f.referenceType}>{f.referenceType}</option>
                                      )}
                                    </SelectField>
                                    {showIssues && <FieldError issues={issues} path={`${base}.referenceType`} />}
                                  </td>
                                  <td>
                                    <TextField aria-label={`${tr('dataBuilder.pattern')} ${fi + 1}`}
                                      value={f.pattern ?? ''} title={f.pattern ?? ''} placeholder="—"
                                      onChange={(e) => patchField(fi, (x) => ({ ...x, pattern: e.target.value }))} />
                                    {showIssues && <FieldError issues={issues} path={`${base}.pattern`} />}
                                  </td>
                                  <td className="db-cell-action">
                                    <DeleteRowBtn
                                      label={tr('dataBuilder.deleteField', [f.name || fi + 1])}
                                      onClick={() => patchType((t) => ({
                                        ...t, fields: (t.fields ?? []).filter((_, i) => i !== fi),
                                      }))} />
                                  </td>
                                </tr>
                              );
                            })}
                            {(activeType.fields ?? []).length === 0 && (
                              <tr><td colSpan={8} className="db-table-empty">
                                {tr('dataBuilder.noFields')}
                              </td></tr>
                            )}
                          </tbody>
                        </table>
                      </div>
                      <div className="db-table-foot">
                        <AddRowBtn label={tr('dataBuilder.addField')} onClick={() =>
                          patchType((t) => ({
                            ...t,
                            fields: [...(t.fields ?? []), emptyField((t.fields ?? []).length + 1)],
                          }))} />
                        <span className="db-hint" style={{ margin: 0 }}>
                          {tr('dataBuilder.fieldCount', [(activeType.fields ?? []).length])}
                        </span>
                      </div>
                    </>
                  )}

                  {activeType.kind === 'array' && (
                    <div className="db-form-grid-2" style={{ marginTop: 12 }}>
                      <div>
                        <SelectField label={tr('dataBuilder.itemType')} required
                          value={activeType.itemType ?? ''}
                          aria-label={tr('dataBuilder.itemType')}
                          onChange={(e) => patchType((t) => ({ ...t, itemType: e.target.value }))}>
                          <option value="">{tr('dataBuilder.chooseType')}</option>
                          {typeOptions.map((o) => <option key={o} value={o}>{o}</option>)}
                        </SelectField>
                        {showIssues && <FieldError issues={issues} path={`types[${typeIndex}].itemType`} />}
                      </div>
                    </div>
                  )}

                  {activeType.kind === 'enum' && (
                    <>
                      <div className="db-table-wrap" style={{ marginTop: 12 }}>
                        <table className="db-table" style={{ minWidth: 420 }}>
                          <thead><tr>
                            <th>{tr('common.value')}</th>
                            <th aria-label={tr('common.delete')} />
                          </tr></thead>
                          <tbody>
                            {(activeType.enumValues ?? []).map((v, vi) => (
                              <tr key={vi}>
                                <td>
                                  <TextField aria-label={`${tr('common.value')} ${vi + 1}`}
                                    value={v}
                                    onChange={(e) => patchType((t) => ({
                                      ...t,
                                      enumValues: (t.enumValues ?? []).map((x, i) =>
                                        (i === vi ? e.target.value : x)),
                                    }))} />
                                </td>
                                <td className="db-cell-action">
                                  <DeleteRowBtn label={tr('dataBuilder.deleteValue', [v || vi + 1])}
                                    onClick={() => patchType((t) => ({
                                      ...t,
                                      enumValues: (t.enumValues ?? []).filter((_, i) => i !== vi),
                                    }))} />
                                </td>
                              </tr>
                            ))}
                            {(activeType.enumValues ?? []).length === 0 && (
                              <tr><td colSpan={2} className="db-table-empty">
                                {tr('dataBuilder.noEnumValues')}
                              </td></tr>
                            )}
                          </tbody>
                        </table>
                      </div>
                      <div className="db-table-foot">
                        <AddRowBtn label={tr('dataBuilder.addValue')} onClick={() =>
                          patchType((t) => ({ ...t, enumValues: [...(t.enumValues ?? []), ''] }))} />
                      </div>
                      {showIssues && <FieldError issues={issues} path={`types[${typeIndex}].enumValues`} />}
                    </>
                  )}

                  {(activeType.kind === 'contentItem' || activeType.kind === 'primitive') && (
                    <p className="db-hint">{tr('dataBuilder.kindNoFields')}</p>
                  )}
                </>
              )}
              {showIssues && <IssueSummary issues={issues} />}
            </>
          )}
        </section>

      </div>
    </div>
  );
}
