import { useCallback, useEffect, useState } from 'react';
import { masterDataApi } from '../api/client';
import { ApiError, Identity, MasterDataCollection, MasterDataItem } from '../api/types';

const SAMPLE_IMPORT = JSON.stringify(
  {
    key: 'loanTerms',
    name: 'Loan Terms',
    tenantId: 'default',
    version: 0,
    items: [
      { id: 'T12', label: '12 tháng', value: '12', sortOrder: 1, favorite: false, attributes: {} },
      { id: 'T24', label: '24 tháng', value: '24', sortOrder: 2, favorite: false, attributes: {} },
      { id: 'T36', label: '36 tháng', value: '36', sortOrder: 3, favorite: true, attributes: {} },
    ],
  },
  null, 2,
);

export function MasterDataPanel({ identity }: { identity: Identity }) {
  const [collections, setCollections] = useState<MasterDataCollection[]>([]);
  const [selected, setSelected] = useState<MasterDataCollection | null>(null);
  const [suggestions, setSuggestions] = useState<MasterDataItem[]>([]);
  const [query, setQuery] = useState('');
  const [editor, setEditor] = useState(SAMPLE_IMPORT);
  const [mode, setMode] = useState('replace');
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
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

  const importCollection = async () => {
    setError(null);
    try {
      const imported = await masterDataApi.importCollection(identity, JSON.parse(editor), mode);
      setNotice(`Đã import ${imported.key} version ${imported.version} (${imported.items.length} item).`);
      await load();
      setSelected(imported);
    } catch (e) {
      setError(e instanceof SyntaxError ? 'JSON không hợp lệ: ' + e.message : describe(e));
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
    <div className="layout">
      <section className="card">
        <div className="row" style={{ justifyContent: 'space-between' }}>
          <h2>Master data collections</h2>
          <button className="btn secondary" onClick={() => void load()} disabled={loading}>
            {loading ? 'Đang tải…' : 'Tải lại'}
          </button>
        </div>
        {collections.length === 0 && <p className="muted">Chưa có collection nào trong tenant này.</p>}
        {collections.map((collection) => (
          <button
            key={collection.key}
            className={`def-item${collection.key === selected?.key ? ' selected' : ''}`}
            onClick={() => setSelected(collection)}
          >
            <span className="key">{collection.key}</span> <span className="badge">v{collection.version}</span>
            <span className="meta">
              <span>{collection.name ?? '—'}</span>
              <span>{collection.items.length} item</span>
            </span>
          </button>
        ))}
        <h3>Import collection (JSON)</h3>
        <div className="field">
          <label>Chế độ import</label>
          <select value={mode} onChange={(e) => setMode(e.target.value)}>
            <option value="replace">Replace — thay toàn bộ</option>
            <option value="merge">Merge — gộp theo id</option>
          </select>
        </div>
        <textarea rows={14} value={editor} onChange={(e) => setEditor(e.target.value)} />
        <div className="row" style={{ marginTop: 12 }}>
          <button className="btn" onClick={() => void importCollection()}>Import</button>
        </div>
      </section>

      <div>
        {error && <div className="alert error">{error}</div>}
        {notice && <div className="alert success">{notice}</div>}
        <section className="card">
          <h2>Items{selected ? ` — ${selected.key}` : ''}</h2>
          {selected && selected.items.length > 0 ? (
            <table>
              <thead><tr><th>Thứ tự</th><th>ID</th><th>Nhãn</th><th>Giá trị</th><th>Yêu thích</th></tr></thead>
              <tbody>
                {selected.items.map((item) => (
                  <tr key={item.id}>
                    <td>{item.sortOrder ?? '—'}</td>
                    <td><code>{item.id}</code></td>
                    <td>{item.label}</td>
                    <td>{item.value ?? '—'}</td>
                    <td>
                      <button className="btn secondary" onClick={() => void toggleFavorite(item)}>
                        {item.favorite ? '★ Đã thích' : '☆ Thích'}
                      </button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          ) : (
            <p className="muted">Chưa chọn collection hoặc collection trống.</p>
          )}
        </section>
        <section className="card" style={{ marginTop: 18 }}>
          <h2>Autocomplete (mô phỏng form select)</h2>
          <div className="field">
            <label>Gõ để tìm</label>
            <input placeholder="Ví dụ: tháng, bán, sản…" value={query} onChange={(e) => setQuery(e.target.value)} />
          </div>
          {suggestions.length === 0 ? (
            <p className="muted">Không có gợi ý.</p>
          ) : (
            <table>
              <thead><tr><th>Nhãn</th><th>Giá trị lưu</th><th /></tr></thead>
              <tbody>
                {suggestions.map((item) => (
                  <tr key={item.id}>
                    <td>{item.label}</td>
                    <td><code>{item.value ?? item.id}</code></td>
                    <td>{item.favorite ? <span className="badge success">favorite</span> : null}</td>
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
