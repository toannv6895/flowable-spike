import { t as tr } from '../i18n';
import { ParameterDef, ServiceDefinition } from '../api/types';
import { CheckOutlined, DeleteOutlined, EditOutlined, PlayCircleOutlined } from '@ant-design/icons';
import { IconBtn } from './ui';
import { Btn } from '../ui';
interface Props {
  definition: ServiceDefinition;
  onEdit: () => void;
  onDelete: () => void;
  onTest: (operationKey: string) => void;
}

function ParameterTable({ title, parameters }: { title: string; parameters: ParameterDef[] }) {
  if (parameters.length === 0) {
    return (
      <>
        <h3>{title}</h3>
        <p className="muted">—</p>
      </>
    );
  }
  return (
    <>
      <h3>{title}</h3>
      <table>
        <thead>
          <tr><th>{tr('common.name60f6')}</th><th>{tr('common.typec407')}</th><th>{tr('common.required')}</th><th>{tr('serviceRegistry.path')}</th></tr>
        </thead>
        <tbody>
          {parameters.map((param) => (
            <tr key={param.name}>
              <td><code>{param.name}</code></td>
              <td>{param.type}</td>
              <td>{param.required ? <CheckOutlined aria-label={tr('common.required')} /> : '—'}</td>
              <td>{param.path ? <code>{param.path}</code> : '—'}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </>
  );
}

export function DefinitionDetail({ definition, onEdit, onDelete, onTest }: Props) {
  return (
    <section data-region="definition.detail" className="card">
      {/* Tên/key/version ở shell header; ở đây chỉ type + action. */}
      <div className="editor-action-row">
        <span className="editor-action-meta">
          <span className={`badge ${definition.type.toLowerCase()}`}>{definition.type}</span>
        </span>
        <IconBtn label={tr('serviceRegistry.editDeployNewVersion')} onClick={onEdit}><EditOutlined /></IconBtn>
        <IconBtn label={tr('common.deletec58b')} danger onClick={onDelete}><DeleteOutlined /></IconBtn>
      </div>
      <table>
        <tbody>
          <tr><th>{tr('common.tenant')}</th><td>{definition.tenantId ?? 'default'}</td></tr>
          {definition.baseUrl && <tr><th>{tr('serviceRegistry.baseURL')}</th><td><code>{definition.baseUrl}</code></td></tr>}
          <tr><th>{tr('common.auth')}</th><td>{definition.auth?.type ?? 'NONE'}{definition.auth?.secretRef ? <> · <code>{definition.auth.secretRef}</code></> : null}</td></tr>
          <tr><th>{tr('common.groups')}</th><td>{definition.allowedGroups.length ? definition.allowedGroups.join(', ') : tr('common.all')}</td></tr>
        </tbody>
      </table>

      {Object.values(definition.operations).map((operation) => (
        <div key={operation.key}>
          <div className="row" style={{ justifyContent: 'space-between', marginTop: 18 }}>
            <h3 style={{ margin: 0 }}>
              {operation.method && <span className="badge method">{operation.method}</span>}{' '}
              <code>{operation.key}</code> <span className="badge">{operation.type}</span>
            </h3>
            <Btn variant="primary" onClick={() => onTest(operation.key)}><PlayCircleOutlined /> {tr('common.test')}</Btn>
          </div>
          {operation.pathTemplate && <p className="muted">{tr('common.path')} <code>{operation.pathTemplate}</code></p>}
          {operation.bodyTemplate && <p className="muted">{tr('serviceRegistry.body')} <code>{operation.bodyTemplate}</code></p>}
          {operation.script && <p className="muted">{tr('serviceRegistry.script')} <code>{operation.script}</code></p>}
          {operation.sql && <p className="muted">{tr('serviceRegistry.sQL')} <code>{operation.sql}</code></p>}
          {operation.beanName && <p className="muted">{tr('serviceRegistry.beanca85')} <code>{operation.beanName}</code></p>}
          <ParameterTable title={tr('common.input')} parameters={operation.inputParameters} />
          <ParameterTable title={tr('common.output')} parameters={operation.outputParameters} />
          {operation.errorParameters.length > 0 && (
            <ParameterTable title={tr('common.error')} parameters={operation.errorParameters} />
          )}
        </div>
      ))}
    </section>
  );
}
