// Logic thuần cho SLA indicator trên Work item: status, nhãn chip,
// tooltip, filter + sort theo SLA due. Không fetch, không React.
import type { SlaWorkIndicator, SlaWorkStatus } from '../../api/types';
import { remainingLabel } from '../slaDashboardLogic';

export type { SlaWorkIndicator, SlaWorkStatus };

/** Ngưỡng at-risk khi backend cũ chưa gửi status (khớp dashboard 4h). */
export const SLA_AT_RISK_MINUTES = 4 * 60;

export const SLA_STATUS_LABELS: Record<SlaWorkStatus, string> = {
  onTrack: 'On track',
  atRisk: 'At risk',
  breached: 'Breached',
  suspended: 'Suspended',
  completed: 'Completed',
};

export type SlaStatusFilter = 'all' | SlaWorkStatus | 'none';

export const SLA_FILTER_OPTIONS: { value: SlaStatusFilter; label: string }[] = [
  { value: 'all', label: 'SLA: All' },
  { value: 'onTrack', label: 'SLA: On track' },
  { value: 'atRisk', label: 'SLA: At risk' },
  { value: 'breached', label: 'SLA: Breached' },
  { value: 'suspended', label: 'SLA: Suspended' },
  { value: 'completed', label: 'SLA: Completed' },
  { value: 'none', label: 'SLA: None' },
];

const STATUSES: SlaWorkStatus[] = [
  'onTrack', 'atRisk', 'breached', 'suspended', 'completed',
];

/** Due đang tính: dueAt, thiếu thì completionDue rồi reactionDue. */
export function slaDueAt(sla?: SlaWorkIndicator | null): string | null {
  return sla?.dueAt ?? sla?.completionDue ?? sla?.reactionDue ?? null;
}

/** Phút còn lại: ưu tiên minutesRemaining, thiếu thì tính từ dueAt. */
export function slaMinutesRemaining(
  sla?: SlaWorkIndicator | null,
  now: number = Date.now(),
): number | null {
  if (!sla) return null;
  if (typeof sla.minutesRemaining === 'number') return sla.minutesRemaining;
  const due = slaDueAt(sla);
  if (!due) return null;
  const time = new Date(due).getTime();
  return Number.isNaN(time) ? null : Math.round((time - now) / 60000);
}

/**
 * Status hiển thị. Backend mới gửi `status` trực tiếp; payload cũ chỉ có
 * state/breached/minutesRemaining thì suy ra tại đây.
 */
export function slaStatusOf(
  sla?: SlaWorkIndicator | null,
  now: number = Date.now(),
): SlaWorkStatus | null {
  if (!sla) return null;
  if (sla.status && STATUSES.includes(sla.status as SlaWorkStatus)) {
    return sla.status as SlaWorkStatus;
  }
  const state = (sla.state ?? '').toUpperCase();
  if (state === 'COMPLETED') return 'completed';
  if (state === 'SUSPENDED') return 'suspended';
  const minutes = slaMinutesRemaining(sla, now);
  if (sla.breached || (minutes !== null && minutes < 0)) return 'breached';
  if (minutes !== null && minutes <= SLA_AT_RISK_MINUTES) return 'atRisk';
  return 'onTrack';
}

/** Nhãn ngắn trên chip: "SLA 2h 15m" / "SLA -30m" / "SLA Paused". */
export function slaChipLabel(
  sla?: SlaWorkIndicator | null,
  now: number = Date.now(),
): string | null {
  const status = slaStatusOf(sla, now);
  if (!sla || !status) return null;
  if (status === 'suspended') return 'SLA Paused';
  if (status === 'completed') return 'SLA Done';
  const minutes = slaMinutesRemaining(sla, now);
  return minutes === null ? 'SLA' : `SLA ${remainingLabel(minutes)}`;
}

/** Mốc due đang tính là reaction hay completion (theo dueAt). */
export function slaTargetLabel(sla?: SlaWorkIndicator | null): string | null {
  if (!sla?.dueAt) return null;
  if (sla.reactionDue && sla.dueAt === sla.reactionDue) return 'Reaction';
  if (sla.completionDue && sla.dueAt === sla.completionDue) return 'Completion';
  return null;
}

const fmtDate = (value?: string | null): string | null => {
  if (!value) return null;
  const date = new Date(value);
  return Number.isNaN(date.getTime()) ? value : date.toLocaleString('vi-VN');
};

/** Dòng tooltip: definition, target, calendar, due, suspended. */
export function slaTooltipLines(
  sla?: SlaWorkIndicator | null,
  now: number = Date.now(),
): string[] {
  const status = slaStatusOf(sla, now);
  if (!sla || !status) return [];
  const lines: string[] = [];
  if (sla.definitionKey) {
    lines.push(`SLA ${sla.definitionKey}`
      + (sla.definitionVersion != null ? ` v${sla.definitionVersion}` : ''));
  }
  lines.push(SLA_STATUS_LABELS[status]);
  const target = slaTargetLabel(sla);
  const due = fmtDate(slaDueAt(sla));
  if (due) lines.push(`${target ?? 'Due'}: ${due}`);
  const minutes = slaMinutesRemaining(sla, now);
  if (minutes !== null && status !== 'completed' && status !== 'suspended') {
    lines.push(minutes < 0
      ? `Overdue ${remainingLabel(-minutes)}`
      : `${remainingLabel(minutes)} left`);
  }
  if (sla.reactionDue && sla.reactionDue !== slaDueAt(sla)) {
    lines.push(`Reaction: ${fmtDate(sla.reactionDue)}`);
  }
  if (sla.completionDue && sla.completionDue !== slaDueAt(sla)) {
    lines.push(`Completion: ${fmtDate(sla.completionDue)}`);
  }
  const calendar = [sla.businessCalendarType, sla.businessCalendarValue]
    .filter(Boolean).join('/');
  if (calendar) lines.push(`Calendar: ${calendar}`);
  if (sla.holidayCalendarKey) lines.push(`Holidays: ${sla.holidayCalendarKey}`);
  if (sla.timezone) lines.push(sla.timezone);
  if (status === 'suspended' && sla.suspendedAt) {
    lines.push(`Suspended: ${fmtDate(sla.suspendedAt)}`);
  }
  if (sla.suspendedTotalSeconds) {
    lines.push(`Suspended total: ${formatDurationSeconds(sla.suspendedTotalSeconds)}`);
  }
  return lines;
}

/** "2h 15m" / "45m" / "30s" cho tổng thời gian suspend. */
export function formatDurationSeconds(seconds: number): string {
  const total = Math.max(0, Math.round(seconds));
  if (total < 60) return `${total}s`;
  return remainingLabel(Math.round(total / 60));
}

export function matchesSlaFilter(
  sla: SlaWorkIndicator | null | undefined,
  filter: SlaStatusFilter,
  now: number = Date.now(),
): boolean {
  if (filter === 'all') return true;
  const status = slaStatusOf(sla, now);
  if (filter === 'none') return status === null;
  return status === filter;
}

/**
 * So sánh sort theo SLA due tăng dần; item không SLA / không due xuống
 * cuối. Trả 0 khi ngang nhau để caller giữ tie-break hiện có.
 */
export function compareSlaDue(
  a: SlaWorkIndicator | null | undefined,
  b: SlaWorkIndicator | null | undefined,
): number {
  const dueA = slaDueAt(a);
  const dueB = slaDueAt(b);
  if (!dueA && !dueB) return 0;
  if (!dueA) return 1;
  if (!dueB) return -1;
  return dueA.localeCompare(dueB);
}
