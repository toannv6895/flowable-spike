import { t as tr } from '../i18n';
import { useMemo, useState } from 'react';
import { ServiceDefinition } from '../api/types';
import { PlusOutlined, ReloadOutlined } from '@ant-design/icons';
import { IconBtn } from './ui';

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
        <h2>{tr('serviceRegistry.services')}</h2>
        <div className="row">
          <IconBtn label={tr('common.refresh')} onClick={onRefresh} disabled={loading}>
            <ReloadOutlined spin={loading} />
          </IconBtn>
          <button className="btn" onClick={onCreate}><PlusOutlined /> {tr('common.create')}</button>
        </div>
      </div>
      <div className="field">
        <input placeholder={tr('serviceRegistry.searchKeyName')} aria-label={tr('serviceRegistry.searchServices')} value={search} onChange={(e) => setSearch(e.target.value)} />
      </div>
      {filtered.length === 0 && <p className="muted">{tr('serviceRegistry.noServicesYet')}</p>}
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
            <span>{Object.keys(definition.operations).length} op</span>
            {definition.allowedGroups.length > 0 && <span title={tr('common.groups')}>{definition.allowedGroups.join(', ')}</span>}
          </span>
        </button>
      ))}
    </section>
  );
}
