// Logic thuần panel SLA đa cấp (pha 2/3): nhãn cấp/trạng thái, thứ tự
// đồng hồ, mốc Goal/Deadline/Passed, lý do xếp hạng urgency, cặp chỉ
// số chống lách. Không fetch, không React — unit test trực tiếp.
// Không hiện UUID/mã thô: tên thật nếu API có, không thì nhãn cấp.
import { t as tr, type MessageKey } from '../../i18n';
import type {
  SlaAntiGaming, SlaClock, SlaDesignWarning, SlaLevelReportRow,
  SlaPendingOverride, UrgencyBreakdownPart,
} from '../../api/slaClient';

export const LEVEL_ORDER = ['CASE', 'STAGE', 'PROCESS', 'STEP', 'TASK'];

const LEVEL_KEYS: Record<string, MessageKey> = {
  CASE: 'sla.mlLevelCase',
  STAGE: 'sla.mlLevelStage',
  PROCESS: 'sla.mlLevelProcess',
  STEP: 'sla.mlLevelStep',
  TASK: 'sla.mlLevelTask',
};

export const levelLabel = (level: string): string =>
  tr(LEVEL_KEYS[level.toUpperCase()] ?? 'sla.mlLevelCase');

const STATE_KEYS: Record<string, MessageKey> = {
  ACTIVE: 'sla.mlStateActive',
  RUNNING: 'sla.mlStateActive',
  PAUSED: 'sla.mlStatePaused',
  SUSPENDED: 'sla.mlStatePaused',
  COMPLETED: 'sla.mlStateCompleted',
  BREACHED: 'sla.mlStateBreached',
  CANCELLED: 'sla.mlStateCancelled',
  CANCELED: 'sla.mlStateCancelled',
};

export const clockStateLabel = (state: string): string =>
  tr(STATE_KEYS[state.toUpperCase()] ?? 'sla.mlStateActive');

export type ClockTone = 'danger' | 'warning' | 'success' | 'neutral';

export function clockTone(clock: SlaClock, now = new Date()): ClockTone {
  const state = clock.state.toUpperCase();
  if (clock.breached || state === 'BREACHED'
    || deadlinePassed(clock, now)) return 'danger';
  if (state === 'PAUSED' || state === 'SUSPENDED' || goalPassed(clock, now)) {
    return 'warning';
  }
  if (state === 'COMPLETED') return 'success';
  return 'neutral';
}


const at = (value?: string | null): number | null => {
  if (!value) return null;
  const time = Date.parse(value);
  return Number.isNaN(time) ? null : time;
};

export const goalPassed = (clock: SlaClock, now = new Date()): boolean =>
  at(clock.goalAt) != null && at(clock.goalAt)! <= now.getTime()
  && clock.state.toUpperCase() !== 'COMPLETED';

export const deadlinePassed = (clock: SlaClock, now = new Date()): boolean =>
  Boolean(clock.breached)
  || (at(clock.deadlineAt) != null && at(clock.deadlineAt)! <= now.getTime()
    && clock.state.toUpperCase() !== 'COMPLETED');

/** Tên hiển thị: tên thật → tên definition → nhãn cấp. Không UUID:
 * API có thể trả displayName dạng "step:<uuid>" — bỏ UUID + tiền tố
 * phạm vi, giữ phần chữ đọc được nếu có, không thì nhãn cấp. */
const UUID_RE =
  /[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/i;
export function clockDisplayName(clock: SlaClock): string {
  const raw = clock.displayName?.trim() ?? '';
  if (!raw) return levelLabel(clock.level);
  if (!UUID_RE.test(raw)) return raw;
  const cleaned = raw.replace(UUID_RE, '')
    .replace(/^(step|case|stage|process|task)[:/]\s*/i, '')
    .replace(/^[\s:·-]+|[\s:·-]+$/g, '').trim();
  return cleaned || levelLabel(clock.level);
}

export const clockRun = (clock: SlaClock): number | null =>
  clock.runNumber ?? null;

const stateRank = (clock: SlaClock): number => {
  switch (clock.state.toUpperCase()) {
    case 'ACTIVE': case 'RUNNING': case 'BREACHED': return 0;
    case 'PAUSED': case 'SUSPENDED': return 1;
    default: return 2;
  }
};

/**
 * Thứ tự đồng hồ: cấp Hồ sơ → Giai đoạn → Quy trình → Bước → Việc,
 * đang chạy trước, mức khẩn cao trước, hạn cam kết gần trước, lượt
 * mới trước trong cùng cấp.
 */
export function sortClocks(clocks: SlaClock[]): SlaClock[] {
  return [...clocks].sort((a, b) =>
    LEVEL_ORDER.indexOf(a.level.toUpperCase())
      - LEVEL_ORDER.indexOf(b.level.toUpperCase())
    || stateRank(a) - stateRank(b)
    || (b.urgency ?? 0) - (a.urgency ?? 0)
    || String(a.deadlineAt ?? '9999').localeCompare(
      String(b.deadlineAt ?? '9999'))
    || (clockRun(b) ?? 0) - (clockRun(a) ?? 0));
}

export const groupClocksByLevel = (
  clocks: SlaClock[],
): { level: string; clocks: SlaClock[] }[] =>
  LEVEL_ORDER
    .map((level) => ({
      level,
      clocks: sortClocks(clocks.filter(
        (c) => c.level.toUpperCase() === level)),
    }))
    .filter((group) => group.clocks.length > 0);

export const canPause = (clock: SlaClock): boolean =>
  ['ACTIVE', 'RUNNING'].includes(clock.state.toUpperCase());

export const canResume = (clock: SlaClock): boolean =>
  ['PAUSED', 'SUSPENDED'].includes(clock.state.toUpperCase());

export const canRequestOverride = (clock: SlaClock): boolean =>
  canPause(clock) && !clock.pendingOverride;

const PAUSE_REASON_KEYS: Record<string, MessageKey> = {
  WAITING_CUSTOMER_INFO: 'sla.mlReasonWaitingCustomer',
  WAITING_CUSTOMER: 'sla.mlReasonWaitingCustomer',
  WAITING_THIRD_PARTY: 'sla.mlReasonWaitingThirdParty',
  WAITING_EXTERNAL_APPROVAL: 'sla.mlReasonWaitingExternalApproval',
  INFRASTRUCTURE_INCIDENT: 'sla.mlReasonInfrastructureIncident',
};

export const pauseReasonLabel = (code: string): string =>
  tr(PAUSE_REASON_KEYS[code.toUpperCase()] ?? 'sla.urgencyOther');

const ANCHOR_KEYS: Record<string, MessageKey> = {
  // SELF lặp mọi hàng ("Neo theo hồ sơ này") nên không hiện.
  PARENT: 'sla.mlAnchorParent',
  ROOT: 'sla.mlAnchorRoot',
};

export const anchorLabel = (anchor?: string | null): string | null =>
  anchor && ANCHOR_KEYS[anchor.toUpperCase()]
    ? tr('sla.mlAnchor', [tr(ANCHOR_KEYS[anchor.toUpperCase()])])
    : null;

// ------------------------------------------------ urgency breakdown

const BREAKDOWN_KEYS: Record<string, MessageKey> = {
  COMPLETION_OVERDUE: 'sla.urgencyCompletionOverdue',
  REACTION_OVERDUE: 'sla.urgencyReactionOverdue',
  DUE_PROXIMITY: 'sla.urgencyDueProximity',
  ESCALATIONS_FIRED: 'sla.urgencyEscalationsFired',
  GOAL_PASSED: 'sla.mlGoalReached',
  DEADLINE_PASSED: 'sla.mlDeadlineReached',
};

/** Lý do xếp hạng đọc được; mã lạ gộp "Yếu tố khác", không hiện mã thô. */
export function breakdownLabel(
  breakdown: UrgencyBreakdownPart[] | undefined,
): string | null {
  if (!breakdown || breakdown.length === 0) return null;
  const parts = [...breakdown]
    .filter((part) => part.points > 0)
    .sort((a, b) => b.points - a.points)
    .map((part) => tr('sla.urgencyPoints', [
      tr(BREAKDOWN_KEYS[part.code.toUpperCase()] ?? 'sla.urgencyOther'),
      part.points,
    ]));
  return parts.length > 0 ? parts.join(' · ') : null;
}

// ------------------------------------------------- anti-gaming pairs

export interface AntiGamingPair {
  key: string;
  label: string;
  value: string;
}

export const percentLabel = (value?: number | null): string =>
  value == null || !Number.isFinite(value)
    ? '—' : `${Math.round(value * 10) / 10}%`;

/**
 * Cặp chỉ số đối trọng (pha 3): đạt hạn luôn đi cùng mở lại/tạm dừng/
 * thời gian khách chờ/thúc giục — không hiện một mình tỉ lệ đẹp.
 */
export function antiGamingPairs(
  data: SlaAntiGaming, breachedNow = 0,
): AntiGamingPair[] {
  const pairs: AntiGamingPair[] = [
    {
      key: 'onTime', label: tr('sla.mlReportOnTimeCol'),
      value: data.completedRuns != null && data.completedRuns > 0
        && data.onTimePercent != null
        ? tr('sla.mlOnTimeOfCompleted', [
          Math.round(data.onTimePercent / 100 * data.completedRuns),
          data.completedRuns, percentLabel(data.onTimePercent),
        ])
        : data.completedRuns === 0
          ? tr('sla.mlReportNoCompleted')
          : percentLabel(data.onTimePercent),
    },
    {
      key: 'reopen', label: tr('sla.mlReopenRate'),
      value: percentLabel(data.reopenRatePercent),
    },
  ];
  if (data.pauseRatePercent != null) {
    pairs.push({
      key: 'pause', label: tr('sla.mlPauseRate'),
      value: percentLabel(data.pauseRatePercent),
    });
  }
  if (data.customerPerceivedMinutes != null) {
    const minutes = Math.round(data.customerPerceivedMinutes);
    pairs.push({
      key: 'customerTime', label: tr('sla.mlCustomerTime'),
      value: minutes < 60
        ? `${minutes} ${tr('sla.unitMinute')}`
        : `${Math.floor(minutes / 60)} ${tr('sla.unitHour')}`
          + (minutes % 60 ? ` ${minutes % 60} ${tr('sla.unitMinute')}` : ''),
    });
  }
  if (breachedNow > 0) {
    pairs.push({
      key: 'breachedNow', label: tr('sla.mlBreachedNow'),
      value: String(breachedNow),
    });
  }
  if (data.nudgeCount != null) {
    pairs.push({
      key: 'nudges', label: tr('sla.mlNudges'),
      value: String(data.nudgeCount),
    });
  }
  return pairs;
}

// ------------------------------------------------- QA3/TR-SLA fix round

const CLOSED_STATES = ['COMPLETED', 'CANCELLED', 'CANCELED'];

export const isClosedClock = (clock: SlaClock): boolean =>
  CLOSED_STATES.includes(clock.state.toUpperCase());

/** CSAT chỉ ghi khi đồng hồ Hồ sơ đã đóng (backend 409 nếu đang chạy). */
export const csatCaseClock = (clocks: SlaClock[]): SlaClock | null =>
  clocks.find((c) => c.level.toUpperCase() === 'CASE'
    && isClosedClock(c)) ?? null;

export const hasOpenCaseClock = (clocks: SlaClock[]): boolean =>
  clocks.some((c) => c.level.toUpperCase() === 'CASE'
    && !isClosedClock(c));

/** Người xin không tự duyệt được (backend 403): ẩn nút cho chính mình. */
export const isOwnOverride = (
  pending: SlaPendingOverride | null | undefined, user: string,
): boolean => Boolean(pending?.requestedBy)
  && pending!.requestedBy === user;

/**
 * Tên người đọc được mới hiện; user id một token (olivia, user-123,
 * email) là mã thô, ẩn đi thay vì lộ cạnh tên đồng hồ/việc.
 */
export const personNameLabel = (
  name?: string | null,
): string | null => {
  const value = name?.trim();
  return value && /\s/.test(value) && !value.includes('@')
    ? value : null;
};

/**
 * Tên hiển thị cho người: ưu tiên tên thật trong dữ liệu; chỉ có
 * username dạng ten.ho (lan.pham) thì trình bày thành "Lan Pham"
 * thay vì lộ username thô. Mã một token/số (olivia, user-123)
 * vẫn ẩn — không bịa tên từ mã.
 */
const humanizedUsername = (
  username?: string | null,
): string | null => {
  const local = username?.trim().split('@')[0];
  if (!local) return null;
  const parts = local.split(/[._-]+/).filter(Boolean);
  if (parts.length < 2
    || parts.some((part) => part.length < 2
      || !/^\p{L}+$/u.test(part))) return null;
  return parts.map((part) => part.charAt(0).toLocaleUpperCase()
    + part.slice(1).toLocaleLowerCase()).join(' ');
};

export const displayPersonLabel = (
  displayName?: string | null,
  username?: string | null,
): string | null => personNameLabel(displayName)
  ?? personNameLabel(username)
  ?? humanizedUsername(displayName)
  ?? humanizedUsername(username);

/** Đồng hồ đang vi phạm ngay lúc này (chưa đóng, đã qua hạn cam kết). */
export const breachedNowCount = (
  clocks: SlaClock[], level?: string, now = new Date(),
): number => clocks.filter((c) => !isClosedClock(c)
  && (!level || c.level.toUpperCase() === level.toUpperCase())
  && deadlinePassed(c, now)).length;

/**
 * Ô đúng hạn của báo cáo: mẫu số là lượt đã xong, ghi rõ; chưa có
 * lượt đã xong thì nói thẳng, không hiện 0% cho lượt đang chạy.
 */
export function onTimeCell(row: SlaLevelReportRow): string {
  if (!row.completed || row.completed <= 0
    || row.onTimePercent == null) {
    return tr('sla.mlReportNoCompleted');
  }
  return tr('sla.mlOnTimeOfCompleted', [
    row.onTime, row.completed, percentLabel(row.onTimePercent),
  ]);
}

/**
 * Cảnh báo thiết kế dịch theo mã, không hiện câu tiếng Anh của
 * server; số phút lấy từ message gốc, ngân sách âm diễn đạt lại
 * thành "đã quá ngân sách" thay vì số âm khó hiểu. Mã lạ dùng câu
 * trung tính, không lộ mã thô.
 */
export function designWarningLabel(warning: SlaDesignWarning): string {
  const numbers = (warning.message ?? '').match(/-?\d+/g)
    ?.map(Number) ?? [];
  switch ((warning.code ?? '').toUpperCase()) {
    case 'STAGE_EXCEEDS_CASE_REMAINING':
      return numbers.length >= 2 && numbers[1] >= 0
        ? tr('sla.mlWarningStageExceeds', [numbers[0], numbers[1]])
        : tr('sla.mlWarningStageOverBudget', [numbers[0] ?? 0]);
    case 'SEQUENTIAL_STAGE_SUM_EXCEEDS_CASE':
      return tr('sla.mlWarningSeqSum');
    case 'STEP_WITHOUT_SLA_IN_COMMITTED_CASE':
      return tr('sla.mlWarningStepNoSla');
    case 'HIGH_INITIAL_URGENCY':
      return tr('sla.mlWarningHighUrgency');
    default:
      return tr('sla.mlWarningGeneric');
  }
}

/** Khử trùng cảnh báo (cùng giai đoạn nhiều lượt cho cùng một câu). */
export function dedupeWarnings(
  warnings: SlaDesignWarning[],
): { key: string; label: string }[] {
  const seen = new Set<string>();
  const out: { key: string; label: string }[] = [];
  for (const warning of warnings) {
    const name = warning.displayName?.trim();
    const label = `${name ? `${name}: ` : ''}${designWarningLabel(warning)}`;
    if (seen.has(label)) continue;
    seen.add(label);
    out.push({ key: label, label });
  }
  return out;
}
