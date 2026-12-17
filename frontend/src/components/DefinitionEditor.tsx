import { useEffect, useMemo, useState } from 'react';
import {
  AuthType,
  OperationDefinition,
  OperationType,
  ParameterDef,
  ServiceDefinition,
  ServiceType,
} from '../api/types';
import { DeleteOutlined, PlusOutlined } from '@ant-design/icons';
import { Hint, IconBtn } from './ui';
import { useSaveAllRegistration } from './saveAll';

interface Props {
  initial: ServiceDefinition;
  saving: boolean;
  /** Trả Promise khi nhúng Design shell để save-all báo lỗi đúng tab. */
  onSave: (definition: ServiceDefinition) => void | Promise<void>;
  onCancel: () => void;
  saveTabId?: string;
  saveLabel?: string;
  onDirtyChange?: (dirty: boolean) => void;
}

const SERVICE_TYPES: ServiceType[] = ['REST', 'DATABASE', 'SCRIPT', 'BEAN', 'EXPRESSION'];
const AUTH_TYPES: AuthType[] = ['NONE', 'BASIC', 'BEARER', 'API_KEY', 'CUSTOM_HEADER', 'OAUTH2'];
const OPERATION_TYPES: OperationType[] = ['lookup', 'search', 'create', 'update', 'delete', 'execute'];
const PARAMETER_TYPES = ['string', 'integer', 'long', 'double', 'decimal', 'boolean', 'date', 'object', 'array'];
const METHODS = ['GET', 'POST', 'PUT', 'PATCH', 'DELETE'];

function emptyParameter(): ParameterDef {
  return { name: '', type: 'string', required: false, path: '' };
}

function emptyOperation(): OperationDefinition {
  return {
    key: '',
    type: 'execute',
    method: 'GET',
    pathTemplate: '',
    headers: {},
    bodyTemplate: '',
    inputParameters: [],
    outputParameters: [],
    errorParameters: [],
    script: '',
    beanName: '',
    sql: '',
  };
}

export function newDefinition(tenant: string): ServiceDefinition {
  return {
    key: '',
    name: '',
    type: 'REST',
    tenantId: tenant,
    version: 0,
    baseUrl: '',
    auth: { type: 'NONE' },
    allowedGroups: [],
    operations: { operation1: { ...emptyOperation(), key: 'operation1' } },
  };
}

function ParameterEditor({
  title,
  parameters,
  onChange,
}: {
  title: string;
  parameters: ParameterDef[];
  onChange: (parameters: ParameterDef[]) => void;
}) {
  const update = (index: number, patch: Partial<ParameterDef>) =>
    onChange(parameters.map((p, i) => (i === index ? { ...p, ...patch } : p)));
  return (
    <>
      <h3>{title}</h3>
      {parameters.map((param, index) => (
        <div className="param-row" key={index}>
          <div><label>Tên</label><input value={param.name} onChange={(e) => update(index, { name: e.target.value })} /></div>
          <div>
            <label>Kiểu</label>
            <select value={param.type} onChange={(e) => update(index, { type: e.target.value })}>
              {PARAMETER_TYPES.map((t) => <option key={t}>{t}</option>)}
            </select>
          </div>
          <div>
            <label>Bắt buộc</label>
            <select value={param.required ? 'yes' : 'no'} onChange={(e) => update(index, { required: e.target.value === 'yes' })}>
              <option value="no">—</option>
              <option value="yes">✓</option>
            </select>
          </div>
          <div><label>Path</label><input value={param.path ?? ''} placeholder="risk.tier" onChange={(e) => update(index, { path: e.target.value })} /></div>
          <IconBtn label="Xóa parameter" danger onClick={() => onChange(parameters.filter((_, i) => i !== index))}><DeleteOutlined /></IconBtn>
        </div>
      ))}
      <button className="btn secondary" onClick={() => onChange([...parameters, emptyParameter()])}>
        <PlusOutlined /> Param
      </button>
    </>
  );
}

export function DefinitionEditor({
  initial, saving, onSave, onCancel, saveTabId, saveLabel, onDirtyChange,
}: Props) {
  const [definition, setDefinition] = useState<ServiceDefinition>(() => structuredClone(initial));
  const operations = Object.values(definition.operations);

  const set = (patch: Partial<ServiceDefinition>) => setDefinition((d) => ({ ...d, ...patch }));
  const setAuth = (patch: Partial<NonNullable<ServiceDefinition['auth']>>) =>
    setDefinition((d) => ({ ...d, auth: { type: 'NONE', ...d.auth, ...patch } }));
  const setOperation = (index: number, patch: Partial<OperationDefinition>) => {
    const next = operations.map((op, i) => (i === index ? { ...op, ...patch } : op));
    set({ operations: Object.fromEntries(next.map((op) => [op.key || `operation${next.indexOf(op) + 1}`, op])) });
  };

  const baseline = useMemo(() => JSON.stringify(initial), [initial]);
  const dirty = JSON.stringify(definition) !== baseline;
  useEffect(() => { onDirtyChange?.(dirty); }, [dirty, onDirtyChange]);
  useSaveAllRegistration(saveTabId, saveLabel ?? initial.key, dirty,
    async () => { await save(); });
  const save = async (): Promise<void> => {
    const cleaned: ServiceDefinition = {
      ...definition,
      version: 0,
      allowedGroups: definition.allowedGroups.filter(Boolean),
      operations: Object.fromEntries(
        operations.map((op) => [
          op.key,
          {
            ...op,
            inputParameters: op.inputParameters.filter((p) => p.name),
            outputParameters: op.outputParameters.filter((p) => p.name),
            errorParameters: op.errorParameters.filter((p) => p.name),
          },
        ]),
      ),
    };
    await onSave(cleaned);
  };

  return (
    <section className="card">
      <h2>{initial.key ? `Sửa ${initial.key}` : 'Tạo service'}<Hint text="Deploy tạo version mới." /></h2>
      <div className="grid-3">
        <div className="field"><label>Key *</label><input value={definition.key} onChange={(e) => set({ key: e.target.value })} placeholder="customerService" /></div>
        <div className="field"><label>Tên</label><input value={definition.name ?? ''} onChange={(e) => set({ name: e.target.value })} /></div>
        <div className="field">
          <label>Loại</label>
          <select value={definition.type} onChange={(e) => set({ type: e.target.value as ServiceType })}>
            {SERVICE_TYPES.map((t) => <option key={t}>{t}</option>)}
          </select>
        </div>
      </div>
      <div className="grid-2">
        <div className="field"><label>Tenant</label><input value={definition.tenantId ?? 'default'} onChange={(e) => set({ tenantId: e.target.value })} /></div>
        <div className="field"><label>Groups<Hint text="Phân tách bằng dấu phẩy. Trống = tất cả." /></label>
          <input value={definition.allowedGroups.join(',')} onChange={(e) => set({ allowedGroups: e.target.value.split(',').map((s) => s.trim()) })} placeholder="finance,sales" />
        </div>
      </div>
      {definition.type === 'REST' && (
        <div className="field"><label>Base URL *</label><input value={definition.baseUrl ?? ''} onChange={(e) => set({ baseUrl: e.target.value })} placeholder="http://localhost:18080" /></div>
      )}

      <h3>Xác thực</h3>
      <div className="grid-3">
        <div className="field">
          <label>Auth type</label>
          <select value={definition.auth?.type ?? 'NONE'} onChange={(e) => setAuth({ type: e.target.value as AuthType })}>
            {AUTH_TYPES.map((t) => <option key={t}>{t}</option>)}
          </select>
        </div>
        {(definition.auth?.type === 'BASIC') && (
          <div className="field"><label>Username</label><input value={definition.auth?.username ?? ''} onChange={(e) => setAuth({ username: e.target.value })} /></div>
        )}
        {definition.auth && definition.auth.type !== 'NONE' && definition.auth.type !== 'OAUTH2' && (
          <div className="field"><label>Secret ref</label><input value={definition.auth?.secretRef ?? ''} onChange={(e) => setAuth({ secretRef: e.target.value })} placeholder="secret://api-token" /></div>
        )}
        {(definition.auth?.type === 'API_KEY' || definition.auth?.type === 'CUSTOM_HEADER') && (
          <div className="field"><label>Header</label><input value={definition.auth?.headerName ?? ''} onChange={(e) => setAuth({ headerName: e.target.value })} placeholder="X-Api-Key" /></div>
        )}
      </div>
      {definition.auth?.type === 'OAUTH2' && (
        <div className="grid-2">
          <div className="field"><label>Token URL</label><input value={definition.auth?.tokenUrl ?? ''} onChange={(e) => setAuth({ tokenUrl: e.target.value })} /></div>
          <div className="field"><label>Client ID</label><input value={definition.auth?.clientId ?? ''} onChange={(e) => setAuth({ clientId: e.target.value })} /></div>
          <div className="field"><label>Client secret ref</label><input value={definition.auth?.clientSecretRef ?? ''} onChange={(e) => setAuth({ clientSecretRef: e.target.value })} placeholder="secret://oauth-secret" /></div>
          <div className="field"><label>Scope</label><input value={definition.auth?.scope ?? ''} onChange={(e) => setAuth({ scope: e.target.value })} /></div>
          <div className="field"><label>Propagation</label>
            <select aria-label="Token propagation"
              value={definition.auth?.propagationMode ?? 'NONE'}
              onChange={(e) => setAuth({
                propagationMode: e.target.value as
                  NonNullable<typeof definition.auth>['propagationMode'],
              })}>
              <option value="NONE">Client credentials</option>
              <option value="ON_BEHALF_OF">On-behalf-of</option>
              <option value="TOKEN_EXCHANGE">Token exchange</option>
              <option value="PASSTHROUGH">Passthrough</option>
            </select>
          </div>
          <div className="field"><label>Audience</label><input value={definition.auth?.audience ?? ''} onChange={(e) => setAuth({ audience: e.target.value })} placeholder="api://…" /></div>
          <div className="field"><label>Exchange URL</label><input value={definition.auth?.tokenExchangeUrl ?? ''} onChange={(e) => setAuth({ tokenExchangeUrl: e.target.value })} /></div>
        </div>
      )}

      {operations.map((operation, index) => (
        <div key={index} style={{ borderTop: '1px solid var(--border)', marginTop: 18, paddingTop: 6 }}>
          <div className="row" style={{ justifyContent: 'space-between' }}>
            <h3>Operation {index + 1}</h3>
            {operations.length > 1 && (
              <IconBtn label="Xóa operation" danger onClick={() => {
                const next = operations.filter((_, i) => i !== index);
                set({ operations: Object.fromEntries(next.map((op) => [op.key, op])) });
              }}><DeleteOutlined /></IconBtn>
            )}
          </div>
          <div className="grid-3">
            <div className="field"><label>Key *</label><input value={operation.key} onChange={(e) => setOperation(index, { key: e.target.value })} /></div>
            <div className="field">
              <label>Loại</label>
              <select value={operation.type} onChange={(e) => setOperation(index, { type: e.target.value as OperationType })}>
                {OPERATION_TYPES.map((t) => <option key={t}>{t}</option>)}
              </select>
            </div>
            {definition.type === 'REST' && (
              <div className="field">
                <label>Method</label>
                <select value={operation.method ?? 'GET'} onChange={(e) => setOperation(index, { method: e.target.value })}>
                  {METHODS.map((m) => <option key={m}>{m}</option>)}
                </select>
              </div>
            )}
          </div>
          {definition.type === 'REST' && (
            <>
              <div className="field"><label>Path</label><input value={operation.pathTemplate ?? ''} onChange={(e) => setOperation(index, { pathTemplate: e.target.value })} placeholder="/customers/{customerId}" /></div>
              <div className="field"><label>Body</label><textarea rows={3} value={operation.bodyTemplate ?? ''} onChange={(e) => setOperation(index, { bodyTemplate: e.target.value })} placeholder={'{"customerId":"{{customerId}}"}'} /></div>
            </>
          )}
          {definition.type === 'SCRIPT' && (
            <div className="field"><label>Script<Hint text="SpEL, biến dạng #name." /></label><textarea rows={3} value={operation.script ?? ''} onChange={(e) => setOperation(index, { script: e.target.value })} placeholder="{'total': #amount * 1.21}" /></div>
          )}
          {definition.type === 'DATABASE' && (
            <div className="field"><label>SQL<Hint text="Chỉ SELECT, tham số :name." /></label><textarea rows={3} value={operation.sql ?? ''} onChange={(e) => setOperation(index, { sql: e.target.value })} /></div>
          )}
          {definition.type === 'BEAN' && (
            <div className="field"><label>Bean</label><input value={operation.beanName ?? ''} onChange={(e) => setOperation(index, { beanName: e.target.value })} /></div>
          )}
          {definition.type === 'EXPRESSION' && (
            <div className="field"><label>Expression</label><textarea rows={2} value={operation.script ?? ''} onChange={(e) => setOperation(index, { script: e.target.value })} /></div>
          )}
          <ParameterEditor title="Input" parameters={operation.inputParameters}
            onChange={(inputParameters) => setOperation(index, { inputParameters })} />
          <ParameterEditor title="Output" parameters={operation.outputParameters}
            onChange={(outputParameters) => setOperation(index, { outputParameters })} />
          <ParameterEditor title="Error" parameters={operation.errorParameters}
            onChange={(errorParameters) => setOperation(index, { errorParameters })} />
        </div>
      ))}
      <div className="row" style={{ marginTop: 18 }}>
        <button className="btn secondary" onClick={() => {
          const next = [...operations, { ...emptyOperation(), key: `operation${operations.length + 1}` }];
          set({ operations: Object.fromEntries(next.map((op) => [op.key, op])) });
        }}><PlusOutlined /> Operation</button>
        <span style={{ flex: 1 }} />
        <button className="btn secondary" onClick={onCancel}>Hủy</button>
        <button className="btn" onClick={() => void save().catch(() => undefined)} disabled={saving || !definition.key}>
          {saving ? 'Deploy…' : 'Deploy'}
        </button>
      </div>
    </section>
  );
}
