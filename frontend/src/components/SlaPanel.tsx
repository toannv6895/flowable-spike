import { intlLocale, t as tr } from '../i18n';
import { useCallback, useEffect, useRef, useState } from 'react';
import { Button, DatePicker, Input, Select, Switch, Tabs } from 'antd';
import dayjs from 'dayjs';
import { slaApi } from '../api/client';
import {
  ApiError,
  Holiday,
  HolidayCalendar,
  Identity,
  SlaDashboard,
  SlaDefinition,
  SlaInstance,
  SlaValidationProblem,
} from '../api/types';
import {
  CalendarOutlined, CheckCircleOutlined, ClockCircleOutlined,
  DashboardOutlined, DeleteOutlined, EditOutlined, FireOutlined,
  PauseCircleOutlined, PlayCircleOutlined, PlusOutlined, RedoOutlined,
  ReloadOutlined, UnorderedListOutlined, WarningOutlined,
} from '@ant-design/icons';
import { remainingLabel, slaKpiCards } from './slaDashboardLogic';
import {
  EditorLoading, IconBtn, InlineError, toastWarning, useToastNotice,
} from './ui';
import { publishEditorVersion } from './editorVersion';
import { useSaveAllRegistration } from './saveAll';
import { SlaDefinitionEditor } from './sla/SlaDefinitionEditor';
import { SlaDoc, docString, docToJson } from './sla/slaEditorLogic';
import {
  definitionLabel, formatViDateTime, holidayPickerYear,
  holidaysToImportContent, invalidHolidayRows, isRecurringHoliday,
  newHoliday, scopeLabel, slaStateLabel, withHolidayDate,
  withHolidayRecurring,
} from './sla/slaDisplayLogic';
import { Btn, Chip } from '../ui';
/* Score-9 vòng 2: cue cuộn tab panel, cột số bảng căn phải tabular,
   meta lượt chạy nhãn:giá trị không gãy mobile. Component-local. */
const LOCAL_CSS = `
.sla9-panel{min-width:0;max-width:100%}
.sla9-panel .sla-panel-tabs .ant-tabs-nav-wrap{overflow-x:auto;
  scrollbar-width:thin;scroll-padding-inline:16px;
}
@media (max-width:900px){
  .sla9-panel .sla-panel-tabs .ant-tabs-nav-wrap{
    box-shadow:inset -20px 0 14px -12px rgba(36,49,58,.45)}
}
.sla9-panel .ds-table th:not(:first-child),
.sla9-panel .ds-table td:not(:first-child){text-align:right;
  font-variant-numeric:tabular-nums}
.sla9-panel .sla-instance-meta{font-variant-numeric:tabular-nums}
@media (max-width:640px){
  .sla9-panel .sla-panel-tabs .ant-tabs-nav-wrap{overflow:visible;
    box-shadow:none}
  .sla9-panel .sla-panel-tabs .ant-tabs-nav-list{flex-wrap:wrap;
    width:100%}
  .sla9-panel .ant-tabs-tab{flex:1 1 auto;justify-content:center;
    margin:0;padding:8px 6px;min-height:40px}
  .sla9-panel .sla-panel-tabs .ant-tabs-ink-bar{display:none}
  .sla9-panel .sla-panel-tabs .ant-tabs-tab-active{box-shadow:inset 0 -2px 0 var(--ds-primary)}
  /* Bảng theo định nghĩa mobile: thẻ nhãn:giá trị, header không gãy. */
  .sla9-panel .sla9-bydef{width:100%;min-width:0}
  .sla9-panel .sla9-bydef thead{display:none}
  .sla9-panel .sla9-bydef,.sla9-panel .sla9-bydef tbody{display:block}
  .sla9-panel .sla9-bydef tr{display:grid;gap:6px 16px;
    grid-template-columns:1fr 1fr;padding:10px 0;
    border-bottom:1px solid var(--border)}
  .sla9-panel .sla9-bydef td{display:flex;justify-content:space-between;
    align-items:baseline;gap:12px;padding:0;border:0;font-size:13px;
    text-align:right;white-space:nowrap}
  .sla9-panel .sla9-bydef td::before{content:attr(data-label);
    font-size:11px;font-weight:600;letter-spacing:.04em;
    text-transform:uppercase;color:var(--muted);white-space:normal;
    text-align:left}
  .sla9-panel .sla9-bydef td:first-child{grid-column:1/-1;
    font-size:14px;font-weight:600;text-align:left;white-space:normal}
  .sla9-panel .sla9-bydef td:first-child::before{content:none}
  .sla9-panel .sla-instance-meta{display:grid;gap:4px}
  .sla9-panel .sla-instance-actions .ant-btn,
  .sla9-panel .sla-action-row .btn{min-height:40px}
}
`;

/* Vòng 3: chip lịch lễ không hiện mã thô vn-holidays. */
function holidayCalendarLabel(key: string, name?: string | null): string {
  if (name?.trim()) return name;
  if (key !== 'vn-holidays') return key;
  try {
    const region = new Intl.DisplayNames([intlLocale()], { type: 'region' }).of('VN');
    return `${tr('sla.holidayCalendar')} · ${region}`;
  } catch { return tr('sla.holidayCalendar'); }
}

const SAMPLE_DEFINITION: SlaDoc = {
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
};

/**
 * SLA: tab Editor mở đầu tiên (definition editor thấy ngay), Dashboard /
 * Instances / Holidays ở tab riêng. UUID gập sau details, ngày giờ VI,
 * holidays sửa từng ngày và lưu qua import JSON của backend.
 */
export function SlaPanel({ identity, saveTabId, saveLabel, onDirtyChange }: {
  identity: Identity;
  saveTabId?: string;
  saveLabel?: string;
  onDirtyChange?: (dirty: boolean) => void;
}) {
  const [tab, setTab] = useState('editor');
  const [definitions, setDefinitions] = useState<SlaDefinition[]>([]);
  const [calendars, setCalendars] = useState<HolidayCalendar[]>([]);
  const [instances, setInstances] = useState<SlaInstance[]>([]);
  const [dashboard, setDashboard] = useState<SlaDashboard | null>(null);
  const [doc, setDoc] = useState<SlaDoc>(SAMPLE_DEFINITION);
  const [baseline, setBaseline] = useState(() => docToJson(SAMPLE_DEFINITION));
  const [problems, setProblems] = useState<SlaValidationProblem[]>([]);
  const [holidayKey, setHolidayKey] = useState('vn-holidays');
  const [holidayDraft, setHolidayDraft] = useState<Holiday[]>([]);
  const [holidayBaseline, setHolidayBaseline] = useState(
    () => holidaysToImportContent([]));
  const [holidayBaselineKey, setHolidayBaselineKey] = useState('vn-holidays');
  const [savingHolidays, setSavingHolidays] = useState(false);
  const [busyInstance, setBusyInstance] = useState<number | null>(null);
  const [loadError, setLoadError] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [loading, setLoading] = useState(false);
  // Banner thường trực -> toast tự tắt (sanitize errorCode ở ui.tsx).
  useToastNotice(notice, error);
  // Version definition của model SLA đang mở -> shell header. Panel này
  // là màn quản trị nhiều definition nên lấy theo key trong saveTabId.
  const modelKey = saveTabId?.startsWith('sla/')
    ? saveTabId.slice('sla/'.length) : null;
  const modelVersion = modelKey
    ? definitions.find((d) => d.key === modelKey)?.version ?? null
    : null;
  useEffect(() => {
    if (saveTabId) publishEditorVersion(saveTabId, modelVersion);
  }, [saveTabId, modelVersion]);
  useEffect(() => () => {
    if (saveTabId) publishEditorVersion(saveTabId, null);
  }, [saveTabId]);

  const describe = (e: unknown) => (e instanceof ApiError ? `${e.errorCode}: ${e.message}` : String(e));

  const load = useCallback(async () => {
    setLoading(true);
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
      setLoadError(null);
    } catch (e) {
      const hint = e instanceof ApiError && e.status === 403
        ? tr('sla.requiresGroupAccessSlas') : '';
      setLoadError(`${describe(e)}${hint}`);
    } finally {
      setLoading(false);
    }
  }, [identity]);

  useEffect(() => { void load(); }, [load]);

  // Draft holidays chỉ tự nạp từ server khi người dùng chưa chạm vào;
  // reload sau thao tác khác không ghi đè hàng đang sửa dở.
  const holidayTouched = useRef(false);
  useEffect(() => {
    if (holidayTouched.current || calendars.length === 0) return;
    const calendar = calendars.find((c) => c.key === holidayKey) ?? calendars[0];
    setHolidayKey(calendar.key);
    setHolidayDraft(calendar.holidays);
    setHolidayBaseline(holidaysToImportContent(calendar.holidays));
    setHolidayBaselineKey(calendar.key);
  }, [calendars, holidayKey]);

  const holidayDirty = holidaysToImportContent(holidayDraft) !== holidayBaseline
    || holidayKey.trim() !== holidayBaselineKey;
  const selectCalendar = (calendar: HolidayCalendar) => {
    holidayTouched.current = true;
    setHolidayKey(calendar.key);
    setHolidayDraft(calendar.holidays);
    setHolidayBaseline(holidaysToImportContent(calendar.holidays));
    setHolidayBaselineKey(calendar.key);
  };
  const editHoliday = (index: number, next: Holiday) => {
    holidayTouched.current = true;
    setHolidayDraft((draft) => draft.map((h, i) => (i === index ? next : h)));
  };

  const validate = async () => {
    setError(null);
    try {
      const result = await slaApi.validateDefinition(
        identity, docString(doc, 'key') || 'x', doc);
      setProblems(result.validations);
      setNotice(result.validationStatus === 'valid' ? tr('common.valid') : null);
    } catch (e) {
      setError(describe(e));
    }
  };

  const dirty = docToJson(doc) !== baseline;
  useEffect(() => { onDirtyChange?.(dirty); }, [dirty, onDirtyChange]);
  const docRef = useRef(doc);
  docRef.current = doc;
  const deployCore = async () => {
    const current = docRef.current;
    const deployed = await slaApi.deployDefinition(identity, current);
    if (saveTabId && deployed.key === modelKey) {
      publishEditorVersion(saveTabId, deployed.version);
    }
    setNotice(tr('common.deployedVcfec', [deployed.key, deployed.version]));
    setProblems([]);
    setBaseline(docToJson(current));
    await load();
  };
  useSaveAllRegistration(saveTabId, saveLabel ?? 'SLA', dirty, deployCore);
  const deploy = async () => {
    setError(null);
    try {
      await deployCore();
    } catch (e) {
      setError(describe(e));
    }
  };

  const openDefinition = (definition: SlaDoc) => {
    setDoc(definition);
    setBaseline(docToJson(definition));
    setProblems([]);
  };

  const saveHolidays = async () => {
    const key = holidayKey.trim();
    if (!key) {
      toastWarning(tr('sla.enterTheHolidayCalendarKey'));
      return;
    }
    if (invalidHolidayRows(holidayDraft).length > 0) {
      toastWarning(tr('sla.anInvalidHolidayExists'));
      return;
    }
    setError(null);
    setSavingHolidays(true);
    try {
      const calendar = await slaApi.importHolidays(
        identity, key, 'json', holidaysToImportContent(holidayDraft));
      holidayTouched.current = true;
      setHolidayKey(calendar.key);
      setHolidayDraft(calendar.holidays);
      setHolidayBaseline(holidaysToImportContent(calendar.holidays));
      setHolidayBaselineKey(calendar.key);
      setNotice(tr('sla.savedHolidaysV', [calendar.holidays.length, calendar.key, calendar.version]));
      await load();
    } catch (e) {
      setError(describe(e));
    } finally {
      setSavingHolidays(false);
    }
  };

  const instanceAction = async (action: 'start' | 'suspend' | 'resume', id: number) => {
    setError(null);
    setBusyInstance(id);
    try {
      if (action === 'start') await slaApi.startProgress(identity, id);
      if (action === 'suspend') await slaApi.suspend(identity, id);
      if (action === 'resume') await slaApi.resume(identity, id);
      await load();
    } catch (e) {
      setError(describe(e));
    } finally {
      setBusyInstance(null);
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

  const docKey = docString(doc, 'key');
  const editorTab = (
    <div>
      <div className="sla-toolbar">
        <Select aria-label={tr('sla.selectSLA')} className="sla-definition-select"
          placeholder={definitions.length === 0 ? tr('sla.noSLAYet') : tr('sla.selectSLA')}
          value={definitions.some((d) => d.key === docKey) ? docKey : undefined}
          options={definitions.map((d) => ({
            value: d.key,
            label: `${definitionLabel(definitions, d.key)} · v${d.version}`,
          }))}
          onChange={(key) => {
            const found = definitions.find((d) => d.key === key);
            if (found) openDefinition(found as SlaDoc);
          }} />
        <IconBtn label={tr('sla.newSLA')} onClick={() => openDefinition(SAMPLE_DEFINITION)}>
          <PlusOutlined />
        </IconBtn>
      </div>
      <SlaDefinitionEditor identity={identity} doc={doc} onChange={setDoc}
        holidayCalendars={calendars.map((c) => c.key)} />
      {problems.length > 0 && (
        <div className="inline-error" role="alert">
          <WarningOutlined aria-hidden />
          <ul className="inline-error-text" style={{ margin: 0, paddingLeft: 18 }}>
            {problems.map((p, i) => <li key={i}>{p.description}</li>)}
          </ul>
        </div>
      )}
      <div className="sla-action-row">
        <Btn variant="secondary" onClick={() => void validate()}>{tr('common.validate')}</Btn>
        <Btn variant="primary" onClick={() => void deploy()}>{tr('common.deploy')}</Btn>
      </div>
    </div>
  );

  const dashboardTab = loading && !dashboard ? <EditorLoading /> : !dashboard ? (
    <p className="muted">{tr('sla.noDataYet')}</p>
  ) : (
    <section aria-label={tr('sla.dashboard')} className="sla-dashboard">
      {dashboard.scanTruncated && (
        <p style={{ margin: '0 0 8px' }}>
          <span className="badge warning">
            <WarningOutlined aria-hidden /> {tr('sla.scanTruncated')}
          </span>
        </p>
      )}
      <div className="sla-kpis">
        {slaKpiCards(dashboard).map((card) => (
          <div key={card.key} className={`sla-kpi ${card.tone}`} title={card.label}>
            <span className="sla-kpi-icon">{kpiIcon(card.key)}</span>
            <span className="sla-kpi-value">{card.value}</span>
            <span className="sla-kpi-label">{card.label}</span>
          </div>
        ))}
        <div className="sla-kpi neutral" title={tr('sla.breachRate')}>
          <span className="sla-kpi-icon"><WarningOutlined /></span>
          <span className="sla-kpi-value">{dashboard.kpis.breachRatePercent}%</span>
          <span className="sla-kpi-label">{tr('sla.breachRate')}</span>
        </div>
      </div>
      {dashboard.byDefinition.length > 0 && (
        <div className="sla-table-wrap">
          <table className="ds-table sla9-bydef" aria-label={tr('sla.sLAByDefinition')}>
            <thead>
              <tr><th>SLA</th><th>{tr('common.total')}</th><th>{tr('common.active')}</th><th>{tr('common.atRisk')}</th><th>{tr('common.breached')}</th><th>{tr('common.done')}</th></tr>
            </thead>
            <tbody>
              {dashboard.byDefinition.map((row) => (
                <tr key={row.definitionKey}>
                  <td title={row.definitionKey}>
                    {definitionLabel(definitions, row.definitionKey)}
                  </td>
                  <td data-label={tr('common.total')}>{row.total}</td>
                  <td data-label={tr('common.active')}>{row.active}</td>
                  <td data-label={tr('common.atRisk')}>{row.atRisk}</td>
                  <td data-label={tr('common.breached')}>{row.breached}</td>
                  <td data-label={tr('common.done')}>{row.completed}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
      {dashboard.atRisk.length > 0 && (
        <ul className="sla-atrisk" aria-label={tr('common.atRisk')}>
          {dashboard.atRisk.map((risk) => (
            <li key={risk.instanceId}>
              <WarningOutlined aria-hidden />
              <span>
                {definitionLabel(definitions, risk.definitionKey)}
                {' · '}{scopeLabel(risk.scopeType, risk.scopeId)}
                {' · '}{risk.dueKind.toLowerCase()} {formatViDateTime(risk.dueAt)}
                {' '}<strong>{remainingLabel(risk.minutesRemaining)}</strong>
              </span>
              <details className="sla-tech">
                <summary>ID</summary>
                <code>{risk.scopeType} {risk.scopeId}</code>
              </details>
            </li>
          ))}
        </ul>
      )}
    </section>
  );

  const invalidRows = new Set(invalidHolidayRows(holidayDraft));
  const currentYear = new Date().getFullYear();
  const holidaysTab = (
    <div>
      {calendars.length > 0 && (
        <div className="sla-calendar-chips" role="group" aria-label={tr('sla.holidayCalendar')}>
          {calendars.map((c) => (
            <Chip key={c.key} className="sla-calendar-chip"
              active={c.key === holidayKey}
              onClick={() => selectCalendar(c)}>
              {holidayCalendarLabel(c.key, c.name)}
              <span className="muted">v{c.version} · {c.holidays.length} {tr('sla.days')}</span>
            </Chip>
          ))}
        </div>
      )}
      <div className="sla-toolbar">
        <span className="muted">{tr('sla.holidayCalendar')}</span>
        <Input aria-label={tr('sla.holidayCalendar')} className="sla-calendar-key"
          value={holidayKey} placeholder={tr('sla.holidayCalendar')}
          onChange={(e) => {
            holidayTouched.current = true;
            setHolidayKey(e.target.value);
          }} />
        <IconBtn label={tr('sla.newHolidayCalendar')} onClick={() => {
          holidayTouched.current = true;
          setHolidayKey('');
          setHolidayDraft([]);
          setHolidayBaseline(holidaysToImportContent([]));
          setHolidayBaselineKey('');
        }}>
          <PlusOutlined />
        </IconBtn>
      </div>
      {loading && calendars.length === 0 && !holidayTouched.current
        ? <EditorLoading />
        : holidayDraft.length === 0 && (
          <p className="muted">{tr('sla.noHolidaysYet')}</p>
        )}
      <ul className="sla-holiday-list">
        {holidayDraft.map((holiday, index) => {
          const recurring = isRecurringHoliday(holiday);
          return (
            <li key={index}
              className={`sla-holiday-row${invalidRows.has(index) ? ' invalid' : ''}`}>
              <DatePicker aria-label={tr('sla.holiday')} allowClear={false}
                className="sla-holiday-date"
                format={recurring ? 'DD/MM' : 'DD/MM/YYYY'}
                value={dayjs(new Date(
                  holidayPickerYear(holiday, currentYear),
                  holiday.month - 1, holiday.day))}
                onChange={(picked) => {
                  if (!picked) return;
                  editHoliday(index, withHolidayDate(holiday, {
                    year: picked.year(),
                    month: picked.month() + 1,
                    day: picked.date(),
                  }));
                }} />
              <Input aria-label={tr('sla.holidayName')} className="sla-holiday-name"
                value={holiday.name} placeholder={tr('sla.holidayName')}
                onChange={(e) => editHoliday(
                  index, { ...holiday, name: e.target.value })} />
              <label className="sla-holiday-recurring">
                <Switch size="small" aria-label={tr('sla.yearly')} checked={recurring}
                  onChange={(v) => editHoliday(
                    index, withHolidayRecurring(holiday, v, currentYear))} />
                <span>{tr('sla.yearly')}</span>
              </label>
              <span className="sla-holiday-off">
                <Input aria-label={tr('sla.oOOFrom')} type="time"
                  value={holiday.offStart ?? ''}
                  onChange={(e) => editHoliday(index, {
                    ...holiday, offStart: e.target.value || null,
                  })} />
                <span aria-hidden>–</span>
                <Input aria-label={tr('sla.oOOUntil')} type="time"
                  value={holiday.offEnd ?? ''}
                  onChange={(e) => editHoliday(index, {
                    ...holiday, offEnd: e.target.value || null,
                  })} />
              </span>
              <IconBtn label={tr('sla.deleteHoliday')} danger onClick={() => {
                holidayTouched.current = true;
                setHolidayDraft((draft) => draft.filter((_, i) => i !== index));
              }}>
                <DeleteOutlined />
              </IconBtn>
            </li>
          );
        })}
      </ul>
      <div className="sla-action-row">
        <Button icon={<PlusOutlined />} onClick={() => {
          holidayTouched.current = true;
          setHolidayDraft((draft) => [...draft, newHoliday(new Date())]);
        }}>
          {tr('sla.holiday')}
        </Button>
        <span className="sla-action-spacer" />
        <Btn variant="primary" disabled={savingHolidays || !holidayDirty}
          onClick={() => void saveHolidays()}>
          {savingHolidays ? tr('sla.saving') : tr('common.save')}
        </Btn>
      </div>
    </div>
  );

  const instancesTab = loading && instances.length === 0 ? <EditorLoading />
    : instances.length === 0 ? <p className="muted">{tr('common.noInstancesYet')}</p> : (
      <ul className="sla-instance-list">
        {instances.map((i) => (
          <li key={i.id} className="sla-instance">
            <div className="sla-instance-main">
              <strong title={i.definitionKey}>
                {definitionLabel(definitions, i.definitionKey)}
                <span className="muted"> v{i.definitionVersion}</span>
              </strong>
              <span className="sla-instance-state">
                <span className={`status-dot ${/breach|fail/i.test(i.state) ? 'new' : /suspend|pause/i.test(i.state) ? 'dirty' : 'clean'}`}
                  role="img" aria-label={slaStateLabel(i.state)}
                  title={slaStateLabel(i.state)} />
                {slaStateLabel(i.state)}
              </span>
              <span className="muted">{scopeLabel(i.scopeType, i.scopeId)}</span>
              {(i.reactionBreached || i.completionBreached) && (
                <span className="sla-instance-breach"
                  title={[i.reactionBreached && tr('sla.react'),
                    i.completionBreached && tr('common.complete')]
                    .filter(Boolean).join(', ')}
                  aria-label={tr('common.breached')}><WarningOutlined /></span>
              )}
              <span className="sla-instance-actions">
                <IconBtn label={tr('common.start')} disabled={busyInstance === i.id}
                  onClick={() => void instanceAction('start', i.id)}>
                  <PlayCircleOutlined />
                </IconBtn>
                <IconBtn label={tr('sla.suspend')} disabled={busyInstance === i.id}
                  onClick={() => void instanceAction('suspend', i.id)}>
                  <PauseCircleOutlined />
                </IconBtn>
                <IconBtn label={tr('sla.resume')} disabled={busyInstance === i.id}
                  onClick={() => void instanceAction('resume', i.id)}>
                  <RedoOutlined />
                </IconBtn>
              </span>
            </div>
            <div className="sla-instance-meta muted">
              <span>{tr('sla.react')} {formatViDateTime(i.reactionDue)}</span>
              <span>{tr('common.complete')} {formatViDateTime(i.completionDue)}</span>
            </div>
            <details className="sla-tech">
              <summary>ID</summary>
              <code>{tr('sla.instance')} {i.id}</code>
              <code>{i.scopeType} {i.scopeId}</code>
              {i.taskId && i.taskId !== i.scopeId && <code>{tr('common.task')} {i.taskId}</code>}
            </details>
          </li>
        ))}
      </ul>
    );

  return (
    <div data-region="sla.panel" className="panel sla-panel sla9-panel">
      <style>{LOCAL_CSS}</style>
      {loadError && (
        <InlineError error={loadError} onRetry={() => void load()}
          onDismiss={() => setLoadError(null)} />
      )}
      <Tabs className="sla-panel-tabs" activeKey={tab} onChange={setTab}
        tabBarExtraContent={(
          <IconBtn label={tr('common.refresh')} onClick={() => void load()} disabled={loading}>
            <ReloadOutlined spin={loading} />
          </IconBtn>
        )}
        items={[
          {
            key: 'editor',
            label: <span><EditOutlined aria-hidden /> {tr('sla.editor')}</span>,
            children: editorTab,
          },
          {
            key: 'dashboard',
            label: <span><DashboardOutlined aria-hidden /> {tr('sla.dashboard')}</span>,
            children: dashboardTab,
          },
          {
            key: 'instances',
            label: (
              <span>
                <UnorderedListOutlined aria-hidden /> {tr('sla.instancesLabel')}
                {instances.length > 0 && (
                  <span className="sla-tab-count">{instances.length}</span>
                )}
              </span>
            ),
            children: instancesTab,
          },
          {
            key: 'holidays',
            label: <span><CalendarOutlined aria-hidden /> {tr('sla.holidays')}</span>,
            children: holidaysTab,
          },
        ]} />
    </div>
  );
}
