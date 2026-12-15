import { useCallback, useEffect, useState } from 'react';
import { dictionaryApi } from '../api/client';
import { ApiError, DataDictionaryDefinition, Identity } from '../api/types';

const SAMPLE_VALUE = JSON.stringify(
  { id: 'C-100', name: 'Acme Ltd', email: 'a@acme.example', risk: { tier: 'HIGH', score: 87 }, tags: ['vip'] },
  null, 2,
);

export function DataDictionaryPanel({ identity }: { identity: Identity }) {
  const [definitions, setDefinitions] = useState<DataDictionaryDefinition[]>([]);
  const [selected, setSelected] = useState<DataDictionaryDefinition | null>(null);
  const [editor, setEditor] = useState('');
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
    if (selected) setEditor(JSON.stringify({ ...selected, version: 0 }, null, 2));
  }, [selected]);

  const deploy = async () => {
    setError(null);
    try {
      const deployed = await dictionaryApi.deploy(identity, JSON.parse(editor));
      setResult(`Đã deploy ${deployed.key} version ${deployed.version}.`);
      await load();
      setSelected(deployed);
    } catch (e) {
      setError(e instanceof SyntaxError ? 'JSON không hợp lệ: ' + e.message : describe(e));
    }
  };

  const validate = async () => {
    if (!selected) return;
    setError(null);
    try {
      const outcome = await dictionaryApi.validate(identity, selected.key, typeName, JSON.parse(value));
      setResult(outcome.valid ? 'Giá trị hợp lệ với kiểu ' + typeName + '.' : 'Không hợp lệ:\n' + outcome.errors.join('\n'));
    } catch (e) {
      setError(e instanceof SyntaxError ? 'JSON không hợp lệ: ' + e.message : describe(e));
    }
  };

  return (
    <div className="layout">
      <section className="card">
        <div className="row" style={{ justifyContent: 'space-between' }}>
          <h2>Data dictionaries</h2>
          <button className="btn secondary" onClick={() => void load()} disabled={loading}>
            {loading ? 'Đang tải…' : 'Tải lại'}
          </button>
        </div>
        {error && <div className="alert error">{error}</div>}
        {definitions.length === 0 && <p className="muted">Chưa có dictionary nào trong tenant này.</p>}
        {definitions.map((definition) => (
          <button
            key={definition.key}
            className={`def-item${definition.key === selected?.key ? ' selected' : ''}`}
            onClick={() => setSelected(definition)}
          >
            <span className="key">{definition.key}</span> <span className="badge">v{definition.version}</span>
            <span className="meta">
              <span>{definition.name ?? '—'}</span>
              <span>{definition.types.length} type</span>
            </span>
          </button>
        ))}
        {selected && (
          <>
            <h3>Các type trong {selected.key}</h3>
            <table>
              <thead><tr><th>Type</th><th>Kind</th><th>Field / item</th></tr></thead>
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
          <h2>Editor dictionary (JSON)</h2>
          <p className="muted">Sửa rồi deploy để tạo version mới. Type gồm object/array/enum/contentItem, field có required và pattern.</p>
          <textarea rows={16} value={editor} onChange={(e) => setEditor(e.target.value)} />
          <div className="row" style={{ marginTop: 12 }}>
            <button className="btn" onClick={() => void deploy()}>Deploy dictionary</button>
          </div>
        </section>
        <section className="card" style={{ marginTop: 18 }}>
          <h2>Kiểm tra giá trị theo type</h2>
          <div className="field">
            <label>Type name</label>
            <input value={typeName} onChange={(e) => setTypeName(e.target.value)} />
          </div>
          <textarea rows={8} value={value} onChange={(e) => setValue(e.target.value)} />
          <div className="row" style={{ marginTop: 12 }}>
            <button className="btn" onClick={() => void validate()} disabled={!selected}>Validate</button>
          </div>
          {result && <pre style={{ marginTop: 14 }}>{result}</pre>}
        </section>
      </div>
    </div>
  );
}
