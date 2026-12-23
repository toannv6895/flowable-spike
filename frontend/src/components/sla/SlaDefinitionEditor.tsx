import { intlLocale, t as tr } from '../../i18n';
import { useMemo, useState, type ReactNode } from 'react';
import {
  Button, Checkbox, DatePicker, Input, InputNumber, Radio,
  Segmented, Select, Switch, Tabs,
} from 'antd';
import type { Dayjs } from 'dayjs';
import {
  ArrowDownOutlined, ArrowUpOutlined, CodeOutlined, DeleteOutlined,
  EyeOutlined, PlusOutlined,
} from '@ant-design/icons';
import { slaApi } from '../../api/client';
import {
  ApiError, Identity, SlaPreviewResult,
} from '../../api/types';
import { AssignmentTargetPicker } from '../assignment/AssignmentTargetPicker';
import { RepeatingEscalationEditor } from './RepeatingEscalationEditor';
import { friendlyErrorText } from '../errorText';
import { formatViDateTime } from './slaDisplayLogic';
import { unitLabel } from './repeatingTemplateLogic';
import type { SlaAssignmentKind } from '../assignment/assignmentTarget';
import { slaEntryFromTarget } from '../assignment/assignmentTarget';
import {
  listSlaAssignments, removeSlaAssignment, setSlaAssignment,
  type SlaStepSection,
} from '../assignment/slaAssignment';
import {
  ACTION_PAYLOAD_KEYS, CALENDAR_PRESETS, CALENDAR_TYPES,
  CALENDAR_TYPE_LABELS, DueKind, ESCALATION_RELATIVE_TYPES,
  ESCALATION_TYPES, SLA_ACTION_LABELS, SLA_TYPES,
  SLA_TYPE_LABELS, SUSPEND_LIMIT_LABELS, SUSPEND_LIMIT_TYPES,
  SUSPEND_ROLES, SlaDoc, SlaStepDoc, TIME_UNITS, WEEKDAYS,
  WEEKDAY_LABELS, WorkingInterval, actionsForSection, addStep,
  disableCustomWeek, docBool, docString, docToJson, dueConfig,
  enableCustomWeek, escalationVisible, hasCustomWeek, jsonToDoc,
  moveStep, payloadString, payloadStringList, removeStep,
  setCalendarType, setDayIntervals, setDueConfig, setField,
  setPayloadField, setStepAction, setSuspendConfig, setTextField,
  stepPayload, stepsOf, suspendConfig, tracksCompletion,
  tracksReaction, updateStep, workingWeekIntervals,
} from './slaEditorLogic';


/* Score-9 vòng 2 (SCL-7/9): editor một hệ control — card bước cũ cùng
   bề rộng/lưới nhãn với mẫu lặp, mọi control có nhãn nhìn thấy, cue
   cuộn tab rõ ở mobile, vùng chạm >=40. Component-local. */
const LOCAL_CSS = `
.sla9-editor{min-width:0;max-width:100%}
.sla9-editor .sla-steps{max-width:none;width:100%}
.sla9-editor .sla-step{padding:16px;gap:12px}
.sla9-editor .sla-step-head{display:grid;align-items:end;gap:12px;
  grid-template-columns:200px minmax(0,1fr) auto auto auto}
.sla9-editor .sla-step-head .ant-input{flex:none;max-width:none;height:32px}
.sla9-editor .sla-step-esc{display:grid;align-items:end;gap:12px;
  grid-template-columns:minmax(140px,.8fr) minmax(160px,1fr)
    minmax(160px,1fr) minmax(300px,1.8fr)}
.sla9-editor .sla-step-esc .ant-select{width:100%}
/* Vòng 5: cột payload hết khóa 640px của styles.css — desktop hai
   cột đầy card (Đến|Cc, Tiêu đề|Loại nội dung), textarea/hàng tham
   số trải cả hàng; form Định nghĩa cùng mép phải với card bước. */
.sla9-editor .sla-form-grid{max-width:none;width:100%}
.sla9-editor .sla-due-row .ant-input{max-width:none}
.sla9-editor .sla-payload-col{width:100%;max-width:none}
.sla9-editor .sla-payload-row .ant-select{flex:0 1 220px;min-width:160px}
.sla9-editor .sla-payload-col .sla-field{width:100%}
@media (min-width:901px){
  .sla9-editor .sla-payload-col{display:grid;gap:12px 16px;
    grid-template-columns:minmax(0,1fr) minmax(0,1fr);
    align-items:start}
  .sla9-editor .sla-payload-col>.sla-field:has(textarea),
  .sla9-editor .sla-payload-col>.sla-assignment-row,
  .sla9-editor .sla-payload-col>.sla-param-row{grid-column:1/-1}
  .sla9-editor .sla-payload-col>.ant-btn{justify-self:start}
}
@media (max-width:1100px){
  .sla9-editor .sla-step-esc{grid-template-columns:1fr 1fr}
}
.sla9-editor .sla-param-row .sla-field{flex:1 1 150px;min-width:0}
.sla9-editor .sla-switch-row{display:inline-flex;align-items:center;gap:8px}
.sla9-editor .sla-switch-state{font-size:13px;color:var(--muted)}
.sla9-editor .sla-editor-tabs .ant-tabs-nav-wrap{overflow-x:auto;
  scrollbar-width:thin;scroll-padding-inline:16px;box-shadow:none}
@media (max-width:900px){
  .sla9-editor .sla-editor-tabs .ant-tabs-nav-wrap{
    box-shadow:inset -20px 0 14px -12px rgba(36,49,58,.45)}
}
@media (max-width:640px){
  /* Vòng 4: tab xuống dòng thấy đủ chữ, không cắt "Leo thang". */
  .sla9-editor .sla-editor-tabs .ant-tabs-nav-wrap{overflow:visible;
    box-shadow:none}
  .sla9-editor .sla-editor-tabs .ant-tabs-nav-list{flex-wrap:wrap;
    width:100%}
  .sla9-editor .sla-editor-tabs .ant-tabs-tab{flex:1 1 auto;
    justify-content:center;margin:0;padding:8px 6px}
  .sla9-editor .sla-editor-tabs .ant-tabs-ink-bar{display:none}
  .sla9-editor .sla-editor-tabs .ant-tabs-tab-active{box-shadow:inset 0 -2px 0 var(--ds-primary)}
  .sla9-editor .sla-step{padding:12px}
  .sla9-editor .sla-step-esc{grid-template-columns:minmax(0,1fr)}
  .sla9-editor .sla-step-head{grid-template-columns:minmax(0,1fr) auto auto auto}
  .sla9-editor .sla-step-head>.sla-field:first-child{grid-column:1/-1}
  .sla9-editor .sla-step .ant-btn{min-height:40px;min-width:40px}
  .sla9-editor .sla-step .ant-input,.sla9-editor .sla-step .ant-select{min-height:40px}
  .sla9-editor .ant-tabs-tab{min-height:40px}
}
`;

const TIMEZONES = [
  'Asia/Ho_Chi_Minh', 'UTC', 'Asia/Singapore', 'Asia/Tokyo',
  'Europe/London', 'Europe/Berlin', 'America/New_York',
  'America/Los_Angeles', 'Australia/Sydney',
];

/* Vòng 3: mặt người dùng không hiện mã kỹ thuật (vn-holidays,
   Asia/Ho_Chi_Minh, T2-T6) — nhãn lấy từ Intl catalog theo locale,
   giá trị lưu giữ nguyên mã. */
function timezoneLabel(tz: string): string {
  try {
    const parts = new Intl.DateTimeFormat(intlLocale(), {
      timeZone: tz, timeZoneName: 'long',
    }).formatToParts(new Date());
    const name = parts.find((x) => x.type === 'timeZoneName')?.value;
    const offset = new Intl.DateTimeFormat(intlLocale(), {
      timeZone: tz, timeZoneName: 'shortOffset',
    }).formatToParts(new Date())
      .find((x) => x.type === 'timeZoneName')?.value;
    return name ? `${name}${offset ? ` (${offset})` : ''}` : tz;
  } catch { return tz; }
}
function holidayCalendarLabel(key: string): string {
  if (key !== 'vn-holidays') return key;
  try {
    const region = new Intl.DisplayNames([intlLocale()], { type: 'region' })
      .of('VN');
    return `${tr('sla.holidayCalendar')} · ${region}`;
  } catch { return tr('sla.holidayCalendar'); }
}
function presetLabel(preset: typeof CALENDAR_PRESETS[number]): string {
  const day = (iso: string) => {
    const idx = ['MONDAY','TUESDAY','WEDNESDAY','THURSDAY','FRIDAY',
      'SATURDAY','SUNDAY'].indexOf(iso);
    return new Intl.DateTimeFormat(intlLocale(), {
      weekday: 'long', timeZone: 'UTC',
    }).format(new Date(Date.UTC(2024, 0, 1 + idx)));
  };
  const days = preset.days.length > 1
    ? `${day(preset.days[0])} – ${day(preset.days[preset.days.length - 1])}`
    : day(preset.days[0]);
  return `${days} · ${preset.start}–${preset.end}`;
}
function SwitchWithState({ label, checked, onChange }: {
  label: string; checked: boolean; onChange: (v: boolean) => void;
}) {
  return (
    <span className="sla-switch-row">
      <Switch aria-label={label} checked={checked} onChange={onChange} />
      <span className="sla-switch-state">
        {checked ? tr('common.on') : tr('common.off')}
      </span>
    </span>
  );
}

const ASSIGNMENT_KINDS: SlaAssignmentKind[] = [
  'assignee', 'owner', 'candidateGroups', 'candidateUsers',
  'participantGroups', 'participantUsers', 'watcherGroups', 'watcherUsers',
];

function Field({ label, children, wide }: {
  label: string; children: ReactNode; wide?: boolean;
}) {
  return (
    <label className={`sla-field${wide ? ' wide' : ''}`}>
      <span>{label}</span>
      {children}
    </label>
  );
}

const unitOptions = () =>
  TIME_UNITS.map((u) => ({ value: u, label: unitLabel(u) }));

/** Value/expression + unit cho due date và escalation time. */
function DueField({ label, mode, value, expression, unit, disabled, onChange }: {
  label: string;
  mode: 'value' | 'expression';
  value: string;
  expression: string;
  unit: string;
  disabled?: boolean;
  onChange: (patch: {
    mode?: 'value' | 'expression'; value?: string;
    expression?: string; unit?: string;
  }) => void;
}) {
  return (
    <Field label={label}>
      <span className="sla-due-row">
        <Segmented size="small" disabled={disabled} value={mode}
          aria-label={`${label} mode`}
          options={[
            { value: 'value', label: tr('common.value') },
            { value: 'expression', label: tr('common.expression') },
          ]}
          onChange={(m) => onChange({ mode: m as 'value' | 'expression' })} />
        {mode === 'value' ? (
          <Input aria-label={label} disabled={disabled} inputMode="decimal"
            value={value} placeholder="4"
            onChange={(e) => onChange({ value: e.target.value })} />
        ) : (
          <Input aria-label={`${label} expression`} disabled={disabled}
            value={expression}
            onChange={(e) => onChange({ expression: e.target.value })} />
        )}
        <Select aria-label={`${label} unit`} disabled={disabled}
          value={unit} options={unitOptions()} style={{ width: 96 }}
          onChange={(u) => onChange({ unit: u })} />
      </span>
    </Field>
  );
}

export function SlaDefinitionEditor({ identity, doc, onChange, holidayCalendars }: {
  identity: Identity;
  doc: SlaDoc;
  onChange: (doc: SlaDoc) => void;
  holidayCalendars: string[];
}) {
  const [tab, setTab] = useState('definition');
  const [jsonText, setJsonText] = useState('');
  const [jsonError, setJsonError] = useState<string | null>(null);
  const [previewStart, setPreviewStart] = useState<Dayjs | null>(null);
  const [preview, setPreview] = useState<SlaPreviewResult | null>(null);
  const [previewError, setPreviewError] = useState<string | null>(null);
  const [previewing, setPreviewing] = useState(false);

  const slaType = docString(doc, 'slaType') || 'completion';
  const calendarType = docString(doc, 'businessCalendarType') || '24_7';
  const showEscalation = escalationVisible(slaType);
  const activeTab = tab === 'escalation' && !showEscalation ? 'definition' : tab;

  const runPreview = async () => {
    setPreviewing(true);
    setPreviewError(null);
    try {
      const result = await slaApi.previewDefinition(
        identity, docString(doc, 'key') || 'x', doc,
        previewStart ? previewStart.toISOString() : undefined);
      setPreview(result);
    } catch (e) {
      setPreview(null);
      setPreviewError(e instanceof ApiError
        ? `${e.errorCode}: ${e.message}` : String(e));
    } finally {
      setPreviewing(false);
    }
  };

  const fmt = formatViDateTime;

  const definitionTab = (
    <div className="sla-form-grid">
      <Field label={tr('sla.definitionKey')}>
        <Input aria-label={tr('sla.definitionKey')}
          value={docString(doc, 'key')}
          onChange={(e) => onChange(setTextField(doc, 'key', e.target.value))} />
      </Field>
      <Field label={tr('common.name60f6')}>
        <Input aria-label={tr('common.name60f6')} value={docString(doc, 'name')}
          onChange={(e) => onChange(setTextField(doc, 'name', e.target.value))} />
      </Field>
      <Field label={tr('common.description')} wide>
        <Input.TextArea aria-label={tr('common.description')} rows={2}
          value={docString(doc, 'description')}
          onChange={(e) => onChange(
            setTextField(doc, 'description', e.target.value))} />
      </Field>
      <Field label={tr('common.type')} wide>
        <Radio.Group aria-label={tr('sla.sLAType')} value={slaType}
          onChange={(e) => onChange(setField(doc, 'slaType', e.target.value))}>
          {SLA_TYPES.map((t) => (
            <Radio key={t} value={t}>{SLA_TYPE_LABELS[t]}</Radio>
          ))}
        </Radio.Group>
      </Field>
      <Field label={tr('sla.calendar')} wide>
        <Radio.Group aria-label={tr('sla.businessCalendar')} value={calendarType}
          onChange={(e) => onChange(setCalendarType(doc, e.target.value))}>
          {CALENDAR_TYPES.map((t) => (
            <Radio key={t} value={t}>{CALENDAR_TYPE_LABELS[t]}</Radio>
          ))}
        </Radio.Group>
      </Field>
      {calendarType === 'working_week' && (
        <WorkingWeekFields doc={doc} onChange={onChange} />
      )}
      {calendarType === 'custom' && (
        <Field label={tr('sla.customCalendar')}>
          <Input aria-label={tr('sla.customCalendar')}
            value={docString(doc, 'businessCalendarValue')}
            onChange={(e) => onChange(setTextField(
              doc, 'businessCalendarValue', e.target.value))} />
        </Field>
      )}
      <Field label={tr('sla.holidays')}>
        <Select aria-label={tr('sla.holidayCalendar')} allowClear showSearch
          value={docString(doc, 'holidayCalendarKey') || undefined}
          options={[...new Set([
            ...holidayCalendars,
            ...(docString(doc, 'holidayCalendarKey')
              ? [docString(doc, 'holidayCalendarKey')] : []),
          ])].map((k) => ({ value: k, label: holidayCalendarLabel(k) }))}
          onChange={(v) => onChange(setTextField(doc, 'holidayCalendarKey', v ?? ''))} />
      </Field>
      <Field label={tr('sla.timezone')}>
        <Select aria-label={tr('sla.timezone')} allowClear showSearch
          value={docString(doc, 'timezone') || undefined}
          options={[...new Set([
            ...TIMEZONES,
            ...(docString(doc, 'timezone') ? [docString(doc, 'timezone')] : []),
          ])].map((tz) => ({ value: tz, label: timezoneLabel(tz) }))}
          onChange={(v) => onChange(setTextField(doc, 'timezone', v ?? ''))} />
      </Field>
      {(['completion', 'reaction'] as DueKind[]).map((kind) => {
        const due = dueConfig(doc, kind);
        const enabled = kind === 'completion'
          ? tracksCompletion(slaType) : tracksReaction(slaType);
        return (
          <DueField key={kind}
            label={kind === 'completion'
              ? tr('sla.completionDueLabel') : tr('sla.reactionDueLabel')}
            mode={due.mode} value={due.value} expression={due.expression}
            unit={due.unit} disabled={!enabled}
            onChange={(patch) => onChange(setDueConfig(doc, kind, patch))} />
        );
      })}
      {tracksReaction(slaType) && (
        <Field label={tr('sla.startOnClaim')}>
          <SwitchWithState label={tr('sla.startOnClaim')}
            checked={docBool(doc, 'inProgressStartOnClaim')}
            onChange={(v) => onChange(
              setField(doc, 'inProgressStartOnClaim', v))} />
        </Field>
      )}
      <div className="sla-preview wide">
        <DatePicker showTime format="DD/MM/YYYY HH:mm" aria-label={tr('sla.previewStart')} value={previewStart}
          placeholder={tr('common.start')}
          onChange={(v) => setPreviewStart(v)} />
        <Button icon={<EyeOutlined />} loading={previewing}
          onClick={() => void runPreview()}>
          {tr('common.preview')}
        </Button>
        {preview && (
          <span className="sla-preview-result">
            <span>{tr('sla.reaction')} <strong>{fmt(preview.reactionDue)}</strong></span>
            <span>{tr('sla.completiond665')} <strong>{fmt(preview.completionDue)}</strong></span>
            {preview.timezone && (
              <span className="muted">{timezoneLabel(preview.timezone)}</span>
            )}
          </span>
        )}
        {previewError && (
          <span className="sla-inline-error">
            {friendlyErrorText(previewError)}
          </span>
        )}
        {preview && preview.problems.length > 0 && (
          <span className="sla-inline-error" role="alert">
            {tr('sla.previewProblems', [preview.problems.length])}
          </span>
        )}
      </div>
    </div>
  );

  const stepsTab = (section: SlaStepSection) => (
    <>
      {section === 'escalationDefinitions' && (
        <RepeatingEscalationEditor identity={identity} doc={doc}
          onChange={onChange} />
      )}
      <StepsEditor identity={identity} doc={doc} section={section}
        onChange={onChange} />
    </>
  );

  const suspension = suspendConfig(doc);
  const suspensionTab = (
    <div className="sla-form-grid">
      <Field label={tr('sla.allowSuspension')}>
        <SwitchWithState label={tr('sla.allowSuspension')}
          checked={suspension.allowed}
          onChange={(v) => onChange(setSuspendConfig(doc, { allowed: v }))} />
      </Field>
      <Field label={tr('sla.allowedFor')} wide>
        <Checkbox.Group aria-label={tr('sla.suspendRoles')} value={suspension.roles}
          options={SUSPEND_ROLES.map((r) => ({
            value: r,
            label: tr(({
              owner: 'sla.suspendRoleOwner',
              assignee: 'sla.suspendRoleAssignee',
              candidates: 'sla.suspendRoleCandidates',
              participants: 'sla.suspendRoleParticipants',
            } as const)[r]),
          }))}
          onChange={(roles) => onChange(
            setSuspendConfig(doc, { roles: roles as string[] }))} />
      </Field>
      <Field label={tr('sla.maximumSuspension')}>
        <Select aria-label={tr('sla.suspendLimitType')} value={suspension.limitType}
          style={{ width: '100%' }}
          options={SUSPEND_LIMIT_TYPES.map((t) => ({
            value: t, label: SUSPEND_LIMIT_LABELS[t],
          }))}
          onChange={(t) => onChange(setSuspendConfig(doc, { limitType: t }))} />
      </Field>
      {suspension.limitType.startsWith('related') && (
        <Field label={tr('sla.limit')}>
          <span className="sla-due-row">
            <Input aria-label={tr('sla.suspendLimitValue')} inputMode="decimal"
              value={suspension.limitValue} placeholder="2"
              onChange={(e) => onChange(setSuspendConfig(
                doc, { limitValue: e.target.value }))} />
            <Select aria-label={tr('sla.suspendLimitUnit')} value={suspension.limitUnit}
              options={unitOptions()} style={{ width: 96 }}
              onChange={(u) => onChange(
                setSuspendConfig(doc, { limitUnit: u }))} />
          </span>
        </Field>
      )}
    </div>
  );

  const applyJson = () => {
    const result = jsonToDoc(jsonText);
    if ('error' in result) {
      setJsonError(result.error);
      return;
    }
    setJsonError(null);
    onChange(result.doc);
  };

  const jsonTab = (
    <div>
      <Input.TextArea aria-label={tr('sla.sLAJSON')} rows={20} value={jsonText}
        onChange={(e) => setJsonText(e.target.value)}
        style={{ fontFamily: 'monospace' }} />
      {jsonError && (
        <div className="inline-error" role="alert">
          <span className="inline-error-text">{jsonError}</span>
        </div>
      )}
      <Button style={{ marginTop: 8 }} onClick={applyJson}>{tr('sla.apply')}</Button>
    </div>
  );

  const items = [
    { key: 'definition', get label() { return tr('common.definition'); }, children: definitionTab },
    {
      key: 'initialization', label: tr('sla.initialization'),
      children: stepsTab('initializationDefinitions'),
    },
    {
      key: 'assignment', label: tr('common.assignment'),
      children: stepsTab('assignmentDefinitions'),
    },
    ...(showEscalation ? [{
      key: 'escalation', label: tr('sla.escalation'),
      children: stepsTab('escalationDefinitions'),
    }] : []),
    {
      key: 'completion', label: tr('sla.completion'),
      children: stepsTab('completionDefinitions'),
    },
    { key: 'suspension', get label() { return tr('sla.suspension'); }, children: suspensionTab },
    {
      key: 'json',
      label: <span><CodeOutlined aria-hidden /> JSON</span>,
      children: jsonTab,
    },
  ];

  return (
    <div data-region="sla.definition-editor" className="sla9-editor">
      <style>{LOCAL_CSS}</style>
      <Tabs className="sla-editor-tabs" activeKey={activeTab} items={items}
      onChange={(key) => {
        if (key === 'json') {
          setJsonText(docToJson(doc));
          setJsonError(null);
        }
        setTab(key);
      }} />
    </div>
  );
}

function WorkingWeekFields({ doc, onChange }: {
  doc: SlaDoc; onChange: (doc: SlaDoc) => void;
}) {
  const custom = hasCustomWeek(doc);
  const intervals = workingWeekIntervals(doc) ?? {};
  const setDay = (day: string, list: WorkingInterval[]) =>
    onChange(setDayIntervals(doc, day, list));
  return (
    <>
      <Field label={tr('sla.workingWeek')}>
        <Select aria-label={tr('sla.workingWeekPreset')} disabled={custom}
          value={docString(doc, 'businessCalendarValue') || 'standard'}
          style={{ width: '100%' }}
          options={CALENDAR_PRESETS.map((p) => ({
            value: p.value, label: presetLabel(p),
          }))}
          onChange={(v) => onChange(
            setField(doc, 'businessCalendarValue', v))} />
      </Field>
      <Field label={tr('sla.customWeek')}>
        <SwitchWithState label={tr('sla.customWorkingWeek')} checked={custom}
          onChange={(v) => onChange(
            v ? enableCustomWeek(doc) : disableCustomWeek(doc))} />
      </Field>
      {custom && (
        <div className="sla-week wide">
          {WEEKDAYS.map((day) => {
            const list = intervals[day] ?? [];
            return (
              <div key={day} className="sla-week-day">
                <span className="sla-week-label">{WEEKDAY_LABELS[day]}</span>
                {list.map((interval, i) => (
                  <span key={i} className="sla-week-interval">
                    <Input type="time"
                      aria-label={tr('sla.intervalAria',
                        [WEEKDAY_LABELS[day], i + 1])}
                      value={interval.start}
                      onChange={(e) => setDay(day, list.map((x, j) =>
                        j === i ? { ...x, start: e.target.value } : x))} />
                    <span aria-hidden>–</span>
                    <Input type="time"
                      aria-label={tr('sla.intervalEndAria',
                        [WEEKDAY_LABELS[day], i + 1])}
                      value={interval.end}
                      onChange={(e) => setDay(day, list.map((x, j) =>
                        j === i ? { ...x, end: e.target.value } : x))} />
                    <Button size="small" type="text" danger
                      aria-label={`${tr('common.delete')} ${WEEKDAY_LABELS[day]} ${i + 1}`}
                      icon={<DeleteOutlined />}
                      onClick={() => setDay(day,
                        list.filter((_, j) => j !== i))} />
                  </span>
                ))}
                <Button size="small" type="text" icon={<PlusOutlined />}
                  aria-label={`${tr('common.add')} ${WEEKDAY_LABELS[day]}`}
                  onClick={() => setDay(day,
                    [...list, { start: '08:00', end: '17:00' }])} />
              </div>
            );
          })}
        </div>
      )}
    </>
  );
}

function StepsEditor({ identity, doc, section, onChange }: {
  identity: Identity;
  doc: SlaDoc;
  section: SlaStepSection;
  onChange: (doc: SlaDoc) => void;
}) {
  const steps = stepsOf(doc, section);
  return (
    <div className="sla-steps">
      {steps.map((step, index) => (
        <StepCard key={index} identity={identity} doc={doc} section={section}
          step={step} index={index} total={steps.length} onChange={onChange} />
      ))}
      <Button icon={<PlusOutlined />} onClick={() => onChange(addStep(doc, section))}>
        {tr('formBuilder.step')}
      </Button>
    </div>
  );
}

function StepCard({ identity, doc, section, step, index, total, onChange }: {
  identity: Identity;
  doc: SlaDoc;
  section: SlaStepSection;
  step: SlaStepDoc;
  index: number;
  total: number;
  onChange: (doc: SlaDoc) => void;
}) {
  const action = String(step.action ?? '');
  const actionOptions = useMemo(() => {
    const allowed = actionsForSection(section);
    const values = allowed.includes(action) ? allowed : [action, ...allowed];
    return values.filter(Boolean).map((a) => ({
      value: a, label: SLA_ACTION_LABELS[a] ?? tr('sla.actionOther'),
    }));
  }, [section, action]);
  const patch = (p: Partial<SlaStepDoc>) =>
    onChange(updateStep(doc, section, index, p));
  const payload = (field: string, value: unknown) =>
    onChange(setPayloadField(doc, section, index, field, value));

  const escalationTimeMode = docString(step, 'escalationTimeExpression')
    ? 'expression' : 'value';

  return (
    <section className="sla-step"
      aria-label={`${tr('formBuilder.step')} ${index + 1}`}>
      <div className="sla-step-head">
        <Field label={tr('common.action')}>
          <Select aria-label={tr('common.action')} value={action || undefined}
            options={actionOptions} style={{ width: '100%' }}
            onChange={(a) => onChange(setStepAction(doc, section, index, a))} />
        </Field>
        <Field label={tr('common.condition')}>
          <Input aria-label={tr('common.condition')}
            value={docString(step, 'condition')}
            onChange={(e) => patch({ condition: e.target.value })} />
        </Field>
        <Button size="small" type="text" icon={<ArrowUpOutlined />}
          aria-label={tr('sla.moveStepUp')} disabled={index === 0}
          onClick={() => onChange(moveStep(doc, section, index, -1))} />
        <Button size="small" type="text" icon={<ArrowDownOutlined />}
          aria-label={tr('sla.moveStepDown')} disabled={index === total - 1}
          onClick={() => onChange(moveStep(doc, section, index, 1))} />
        <Button size="small" type="text" danger icon={<DeleteOutlined />}
          aria-label={tr('sla.removeStep')}
          onClick={() => onChange(removeStep(doc, section, index))} />
      </div>
      {section === 'escalationDefinitions' && (
        <div className="sla-step-esc">
          <Field label={tr('sla.stepId')}>
            <Input aria-label={tr('sla.stepId')}
              value={docString(step, 'stepId')}
              onChange={(e) => patch({ stepId: e.target.value })} />
          </Field>
          <Field label={tr('sla.escalationType')}>
            <Select aria-label={tr('sla.escalationType')}
              value={docString(step, 'escalationType') || 'completion'}
              options={ESCALATION_TYPES.map((t) => ({
                value: t,
                label: t === 'completion'
                  ? tr('sla.completion') : tr('sla.typeInProgressStart'),
              }))}
              onChange={(t) => patch({ escalationType: t })} />
          </Field>
          <Field label={tr('sla.escalationRelative')}>
            <Select aria-label={tr('sla.escalationRelative')}
              value={docString(step, 'escalationRelativeType') || 'before'}
              options={ESCALATION_RELATIVE_TYPES.map((t) => ({
                value: t,
                label: tr(t === 'before'
                  ? 'sla.relativeBefore' : 'sla.relativeAfter'),
              }))}
              onChange={(t) => patch({ escalationRelativeType: t })} />
          </Field>
          <Field label={tr('sla.escalationTime')}>
            <span className="sla-due-row">
              <Segmented size="small" value={escalationTimeMode}
                aria-label={tr('sla.escalationTimeMode')}
                options={[
                  { value: 'value', label: tr('common.value') },
                  { value: 'expression', label: tr('common.expression') },
                ]}
                onChange={(m) => patch(m === 'expression'
                  ? { escalationTimeExpression: docString(step, 'escalationTimeValue'),
                      escalationTimeValue: undefined }
                  : { escalationTimeValue: docString(step, 'escalationTimeExpression'),
                      escalationTimeExpression: undefined })} />
              {escalationTimeMode === 'value' ? (
                <Input aria-label={tr('sla.escalationTime')}
                  inputMode="decimal"
                  value={docString(step, 'escalationTimeValue')}
                  onChange={(e) => patch(
                    { escalationTimeValue: e.target.value })} />
              ) : (
                <Input aria-label={tr('sla.escalationTimeExpression')}
                  value={docString(step, 'escalationTimeExpression')}
                  onChange={(e) => patch(
                    { escalationTimeExpression: e.target.value })} />
              )}
              <Select aria-label={tr('sla.escalationUnit')}
                value={docString(step, 'escalationTimeUnit') || 'hour'}
                options={unitOptions()} style={{ width: 96 }}
                onChange={(u) => patch({ escalationTimeUnit: u })} />
            </span>
          </Field>
        </div>
      )}
      <StepPayload identity={identity} doc={doc} section={section}
        step={step} index={index} onChange={onChange} payload={payload} />
    </section>
  );
}

function StepPayload({ identity, doc, section, step, index, onChange, payload }: {
  identity: Identity;
  doc: SlaDoc;
  section: SlaStepSection;
  step: SlaStepDoc;
  index: number;
  onChange: (doc: SlaDoc) => void;
  payload: (field: string, value: unknown) => void;
}) {
  const action = String(step.action ?? '');
  const data = stepPayload(step);

  if (action === 'priority') {
    const mode = typeof data.expression === 'string' && data.expression
      ? 'expression' : 'value';
    return (
      <Field label={tr('sla.actionPriority')} wide>
      <span className="sla-payload-row">
        <Segmented size="small" value={mode} aria-label={tr('sla.priorityMode')}
          options={[
            { value: 'value', label: tr('common.value') },
            { value: 'expression', label: tr('common.expression') },
          ]}
          onChange={(m) => {
            if (m === 'expression') {
              onChange(setPayloadField(
                setPayloadField(doc, section, index, 'value', undefined),
                section, index, 'expression',
                typeof data.value === 'number' ? String(data.value) : ''));
            } else {
              onChange(setPayloadField(
                setPayloadField(doc, section, index, 'expression', undefined),
                section, index, 'value', 50));
            }
          }} />
        {mode === 'value' ? (
          <InputNumber aria-label={tr('sla.priorityValue')}
            value={typeof data.value === 'number' ? data.value : undefined}
            onChange={(v) => payload('value', v ?? undefined)} />
        ) : (
          <Input aria-label={tr('sla.priorityExpression')}
            value={payloadString(step, 'expression')}
            onChange={(e) => payload('expression', e.target.value)} />
        )}
      </span>
      </Field>
    );
  }

  if (action === 'assignment') {
    const locations = listSlaAssignments(doc).filter(
      (l) => l.section === section && l.stepIndex === index);
    const addEntry = () => {
      const config = (step.actionConfig ?? {}) as SlaDoc;
      const entries = Array.isArray(config.assignmentPayload)
        ? config.assignmentPayload : [];
      onChange(updateStep(doc, section, index, {
        actionConfig: {
          ...config,
          assignmentPayload: [...entries,
            slaEntryFromTarget('candidateGroups', { type: 'group' })],
        },
      }));
    };
    return (
      <div className="sla-payload-col">
        {locations.map((location) => (
          <div key={location.entryIndex} className="sla-assignment-row">
            <Field label={tr('sla.assignmentKind')}>
            <Select<SlaAssignmentKind> aria-label={tr('sla.assignmentKind')}
              value={location.kind}
              options={ASSIGNMENT_KINDS.map((k) => ({
                value: k,
                label: tr(({
                  assignee: 'sla.assignKindAssignee',
                  owner: 'sla.assignKindOwner',
                  candidateGroups: 'sla.assignKindCandidateGroups',
                  candidateUsers: 'sla.assignKindCandidateUsers',
                  participantGroups: 'sla.assignKindParticipantGroups',
                  participantUsers: 'sla.assignKindParticipantUsers',
                  watcherGroups: 'sla.assignKindWatcherGroups',
                  watcherUsers: 'sla.assignKindWatcherUsers',
                } as const)[k]),
              }))}
              onChange={(kind) => location.target && onChange(
                setSlaAssignment(doc, location, kind, location.target))} />
            </Field>
            <Field label={tr('common.assignment')}>
            <AssignmentTargetPicker identity={identity}
              value={location.target} allowClear={false}
              ariaLabel={tr('common.assignment')}
              onChange={(target) => target && onChange(
                setSlaAssignment(doc, location, location.kind, target))} />
            </Field>
            <Button size="small" type="text" danger icon={<DeleteOutlined />}
              aria-label={tr('sla.removeAssignment')}
              onClick={() => onChange(removeSlaAssignment(doc, location))} />
          </div>
        ))}
        <Button size="small" icon={<PlusOutlined />} onClick={addEntry}>
          {tr('common.assignment')}
        </Button>
      </div>
    );
  }

  if (action === 'startProcess' || action === 'startCase') {
    const params = Array.isArray(data.inParameters)
      ? data.inParameters.filter(
        (p): p is SlaDoc => Boolean(p) && typeof p === 'object') : [];
    const setParams = (next: SlaDoc[]) => payload('inParameters', next);
    return (
      <div className="sla-payload-col">
        <Field label={tr('sla.definitionKey')}>
          <Input aria-label={tr('sla.definitionKey')}
            value={payloadString(step, 'key')}
            onChange={(e) => payload('key', e.target.value)} />
        </Field>
        {params.map((param, i) => (
          <div key={i} className="sla-param-row">
            <Field label={tr('sla.sourceVariable')}>
              <Input aria-label={tr('sla.sourceVariable')}
                value={typeof param.sourceVariable === 'string'
                  ? param.sourceVariable : ''}
                onChange={(e) => setParams(params.map((p, j) => j === i
                  ? { ...p, sourceVariable: e.target.value } : p))} />
            </Field>
            <Field label={tr('sla.sourceExpression')}>
              <Input aria-label={tr('sla.sourceExpression')}
                value={typeof param.sourceExpression === 'string'
                  ? param.sourceExpression : ''}
                onChange={(e) => setParams(params.map((p, j) => j === i
                  ? { ...p, sourceExpression: e.target.value } : p))} />
            </Field>
            <Field label={tr('sla.targetVariable')}>
              <Input aria-label={tr('sla.targetVariable')}
                value={typeof param.targetVariable === 'string'
                  ? param.targetVariable : ''}
                onChange={(e) => setParams(params.map((p, j) => j === i
                  ? { ...p, targetVariable: e.target.value } : p))} />
            </Field>
            <Button size="small" type="text" danger icon={<DeleteOutlined />}
              aria-label={tr('sla.removeParameter')}
              onClick={() => setParams(params.filter((_, j) => j !== i))} />
          </div>
        ))}
        <Button size="small" icon={<PlusOutlined />}
          onClick={() => setParams([...params, {
            sourceVariable: '', sourceExpression: '', targetVariable: '',
          }])}>
          {tr('sla.parameter')}
        </Button>
      </div>
    );
  }

  if (action === 'expression') {
    return (
      <Field label={tr('common.expression')} wide>
        <Input.TextArea aria-label={tr('common.expression')} rows={2}
          value={payloadString(step, 'value')}
          onChange={(e) => payload('value', e.target.value)} />
      </Field>
    );
  }

  if (action === 'variable') {
    return (
      <div className="sla-payload-col">
        <Field label={tr('sla.variableName')}>
          <Input aria-label={tr('sla.variableName')}
            value={payloadString(step, 'name')}
            onChange={(e) => payload('name', e.target.value)} />
        </Field>
        <Field label={tr('sla.variableValueExpression')}>
          <Input aria-label={tr('sla.variableValueExpression')}
            value={payloadString(step, 'valueExpression')}
            onChange={(e) => payload('valueExpression', e.target.value)} />
        </Field>
      </div>
    );
  }

  if (action === 'email') {
    const bodyType = payloadString(step, 'bodyType') || 'text';
    return (
      <div className="sla-payload-col">
        <Field label={tr('common.to')}>
          <Select aria-label={tr('common.to')} mode="tags"
            value={payloadStringList(step, 'to')}
            onChange={(v) => payload('to', v)} />
        </Field>
        <Field label={tr('sla.cc')}>
          <Select aria-label={tr('sla.cc')} mode="tags"
            value={payloadStringList(step, 'cc')}
            onChange={(v) => payload('cc', v)} />
        </Field>
        <Field label={tr('common.subject')}>
          <Input aria-label={tr('common.subject')}
            value={payloadString(step, 'subject')}
            onChange={(e) => payload('subject', e.target.value)} />
        </Field>
        <Field label={tr('documents.contentType')}>
        <span className="sla-payload-row">
          <Select aria-label={tr('documents.contentType')} value={bodyType}
            options={['text', 'html', 'template'].map((t) => ({
              value: t,
              label: t === 'html' ? 'HTML'
                : tr(t === 'text'
                  ? 'sla.bodyTypeText' : 'sla.bodyTypeTemplate'),
            }))}
            onChange={(t) => payload('bodyType', t)} />
          {bodyType === 'template' && (
            <Input aria-label={tr('sla.bodyTypeTemplate')}
              placeholder={tr('sla.bodyTypeTemplate')}
              value={payloadString(step, 'bodyTemplateModel')}
              onChange={(e) => payload('bodyTemplateModel', e.target.value)} />
          )}
        </span>
        </Field>
        <Field label={tr('common.body')}>
          <Input.TextArea aria-label={tr('common.body')} rows={3}
            value={payloadString(step, 'body')}
            onChange={(e) => payload('body', e.target.value)} />
        </Field>
      </div>
    );
  }

  if (action === 'sendconversationmessage') {
    return (
      <div className="sla-payload-col">
        <Field label={tr('sla.conversationId5106')}>
          <Input aria-label={tr('sla.conversationId5106')}
            value={payloadString(step, 'conversationId')}
            onChange={(e) => payload('conversationId', e.target.value)} />
        </Field>
        <Field label={tr('sla.messageText')}>
          <Input.TextArea aria-label={tr('sla.messageText')} rows={2}
            value={payloadString(step, 'messageText')}
            onChange={(e) => payload('messageText', e.target.value)} />
        </Field>
      </div>
    );
  }

  return ACTION_PAYLOAD_KEYS[action] ? null : (
    <span className="muted">{tr('sla.actionOther')}</span>
  );
}
