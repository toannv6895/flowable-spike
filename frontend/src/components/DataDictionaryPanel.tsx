import { t as tr } from '../i18n';
import { useCallback, useEffect, useRef, useState } from 'react';
import { dictionaryApi } from '../api/client';
import { ApiError, DataDictionaryDefinition, Identity } from '../api/types';
import { ReloadOutlined } from '@ant-design/icons';
import { Hint, IconBtn, InlineError } from './ui';
import { useSaveAllRegistration } from './saveAll';
import { Btn, TextAreaField, TextField } from '../ui';
const SAMPLE_VALUE = JSON.stringify(
  { id: 'C-100', name: 'Acme Ltd', email: 'a@acme.example', risk: { tier: 'HIGH', score: 87 }, tags: ['vip'] },
  null, 2,
);

export function DataDictionaryPanel({ identity, saveTabId, saveLabel, onDirtyChange }: {
  identity: Identity;
  saveTabId?: string;
  saveLabel?: string;
  onDirtyChange?: (dirty: boolean) => void;
}) {
  const [definitions, setDefinitions] = useState<DataDictionaryDefinition[]>([]);
  const [selected, setSelected] = useState<DataDictionaryDefinition | null>(null);
  const [editor, setEditor] = useState('');
  const [baseline, setBaseline] = useState('');
  const [typeName, setTypeName] = useState('Customer');
  const [value, setValue] = useState(SAMPLE_VALUE);
  const [result, setResult] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [loading, setLoading] = useState(false);

  const describe = (e: unknown) => (e instanceof ApiError ? `${e.errorCode}: ${e.message}` : String(e));

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const list = await dictionaryApi.list(identity);
      setDefinitions(list);
      setSelected((current) => list.find((d) => d.key === current?.key) ?? list[0] ?? null);
    } catch (e) {
      setError(describe(e));
    } finally {
      setLoading(false);
    }
  }, [identity]);

  useEffect(() => { void load(); }, [load]);

  useEffect(() => {
    if (selected) {
      const text = JSON.stringify({ ...selected, version: 0 }, null, 2);
      setEditor(text);
      setBaseline(text);
    }
  }, [selected]);

  const dirty = editor !== baseline;
  useEffect(() => { onDirtyChange?.(dirty); }, [dirty, onDirtyChange]);
  const editorRef = useRef(editor);
  editorRef.current = editor;
  const deployCore = async () => {
    const text = editorRef.current;
    const deployed = await dictionaryApi.deploy(identity, JSON.parse(text));
    setResult(tr('common.deployedVcfec', [deployed.key, deployed.version]));
    setBaseline(text);
    await load();
    setSelected(deployed);
  };
  useSaveAllRegistration(
    saveTabId, saveLabel ?? 'Data Dictionary', dirty, deployCore);
  const deploy = async () => {
    setError(null);
    try {
      await deployCore();
    } catch (e) {
      setError(e instanceof SyntaxError ? tr('common.invalidJSON') + e.message : describe(e));
    }
  };

  const validate = async () => {
    if (!selected) return;
    setError(null);
    try {
      const outcome = await dictionaryApi.validate(identity, selected.key, typeName, JSON.parse(value));
      setResult(outcome.valid ? tr('common.valid') : tr('dataDictionary.invalidN') + outcome.errors.join('\n'));
    } catch (e) {
      setError(e instanceof SyntaxError ? tr('common.invalidJSON') + e.message : describe(e));
    }
  };

  return (
    <div data-region="data-dictionary.panel" className="layout">
      <section className="card">
        <div className="row" style={{ justifyContent: 'space-between' }}>
          <h2>{tr('dataDictionary.dictionaries')}</h2>
          <IconBtn label={tr('common.refresh')} onClick={() => void load()} disabled={loading}>
            <ReloadOutlined spin={loading} />
          </IconBtn>
        </div>
        {error && (
          <InlineError error={error} onRetry={() => void load()}
            onDismiss={() => setError(null)} />
        )}
        {definitions.length === 0 && <p className="muted">{tr('dataDictionary.noDictionariesYet')}</p>}
        {definitions.map((definition) => (
          <Btn variant="ghost"
            key={definition.key}
            className={`def-item${definition.key === selected?.key ? ' selected' : ''}`}
            onClick={() => setSelected(definition)}
          >
            <span className="key">{definition.key}</span> <span className="badge">v{definition.version}</span>
            <span className="meta">
              <span>{definition.name ?? '—'}</span>
              <span>{definition.types.length} type</span>
            </span>
          </Btn>
        ))}
        {selected && (
          <>
            <h3>{tr('dataDictionary.types')} {selected.key}</h3>
            <table>
              <thead><tr><th>{tr('common.type')}</th><th>{tr('common.kind')}</th><th>{tr('dataDictionary.fields')}</th></tr></thead>
              <tbody>
                {selected.types.map((type) => (
                  <tr key={type.name}>
                    <td><code>{type.name}</code></td>
                    <td>{type.kind}</td>
                    <td>
                      {type.fields?.length
                        ? type.fields.map((f) => `${f.name}: ${f.typeRef}${f.required ? ' *' : ''}`).join(', ')
                        : type.itemType
                          ? `item: ${type.itemType}`
                          : type.enumValues?.join(' | ') ?? '—'}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </>
        )}
      </section>

      <div>
        <section className="card">
          <h2>{tr('common.editorJSON')}<Hint text={tr('dataDictionary.deployCreatesANewVersionTypesObject')} /></h2>
          <TextAreaField mono rows={16} aria-label={tr('dataDictionary.dictionaryJSON')} value={editor} onChange={(e) => setEditor(e.target.value)} />
          <div className="row" style={{ marginTop: 12 }}>
            <Btn variant="primary" onClick={() => void deploy()}>{tr('common.deploy')}</Btn>
          </div>
        </section>
        <section className="card" style={{ marginTop: 18 }}>
          <h2>{tr('common.validate')}</h2>
          <div className="field">
            <label>{tr('common.type')}</label>
            <TextField aria-label={tr('common.type')} value={typeName} onChange={(e) => setTypeName(e.target.value)} />
          </div>
          <TextAreaField mono rows={8} aria-label={tr('dataDictionary.jSONValue')} placeholder="JSON" value={value} onChange={(e) => setValue(e.target.value)} />
          <div className="row" style={{ marginTop: 12 }}>
            <Btn variant="primary" onClick={() => void validate()} disabled={!selected}>{tr('common.validate')}</Btn>
          </div>
          {result && <pre style={{ marginTop: 14 }}>{result}</pre>}
        </section>
      </div>
    </div>
  );
}
