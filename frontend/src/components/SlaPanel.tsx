import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { slaApi } from '../api/client';
import {
  ApiError,
  HolidayCalendar,
  Identity,
  SlaDashboard,
  SlaDefinition,
  SlaInstance,
  SlaValidationProblem,
} from '../api/types';
import {
  CheckCircleOutlined, ClockCircleOutlined, DashboardOutlined, FireOutlined,
  PauseCircleOutlined, PlayCircleOutlined, RedoOutlined, ReloadOutlined, WarningOutlined,
} from '@ant-design/icons';
import { remainingLabel, slaKpiCards } from './slaDashboardLogic';
import { Hint, IconBtn } from './ui';
import { Select } from 'antd';
import { DeleteOutlined, PlusOutlined } from '@ant-design/icons';
import { AssignmentTargetPicker } from './assignment/AssignmentTargetPicker';
import type { SlaAssignmentKind } from './assignment/assignmentTarget';
import {
  addSlaAssignment, listSlaAssignments, removeSlaAssignment,
  setSlaAssignment,
} from './assignment/slaAssignment';
import { useSaveAllRegistration } from './saveAll';

const SAMPLE_DEFINITION = JSON.stringify(
  {
    key: 'loanApplicationSLA',
    name: 'Loan Application SLA',
    slaType: 'all',
    businessCalendarType: 'working_week',
    businessCalendarValue: 'standard',
    holidayCalendarKey: 'vn-holidays',
    completionDueDateValue: '4',
    completionDueDateTimeUnit: 'hour',
    inProgressStartDueDateValue: '1',
    inProgressStartDueDateTimeUnit: 'hour',
    inProgressStartOnClaim: false,
    suspendAllowed: true,
    suspendAllowedRoles: ['assignee', 'owner'],
    suspendTimeLimitConfig: { type: 'relatedToCompletion', value: '2', unit: 'hour' },
    initializationDefinitions: [],
    assignmentDefinitions: [],
    escalationDefinitions: [
      {
        stepId: 'esc-1',
        escalationType: 'completion',
        escalationRelativeType: 'before',
        escalationTimeValue: '1',
        escalationTimeUnit: 'hour',
        action: 'priority',
        condition: '',
        actionConfig: { priorityPayload: { value: 90 } },
      },
    ],
    completionDefinitions: [],
  },
  null,
  2,
);

const SAMPLE_CSV = [
  'name,month,day,year,recurring,offStart,offEnd',
  'Tet Nguyen Dan,1,1,,true,,',
  'Half day before holiday,12,24,2026,false,12:00,17:00',
].join('\n');

/**
 * SLA management tab: definitions (JSON editor + validate), holiday
 * calendars (CSV import) and running instances. Management endpoints need
 * the access-slas group in the identity bar.
 */
export function SlaPanel({ identity, saveTabId, saveLabel, onDirtyChange }: {
  identity: Identity;
  saveTabId?: string;
  saveLabel?: string;
  onDirtyChange?: (dirty: boolean) => void;
}) {
  const [definitions, setDefinitions] = useState<SlaDefinition[]>([]);
  const [calendars, setCalendars] = useState<HolidayCalendar[]>([]);
  const [instances, setInstances] = useState<SlaInstance[]>([]);
  const [dashboard, setDashboard] = useState<SlaDashboard | null>(null);
  const [editor, setEditor] = useState(SAMPLE_DEFINITION);
  const [baseline, setBaseline] = useState(SAMPLE_DEFINITION);
  const [problems, setProblems] = useState<SlaValidationProblem[]>([]);
  const [calendarKey, setCalendarKey] = useState('vn-holidays');
  const [csv, setCsv] = useState(SAMPLE_CSV);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [loading, setLoading] = useState(false);

  const describe = (e: unknown) => (e instanceof ApiError ? `${e.errorCode}: ${e.message}` : String(e));

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const [defs, cals, insts, dash] = await Promise.all([
        slaApi.listDefinitions(identity),
        slaApi.listHolidayCalendars(identity),
        slaApi.listInstances(identity),
        slaApi.dashboard(identity),
      ]);
      setDefinitions(defs);
      setCalendars(cals);
      setInstances(insts);
      setDashboard(dash);
    } catch (e) {
      setError(`${describe(e)} (cần group "access-slas")`);
    } finally {
      setLoading(false);
    }
  }, [identity]);

  useEffect(() => { void load(); }, [load]);

  const parseEditor = (): { key: string } & Record<string, unknown> =>
    JSON.parse(editor) as { key: string } & Record<string, unknown>;

  // Assignment/escalation target picker ghi thẳng vào JSON editor.
  const editorDoc = useMemo(() => {
    try {
      return JSON.parse(editor) as Record<string, unknown>;
    } catch {
      return null;
    }
  }, [editor]);
  const slaAssignments = useMemo(
    () => (editorDoc ? listSlaAssignments(editorDoc) : []), [editorDoc]);
  const writeDoc = (doc: Record<string, unknown>) =>
    setEditor(JSON.stringify(doc, null, 2));

  const validate = async () => {
    setError(null);
    try {
      const definition = parseEditor();
      const result = await slaApi.validateDefinition(identity, definition.key || 'x', definition);
      setProblems(result.validations);
      setNotice(result.validationStatus === 'valid' ? 'Hợp lệ.' : null);
    } catch (e) {
      setError(describe(e));
    }
  };

  const dirty = editor !== baseline;
  useEffect(() => { onDirtyChange?.(dirty); }, [dirty, onDirtyChange]);
  const editorRef = useRef(editor);
  editorRef.current = editor;
  const deployCore = async () => {
    const text = editorRef.current;
    const deployed = await slaApi.deployDefinition(
      identity, JSON.parse(text) as { key: string } & Record<string, unknown>);
    setNotice(`Đã deploy ${deployed.key} v${deployed.version}.`);
    setProblems([]);
    setBaseline(text);
    await load();
  };
  useSaveAllRegistration(saveTabId, saveLabel ?? 'SLA', dirty, deployCore);
  const deploy = async () => {
    setError(null);
    try {
      await deployCore();
    } catch (e) {
      setError(e instanceof SyntaxError ? 'JSON không hợp lệ: ' + e.message : describe(e));
    }
  };

  const importCsv = async () => {
    setError(null);
    try {
      const calendar = await slaApi.importHolidays(identity, calendarKey, 'csv', csv);
      setNotice(`Đã import ${calendar.holidays.length} ngày · ${calendar.key} v${calendar.version}.`);
      await load();
    } catch (e) {
      setError(describe(e));
    }
  };

  const instanceAction = async (action: 'start' | 'suspend' | 'resume', id: number) => {
    setError(null);
    try {
      if (action === 'start') await slaApi.startProgress(identity, id);
      if (action === 'suspend') await slaApi.suspend(identity, id);
      if (action === 'resume') await slaApi.resume(identity, id);
      await load();
    } catch (e) {
      setError(describe(e));
    }
  };


  const kpiIcon = (key: string) => {
    switch (key) {
      case 'active': return <PlayCircleOutlined />;
      case 'atRisk': return <ClockCircleOutlined />;
      case 'breached': return <FireOutlined />;
      case 'completed': return <CheckCircleOutlined />;
      default: return <DashboardOutlined />;
    }
  };

  const fmt = (value?: string | null) => (value ? new Date(value).toLocaleString() : '—');

  return (
    <div className="panel">
      {error && <div className="alert error">{error}</div>}
      {notice && <div className="alert success">{notice}</div>}

      {dashboard && (
        <section aria-label="SLA dashboard" className="sla-dashboard">
          <div className="sla-kpis">
            {slaKpiCards(dashboard).map((card) => (
              <div key={card.key} className={`sla-kpi ${card.tone}`} title={card.label}>
                <span className="sla-kpi-icon">{kpiIcon(card.key)}</span>
                <span className="sla-kpi-value">{card.value}</span>
                <span className="sla-kpi-label">{card.label}</span>
              </div>
            ))}
            <div className="sla-kpi neutral" title="Breach rate">
              <span className="sla-kpi-icon"><WarningOutlined /></span>
              <span className="sla-kpi-value">{dashboard.kpis.breachRatePercent}%</span>
              <span className="sla-kpi-label">Breach</span>
            </div>
          </div>
          {dashboard.byDefinition.length > 0 && (
            <table aria-label="SLA by definition">
              <thead>
                <tr><th>SLA</th><th>Total</th><th>Active</th><th>At risk</th><th>Breached</th><th>Done</th></tr>
              </thead>
              <tbody>
                {dashboard.byDefinition.map((row) => (
                  <tr key={row.definitionKey}>
                    <td>{row.definitionKey}</td><td>{row.total}</td><td>{row.active}</td>
                    <td>{row.atRisk}</td><td>{row.breached}</td><td>{row.completed}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
          {dashboard.atRisk.length > 0 && (
            <ul className="sla-atrisk" aria-label="At risk">
              {dashboard.atRisk.map((risk) => (
                <li key={risk.instanceId}>
                  <WarningOutlined /> {risk.definitionKey} · {risk.scopeType} {risk.scopeId}
                  {' '}· {risk.dueKind.toLowerCase()} {fmt(risk.dueAt)}
                  {' '}<strong>{remainingLabel(risk.minutesRemaining)}</strong>
                </li>
              ))}
            </ul>
          )}
        </section>
      )}

      <div className="row" style={{ justifyContent: 'space-between' }}>
        <h2>Definitions<Hint text="Quản trị SLA cần group access-slas." /></h2>
        <IconBtn label="Tải lại" onClick={() => void load()} disabled={loading}>
          <ReloadOutlined spin={loading} />
        </IconBtn>
      </div>
      {loading ? <p className="muted">Đang tải…</p> : definitions.length === 0 ? (
        <p className="muted">Chưa có SLA.</p>
      ) : (
        <ul>
          {definitions.map((d) => (
            <li key={d.key}>
              <button onClick={() => { const text = JSON.stringify(d, null, 2); setEditor(text); setBaseline(text); }}>{d.key}</button>
              {' '}v{d.version} · {d.slaType} · {d.businessCalendarType}
              {d.businessCalendarValue ? `/${d.businessCalendarValue}` : ''}
              {' '}· {d.completionDueDateValue ?? '—'} {d.completionDueDateTimeUnit ?? ''}
            </li>
          ))}
        </ul>
      )}

      {editorDoc && (
        <section aria-label="SLA assignment" className="sla-assignment">
          <div className="row" style={{ gap: 8, alignItems: 'center' }}>
            <strong>Assignment</strong>
            <button type="button" className="assignment-add-fallback"
              aria-label="Add SLA assignment"
              onClick={() => writeDoc(addSlaAssignment(
                editorDoc, 'assignmentDefinitions'))}>
              <PlusOutlined aria-hidden /> Assignment
            </button>
            <button type="button" className="assignment-add-fallback"
              aria-label="Add SLA escalation assignment"
              onClick={() => writeDoc(addSlaAssignment(
                editorDoc, 'escalationDefinitions'))}>
              <PlusOutlined aria-hidden /> Escalation
            </button>
          </div>
          {slaAssignments.map((location) => (
            <div key={`${location.section}-${location.stepIndex}-${location.entryIndex}`}
              className="sla-assignment-row">
              <span className="badge">
                {location.section === 'escalationDefinitions'
                  ? `escalation${location.stepId ? ` ${location.stepId}` : ''}`
                  : location.section.replace('Definitions', '')}
              </span>
              <Select<SlaAssignmentKind>
                aria-label="SLA assignment kind"
                value={location.kind}
                onChange={(kind) => location.target && writeDoc(
                  setSlaAssignment(editorDoc, location, kind, location.target))}
                options={(['assignee', 'owner', 'candidateGroups',
                  'candidateUsers', 'participantGroups', 'participantUsers',
                  'watcherGroups', 'watcherUsers'] as SlaAssignmentKind[])
                  .map((kind) => ({ value: kind, label: kind }))}
              />
              <AssignmentTargetPicker
                identity={identity}
                value={location.target}
                allowClear={false}
                ariaLabel="SLA assignment target"
                onChange={(target) => target && writeDoc(setSlaAssignment(
                  editorDoc, location, location.kind, target))}
              />
              <button type="button" className="assignment-clear"
                aria-label="Remove SLA assignment" title="Remove"
                onClick={() => writeDoc(removeSlaAssignment(editorDoc, location))}>
                <DeleteOutlined aria-hidden />
              </button>
            </div>
          ))}
        </section>
      )}
      <textarea aria-label="SLA JSON" value={editor} onChange={(e) => setEditor(e.target.value)} rows={24} cols={100} />
      <div>
        <button className="btn secondary" onClick={() => void validate()}>Validate</button>{' '}
        <button className="btn" onClick={() => void deploy()}>Deploy</button>
      </div>
      {problems.length > 0 && (
        <ul className="alert error">
          {problems.map((p, i) => <li key={i}>{p.problemId}: {p.description}</li>)}
        </ul>
      )}

      <h2>Holidays</h2>
      {calendars.length === 0 && <p className="muted">Chưa có lịch lễ.</p>}
      <ul>
        {calendars.map((c) => (
          <li key={c.key}>{c.key} v{c.version} · {c.holidays.length} ngày</li>
        ))}
      </ul>
      <label>
        Key{' '}
        <input aria-label="Calendar key" value={calendarKey} onChange={(e) => setCalendarKey(e.target.value)} />
      </label>
      <textarea aria-label="Holiday CSV" value={csv} onChange={(e) => setCsv(e.target.value)} rows={5} cols={100} />
      <div><button className="btn" onClick={() => void importCsv()}>Import</button></div>

      <h2>Instances</h2>
      {instances.length === 0 ? <p className="muted">Chưa có instance.</p> : (
      <table>
        <thead>
          <tr>
            <th>ID</th><th>SLA</th><th>Scope</th><th>State</th>
            <th>React</th><th>Complete</th><th>Breach</th><th />
          </tr>
        </thead>
        <tbody>
          {instances.map((i) => (
            <tr key={i.id}>
              <td>{i.id}</td>
              <td>{i.definitionKey} v{i.definitionVersion}</td>
              <td>{i.scopeType} {i.scopeId}</td>
              <td><span className={`status-dot ${/breach|fail/i.test(i.state) ? 'new' : /suspend|pause/i.test(i.state) ? 'dirty' : 'clean'}`}
                role="img" aria-label={i.state} title={i.state} /> {i.state}</td>
              <td>{fmt(i.reactionDue)}</td>
              <td>{fmt(i.completionDue)}</td>
              <td>{(i.reactionBreached || i.completionBreached)
              ? <span title={[i.reactionBreached && 'reaction', i.completionBreached && 'completion'].filter(Boolean).join(', ')}
                  aria-label="Breached"><WarningOutlined /></span>
              : '—'}</td>
              <td>
                <IconBtn label="Start" onClick={() => void instanceAction('start', i.id)}><PlayCircleOutlined /></IconBtn>{' '}
                <IconBtn label="Suspend" onClick={() => void instanceAction('suspend', i.id)}><PauseCircleOutlined /></IconBtn>{' '}
                <IconBtn label="Resume" onClick={() => void instanceAction('resume', i.id)}><RedoOutlined /></IconBtn>
              </td>
            </tr>
          ))}
        </tbody>
      </table>
      )}
    </div>
  );
}
