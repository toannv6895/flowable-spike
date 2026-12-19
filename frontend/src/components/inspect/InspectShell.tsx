import { t as tr } from '../../i18n';
import { useCallback, useEffect, useState } from 'react';
import {
  BugOutlined, DeleteOutlined, EditOutlined, PauseCircleOutlined,
  PlayCircleOutlined, ReloadOutlined, SafetyCertificateOutlined,
  StepForwardOutlined,
} from '@ant-design/icons';
import { Identity } from '../../api/types';
import {
  InspectDefinition, InspectDetail, InspectInstance, InspectTestModel,
  InspectTestResult, inspectApi,
} from './api';
import { canAccessInspect, formatValue, layoutDiagram, parseVariableValue } from './logic';

// Inspect: instance list + test run/test set bên trái; execution
// tree, diagram highlight, biến, trigger, breakpoint/step, timeline
// bên phải. Ít chữ, icon + nhãn ngắn; không UUID ở bề mặt chính.

function errorText(error: unknown): string {
  return error instanceof Error ? error.message : String(error);
}

export function InspectShell({ identity }: { identity: Identity }) {
  const allowed = canAccessInspect(identity.groups);
  const [instances, setInstances] = useState<InspectInstance[]>([]);
  const [definitions, setDefinitions] = useState<InspectDefinition[]>([]);
  const [testModels, setTestModels] = useState<InspectTestModel[]>([]);
  const [detail, setDetail] = useState<InspectDetail | null>(null);
  const [result, setResult] = useState<InspectTestResult | null>(null);
  const [query, setQuery] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [editing, setEditing] = useState<string | null>(null);
  const [editText, setEditText] = useState('');
  const [triggerName, setTriggerName] = useState('');

  const reload = useCallback(async () => {
    if (!allowed) return;
    try {
      const [list, defs, models] = await Promise.all([
        inspectApi.instances(identity, '', query),
        inspectApi.definitions(identity),
        inspectApi.testModels(identity),
      ]);
      setInstances(list.items);
      setDefinitions(defs.items);
      setTestModels(models.items);
      setError(null);
    } catch (e) {
      setError(errorText(e));
    }
  }, [identity, allowed, query]);

  useEffect(() => { void reload(); }, [reload]);

  const act = async (work: () => Promise<InspectDetail>) => {
    try {
      setDetail(await work());
      setError(null);
      void reload();
    } catch (e) {
      setError(errorText(e));
    }
  };

  if (!allowed) {
    return (
      <div className="hub-forbidden" role="alert">
        <SafetyCertificateOutlined aria-hidden />
        <strong>403</strong>
        <span className="muted">{tr('inspect.access')}</span>
      </div>
    );
  }

  const diagram = detail ? layoutDiagram(detail.diagram) : null;
  const breakpointIds = new Set(
    detail?.breakpoints.map((b) => b.activityId) ?? []);

  return (
    <div className="inspect-shell">
      <aside className="inspect-side">
        <div className="inspect-side-head">
          <strong>{tr('inspect.instances')}</strong>
          <button type="button" className="icon-btn" title={tr('common.retry')}
            onClick={() => void reload()}>
            <ReloadOutlined aria-hidden />
          </button>
        </div>
        <input className="inspect-search" value={query}
          placeholder={tr('inspect.search')}
          onChange={(e) => setQuery(e.target.value)} />
        <div className="inspect-list">
          {instances.map((instance) => (
            <button key={`${instance.type}-${instance.id}`} type="button"
              className={`inspect-row${detail?.id === instance.id ? ' active' : ''}`}
              onClick={() => void act(() => inspectApi.detail(
                identity, instance.type, instance.id))}>
              <span className="inspect-row-name">
                {instance.name ?? instance.definitionKey}
              </span>
              <span className={`inspect-chip ${instance.status ?? ''}`}>
                {instance.status}
              </span>
              <span className="muted inspect-row-sub">
                {instance.type}
                {instance.businessKey ? ` · ${instance.businessKey}` : ''}
              </span>
            </button>
          ))}
        </div>

        <div className="inspect-side-head">
          <strong>{tr('inspect.testRun')}</strong>
        </div>
        <div className="inspect-list">
          {definitions.map((definition) => (
            <div key={`${definition.type}-${definition.key}`}
              className="inspect-row static">
              <span className="inspect-row-name">{definition.name}</span>
              <button type="button" className="icon-btn"
                title={tr('inspect.run')}
                onClick={() => void act(() => inspectApi.startTestRun(
                  identity, definition.type, definition.key))}>
                <PlayCircleOutlined aria-hidden />
              </button>
              <span className="muted inspect-row-sub">
                {definition.type} · v{definition.version}
              </span>
            </div>
          ))}
        </div>

        <div className="inspect-side-head">
          <strong>{tr('inspect.testSets')}</strong>
        </div>
        <div className="inspect-list">
          {testModels.map((model) => (
            <div key={model.key} className="inspect-row static">
              <span className="inspect-row-name">{model.name}</span>
              <button type="button" className="icon-btn"
                title={tr('inspect.runTest')}
                onClick={async () => {
                  try {
                    setResult(await inspectApi.runTestModel(
                      identity, model.key));
                    setError(null);
                  } catch (e) {
                    setError(errorText(e));
                  }
                }}>
                <PlayCircleOutlined aria-hidden />
              </button>
              <span className="muted inspect-row-sub">
                {model.targetType} · {model.targetKey} · {model.tests}
              </span>
            </div>
          ))}
        </div>
      </aside>

      <main className="inspect-main">
        {error && <div className="inspect-error" role="alert">{error}</div>}

        {result && (
          <section className="inspect-card" aria-label={tr('inspect.testSets')}>
            <h3>
              <BugOutlined aria-hidden /> {result.name}
              <span className={`inspect-chip ${result.status}`}>
                {result.status} · {result.passed}✓ {result.failed}✗
                {result.skipped ? ` ${result.skipped}–` : ''}
              </span>
            </h3>
            {result.tests.map((test) => (
              <div key={test.key} className="inspect-test">
                <strong>{test.name}</strong>
                <span className={`inspect-chip ${test.status}`}>
                  {test.status}
                </span>
                <table className="inspect-table">
                  <thead>
                    <tr>
                      <th>{tr('inspect.name')}</th>
                      <th>{tr('inspect.expected')}</th>
                      <th>{tr('inspect.actual')}</th>
                      <th aria-label="ok" />
                    </tr>
                  </thead>
                  <tbody>
                    {test.assertions.map((assertion, index) => (
                      <tr key={index}>
                        <td>{assertion.name}</td>
                        <td>{formatValue(assertion.expected)}</td>
                        <td>{formatValue(assertion.actual)}</td>
                        <td>{assertion.passed ? '✓' : '✗'}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            ))}
          </section>
        )}

        {detail && (
          <>
            <section className="inspect-card">
              <h3>
                {detail.name ?? detail.definitionKey}
                <span className={`inspect-chip ${detail.status ?? ''}`}>
                  {detail.status}
                </span>
                {detail.currentActivities.length > 0 && (
                  <span className="muted">
                    {tr('inspect.current')}:{' '}
                    {detail.currentActivities.join(', ')}
                  </span>
                )}
              </h3>
              <div className="inspect-actions">
                <button type="button" disabled={!detail.canPause}
                  onClick={() => void act(() => inspectApi.step(
                    identity, detail.type, detail.id, 'pause'))}>
                  <PauseCircleOutlined aria-hidden /> {tr('inspect.pause')}
                </button>
                <button type="button" disabled={!detail.canResume}
                  onClick={() => void act(() => inspectApi.step(
                    identity, detail.type, detail.id, 'resume'))}>
                  <PlayCircleOutlined aria-hidden /> {tr('inspect.resume')}
                </button>
                <button type="button"
                  onClick={() => void act(() => inspectApi.step(
                    identity, detail.type, detail.id, 'step-job'))}>
                  <StepForwardOutlined aria-hidden /> {tr('inspect.stepJob')}
                </button>
                <button type="button"
                  onClick={() => void act(() => inspectApi.trigger(
                    identity, detail.type, detail.id, 'timer'))}>
                  {tr('inspect.timer')}
                </button>
                <input value={triggerName} placeholder={tr('inspect.name')}
                  onChange={(e) => setTriggerName(e.target.value)} />
                <button type="button"
                  onClick={() => void act(() => inspectApi.trigger(
                    identity, detail.type, detail.id, 'signal',
                    triggerName))}>
                  {tr('inspect.signal')}
                </button>
                <button type="button"
                  onClick={() => void act(() => inspectApi.trigger(
                    identity, detail.type, detail.id, 'message',
                    triggerName))}>
                  {tr('inspect.message')}
                </button>
                <button type="button"
                  onClick={() => void act(() => inspectApi.trigger(
                    identity, detail.type, detail.id, 'trigger'))}>
                  {tr('inspect.trigger')}
                </button>
                <button type="button" title={tr('inspect.deleteTest')}
                  onClick={async () => {
                    try {
                      await inspectApi.deleteTestInstance(
                        identity, detail.type, detail.id);
                      setDetail(null);
                      void reload();
                    } catch (e) {
                      setError(errorText(e));
                    }
                  }}>
                  <DeleteOutlined aria-hidden /> {tr('inspect.deleteTest')}
                </button>
              </div>
            </section>

            <section className="inspect-card" aria-label={tr('inspect.diagram')}>
              <h3>{tr('inspect.diagram')}</h3>
              {diagram && (
                <div className="inspect-diagram-wrap">
                  <svg className="inspect-diagram"
                    viewBox={`0 0 ${diagram.width} ${diagram.height}`}
                    role="img" aria-label={tr('inspect.diagram')}>
                    {diagram.placed.map((element) => (
                      <g key={element.id}
                        className={`inspect-node ${element.state}`}
                        onClick={() => void act(() => (
                          breakpointIds.has(element.id)
                            ? inspectApi.removeBreakpoint(identity,
                              detail.type, detail.id, element.id)
                            : inspectApi.addBreakpoint(identity,
                              detail.type, detail.id, element.id)))}>
                        <rect x={element.px} y={element.py}
                          width={element.pw} height={element.ph} rx={6} />
                        {breakpointIds.has(element.id) && (
                          <circle className="inspect-bp"
                            cx={element.px + 8} cy={element.py + 8} r={5} />
                        )}
                        <text x={element.px + element.pw / 2}
                          y={element.py + element.ph / 2}
                          textAnchor="middle" dominantBaseline="middle">
                          {element.name.length > 22
                            ? `${element.name.slice(0, 21)}…`
                            : element.name}
                        </text>
                      </g>
                    ))}
                  </svg>
                </div>
              )}
            </section>

            <div className="inspect-grid">
              <section className="inspect-card" aria-label={tr('inspect.tree')}>
                <h3>{tr('inspect.tree')}</h3>
                <ul className="inspect-tree">
                  {detail.executionTree.map((node, index) => (
                    <li key={index}>
                      <strong>
                        {formatValue(node.name
                          ?? (node.activityIds as string[] | undefined)
                            ?.join(', '))}
                      </strong>
                      <span className="muted">
                        {formatValue(node.state ?? '')}
                        {node.assignee
                          ? ` · ${formatValue(node.assignee)}` : ''}
                      </span>
                    </li>
                  ))}
                </ul>
                {detail.jobs.length > 0 && (
                  <>
                    <h3>{tr('inspect.jobs')}</h3>
                    <ul className="inspect-tree">
                      {detail.jobs.map((job, index) => (
                        <li key={index}>
                          {formatValue(job.elementName ?? job.elementId)}
                          <span className="muted">
                            {formatValue(job.handlerType ?? '')}
                          </span>
                        </li>
                      ))}
                    </ul>
                  </>
                )}
              </section>

              <section className="inspect-card"
                aria-label={tr('inspect.variables')}>
                <h3>{tr('inspect.variables')}</h3>
                <table className="inspect-table">
                  <tbody>
                    {detail.variables.map((variable) => (
                      <tr key={variable.name}>
                        <td><code>{variable.name}</code></td>
                        <td>
                          {editing === variable.name ? (
                            <input autoFocus value={editText}
                              onChange={(e) => setEditText(e.target.value)}
                              onKeyDown={(e) => {
                                if (e.key === 'Enter') {
                                  setEditing(null);
                                  void act(() => inspectApi.setVariable(
                                    identity, detail.type, detail.id,
                                    variable.name,
                                    parseVariableValue(editText)));
                                }
                                if (e.key === 'Escape') setEditing(null);
                              }} />
                          ) : formatValue(variable.value)}
                        </td>
                        <td>
                          <button type="button" className="icon-btn"
                            title={tr('inspect.variables')}
                            onClick={() => {
                              setEditing(variable.name);
                              setEditText(
                                typeof variable.value === 'string'
                                  ? variable.value
                                  : JSON.stringify(variable.value));
                            }}>
                            <EditOutlined aria-hidden />
                          </button>
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </section>
            </div>

            <section className="inspect-card"
              aria-label={tr('inspect.timeline')}>
              <h3>{tr('inspect.timeline')}</h3>
              <ol className="inspect-timeline">
                {detail.timeline.map((event, index) => (
                  <li key={index}>
                    <span className="muted">
                      {formatValue(event.time ?? '')}
                    </span>
                    <strong>{formatValue(event.label ?? '')}</strong>
                    <span className="muted">
                      {formatValue(event.state ?? event.kind ?? '')}
                      {event.actor ? ` · ${formatValue(event.actor)}` : ''}
                    </span>
                  </li>
                ))}
              </ol>
            </section>
          </>
        )}
      </main>
    </div>
  );
}
