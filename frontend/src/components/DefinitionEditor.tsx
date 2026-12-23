import { t as tr } from '../i18n';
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
import { Btn, SelectField, TextAreaField, TextField } from '../ui';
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
          <div><label>{tr('common.name60f6')}</label><TextField aria-label={tr('common.name60f6')} value={param.name} onChange={(e) => update(index, { name: e.target.value })} /></div>
          <div>
            <label>{tr('common.typec407')}</label>
            <SelectField aria-label={tr('common.typec407')} value={param.type} onChange={(e) => update(index, { type: e.target.value })}>
              {PARAMETER_TYPES.map((t) => <option key={t}>{t}</option>)}
            </SelectField>
          </div>
          <div>
            <label>{tr('common.required')}</label>
            <SelectField aria-label={tr('common.required')} value={param.required ? 'yes' : 'no'} onChange={(e) => update(index, { required: e.target.value === 'yes' })}>
              <option value="no">{tr('common.no')}</option>
              <option value="yes">{tr('form.yes')}</option>
            </SelectField>
          </div>
          <div><label>{tr('serviceRegistry.path')}</label><TextField aria-label={tr('serviceRegistry.path')} value={param.path ?? ''} placeholder={tr('serviceRegistry.riskTier')} onChange={(e) => update(index, { path: e.target.value })} /></div>
          <IconBtn label={tr('serviceRegistry.deleteParameter')} danger onClick={() => onChange(parameters.filter((_, i) => i !== index))}><DeleteOutlined /></IconBtn>
        </div>
      ))}
      <Btn variant="secondary" onClick={() => onChange([...parameters, emptyParameter()])}>
        <PlusOutlined /> {tr('serviceRegistry.param')}
      </Btn>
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
    <section data-region="definition.editor" className="card">
      <h2>{initial.key ? tr('common.edit6d35', [initial.key]) : tr('serviceRegistry.createService')}<Hint text={tr('serviceRegistry.deployCreatesANewVersion')} /></h2>
      <div className="grid-3">
        <div className="field"><label>{tr('serviceRegistry.key')}</label><TextField aria-label={tr('serviceRegistry.key')} value={definition.key} onChange={(e) => set({ key: e.target.value })} placeholder="customerService" /></div>
        <div className="field"><label>{tr('common.name60f6')}</label><TextField aria-label={tr('common.name60f6')} value={definition.name ?? ''} onChange={(e) => set({ name: e.target.value })} /></div>
        <div className="field">
          <label>{tr('common.kind')}</label>
          <SelectField aria-label={tr('common.kind')} value={definition.type} onChange={(e) => set({ type: e.target.value as ServiceType })}>
            {SERVICE_TYPES.map((t) => <option key={t}>{t}</option>)}
          </SelectField>
        </div>
      </div>
      <div className="grid-2">
        <div className="field"><label>{tr('common.tenant')}</label><TextField aria-label={tr('common.tenant')} value={definition.tenantId ?? 'default'} onChange={(e) => set({ tenantId: e.target.value })} /></div>
        <div className="field"><label>{tr('common.groups')}<Hint text={tr('serviceRegistry.commaSeparatedBlankAll')} /></label>
          <TextField aria-label={tr('common.groups')} value={definition.allowedGroups.join(',')} onChange={(e) => set({ allowedGroups: e.target.value.split(',').map((s) => s.trim()) })} placeholder={tr('serviceRegistry.financeSales')} />
        </div>
      </div>
      {definition.type === 'REST' && (
        <div className="field"><label>{tr('serviceRegistry.baseURLeaf5')}</label><TextField aria-label={tr('serviceRegistry.baseURLeaf5')} value={definition.baseUrl ?? ''} onChange={(e) => set({ baseUrl: e.target.value })} placeholder="http://localhost:18080" /></div>
      )}

      <h3>{tr('common.auth')}</h3>
      <div className="grid-3">
        <div className="field">
          <label>{tr('serviceRegistry.authType')}</label>
          <SelectField aria-label={tr('serviceRegistry.authType')} value={definition.auth?.type ?? 'NONE'} onChange={(e) => setAuth({ type: e.target.value as AuthType })}>
            {AUTH_TYPES.map((t) => <option key={t}>{t}</option>)}
          </SelectField>
        </div>
        {(definition.auth?.type === 'BASIC') && (
          <div className="field"><label>{tr('serviceRegistry.username')}</label><TextField aria-label={tr('serviceRegistry.username')} value={definition.auth?.username ?? ''} onChange={(e) => setAuth({ username: e.target.value })} /></div>
        )}
        {definition.auth && definition.auth.type !== 'NONE' && definition.auth.type !== 'OAUTH2' && (
          <div className="field"><label>{tr('common.secretRef')}</label><TextField aria-label={tr('common.secretRef')} value={definition.auth?.secretRef ?? ''} onChange={(e) => setAuth({ secretRef: e.target.value })} placeholder={tr('serviceRegistry.secretApiToken')} /></div>
        )}
        {(definition.auth?.type === 'API_KEY' || definition.auth?.type === 'CUSTOM_HEADER') && (
          <div className="field"><label>{tr('common.header')}</label><TextField aria-label={tr('common.header')} value={definition.auth?.headerName ?? ''} onChange={(e) => setAuth({ headerName: e.target.value })} placeholder={tr('serviceRegistry.xApiKey')} /></div>
        )}
      </div>
      {definition.auth?.type === 'OAUTH2' && (
        <div className="grid-2">
          <div className="field"><label>{tr('serviceRegistry.tokenURL')}</label><TextField aria-label={tr('serviceRegistry.tokenURL')} value={definition.auth?.tokenUrl ?? ''} onChange={(e) => setAuth({ tokenUrl: e.target.value })} /></div>
          <div className="field"><label>{tr('common.clientID')}</label><TextField aria-label={tr('common.clientID')} value={definition.auth?.clientId ?? ''} onChange={(e) => setAuth({ clientId: e.target.value })} /></div>
          <div className="field"><label>{tr('serviceRegistry.clientSecretRef')}</label><TextField aria-label={tr('serviceRegistry.clientSecretRef')} value={definition.auth?.clientSecretRef ?? ''} onChange={(e) => setAuth({ clientSecretRef: e.target.value })} placeholder={tr('serviceRegistry.secretOauthSecret')} /></div>
          <div className="field"><label>{tr('common.scope')}</label><TextField aria-label={tr('common.scope')} value={definition.auth?.scope ?? ''} onChange={(e) => setAuth({ scope: e.target.value })} /></div>
          <div className="field"><label>{tr('serviceRegistry.propagation')}</label>
            <SelectField aria-label={tr('serviceRegistry.tokenPropagation')}
              value={definition.auth?.propagationMode ?? 'NONE'}
              onChange={(e) => setAuth({
                propagationMode: e.target.value as
                  NonNullable<typeof definition.auth>['propagationMode'],
              })}>
              <option value="NONE">{tr('serviceRegistry.clientCredentials')}</option>
              <option value="ON_BEHALF_OF">{tr('serviceRegistry.onBehalfOf')}</option>
              <option value="TOKEN_EXCHANGE">{tr('serviceRegistry.tokenExchange')}</option>
              <option value="PASSTHROUGH">{tr('serviceRegistry.passthrough')}</option>
            </SelectField>
          </div>
          <div className="field"><label>{tr('common.audience')}</label><TextField aria-label={tr('common.audience')} value={definition.auth?.audience ?? ''} onChange={(e) => setAuth({ audience: e.target.value })} placeholder={tr('serviceRegistry.api')} /></div>
          <div className="field"><label>{tr('serviceRegistry.exchangeURL')}</label><TextField aria-label={tr('serviceRegistry.exchangeURL')} value={definition.auth?.tokenExchangeUrl ?? ''} onChange={(e) => setAuth({ tokenExchangeUrl: e.target.value })} /></div>
        </div>
      )}

      {operations.map((operation, index) => (
        <div key={index} style={{ borderTop: '1px solid var(--border)', marginTop: 18, paddingTop: 6 }}>
          <div className="row" style={{ justifyContent: 'space-between' }}>
            <h3>{tr('common.operation')} {index + 1}</h3>
            {operations.length > 1 && (
              <IconBtn label={tr('serviceRegistry.deleteOperation')} danger onClick={() => {
                const next = operations.filter((_, i) => i !== index);
                set({ operations: Object.fromEntries(next.map((op) => [op.key, op])) });
              }}><DeleteOutlined /></IconBtn>
            )}
          </div>
          <div className="grid-3">
            <div className="field"><label>{tr('serviceRegistry.key')}</label><TextField aria-label={tr('serviceRegistry.key')} value={operation.key} onChange={(e) => setOperation(index, { key: e.target.value })} /></div>
            <div className="field">
              <label>{tr('common.kind')}</label>
              <SelectField aria-label={tr('common.kind')} value={operation.type} onChange={(e) => setOperation(index, { type: e.target.value as OperationType })}>
                {OPERATION_TYPES.map((t) => <option key={t}>{t}</option>)}
              </SelectField>
            </div>
            {definition.type === 'REST' && (
              <div className="field">
                <label>{tr('common.method')}</label>
                <SelectField aria-label={tr('common.method')} value={operation.method ?? 'GET'} onChange={(e) => setOperation(index, { method: e.target.value })}>
                  {METHODS.map((m) => <option key={m}>{m}</option>)}
                </SelectField>
              </div>
            )}
          </div>
          {definition.type === 'REST' && (
            <>
              <div className="field"><label>{tr('serviceRegistry.path')}</label><TextField aria-label={tr('serviceRegistry.path')} value={operation.pathTemplate ?? ''} onChange={(e) => setOperation(index, { pathTemplate: e.target.value })} placeholder="/customers/{customerId}" /></div>
              <div className="field"><label>{tr('common.body')}</label><TextAreaField aria-label={tr('common.body')} mono rows={3} value={operation.bodyTemplate ?? ''} onChange={(e) => setOperation(index, { bodyTemplate: e.target.value })} placeholder={'{"customerId":"{{customerId}}"}'} /></div>
            </>
          )}
          {definition.type === 'SCRIPT' && (
            <div className="field"><label>{tr('common.script')}<Hint text={tr('serviceRegistry.spELVariablesAsName')} /></label><TextAreaField aria-label={tr('common.script')} mono rows={3} value={operation.script ?? ''} onChange={(e) => setOperation(index, { script: e.target.value })} placeholder={tr('serviceRegistry.totalAmount121')} /></div>
          )}
          {definition.type === 'DATABASE' && (
            <div className="field"><label>SQL<Hint text={tr('serviceRegistry.sELECTOnlyNameParameters')} /></label><TextAreaField aria-label="SQL" mono rows={3} value={operation.sql ?? ''} onChange={(e) => setOperation(index, { sql: e.target.value })} /></div>
          )}
          {definition.type === 'BEAN' && (
            <div className="field"><label>{tr('serviceRegistry.bean')}</label><TextField aria-label={tr('serviceRegistry.bean')} value={operation.beanName ?? ''} onChange={(e) => setOperation(index, { beanName: e.target.value })} /></div>
          )}
          {definition.type === 'EXPRESSION' && (
            <div className="field"><label>{tr('common.expression')}</label><TextAreaField aria-label={tr('common.expression')} mono rows={2} value={operation.script ?? ''} onChange={(e) => setOperation(index, { script: e.target.value })} /></div>
          )}
          <ParameterEditor title={tr('common.input')} parameters={operation.inputParameters}
            onChange={(inputParameters) => setOperation(index, { inputParameters })} />
          <ParameterEditor title={tr('common.output')} parameters={operation.outputParameters}
            onChange={(outputParameters) => setOperation(index, { outputParameters })} />
          <ParameterEditor title={tr('common.error')} parameters={operation.errorParameters}
            onChange={(errorParameters) => setOperation(index, { errorParameters })} />
        </div>
      ))}
      <div className="row" style={{ marginTop: 18 }}>
        <Btn variant="secondary" onClick={() => {
          const next = [...operations, { ...emptyOperation(), key: `operation${operations.length + 1}` }];
          set({ operations: Object.fromEntries(next.map((op) => [op.key, op])) });
        }}><PlusOutlined /> {tr('common.operation')}</Btn>
        <span style={{ flex: 1 }} />
        <Btn variant="secondary" onClick={onCancel}>{tr('common.cancel')}</Btn>
        <Btn variant="primary" onClick={() => void save().catch(() => undefined)} disabled={saving || !definition.key}>
          {saving ? 'Deploy…' : 'Deploy'}
        </Btn>
      </div>
    </section>
  );
}
