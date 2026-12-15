import { useState } from 'react';
import { api } from '../api/client';
import { ApiError, Identity, ServiceDefinition } from '../api/types';

interface Props {
  identity: Identity;
  onImported: (definition: ServiceDefinition) => void;
}

const SAMPLE = JSON.stringify(
  {
    openapi: '3.0.0',
    info: { title: 'Customer API', version: '1.0.0' },
    servers: [{ url: 'http://localhost:18080' }],
    paths: {
      '/customers/search': {
        get: {
          operationId: 'searchCustomers',
          parameters: [{ name: 'q', required: false, schema: { type: 'string' } }],
        },
      },
    },
  },
  null,
  2,
);

export function OpenApiImport({ identity, onImported }: Props) {
  const [key, setKey] = useState('');
  const [document, setDocument] = useState(SAMPLE);
  const [error, setError] = useState<string | null>(null);
  const [importing, setImporting] = useState(false);

  const run = async () => {
    setImporting(true);
    setError(null);
    try {
      onImported(await api.importOpenApi(identity, key, document));
    } catch (e) {
      setError(e instanceof ApiError ? `${e.errorCode}: ${e.message}` : String(e));
    } finally {
      setImporting(false);
    }
  };

  return (
    <section className="card">
      <h2>Import OpenAPI thành service definition</h2>
      <p className="muted">
        Mỗi path/method trong tài liệu OpenAPI 3 trở thành một operation; definition được deploy ngay sau khi import.
      </p>
      <div className="field">
        <label>Service key *</label>
        <input value={key} onChange={(e) => setKey(e.target.value)} placeholder="customerApiService" />
      </div>
      <div className="field">
        <label>Tài liệu OpenAPI JSON</label>
        <textarea rows={16} value={document} onChange={(e) => setDocument(e.target.value)} />
      </div>
      {error && <div className="alert error">{error}</div>}
      <button className="btn" onClick={run} disabled={importing || !key}>
        {importing ? 'Đang import…' : 'Import & deploy'}
      </button>
    </section>
  );
}
