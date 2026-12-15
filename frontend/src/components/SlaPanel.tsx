import { useCallback, useEffect, useState } from 'react';
import { slaApi } from '../api/client';
import {
  ApiError,
  HolidayCalendar,
  Identity,
  SlaDefinition,
  SlaInstance,
  SlaValidationProblem,
} from '../api/types';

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
export function SlaPanel({ identity }: { identity: Identity }) {
  const [definitions, setDefinitions] = useState<SlaDefinition[]>([]);
  const [calendars, setCalendars] = useState<HolidayCalendar[]>([]);
  const [instances, setInstances] = useState<SlaInstance[]>([]);
  const [editor, setEditor] = useState(SAMPLE_DEFINITION);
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
      const [defs, cals, insts] = await Promise.all([
        slaApi.listDefinitions(identity),
        slaApi.listHolidayCalendars(identity),
        slaApi.listInstances(identity),
      ]);
      setDefinitions(defs);
      setCalendars(cals);
      setInstances(insts);
    } catch (e) {
      setError(`${describe(e)} (quản trị SLA cần group "access-slas" ở thanh identity)`);
    } finally {
      setLoading(false);
    }
  }, [identity]);

  useEffect(() => { void load(); }, [load]);

  const parseEditor = (): { key: string } & Record<string, unknown> =>
    JSON.parse(editor) as { key: string } & Record<string, unknown>;

  const validate = async () => {
    setError(null);
    try {
      const definition = parseEditor();
      const result = await slaApi.validateDefinition(identity, definition.key || 'x', definition);
      setProblems(result.validations);
      setNotice(result.validationStatus === 'valid' ? 'Definition hợp lệ.' : null);
    } catch (e) {
      setError(describe(e));
    }
  };

  const deploy = async () => {
    setError(null);
    try {
      const deployed = await slaApi.deployDefinition(identity, parseEditor());
      setNotice(`Đã deploy SLA ${deployed.key} version ${deployed.version}.`);
      setProblems([]);
      await load();
    } catch (e) {
      setError(describe(e));
    }
  };

  const importCsv = async () => {
    setError(null);
    try {
      const calendar = await slaApi.importHolidays(identity, calendarKey, 'csv', csv);
      setNotice(`Đã import ${calendar.holidays.length} ngày lễ vào ${calendar.key} v${calendar.version}.`);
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

  const fmt = (value?: string | null) => (value ? new Date(value).toLocaleString() : '—');

  return (
    <div className="panel">
      {error && <div className="alert error">{error}</div>}
      {notice && <div className="alert success">{notice}</div>}

      <h2>SLA definitions</h2>
      {loading ? <p>Đang tải…</p> : (
        <ul>
          {definitions.map((d) => (
            <li key={d.key}>
              <button onClick={() => setEditor(JSON.stringify(d, null, 2))}>{d.key}</button>
              {' '}v{d.version} · {d.slaType} · {d.businessCalendarType}
              {d.businessCalendarValue ? `/${d.businessCalendarValue}` : ''}
              {' '}· completion {d.completionDueDateValue ?? '—'} {d.completionDueDateTimeUnit ?? ''}
            </li>
          ))}
        </ul>
      )}

      <textarea value={editor} onChange={(e) => setEditor(e.target.value)} rows={24} cols={100} />
      <div>
        <button onClick={() => void validate()}>Validate</button>{' '}
        <button onClick={() => void deploy()}>Deploy (version mới)</button>
      </div>
      {problems.length > 0 && (
        <ul className="alert error">
          {problems.map((p, i) => <li key={i}>{p.problemId}: {p.description}</li>)}
        </ul>
      )}

      <h2>Holiday calendars</h2>
      <ul>
        {calendars.map((c) => (
          <li key={c.key}>{c.key} v{c.version} · {c.holidays.length} ngày lễ</li>
        ))}
      </ul>
      <label>
        Calendar key{' '}
        <input value={calendarKey} onChange={(e) => setCalendarKey(e.target.value)} />
      </label>
      <textarea value={csv} onChange={(e) => setCsv(e.target.value)} rows={5} cols={100} />
      <div><button onClick={() => void importCsv()}>Import CSV</button></div>

      <h2>SLA instances</h2>
      <table>
        <thead>
          <tr>
            <th>ID</th><th>Definition</th><th>Scope</th><th>State</th>
            <th>Reaction due</th><th>Completion due</th><th>Breached</th><th>Actions</th>
          </tr>
        </thead>
        <tbody>
          {instances.map((i) => (
            <tr key={i.id}>
              <td>{i.id}</td>
              <td>{i.definitionKey} v{i.definitionVersion}</td>
              <td>{i.scopeType} {i.scopeId}</td>
              <td>{i.state}</td>
              <td>{fmt(i.reactionDue)}</td>
              <td>{fmt(i.completionDue)}</td>
              <td>{i.reactionBreached ? 'reaction ' : ''}{i.completionBreached ? 'completion' : ''}</td>
              <td>
                <button onClick={() => void instanceAction('start', i.id)}>Start progress</button>{' '}
                <button onClick={() => void instanceAction('suspend', i.id)}>Suspend</button>{' '}
                <button onClick={() => void instanceAction('resume', i.id)}>Resume</button>
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}
