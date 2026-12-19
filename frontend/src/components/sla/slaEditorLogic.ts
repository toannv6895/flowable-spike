// Logic thuần cho SLA definition editor: đọc/ghi document JSON mà không
// làm mất field lạ (mọi setter clone sâu rồi chỉ đụng field của mình).
// Không fetch, không React — unit test trực tiếp.
import { t as tr } from '../../i18n';
import type { SlaStepSection } from '../assignment/slaAssignment';

export type { SlaStepSection };
export type SlaDoc = Record<string, unknown>;
export type SlaStepDoc = Record<string, unknown>;

export const SLA_TYPES = ['none', 'completion', 'inProgressStart', 'all'] as const;
export const SLA_TYPE_LABELS: Record<string, string> = {
  get none() { return tr('sla.typeNone'); },
  get completion() { return tr('sla.typeCompletion'); },
  get inProgressStart() { return tr('sla.typeInProgressStart'); },
  get all() { return tr('sla.typeAll'); },
};

export const CALENDAR_TYPES = ['24_7', 'working_week', 'custom'] as const;
export const CALENDAR_TYPE_LABELS: Record<string, string> = {
  get 24_7() { return tr('sla.calendarType24_7'); },
  get working_week() { return tr('sla.calendarTypeWorking_week'); },
  get custom() { return tr('sla.calendarTypeCustom'); },
};

export interface CalendarPreset {
  value: string;
  label: string;
  days: string[];
  start: string;
  end: string;
}

const MON_FRI = ['MONDAY', 'TUESDAY', 'WEDNESDAY', 'THURSDAY', 'FRIDAY'];
const MON_SAT = [...MON_FRI, 'SATURDAY'];
const SUN_THU = ['SUNDAY', 'MONDAY', 'TUESDAY', 'WEDNESDAY', 'THURSDAY'];

export const CALENDAR_PRESETS: CalendarPreset[] = [
  { value: 'standard', get label() { return tr('sla.monFri817'); }, days: MON_FRI, start: '08:00', end: '17:00' },
  { value: 'extended', get label() { return tr('sla.monFri719'); }, days: MON_FRI, start: '07:00', end: '19:00' },
  { value: 'plus', get label() { return tr('sla.monSat817'); }, days: MON_SAT, start: '08:00', end: '17:00' },
  { value: 'plus_extended', get label() { return tr('sla.monSat719'); }, days: MON_SAT, start: '07:00', end: '19:00' },
  { value: 'sunday', get label() { return tr('sla.sunThu817'); }, days: SUN_THU, start: '08:00', end: '17:00' },
  { value: 'sunday_extended', get label() { return tr('sla.sunThu719'); }, days: SUN_THU, start: '07:00', end: '19:00' },
];

export const WEEKDAYS = [
  'MONDAY', 'TUESDAY', 'WEDNESDAY', 'THURSDAY', 'FRIDAY', 'SATURDAY', 'SUNDAY',
] as const;
export const WEEKDAY_LABELS: Record<string, string> = {
  get MONDAY() { return tr('sla.weekdayMONDAY'); },
  get TUESDAY() { return tr('sla.weekdayTUESDAY'); },
  get WEDNESDAY() { return tr('sla.weekdayWEDNESDAY'); },
  get THURSDAY() { return tr('sla.weekdayTHURSDAY'); },
  get FRIDAY() { return tr('sla.weekdayFRIDAY'); },
  get SATURDAY() { return tr('sla.weekdaySATURDAY'); },
  get SUNDAY() { return tr('sla.weekdaySUNDAY'); },
};

export const TIME_UNITS = ['second', 'minute', 'hour', 'day'] as const;

export const SLA_ACTIONS = [
  'priority', 'assignment', 'startProcess', 'startCase',
  'expression', 'variable', 'email', 'sendconversationmessage',
] as const;
export const SLA_ACTION_LABELS: Record<string, string> = {
  get priority() { return tr('sla.actionPriority'); },
  get assignment() { return tr('sla.actionAssignment'); },
  get startProcess() { return tr('sla.actionStartProcess'); },
  get startCase() { return tr('sla.actionStartCase'); },
  get expression() { return tr('sla.actionExpression'); },
  get variable() { return tr('sla.actionVariable'); },
  get email() { return tr('sla.actionEmail'); },
  get sendconversationmessage() { return tr('sla.actionSendconversationmessage'); },
};

/** action -> khoá payload trong actionConfig. */
export const ACTION_PAYLOAD_KEYS: Record<string, string> = {
  priority: 'priorityPayload',
  assignment: 'assignmentPayload',
  startProcess: 'startProcessPayload',
  startCase: 'startCasePayload',
  expression: 'expressionPayload',
  variable: 'variablePayload',
  email: 'emailPayload',
  sendconversationmessage: 'sendconversationmessage',
};

/** Completion không chạy action runtime priority/assignment. */
export function actionsForSection(section: SlaStepSection): string[] {
  return section === 'completionDefinitions'
    ? SLA_ACTIONS.filter((a) => a !== 'priority' && a !== 'assignment')
    : [...SLA_ACTIONS];
}

export const SUSPEND_ROLES = [
  'owner', 'assignee', 'candidates', 'participants',
] as const;
export const SUSPEND_LIMIT_TYPES = [
  'unlimited', 'completion', 'inProgressStart',
  'relatedToCompletion', 'relatedToInProgressStart',
] as const;
export const SUSPEND_LIMIT_LABELS: Record<string, string> = {
  get unlimited() { return tr('sla.suspendLimitUnlimited'); },
  get completion() { return tr('sla.suspendLimitCompletion'); },
  get inProgressStart() { return tr('sla.suspendLimitInProgressStart'); },
  get relatedToCompletion() { return tr('sla.suspendLimitRelatedToCompletion'); },
  get relatedToInProgressStart() { return tr('sla.suspendLimitRelatedToInProgressStart'); },
};

export const ESCALATION_TYPES = ['completion', 'inProgressStart'] as const;
export const ESCALATION_RELATIVE_TYPES = ['before', 'after'] as const;

const isRecord = (v: unknown): v is SlaDoc =>
  Boolean(v) && typeof v === 'object' && !Array.isArray(v);

export const cloneDoc = (doc: SlaDoc): SlaDoc =>
  JSON.parse(JSON.stringify(doc)) as SlaDoc;

export const docString = (doc: SlaDoc, field: string): string =>
  typeof doc[field] === 'string' ? doc[field] as string : '';

export const docBool = (doc: SlaDoc, field: string): boolean =>
  doc[field] === true;

/** Ghi một field; undefined xoá khoá, còn lại giữ nguyên (kể cả null). */
export function setField(doc: SlaDoc, field: string, value: unknown): SlaDoc {
  const next = cloneDoc(doc);
  if (value === undefined) delete next[field];
  else next[field] = value;
  return next;
}

/** Field text: rỗng -> xoá khoá (không để chuỗi rỗng trong definition). */
export const setTextField = (doc: SlaDoc, field: string, value: string): SlaDoc =>
  setField(doc, field, value === '' ? undefined : value);

// ------------------------------------------------------------ calendar

export function setCalendarType(doc: SlaDoc, type: string): SlaDoc {
  let next = setField(doc, 'businessCalendarType', type);
  if (type === 'working_week') {
    const preset = docString(next, 'businessCalendarValue');
    if (!CALENDAR_PRESETS.some((p) => p.value === preset)) {
      next = setField(next, 'businessCalendarValue', 'standard');
    }
  } else {
    // workingWeekIntervals chỉ hợp lệ với working_week.
    next = setField(next, 'workingWeekIntervals', undefined);
    next = setField(next, 'businessCalendarValue',
      type === 'custom' ? docString(next, 'businessCalendarValue') : null);
  }
  return next;
}

export interface WorkingInterval { start: string; end: string }

export function workingWeekIntervals(
  doc: SlaDoc,
): Record<string, WorkingInterval[]> | null {
  const raw = doc.workingWeekIntervals;
  if (!isRecord(raw)) return null;
  const result: Record<string, WorkingInterval[]> = {};
  for (const [day, list] of Object.entries(raw)) {
    if (!Array.isArray(list)) continue;
    result[day] = list.filter(isRecord).map((i) => ({
      start: typeof i.start === 'string' ? i.start : '',
      end: typeof i.end === 'string' ? i.end : '',
    }));
  }
  return result;
}

export const hasCustomWeek = (doc: SlaDoc): boolean =>
  workingWeekIntervals(doc) !== null;

/** Bật tuần tuỳ chỉnh, seed từ preset đang chọn. */
export function enableCustomWeek(doc: SlaDoc): SlaDoc {
  const preset = CALENDAR_PRESETS.find(
    (p) => p.value === docString(doc, 'businessCalendarValue'))
    ?? CALENDAR_PRESETS[0];
  const intervals: Record<string, WorkingInterval[]> = {};
  for (const day of preset.days) {
    intervals[day] = [{ start: preset.start, end: preset.end }];
  }
  return setField(doc, 'workingWeekIntervals', intervals);
}

export const disableCustomWeek = (doc: SlaDoc): SlaDoc =>
  setField(doc, 'workingWeekIntervals', undefined);

/** Ghi intervals một ngày; rỗng thì bỏ ngày đó khỏi map. */
export function setDayIntervals(
  doc: SlaDoc, day: string, intervals: WorkingInterval[],
): SlaDoc {
  const current = workingWeekIntervals(doc) ?? {};
  // Giữ field lạ trong từng interval cũ khi số lượng khớp vị trí.
  const raw = isRecord(doc.workingWeekIntervals)
    ? doc.workingWeekIntervals[day] : undefined;
  const rawList = Array.isArray(raw) ? raw : [];
  const merged = intervals.map((interval, i) => ({
    ...(isRecord(rawList[i]) ? rawList[i] as SlaDoc : {}),
    start: interval.start,
    end: interval.end,
  }));
  const next = { ...(isRecord(doc.workingWeekIntervals)
    ? doc.workingWeekIntervals : {}), ...current };
  if (merged.length === 0) delete next[day];
  else next[day] = merged;
  return setField(doc, 'workingWeekIntervals', next);
}

// ------------------------------------------------------------ due config

export type DueKind = 'completion' | 'reaction';

const DUE_FIELDS: Record<DueKind, {
  value: string; expression: string; unit: string;
}> = {
  completion: {
    value: 'completionDueDateValue',
    expression: 'completionDueDateExpression',
    unit: 'completionDueDateTimeUnit',
  },
  reaction: {
    value: 'inProgressStartDueDateValue',
    expression: 'inProgressStartDueDateExpression',
    unit: 'inProgressStartDueDateTimeUnit',
  },
};

export interface DueConfig {
  mode: 'value' | 'expression';
  value: string;
  expression: string;
  unit: string;
}

export function dueConfig(doc: SlaDoc, kind: DueKind): DueConfig {
  const fields = DUE_FIELDS[kind];
  const expression = docString(doc, fields.expression);
  return {
    mode: expression !== '' ? 'expression' : 'value',
    value: docString(doc, fields.value),
    expression,
    unit: docString(doc, fields.unit) || 'hour',
  };
}

/** Expression và value loại trừ nhau: ghi cái này thì xoá cái kia. */
export function setDueConfig(
  doc: SlaDoc, kind: DueKind, patch: Partial<DueConfig>,
): SlaDoc {
  const fields = DUE_FIELDS[kind];
  const current = dueConfig(doc, kind);
  const merged = { ...current, ...patch };
  let next = setField(doc, fields.unit, merged.unit || undefined);
  if (merged.mode === 'expression') {
    next = setTextField(next, fields.expression, merged.expression);
    next = setField(next, fields.value, undefined);
  } else {
    next = setTextField(next, fields.value, merged.value);
    next = setField(next, fields.expression, undefined);
  }
  return next;
}

export const tracksCompletion = (slaType: string): boolean =>
  slaType === 'completion' || slaType === 'all';
export const tracksReaction = (slaType: string): boolean =>
  slaType === 'inProgressStart' || slaType === 'all';
/** Tab Escalation ẩn khi slaType=none. */
export const escalationVisible = (slaType: string): boolean =>
  slaType !== 'none' && slaType !== '';

// ------------------------------------------------------------ steps

export function stepsOf(doc: SlaDoc, section: SlaStepSection): SlaStepDoc[] {
  const raw = doc[section];
  return Array.isArray(raw) ? raw.filter(isRecord) : [];
}

export function newStep(
  section: SlaStepSection, existing: SlaStepDoc[],
): SlaStepDoc {
  const action = section === 'assignmentDefinitions'
    ? 'assignment' : 'startProcess';
  const step: SlaStepDoc = {
    action,
    condition: '',
    actionConfig: defaultActionConfig(action),
  };
  if (section === 'escalationDefinitions') {
    const used = new Set(existing.map((s) => s.stepId));
    let n = existing.length + 1;
    while (used.has(`step${n}`)) n += 1;
    return {
      stepId: `step${n}`,
      escalationType: 'completion',
      escalationRelativeType: 'before',
      escalationTimeValue: '1',
      escalationTimeUnit: 'day',
      ...step,
    };
  }
  return step;
}

export function defaultActionConfig(action: string): SlaDoc {
  switch (action) {
    case 'priority': return { priorityPayload: { value: 50 } };
    case 'assignment': return { assignmentPayload: [] };
    case 'startProcess': return { startProcessPayload: { key: '', inParameters: [] } };
    case 'startCase': return { startCasePayload: { key: '', inParameters: [] } };
    case 'expression': return { expressionPayload: { value: '' } };
    case 'variable': return { variablePayload: { name: '', valueExpression: '' } };
    case 'email':
      return { emailPayload: { to: [], cc: [], subject: '', bodyType: 'text', body: '' } };
    case 'sendconversationmessage':
      return { sendconversationmessage: { conversationId: '', messageText: '' } };
    default: return {};
  }
}

const withSteps = (
  doc: SlaDoc, section: SlaStepSection, steps: SlaStepDoc[],
): SlaDoc => setField(doc, section, steps);

export function addStep(doc: SlaDoc, section: SlaStepSection): SlaDoc {
  const steps = stepsOf(doc, section);
  return withSteps(doc, section, [...steps, newStep(section, steps)]);
}

export function removeStep(
  doc: SlaDoc, section: SlaStepSection, index: number,
): SlaDoc {
  return withSteps(doc, section,
    stepsOf(doc, section).filter((_, i) => i !== index));
}

export function moveStep(
  doc: SlaDoc, section: SlaStepSection, index: number, delta: -1 | 1,
): SlaDoc {
  const steps = stepsOf(doc, section);
  const target = index + delta;
  if (target < 0 || target >= steps.length) return doc;
  const next = [...steps];
  [next[index], next[target]] = [next[target], next[index]];
  return withSteps(doc, section, next);
}

export function updateStep(
  doc: SlaDoc, section: SlaStepSection, index: number,
  patch: Partial<SlaStepDoc>,
): SlaDoc {
  const steps = stepsOf(doc, section);
  if (!steps[index]) return doc;
  const next = [...steps];
  next[index] = { ...next[index], ...patch };
  return withSteps(doc, section, next);
}

/**
 * Đổi action của step: giữ nguyên payload cũ trong actionConfig (đổi lại
 * không mất), chỉ seed payload mặc định khi action mới chưa có.
 */
export function setStepAction(
  doc: SlaDoc, section: SlaStepSection, index: number, action: string,
): SlaDoc {
  const step = stepsOf(doc, section)[index];
  if (!step) return doc;
  const config = isRecord(step.actionConfig) ? { ...step.actionConfig } : {};
  const payloadKey = ACTION_PAYLOAD_KEYS[action];
  if (payloadKey && !(payloadKey in config)) {
    Object.assign(config, defaultActionConfig(action));
  }
  return updateStep(doc, section, index, { action, actionConfig: config });
}

/** Payload object của action hiện tại (assignment là mảng, xem dưới). */
export function stepPayload(step: SlaStepDoc): SlaDoc {
  const key = ACTION_PAYLOAD_KEYS[String(step.action ?? '')];
  const config = isRecord(step.actionConfig) ? step.actionConfig : {};
  const payload = key ? config[key] : undefined;
  return isRecord(payload) ? payload : {};
}

/** Ghi một field payload, giữ các field payload khác + payload action khác. */
export function setPayloadField(
  doc: SlaDoc, section: SlaStepSection, index: number,
  field: string, value: unknown,
): SlaDoc {
  const step = stepsOf(doc, section)[index];
  if (!step) return doc;
  const key = ACTION_PAYLOAD_KEYS[String(step.action ?? '')];
  if (!key) return doc;
  const config = isRecord(step.actionConfig) ? { ...step.actionConfig } : {};
  const payload = isRecord(config[key]) ? { ...config[key] as SlaDoc } : {};
  if (value === undefined) delete payload[field];
  else payload[field] = value;
  config[key] = payload;
  return updateStep(doc, section, index, { actionConfig: config });
}

export const payloadString = (step: SlaStepDoc, field: string): string => {
  const value = stepPayload(step)[field];
  return typeof value === 'string' ? value : '';
};

export const payloadStringList = (step: SlaStepDoc, field: string): string[] => {
  const value = stepPayload(step)[field];
  if (Array.isArray(value)) {
    return value.filter((v): v is string => typeof v === 'string');
  }
  return typeof value === 'string' && value !== '' ? [value] : [];
};

// ------------------------------------------------------------ suspension

export interface SuspendConfig {
  allowed: boolean;
  roles: string[];
  limitType: string;
  limitValue: string;
  limitUnit: string;
}

export function suspendConfig(doc: SlaDoc): SuspendConfig {
  const limit = isRecord(doc.suspendTimeLimitConfig)
    ? doc.suspendTimeLimitConfig : {};
  return {
    allowed: docBool(doc, 'suspendAllowed'),
    roles: Array.isArray(doc.suspendAllowedRoles)
      ? doc.suspendAllowedRoles.filter(
        (r): r is string => typeof r === 'string') : [],
    limitType: typeof limit.type === 'string' ? limit.type : 'unlimited',
    limitValue: typeof limit.value === 'string' ? limit.value
      : typeof limit.value === 'number' ? String(limit.value) : '',
    limitUnit: typeof limit.unit === 'string' ? limit.unit : 'hour',
  };
}

export function setSuspendConfig(
  doc: SlaDoc, patch: Partial<SuspendConfig>,
): SlaDoc {
  const merged = { ...suspendConfig(doc), ...patch };
  let next = setField(doc, 'suspendAllowed', merged.allowed);
  next = setField(next, 'suspendAllowedRoles', merged.roles);
  const oldLimit = isRecord(doc.suspendTimeLimitConfig)
    ? doc.suspendTimeLimitConfig : {};
  next = setField(next, 'suspendTimeLimitConfig', {
    ...oldLimit,
    type: merged.limitType,
    value: merged.limitValue === '' ? undefined : merged.limitValue,
    unit: merged.limitUnit,
  });
  // JSON clone bỏ khoá undefined; dọn luôn cho doc sạch.
  const limit = next.suspendTimeLimitConfig as SlaDoc;
  if (limit.value === undefined) delete limit.value;
  return next;
}

// ------------------------------------------------------------ JSON view

export const docToJson = (doc: SlaDoc): string =>
  JSON.stringify(doc, null, 2);

/** Parse JSON view; lỗi trả message thay vì throw để UI hiện tại chỗ. */
export function jsonToDoc(
  text: string,
): { doc: SlaDoc } | { error: string } {
  try {
    const parsed: unknown = JSON.parse(text);
    if (!isRecord(parsed)) return { error: tr('sla.jSONMustBeAnObject') };
    return { doc: parsed };
  } catch (e) {
    return { error: e instanceof Error ? e.message : String(e) };
  }
}

/** Kiểm tra tối thiểu phía client; validate đầy đủ ở server. */
export function localProblems(doc: SlaDoc): string[] {
  const problems: string[] = [];
  if (!docString(doc, 'key').trim()) problems.push('missingKey');
  if (!docString(doc, 'name').trim()) problems.push('missingName');
  return problems;
}
