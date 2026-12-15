import { useMemo, useState } from 'react';
import { ServiceDefinition } from '../api/types';

interface Props {
  definitions: ServiceDefinition[];
  selectedKey: string | null;
  loading: boolean;
  onSelect: (definition: ServiceDefinition) => void;
  onRefresh: () => void;
  onCreate: () => void;
}

export function DefinitionList({ definitions, selectedKey, loading, onSelect, onRefresh, onCreate }: Props) {
  const [search, setSearch] = useState('');
  const filtered = useMemo(
    () =>
      definitions.filter(
        (d) =>
          d.key.toLowerCase().includes(search.toLowerCase()) ||
          (d.name ?? '').toLowerCase().includes(search.toLowerCase()),
      ),
    [definitions, search],
  );

  return (
    <section className="card">
      <div className="row" style={{ justifyContent: 'space-between' }}>
        <h2>Service definitions</h2>
        <div className="row">
          <button className="btn secondary" onClick={onRefresh} disabled={loading}>
            {loading ? 'Đang tải…' : 'Tải lại'}
          </button>
          <button className="btn" onClick={onCreate}>+ Tạo mới</button>
        </div>
      </div>
      <div className="field">
        <input placeholder="Tìm theo key hoặc tên…" value={search} onChange={(e) => setSearch(e.target.value)} />
      </div>
      {filtered.length === 0 && <p className="muted">Chưa có definition nào trong tenant này.</p>}
      {filtered.map((definition) => (
        <button
          key={definition.key}
          className={`def-item${definition.key === selectedKey ? ' selected' : ''}`}
          onClick={() => onSelect(definition)}
        >
          <span className="key">{definition.key}</span>{' '}
          <span className={`badge ${definition.type.toLowerCase()}`}>{definition.type}</span>{' '}
          <span className="badge">v{definition.version}</span>
          <span className="meta">
            <span>{definition.name ?? '—'}</span>
            <span>{Object.keys(definition.operations).length} operation</span>
            {definition.allowedGroups.length > 0 && <span>groups: {definition.allowedGroups.join(', ')}</span>}
          </span>
        </button>
      ))}
    </section>
  );
}
