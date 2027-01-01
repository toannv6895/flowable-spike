import { fetchWithTimeout } from './http';
// Client SLA phase 1 + đa cấp (pha 2/3) theo contract thật:
// expand mẫu lặp, urgency inbox, overview, /api/sla/multilevel/**
// và POST /api/work/tasks/next. Lỗi trung thực: 404/501 = chưa sẵn
// sàng (SlaApiError.notReady), 422 = dữ liệu không hợp lệ, 409 =
// xung đột trạng thái; không bao giờ bịa dữ liệu thay thế.
import { identityHeaders } from '../formspike/api';
import { csrfHeaders } from './identitySession';
import {
  apiErrorFallback, sanitizeApiErrorMessage,
} from './errorSanitize';
import type { Identity } from './types';

export class SlaApiError extends Error {
  readonly status: number;
  readonly code: string | null;
  constructor(status: number, code: string | null, message: string) {
    super(message);
    this.name = 'SlaApiError';
    this.status = status;
    this.code = code;
  }
  /** Endpoint chưa có trên backend (đang triển khai song song). */
  get notReady(): boolean {
    return this.status === 404 || this.status === 501;
  }
  get validation(): boolean {
    return this.status === 422 || this.status === 400;
  }
}

async function slaRequest<T>(
  identity: Identity, path: string, init: RequestInit = {},
): Promise<T> {
  let response: Response;
  try {
    response = await fetchWithTimeout(path, {
      ...init,
      headers: {
        ...identityHeaders(identity),
        ...csrfHeaders(),
        ...(init.body ? { 'Content-Type': 'application/json' } : {}),
      },
      credentials: 'same-origin',
    });
  } catch {
    throw new SlaApiError(0, 'NETWORK_ERROR', apiErrorFallback(0));
  }
  if (response.status === 204) return undefined as T;
  const text = await response.text();
  let body: unknown = null;
  if (text) {
    try { body = JSON.parse(text); } catch { body = text; }
  }
  if (!response.ok) {
    const record = (body && typeof body === 'object')
      ? body as Record<string, unknown> : {};
    // HTML/JSON dump/UUID trong message không vào SlaApiError:
    // UI render message này; status/code giữ cho logic + console.
    const rawMessage = typeof record.message === 'string'
      ? record.message : text;
    const message = sanitizeApiErrorMessage(rawMessage, response.status);
    if (rawMessage && rawMessage !== message) {
      console.debug('[api-error]', record.errorCode ?? response.status,
        rawMessage);
    }
    throw new SlaApiError(
      response.status,
      typeof record.errorCode === 'string' ? record.errorCode : null,
      message,
    );
  }
  return body as T;
}

const isRecord = (v: unknown): v is Record<string, unknown> =>
  Boolean(v) && typeof v === 'object' && !Array.isArray(v);

/** Mảng từ đáp án trần hoặc vỏ {items|clocks|rows|warnings|...}. */
export function asArray<T>(body: unknown, ...keys: string[]): T[] {
  if (Array.isArray(body)) return body as T[];
  if (isRecord(body)) {
    for (const key of [...keys, 'items', 'clocks', 'rows', 'content']) {
      if (Array.isArray(body[key])) return body[key] as T[];
    }
  }
  return [];
}

// ------------------------------------------------------- phase 1 types

export interface RepeatingTemplateInput {
  templateKey: string;
  dueKind: 'completion' | 'inProgressStart';
  intervalValue: number;
  intervalUnit: 'second' | 'minute' | 'hour' | 'day';
  maxRepeats: number;
  basePriority: number;
  urgencyIncrement: number;
  actionLadder: string[];
  existingStepIds?: string[];
}

export interface ExpandedStep {
  stepId: string;
  escalationType?: string;
  escalationRelativeType?: string;
  escalationTimeValue?: string;
  escalationTimeUnit?: string;
  action: string;
  [field: string]: unknown;
}

export interface ExpandedTemplate {
  templateKey: string;
  dueKind: string | null;
  repeatCount: number;
  deployable: boolean;
  missingFields: { stepId: string; action: string; fields: string[] }[];
  steps: ExpandedStep[];
}

export interface UrgencyBreakdownPart { code: string; points: number }

export interface UrgencyInboxItem {
  instanceId: number;
  definitionKey: string;
  definitionName?: string | null;
  assignee?: string | null;
  assigneeName?: string | null;
  scopeType: string;
  scopeId: string;
  taskId?: string | null;
  state: string;
  urgency: number;
  breakdown: UrgencyBreakdownPart[];
  nearestDue?: string | null;
  minutesRemaining?: number | null;
  overdue: boolean;
}
// ---------------------------------------------------- multilevel types
// Contract thật: /api/sla/multilevel/** (MlController/MlViews).
// subjectId = id Hồ sơ; mỗi cấp một đồng hồ độc lập theo lượt
// (runNumber); trạng thái RUNNING/PAUSED/COMPLETED/CANCELLED,
// breached là cờ riêng. Báo cáo gộp cả cặp chống lách + CSAT.

export type SlaClockLevel = 'CASE' | 'STAGE' | 'PROCESS' | 'STEP' | 'TASK';

export interface SlaPendingOverride {
  id: string;
  newDeadlineAt?: string | null;
  reason?: string | null;
  requestedBy?: string | null;
  /** Tên hiển thị người xin nếu API có; thiếu thì UI suy từ username. */
  requestedByName?: string | null;
}

export interface SlaClock {
  id: string;
  level: SlaClockLevel | string;
  /** scopeKey khi là tên người đọc được; không hiện UUID thay tên. */
  displayName?: string | null;
  subjectId?: string | null;
  taskId?: string | null;
  runNumber?: number | null;
  state: string;
  breached?: boolean;
  goalAt?: string | null;
  deadlineAt?: string | null;
  passedDeadlineAts?: string[];
  regulatorDeadlineAt?: string | null;
  urgency?: number | null;
  initialUrgency?: number | null;
  recipient?: string | null;
  anchor?: string | null;
  deadlineMinutes?: number | null;
  businessElapsedSeconds?: number | null;
  nudgeCount?: number | null;
  csatScore?: number | null;
  pendingOverride?: SlaPendingOverride | null;
}

export interface SlaDesignWarning {
  code?: string | null;
  message?: string | null;
  displayName?: string | null;
}

export interface SlaLevelReportRow {
  level: string;
  total: number;
  /** Lượt đã đóng — mẫu số của tỉ lệ đúng hạn. */
  completed: number;
  onTime: number;
  breached: number;
  onTimePercent?: number | null;
}

export interface SlaClockList {
  clocks: SlaClock[];
  /** Tenant-wide scan cap hit: list is a capped subset (AG-3). */
  scanTruncated: boolean;
}

export interface SlaMultilevelReport {
  /** Tenant-wide scan cap hit: figures are partial (AG-3). */
  scanTruncated: boolean;
  byLevel: SlaLevelReportRow[];
  rollup?: SlaLevelReportRow | null;
  antiGaming: SlaAntiGaming;
  csat: SlaCsat;
}

export interface SlaAntiGaming {
  onTimePercent?: number | null;
  /** Lượt Hồ sơ đã đóng — mẫu số tỉ lệ đúng hạn chống lách. */
  completedRuns?: number | null;
  reopenRatePercent?: number | null;
  pauseRatePercent?: number | null;
  pauseByReason?: { reasonCode: string; count: number }[];
  customerPerceivedMinutes?: number | null;
  nudgeCount?: number | null;
}

export interface SlaCsat {
  average?: number | null;
  count: number;
}

/** Mã lý do pause đóng kín (MlConstants). */
export const PAUSE_REASON_CODES = [
  'WAITING_CUSTOMER_INFO',
  'WAITING_THIRD_PARTY',
  'WAITING_EXTERNAL_APPROVAL',
  'INFRASTRUCTURE_INCIDENT',
] as const;
export type PauseReasonCode = typeof PAUSE_REASON_CODES[number];

export interface NextWork {
  taskId: string;
  claimed: boolean;
  taskName?: string | null;
  urgencyScore?: number | null;
  breakdown: UrgencyBreakdownPart[];
}

const ML_BASE = '/api/sla/multilevel';
const UUID_LIKE = /^[0-9a-f]{8}-[0-9a-f-]{27,}$/i;

const num = (v: unknown): number | null =>
  typeof v === 'number' && Number.isFinite(v) ? v : null;
const str = (v: unknown): string | null =>
  typeof v === 'string' && v !== '' ? v : null;

function normalizePendingOverride(
  raw: unknown,
): SlaPendingOverride | null {
  if (!isRecord(raw)) return null;
  return {
    id: String(raw.id ?? ''),
    newDeadlineAt: str(raw.previewNewDeadlineAt),
    reason: str(raw.reason),
    requestedBy: str(raw.requestedBy),
    requestedByName: str(raw.requestedByName)
      ?? str(raw.requestedByDisplayName)
      ?? str(raw.requesterName)
      ?? str((raw.requestedBy as Record<string, unknown> | null)
        ?.displayName)
      ?? str((raw.requestedBy as Record<string, unknown> | null)?.name),
  };
}

function normalizeClock(raw: Record<string, unknown>): SlaClock {
  const scopeKey = str(raw.scopeKey);
  return {
    id: String(raw.id ?? ''),
    level: str(raw.level) ?? 'CASE',
    displayName: scopeKey && !UUID_LIKE.test(scopeKey) ? scopeKey : null,
    subjectId: str(raw.subjectId),
    taskId: str(raw.taskId),
    runNumber: num(raw.runNumber),
    state: str(raw.state) ?? 'RUNNING',
    breached: raw.breached === true,
    goalAt: str(raw.goalAt),
    deadlineAt: str(raw.deadlineAt),
    passedDeadlineAts: Array.isArray(raw.passedDeadlineAts)
      ? raw.passedDeadlineAts.filter(
        (v): v is string => typeof v === 'string') : [],
    regulatorDeadlineAt: str(raw.regulatorDeadlineAt),
    urgency: num(raw.urgency),
    initialUrgency: num(raw.initialUrgency),
    recipient: str(raw.recipient),
    anchor: str(raw.anchorType),
    deadlineMinutes: num(raw.deadlineMinutes),
    businessElapsedSeconds: num(raw.businessElapsedSeconds),
    nudgeCount: num(raw.nudgeCount),
    csatScore: num(raw.csatScore),
    // Pending override rides in the list response (AG-3): no
    // per-clock override request any more.
    pendingOverride: normalizePendingOverride(raw.pendingOverride),
  };
}

/** Một dòng tín hiệu SLA FAILED (GET /api/sla/pending-signals). */
export interface FailedPendingSignal {
  id: number;
  kind: string;
  attempts: number;
  lastError: string | null;
  updatedAt: string;
}

export interface RequeuedPendingSignal {
  id: number;
  kind: string;
  state: string;
  nextAttemptAt: string;
}

export const slaClient = {
  // ---------------------------------------------------------- phase 1
  expandTemplate: (identity: Identity, template: RepeatingTemplateInput) =>
    slaRequest<ExpandedTemplate>(
      identity, '/api/sla/escalation-templates/expand',
      { method: 'POST', body: JSON.stringify(template) }),

  urgencyInbox: async (identity: Identity, limit = 50) => {
    const body = await slaRequest<unknown>(
      identity, `/api/sla/urgency/inbox?limit=${limit}`);
    return asArray<UrgencyInboxItem>(body);
  },

  overview: <T>(identity: Identity, atRiskWithinHours = 4) =>
    slaRequest<T>(
      identity,
      `/api/sla/dashboard/overview?atRiskWithinHours=${atRiskWithinHours}`),

  /** Tín hiệu SLA FAILED của tenant (mới nhất trước, tối đa 100). */
  failedPendingSignals: async (
    identity: Identity, limit = 50,
  ): Promise<FailedPendingSignal[]> => {
    const body = await slaRequest<unknown>(
      identity, `/api/sla/pending-signals?limit=${limit}`);
    return asArray<FailedPendingSignal>(body);
  },

  /** Đưa một tín hiệu FAILED lại hàng đợi (audit phía server). */
  requeuePendingSignal: (identity: Identity, id: number) =>
    slaRequest<RequeuedPendingSignal>(
      identity, `/api/sla/pending-signals/${id}/requeue`,
      { method: 'POST', body: JSON.stringify({}) }),

  /**
   * Lấy việc tiếp theo: POST /api/work/tasks/next (claim việc khẩn
   * nhất đủ điều kiện). Không có việc đủ điều kiện là 200 task=null,
   * không phải lỗi. 404 (backend cũ) thì suy từ hộp việc khẩn thật.
   */
  getNextWork: async (
    identity: Identity,
  ): Promise<NextWork | null> => {
    try {
      const body = await slaRequest<unknown>(
        identity, '/api/work/tasks/next',
        { method: 'POST', body: JSON.stringify({ claim: true }) });
      if (isRecord(body)) {
        const task = isRecord(body.task) ? body.task : null;
        const taskId = task ? str(task.taskId) : null;
        if (!taskId) return null;
        const urgency = isRecord(body.urgency) ? body.urgency : null;
        return {
          taskId,
          claimed: body.claimed === true,
          taskName: task ? str(task.name) : null,
          urgencyScore: urgency ? num(urgency.score) : null,
          breakdown: urgency && Array.isArray(urgency.breakdown)
            ? urgency.breakdown.filter(isRecord).map((part) => ({
              code: str(part.code) ?? '',
              points: num(part.points) ?? 0,
            })) : [],
        };
      }
      return null;
    } catch (error) {
      if (!(error instanceof SlaApiError) || !error.notReady) throw error;
    }
    const next = pickNextWork(await slaClient.urgencyInbox(identity));
    return next?.taskId ? {
      taskId: next.taskId, claimed: false,
      taskName: next.definitionName ?? null,
      urgencyScore: next.urgency, breakdown: next.breakdown ?? [],
    } : null;
  },

  // ------------------------------------------------------- multilevel
  listClocks: async (
    identity: Identity, subjectId?: string,
  ): Promise<SlaClockList> => {
    const body = await slaRequest<unknown>(
      identity,
      `${ML_BASE}/clocks${subjectId
        ? `?subjectId=${encodeURIComponent(subjectId)}` : ''}`);
    return {
      clocks: asArray<Record<string, unknown>>(body, 'clocks')
        .map(normalizeClock),
      scanTruncated: isRecord(body) && body.scanTruncated === true,
    };
  },

  pauseClock: (
    identity: Identity, clockId: string,
    input: { reasonCode: PauseReasonCode; note?: string },
  ) => slaRequest<unknown>(
    identity, `${ML_BASE}/clocks/${encodeURIComponent(clockId)}/pause`,
    { method: 'POST', body: JSON.stringify(input) }),

  resumeClock: (identity: Identity, clockId: string) =>
    slaRequest<unknown>(
      identity, `${ML_BASE}/clocks/${encodeURIComponent(clockId)}/resume`,
      { method: 'POST', body: JSON.stringify({}) }),

  nudgeClock: (identity: Identity, clockId: string) =>
    slaRequest<unknown>(
      identity, `${ML_BASE}/clocks/${encodeURIComponent(clockId)}/nudge`,
      { method: 'POST', body: JSON.stringify({ kind: 'NUDGE' }) }),

  requestOverride: (
    identity: Identity, clockId: string,
    input: { extensionBusinessMinutes: number; reason: string },
  ) => slaRequest<unknown>(
    identity, `${ML_BASE}/clocks/${encodeURIComponent(clockId)}/overrides`,
    { method: 'POST', body: JSON.stringify(input) }),

  decideOverride: (
    identity: Identity, overrideId: string, approve: boolean,
  ) => slaRequest<unknown>(
    identity,
    `${ML_BASE}/overrides/${encodeURIComponent(overrideId)}`
      + `/${approve ? 'approve' : 'reject'}`,
    { method: 'POST', body: JSON.stringify({}) }),

  /**
   * Cảnh báo thiết kế từ cấu hình đồng hồ thật của Hồ sơ (POST
   * design-warnings). Không có đồng hồ Hồ sơ thì không suy diễn.
   * Giai đoạn không rõ tuần tự nên sequential=false — không cảnh báo
   * tổng tuần tự khi chưa biết.
   */
  designWarnings: async (
    identity: Identity, clocks: SlaClock[],
  ): Promise<SlaDesignWarning[]> => {
    const caseClock = clocks.find((c) => c.level === 'CASE');
    if (!caseClock?.deadlineMinutes) return [];
    const body = await slaRequest<unknown>(
      identity, `${ML_BASE}/design-warnings`, {
        method: 'POST',
        body: JSON.stringify({
          caseDeadlineMinutes: caseClock.deadlineMinutes,
          caseElapsedMinutes: Math.round(
            (caseClock.businessElapsedSeconds ?? 0) / 60),
          initialUrgency: caseClock.initialUrgency ?? undefined,
          // Cùng giai đoạn nhiều lượt: một dòng cho mỗi tên, giữ
          // hạn dài nhất — tránh cảnh báo trùng y hệt theo lượt.
          stages: [...clocks
            .filter((c) => c.level === 'STAGE')
            .reduce((byKey, c) => {
              const key = c.displayName ?? c.id;
              const prev = byKey.get(key);
              if (!prev || (c.deadlineMinutes ?? 0)
                > (prev.deadlineMinutes ?? 0)) byKey.set(key, c);
              return byKey;
            }, new Map<string, SlaClock>()).values()].map((c) => ({
            key: c.displayName ?? c.id,
            deadlineMinutes: c.deadlineMinutes ?? undefined,
            sequential: false,
          })),
          steps: [...new Map(clocks
            .filter((c) => c.level === 'STEP')
            .map((c) => [c.displayName ?? c.id, c] as const))
            .values()].map((c) => ({
            key: c.displayName ?? c.id, hasSla: true,
          })),
        }),
      });
    const warnings = isRecord(body)
      ? asArray<Record<string, unknown>>(body, 'warnings') : [];
    return warnings.map((w) => ({
      code: str(w.code),
      message: str(w.message),
      displayName: str(w.scopeKey),
    }));
  },

  /** Báo cáo tách cấp + roll-up + cặp chống lách + CSAT (một nguồn). */
  report: async (
    identity: Identity, subjectId?: string,
  ): Promise<SlaMultilevelReport> => {
    const body = await slaRequest<unknown>(
      identity,
      `${ML_BASE}/report${subjectId
        ? `?subjectId=${encodeURIComponent(subjectId)}` : ''}`);
    const root = isRecord(body) ? body : {};
    const levels = asArray<Record<string, unknown>>(root, 'levels');
    const byLevel: SlaLevelReportRow[] = levels.map((row) => {
      const completed = num(row.completedRuns) ?? 0;
      const rate = num(row.onTimeRate);
      return {
        level: str(row.level) ?? 'CASE',
        total: num(row.runs) ?? 0,
        completed,
        onTime: rate == null ? 0 : Math.round(rate * completed),
        breached: num(row.breachedRuns) ?? 0,
        onTimePercent: rate == null ? null : rate * 100,
      };
    });
    const caseRow = byLevel.find((r) => r.level === 'CASE');
    const caseRate = num(root.caseOnTimeRate);
    const pauseByReason = isRecord(root.pauseBusinessMinutesByReason)
      ? Object.entries(root.pauseBusinessMinutesByReason)
        .map(([reasonCode, minutes]) => ({
          reasonCode, count: Math.round(num(minutes) ?? 0),
        }))
      : [];
    const perceivedSeconds = num(root.customerPerceivedElapsedSeconds);
    return {
      scanTruncated: root.scanTruncated === true,
      byLevel,
      rollup: caseRow ? {
        level: 'CASE',
        total: caseRow.total,
        completed: caseRow.completed,
        onTime: caseRow.onTime,
        breached: caseRow.breached,
        onTimePercent: caseRate == null
          ? caseRow.onTimePercent : caseRate * 100,
      } : null,
      antiGaming: {
        onTimePercent: caseRate == null ? null : caseRate * 100,
        completedRuns: caseRow?.completed ?? null,
        reopenRatePercent: num(root.reopenRate) == null
          ? null : num(root.reopenRate)! * 100,
        pauseByReason,
        customerPerceivedMinutes: perceivedSeconds == null
          ? null : perceivedSeconds / 60,
        nudgeCount: num(root.nudgeCount),
      },
      csat: {
        average: num(root.csatAverage),
        count: num(root.csatCount) ?? 0,
      },
    };
  },

  submitCsat: (
    identity: Identity, clockId: string, score: number,
  ) => slaRequest<unknown>(
    identity, `${ML_BASE}/clocks/${encodeURIComponent(clockId)}/csat`,
    { method: 'POST', body: JSON.stringify({ score }) }),
};

/**
 * Chọn việc tiếp theo từ hộp khẩn (dự phòng khi chưa có endpoint
 * get-next): bỏ việc tạm dừng/đã xong và việc không gắn task; phá
 * hoà mức khẩn → hạn gần nhất → instanceId.
 */
export function pickNextWork(
  items: UrgencyInboxItem[],
): UrgencyInboxItem | null {
  const eligible = items.filter((item) => item.taskId
    && item.state !== 'SUSPENDED' && item.state !== 'COMPLETED');
  if (eligible.length === 0) return null;
  return [...eligible].sort((a, b) =>
    b.urgency - a.urgency
    || String(a.nearestDue ?? '9999').localeCompare(
      String(b.nearestDue ?? '9999'))
    || a.instanceId - b.instanceId)[0];
}
