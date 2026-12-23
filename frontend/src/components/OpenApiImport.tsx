import { t as tr } from '../i18n';
import { useState } from 'react';
import { api } from '../api/client';
import { ApiError, Identity, ServiceDefinition } from '../api/types';
import { Hint, InlineError } from './ui';
import { Btn, TextAreaField, TextField } from '../ui';
interface Props {
  identity: Identity;
  onImported: (definition: ServiceDefinition) => void;
}

const SAMPLE = JSON.stringify(
  {
    openapi: '3.0.0',
    info: { title: tr('serviceRegistry.customerAPI'), version: '1.0.0' },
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
    <section data-region="openapi.import" className="card">
      <h2>{tr('serviceRegistry.openAPI')}<Hint text={tr('serviceRegistry.eachPathMethodBecomesAnOperationDeploys')} /></h2>
      <div className="field">
        <label>{tr('serviceRegistry.key')}</label>
        <TextField aria-label={tr('serviceRegistry.key')} value={key} onChange={(e) => setKey(e.target.value)} placeholder="customerApiService" />
      </div>
      <div className="field">
        <label>JSON</label>
        <TextAreaField aria-label="JSON" mono rows={16} value={document} onChange={(e) => setDocument(e.target.value)} />
      </div>
      {error && (
          <InlineError error={error}
            onDismiss={() => setError(null)} />
        )}
      <Btn variant="primary" onClick={run} disabled={importing || !key}>
        {importing ? 'Import…' : 'Import'}
      </Btn>
    </section>
  );
}
