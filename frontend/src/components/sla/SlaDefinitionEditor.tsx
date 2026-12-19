import { t as tr } from '../../i18n';
import { useMemo, useState, type ReactNode } from 'react';
import {
  AutoComplete, Button, Checkbox, DatePicker, Input, InputNumber, Radio,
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
import { friendlyErrorText } from '../errorText';
import { formatViDateTime } from './slaDisplayLogic';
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

const TIMEZONES = [
  'Asia/Ho_Chi_Minh', 'UTC', 'Asia/Singapore', 'Asia/Tokyo',
  'Europe/London', 'Europe/Berlin', 'America/New_York',
  'America/Los_Angeles', 'Australia/Sydney',
];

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

const unitOptions = TIME_UNITS.map((u) => ({ value: u, label: u }));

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
    <Field label={label} wide>
      <span className="sla-due-row">
        <Segmented size="small" disabled={disabled} value={mode}
          aria-label={`${label} mode`}
          options={[
            { value: 'value', label: tr('common.value') },
            { value: 'expression', label: '${}' },
          ]}
          onChange={(m) => onChange({ mode: m as 'value' | 'expression' })} />
        {mode === 'value' ? (
          <Input aria-label={label} disabled={disabled} inputMode="decimal"
            value={value} placeholder="4"
            onChange={(e) => onChange({ value: e.target.value })} />
        ) : (
          <Input aria-label={`${label} expression`} disabled={disabled}
            value={expression} placeholder={tr('sla.dueHours')}
            onChange={(e) => onChange({ expression: e.target.value })} />
        )}
        <Select aria-label={`${label} unit`} disabled={disabled}
          value={unit} options={unitOptions} style={{ width: 96 }}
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
      <Field label={tr('common.key')}>
        <Input aria-label={tr('common.key')} value={docString(doc, 'key')}
          placeholder="loanApplicationSLA"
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
        <Field label={tr('sla.calendarBean')}>
          <Input aria-label={tr('sla.customCalendar')}
            value={docString(doc, 'businessCalendarValue')}
            onChange={(e) => onChange(setTextField(
              doc, 'businessCalendarValue', e.target.value))} />
        </Field>
      )}
      <Field label={tr('sla.holidays')}>
        <AutoComplete aria-label={tr('sla.holidayCalendar')} allowClear
          value={docString(doc, 'holidayCalendarKey') || undefined}
          options={holidayCalendars.map((k) => ({ value: k }))}
          placeholder={tr('sla.vnHolidays')}
          onChange={(v) => onChange(setTextField(doc, 'holidayCalendarKey', v ?? ''))} />
      </Field>
      <Field label={tr('sla.timezone')}>
        <AutoComplete aria-label={tr('sla.timezone')} allowClear
          value={docString(doc, 'timezone') || undefined}
          options={TIMEZONES.map((tz) => ({ value: tz }))}
          placeholder={tr('sla.asiaHoChiMinh')}
          onChange={(v) => onChange(setTextField(doc, 'timezone', v ?? ''))} />
      </Field>
      {(['completion', 'reaction'] as DueKind[]).map((kind) => {
        const due = dueConfig(doc, kind);
        const enabled = kind === 'completion'
          ? tracksCompletion(slaType) : tracksReaction(slaType);
        return (
          <DueField key={kind}
            label={kind === 'completion' ? 'Completion due' : 'Reaction due'}
            mode={due.mode} value={due.value} expression={due.expression}
            unit={due.unit} disabled={!enabled}
            onChange={(patch) => onChange(setDueConfig(doc, kind, patch))} />
        );
      })}
      {tracksReaction(slaType) && (
        <Field label={tr('sla.startOnClaim')}>
          <Switch aria-label={tr('sla.startOnClaim')}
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
            <span className="muted">
              {[preview.businessCalendarType, preview.businessCalendarValue]
                .filter(Boolean).join('/')}
              {preview.holidayCalendarKey
                ? ` · ${preview.holidayCalendarKey}` : ''}
              {preview.timezone ? ` · ${preview.timezone}` : ''}
            </span>
          </span>
        )}
        {previewError && (
          <span className="sla-inline-error" title={previewError}>
            {friendlyErrorText(previewError)}
          </span>
        )}
        {preview && preview.problems.length > 0 && (
          <ul className="inline-error sla-preview-problems">
            {preview.problems.map((p, i) => (
              <li key={i}>{p.description}</li>
            ))}
          </ul>
        )}
      </div>
    </div>
  );

  const stepsTab = (section: SlaStepSection) => (
    <StepsEditor identity={identity} doc={doc} section={section}
      onChange={onChange} />
  );

  const suspension = suspendConfig(doc);
  const suspensionTab = (
    <div className="sla-form-grid">
      <Field label={tr('sla.allowSuspension')}>
        <Switch aria-label={tr('sla.allowSuspension')} checked={suspension.allowed}
          onChange={(v) => onChange(setSuspendConfig(doc, { allowed: v }))} />
      </Field>
      <Field label={tr('sla.allowedFor')} wide>
        <Checkbox.Group aria-label={tr('sla.suspendRoles')} value={suspension.roles}
          options={SUSPEND_ROLES.map((r) => ({ value: r, label: r }))}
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
              options={unitOptions} style={{ width: 96 }}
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
    <Tabs className="sla-editor-tabs" activeKey={activeTab} items={items}
      onChange={(key) => {
        if (key === 'json') {
          setJsonText(docToJson(doc));
          setJsonError(null);
        }
        setTab(key);
      }} />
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
            value: p.value, label: `${p.value} · ${p.label}`,
          }))}
          onChange={(v) => onChange(
            setField(doc, 'businessCalendarValue', v))} />
      </Field>
      <Field label={tr('sla.customWeek')}>
        <Switch aria-label={tr('sla.customWorkingWeek')} checked={custom}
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
                    <Input aria-label={`${day} start ${i + 1}`} type="time"
                      value={interval.start}
                      onChange={(e) => setDay(day, list.map((x, j) =>
                        j === i ? { ...x, start: e.target.value } : x))} />
                    <span aria-hidden>–</span>
                    <Input aria-label={`${day} end ${i + 1}`} type="time"
                      value={interval.end}
                      onChange={(e) => setDay(day, list.map((x, j) =>
                        j === i ? { ...x, end: e.target.value } : x))} />
                    <Button size="small" type="text" danger
                      aria-label={`Remove ${day} interval ${i + 1}`}
                      icon={<DeleteOutlined />}
                      onClick={() => setDay(day,
                        list.filter((_, j) => j !== i))} />
                  </span>
                ))}
                <Button size="small" type="text" icon={<PlusOutlined />}
                  aria-label={`Add ${day} interval`}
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
      value: a, label: SLA_ACTION_LABELS[a] ?? a,
    }));
  }, [section, action]);
  const patch = (p: Partial<SlaStepDoc>) =>
    onChange(updateStep(doc, section, index, p));
  const payload = (field: string, value: unknown) =>
    onChange(setPayloadField(doc, section, index, field, value));

  const escalationTimeMode = docString(step, 'escalationTimeExpression')
    ? 'expression' : 'value';

  return (
    <section className="sla-step" aria-label={`Step ${index + 1}`}>
      <div className="sla-step-head">
        <Select aria-label={tr('common.action')} value={action || undefined}
          options={actionOptions} style={{ width: 170 }}
          onChange={(a) => onChange(setStepAction(doc, section, index, a))} />
        <Input aria-label={tr('common.condition')} placeholder={tr('sla.condition')}
          value={docString(step, 'condition')}
          onChange={(e) => patch({ condition: e.target.value })} />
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
          <Input aria-label={tr('sla.stepId')} placeholder="step1" style={{ width: 110 }}
            value={docString(step, 'stepId')}
            onChange={(e) => patch({ stepId: e.target.value })} />
          <Select aria-label={tr('sla.escalationType')}
            value={docString(step, 'escalationType') || 'completion'}
            options={ESCALATION_TYPES.map((t) => ({
              value: t,
              label: t === 'completion' ? 'Completion' : 'Reaction',
            }))}
            onChange={(t) => patch({ escalationType: t })} />
          <Select aria-label={tr('sla.escalationRelative')}
            value={docString(step, 'escalationRelativeType') || 'before'}
            options={ESCALATION_RELATIVE_TYPES.map((t) => ({
              value: t, label: t,
            }))}
            onChange={(t) => patch({ escalationRelativeType: t })} />
          <Segmented size="small" value={escalationTimeMode}
            aria-label={tr('sla.escalationTimeMode')}
            options={[
              { value: 'value', label: tr('common.value') },
              { value: 'expression', label: '${}' },
            ]}
            onChange={(m) => patch(m === 'expression'
              ? { escalationTimeExpression: docString(step, 'escalationTimeValue'),
                  escalationTimeValue: undefined }
              : { escalationTimeValue: docString(step, 'escalationTimeExpression'),
                  escalationTimeExpression: undefined })} />
          {escalationTimeMode === 'value' ? (
            <Input aria-label={tr('sla.escalationTime')} inputMode="decimal"
              style={{ width: 80 }}
              value={docString(step, 'escalationTimeValue')}
              onChange={(e) => patch({ escalationTimeValue: e.target.value })} />
          ) : (
            <Input aria-label={tr('sla.escalationTimeExpression')} style={{ width: 160 }}
              placeholder={tr('sla.hours')}
              value={docString(step, 'escalationTimeExpression')}
              onChange={(e) => patch(
                { escalationTimeExpression: e.target.value })} />
          )}
          <Select aria-label={tr('sla.escalationUnit')}
            value={docString(step, 'escalationTimeUnit') || 'hour'}
            options={unitOptions} style={{ width: 96 }}
            onChange={(u) => patch({ escalationTimeUnit: u })} />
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
      <div className="sla-payload-row">
        <Segmented size="small" value={mode} aria-label={tr('sla.priorityMode')}
          options={[
            { value: 'value', label: tr('common.value') },
            { value: 'expression', label: '${}' },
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
          <Input aria-label={tr('sla.priorityExpression')} placeholder={tr('sla.priority')}
            value={payloadString(step, 'expression')}
            onChange={(e) => payload('expression', e.target.value)} />
        )}
      </div>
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
            <Select<SlaAssignmentKind> aria-label={tr('sla.assignmentKind')}
              value={location.kind}
              options={ASSIGNMENT_KINDS.map((k) => ({ value: k, label: k }))}
              onChange={(kind) => location.target && onChange(
                setSlaAssignment(doc, location, kind, location.target))} />
            <AssignmentTargetPicker identity={identity}
              value={location.target} allowClear={false}
              ariaLabel="Assignment target"
              onChange={(target) => target && onChange(
                setSlaAssignment(doc, location, location.kind, target))} />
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
        <Input aria-label={tr('common.definitionKey')} placeholder={tr('common.key')}
          value={payloadString(step, 'key')}
          onChange={(e) => payload('key', e.target.value)} />
        {params.map((param, i) => (
          <div key={i} className="sla-param-row">
            <Input aria-label={tr('sla.sourceVariable')} placeholder="sourceVariable"
              value={typeof param.sourceVariable === 'string'
                ? param.sourceVariable : ''}
              onChange={(e) => setParams(params.map((p, j) => j === i
                ? { ...p, sourceVariable: e.target.value } : p))} />
            <Input aria-label={tr('sla.sourceExpression')} placeholder="${...}"
              value={typeof param.sourceExpression === 'string'
                ? param.sourceExpression : ''}
              onChange={(e) => setParams(params.map((p, j) => j === i
                ? { ...p, sourceExpression: e.target.value } : p))} />
            <Input aria-label={tr('sla.targetVariable')} placeholder="targetVariable"
              value={typeof param.targetVariable === 'string'
                ? param.targetVariable : ''}
              onChange={(e) => setParams(params.map((p, j) => j === i
                ? { ...p, targetVariable: e.target.value } : p))} />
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
      <Input.TextArea aria-label={tr('common.expression')} rows={2} placeholder="${...}"
        value={payloadString(step, 'value')}
        onChange={(e) => payload('value', e.target.value)} />
    );
  }

  if (action === 'variable') {
    return (
      <div className="sla-payload-row">
        <Input aria-label={tr('sla.variableName')} placeholder="name"
          value={payloadString(step, 'name')}
          onChange={(e) => payload('name', e.target.value)} />
        <Input aria-label={tr('sla.variableValueExpression')} placeholder="${...}"
          value={payloadString(step, 'valueExpression')}
          onChange={(e) => payload('valueExpression', e.target.value)} />
      </div>
    );
  }

  if (action === 'email') {
    const bodyType = payloadString(step, 'bodyType') || 'text';
    return (
      <div className="sla-payload-col">
        <Select aria-label={tr('sla.emailTo')} mode="tags" placeholder={tr('common.to')}
          value={payloadStringList(step, 'to')}
          onChange={(v) => payload('to', v)} />
        <Select aria-label={tr('sla.emailCc')} mode="tags" placeholder={tr('sla.cc')}
          value={payloadStringList(step, 'cc')}
          onChange={(v) => payload('cc', v)} />
        <Input aria-label={tr('sla.emailSubject')} placeholder={tr('common.subject')}
          value={payloadString(step, 'subject')}
          onChange={(e) => payload('subject', e.target.value)} />
        <div className="sla-payload-row">
          <Select aria-label={tr('sla.emailBodyType')} value={bodyType}
            options={['text', 'html', 'template'].map((t) => ({
              value: t, label: t,
            }))}
            onChange={(t) => payload('bodyType', t)} />
          {bodyType === 'template' && (
            <Input aria-label={tr('sla.emailTemplate')} placeholder={tr('sla.templateKey')}
              value={payloadString(step, 'bodyTemplateModel')}
              onChange={(e) => payload('bodyTemplateModel', e.target.value)} />
          )}
        </div>
        <Input.TextArea aria-label={tr('sla.emailBody')} rows={3} placeholder={tr('common.body')}
          value={payloadString(step, 'body')}
          onChange={(e) => payload('body', e.target.value)} />
      </div>
    );
  }

  if (action === 'sendconversationmessage') {
    return (
      <div className="sla-payload-col">
        <Input aria-label={tr('sla.conversationId5106')} placeholder={tr('sla.conversationId')}
          value={payloadString(step, 'conversationId')}
          onChange={(e) => payload('conversationId', e.target.value)} />
        <Input.TextArea aria-label={tr('sla.messageText')} rows={2} placeholder={tr('common.message')}
          value={payloadString(step, 'messageText')}
          onChange={(e) => payload('messageText', e.target.value)} />
      </div>
    );
  }

  return ACTION_PAYLOAD_KEYS[action] ? null : (
    <span className="muted">{action}</span>
  );
}
