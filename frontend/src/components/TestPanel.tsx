import { t as tr } from '../i18n';
import { useMemo, useState } from 'react';
import { api } from '../api/client';
import { ApiError, Identity, ServiceDefinition } from '../api/types';
import { PlayCircleOutlined } from '@ant-design/icons';
import { InlineError } from './ui';
import { Btn, SelectField, TextField } from '../ui';
interface Props {
  identity: Identity;
  definition: ServiceDefinition;
  initialOperation: string;
}

export function TestPanel({ identity, definition, initialOperation }: Props) {
  const operationKeys = Object.keys(definition.operations);
  const [operationKey, setOperationKey] = useState(
    operationKeys.includes(initialOperation) ? initialOperation : operationKeys[0],
  );
  const [values, setValues] = useState<Record<string, string>>({});
  const [result, setResult] = useState<unknown>(null);
  const [error, setError] = useState<string | null>(null);
  const [running, setRunning] = useState(false);

  const operation = definition.operations[operationKey];
  const inputs = useMemo(() => {
    const parsed: Record<string, unknown> = {};
    for (const param of operation?.inputParameters ?? []) {
      const raw = values[param.name];
      if (raw === undefined || raw === '') continue;
      if (['integer', 'long', 'double', 'decimal', 'float'].includes(param.type)) {
        parsed[param.name] = Number(raw);
      } else if (param.type === 'boolean') {
        parsed[param.name] = raw === 'true';
      } else if (param.type === 'object' || param.type === 'array') {
        try { parsed[param.name] = JSON.parse(raw); } catch { parsed[param.name] = raw; }
      } else {
        parsed[param.name] = raw;
      }
    }
    return parsed;
  }, [operation, values]);

  const run = async () => {
    setRunning(true);
    setError(null);
    setResult(null);
    try {
      setResult(await api.testOperation(identity, definition.key, operationKey, inputs));
    } catch (e) {
      setError(e instanceof ApiError ? `${e.errorCode}: ${e.message}` : String(e));
    } finally {
      setRunning(false);
    }
  };

  return (
    <section data-region="test.panel" className="card">
      <h2>{tr('common.test')}</h2>
      <div className="field">
        <label>{tr('common.operation')}</label>
        <SelectField aria-label={tr('common.operation')} value={operationKey} onChange={(e) => setOperationKey(e.target.value)}>
          {operationKeys.map((key) => <option key={key}>{key}</option>)}
        </SelectField>
      </div>
      {(operation?.inputParameters ?? []).map((param) => (
        <div className="field" key={param.name}>
          <label>
            {param.name} ({param.type}){param.required ? ' *' : ''}
          </label>
          {param.type === 'boolean' ? (
            <SelectField aria-label={param.name} value={values[param.name] ?? ''} onChange={(e) => setValues({ ...values, [param.name]: e.target.value })}>
              <option value="">—</option>
              <option value="true">true</option>
              <option value="false">false</option>
            </SelectField>
          ) : (
            <TextField aria-label={param.name}
              value={values[param.name] ?? ''}
              onChange={(e) => setValues({ ...values, [param.name]: e.target.value })}
              placeholder={param.type === 'object' || param.type === 'array' ? 'JSON' : param.name}
            />
          )}
        </div>
      ))}
      {(operation?.inputParameters ?? []).length === 0 && <p className="muted">{tr('serviceRegistry.noInputs')}</p>}
      <Btn variant="primary" onClick={run} disabled={running}>
        <><PlayCircleOutlined /> {running ? 'Run…' : 'Run'}</>
      </Btn>
      {error && (
        <InlineError error={error} onRetry={() => void run()}
          onDismiss={() => setError(null)} />
      )}
      {result !== null && (
        <>
          <h3>{tr('common.result')}</h3>
          <pre>{JSON.stringify(result, null, 2)}</pre>
        </>
      )}
    </section>
  );
}
