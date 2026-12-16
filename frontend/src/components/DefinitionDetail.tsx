import { ParameterDef, ServiceDefinition } from '../api/types';
import { CheckOutlined, DeleteOutlined, EditOutlined, PlayCircleOutlined } from '@ant-design/icons';
import { IconBtn } from './ui';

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
          <tr><th>Tên</th><th>Kiểu</th><th>Bắt buộc</th><th>Path</th></tr>
        </thead>
        <tbody>
          {parameters.map((param) => (
            <tr key={param.name}>
              <td><code>{param.name}</code></td>
              <td>{param.type}</td>
              <td>{param.required ? <CheckOutlined aria-label="Bắt buộc" /> : '—'}</td>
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
    <section className="card">
      <div className="row" style={{ justifyContent: 'space-between' }}>
        <h2>
          {definition.key} <span className={`badge ${definition.type.toLowerCase()}`}>{definition.type}</span>{' '}
          <span className="badge">v{definition.version}</span>
        </h2>
        <div className="row">
          <IconBtn label="Sửa (deploy version mới)" onClick={onEdit}><EditOutlined /></IconBtn>
          <IconBtn label="Xóa" danger onClick={onDelete}><DeleteOutlined /></IconBtn>
        </div>
      </div>
      <table>
        <tbody>
          <tr><th>Tên</th><td>{definition.name ?? '—'}</td></tr>
          <tr><th>Tenant</th><td>{definition.tenantId ?? 'default'}</td></tr>
          {definition.baseUrl && <tr><th>Base URL</th><td><code>{definition.baseUrl}</code></td></tr>}
          <tr><th>Auth</th><td>{definition.auth?.type ?? 'NONE'}{definition.auth?.secretRef ? <> · <code>{definition.auth.secretRef}</code></> : null}</td></tr>
          <tr><th>Groups</th><td>{definition.allowedGroups.length ? definition.allowedGroups.join(', ') : 'Tất cả'}</td></tr>
        </tbody>
      </table>

      {Object.values(definition.operations).map((operation) => (
        <div key={operation.key}>
          <div className="row" style={{ justifyContent: 'space-between', marginTop: 18 }}>
            <h3 style={{ margin: 0 }}>
              {operation.method && <span className="badge method">{operation.method}</span>}{' '}
              <code>{operation.key}</code> <span className="badge">{operation.type}</span>
            </h3>
            <button className="btn" onClick={() => onTest(operation.key)}><PlayCircleOutlined /> Test</button>
          </div>
          {operation.pathTemplate && <p className="muted">Path: <code>{operation.pathTemplate}</code></p>}
          {operation.bodyTemplate && <p className="muted">Body: <code>{operation.bodyTemplate}</code></p>}
          {operation.script && <p className="muted">Script: <code>{operation.script}</code></p>}
          {operation.sql && <p className="muted">SQL: <code>{operation.sql}</code></p>}
          {operation.beanName && <p className="muted">Bean: <code>{operation.beanName}</code></p>}
          <ParameterTable title="Input" parameters={operation.inputParameters} />
          <ParameterTable title="Output" parameters={operation.outputParameters} />
          {operation.errorParameters.length > 0 && (
            <ParameterTable title="Error" parameters={operation.errorParameters} />
          )}
        </div>
      ))}
    </section>
  );
}
