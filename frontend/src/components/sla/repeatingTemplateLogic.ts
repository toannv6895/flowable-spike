// Logic thuần cho editor mẫu leo thang lặp (pha 1): kiểm tra phía
// client khớp giới hạn backend (RepeatingEscalationTemplate) để lỗi
// hiện ngay tại trường, đặc biệt mã mẫu trống — backend tự thay mã
// mặc định khi trống, nhưng editor bắt buộc nhập rõ để không sinh
// stepId ngoài ý muốn. Không fetch, không React.
import { t as tr, type MessageKey } from '../../i18n';
import type {
  ExpandedStep, ExpandedTemplate, RepeatingTemplateInput,
} from '../../api/slaClient';
import {
  stepsOf, type SlaDoc, type SlaStepDoc,
} from './slaEditorLogic';

export const TEMPLATE_KEY_PATTERN = /^[A-Za-z0-9_-]{1,64}$/;
export const MAX_REPEATS = 20;
export const MAX_URGENCY_INCREMENT = 50;

export type TemplateProblem =
  | 'keyRequired' | 'keyInvalid' | 'intervalInvalid'
  | 'repeatsInvalid' | 'ladderEmpty' | 'priorityInvalid';

export const TEMPLATE_PROBLEM_KEYS: Record<TemplateProblem, MessageKey> = {
  keyRequired: 'sla.tplKeyRequired',
  keyInvalid: 'sla.tplKeyInvalid',
  intervalInvalid: 'sla.tplIntervalInvalid',
  repeatsInvalid: 'sla.tplRepeatsInvalid',
  ladderEmpty: 'sla.tplLadderEmpty',
  priorityInvalid: 'sla.tplPriorityInvalid',
};

export function templateProblems(
  input: RepeatingTemplateInput,
): TemplateProblem[] {
  const problems: TemplateProblem[] = [];
  if (!input.templateKey.trim()) problems.push('keyRequired');
  else if (!TEMPLATE_KEY_PATTERN.test(input.templateKey.trim())) {
    problems.push('keyInvalid');
  }
  if (!Number.isFinite(input.intervalValue) || input.intervalValue <= 0) {
    problems.push('intervalInvalid');
  }
  if (!Number.isInteger(input.maxRepeats)
    || input.maxRepeats < 1 || input.maxRepeats > MAX_REPEATS) {
    problems.push('repeatsInvalid');
  }
  if (input.actionLadder.length === 0
    || input.actionLadder.some((a) => !a)) {
    problems.push('ladderEmpty');
  }
  if (!(input.basePriority >= 0 && input.basePriority <= 100)
    || !(input.urgencyIncrement >= 0
      && input.urgencyIncrement <= MAX_URGENCY_INCREMENT)) {
    problems.push('priorityInvalid');
  }
  return problems;
}

export const defaultTemplate = (): RepeatingTemplateInput => ({
  templateKey: 'passed-deadline',
  dueKind: 'completion',
  intervalValue: 4,
  intervalUnit: 'hour',
  maxRepeats: 5,
  basePriority: 50,
  urgencyIncrement: 10,
  actionLadder: ['email', 'priority', 'assignment'],
});

/** Hành động của lần lặp n (1-based): đi hết thang rồi giữ nấc cuối. */
export function ladderActionAt(ladder: string[], repeat: number): string {
  if (ladder.length === 0) return '';
  return ladder[Math.min(repeat - 1, ladder.length - 1)];
}

export function unitLabel(unit: string, count?: number): string {
  const one = count === 1;
  switch (unit) {
    case 'second':
      return tr(one ? 'sla.unitSecondOne' : 'sla.unitSecond');
    case 'minute':
      return tr(one ? 'sla.unitMinuteOne' : 'sla.unitMinute');
    case 'day': return tr(one ? 'sla.unitDayOne' : 'sla.unitDay');
    default: return tr(one ? 'sla.unitHourOne' : 'sla.unitHour');
  }
}

/** Tên trường thiếu dễ hiểu; trường lạ gộp chung, không lộ mã thô. */
const MISSING_FIELD_LABELS: Record<string, () => string> = {
  'emailPayload.to': () => tr('sla.emailTo'),
  'emailPayload.subject': () => tr('common.subject'),
  'emailPayload.body': () => tr('common.body'),
  'priorityPayload.value': () => tr('sla.priorityValue'),
  'assignmentPayload': () => tr('sla.actionAssignment'),
  'expressionPayload.value': () => tr('sla.actionExpression'),
  'variablePayload.name': () => tr('sla.variableName'),
  'variablePayload.valueExpression': () => tr('sla.variableValueExpression'),
  'startProcessPayload.key': () => tr('sla.actionStartProcess'),
  'startCasePayload.key': () => tr('sla.actionStartCase'),
  'sendconversationmessage.conversationId':
    () => tr('sla.conversationId5106'),
  'sendconversationmessage.messageText': () => tr('sla.messageText'),
  'action': () => tr('sla.actionOther'),
};

export const missingFieldLabel = (field: string): string =>
  MISSING_FIELD_LABELS[field]?.() ?? tr('sla.tplMissingGeneric');

/** Thiếu thông tin theo stepId, đã dịch tên trường. */
export function missingByStep(
  expanded: ExpandedTemplate,
): Map<string, string[]> {
  const map = new Map<string, string[]>();
  for (const entry of expanded.missingFields ?? []) {
    map.set(entry.stepId,
      [...new Set(entry.fields.map(missingFieldLabel))]);
  }
  return map;
}

/**
 * Áp bước đã mở rộng vào thang leo thang của definition: bước trùng
 * stepId bị thay tại chỗ (áp lại cùng mẫu không nhân đôi), bước khác
 * giữ nguyên thứ tự, bước mới nối cuối. Không ghi đè im lặng bước
 * không liên quan.
 */
export function applyExpandedSteps(
  doc: SlaDoc, steps: ExpandedStep[],
): SlaDoc {
  const existing = stepsOf(doc, 'escalationDefinitions');
  const incoming = new Map(steps.map((s) => [s.stepId, s]));
  const merged: SlaStepDoc[] = existing.map((step) => {
    const replacement = incoming.get(String(step.stepId ?? ''));
    if (replacement) incoming.delete(replacement.stepId);
    return replacement ? { ...replacement } : step;
  });
  for (const step of steps) {
    if (incoming.has(step.stepId)) merged.push({ ...step });
  }
  return { ...doc, escalationDefinitions: merged };
}

/** stepId đã có trong definition, gửi kèm expand để server chặn trùng. */
export const existingEscalationStepIds = (doc: SlaDoc): string[] =>
  stepsOf(doc, 'escalationDefinitions')
    .map((s) => String(s.stepId ?? ''))
    .filter(Boolean);

/**
 * Lỗi expand từ server: không hiện nguyên văn tiếng Anh/mã trường.
 * Trường đã biết trong message được dịch tên; còn lại câu trung tính.
 */
const EXPAND_FIELD_LABELS: [RegExp, () => string][] = [
  [/templateKey/, () => tr('sla.tplKey')],
  [/intervalValue|intervalUnit/, () => tr('sla.tplInterval')],
  [/maxRepeats/, () => tr('sla.tplRepeatsInvalid')],
  [/actionLadder/, () => tr('sla.tplLadder')],
  [/basePriority|urgencyIncrement/, () => tr('sla.tplPriorityInvalid')],
  [/dueKind/, () => tr('sla.escalationType')],
  [/stepId/, () => tr('sla.stepId')],
];

export function expandErrorLabel(message: string): string {
  const hit = EXPAND_FIELD_LABELS.find(([pattern]) => pattern.test(message));
  return hit
    ? tr('sla.tplExpandInvalid', [hit[1]()])
    : tr('sla.tplExpandFailed');
}
