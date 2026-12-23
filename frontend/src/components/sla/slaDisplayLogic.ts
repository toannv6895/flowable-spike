import type { Holiday, SlaDefinition } from '../../api/types';

// Hiển thị SLA: ngày giờ theo locale app (VI dd/MM/yyyy, EN MM/dd/yyyy),
// UUID thô gập sau details, holidays sửa từng ngày nhưng
// round-trip nguyên dữ liệu backend (import JSON, không qua CSV trần).
import { getLocale, t as tr } from '../../i18n';

const pad = (n: number) => String(n).padStart(2, '0');

/** Ngày giờ theo locale app, giờ local; rỗng/sai -> '—'. */
export function formatViDateTime(value?: string | null): string {
  if (!value) return '—';
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return '—';
  const day = pad(date.getDate());
  const month = pad(date.getMonth() + 1);
  const time = `${pad(date.getHours())}:${pad(date.getMinutes())}`;
  return getLocale() === 'vi'
    ? `${day}/${month}/${date.getFullYear()} ${time}`
    : `${month}/${day}/${date.getFullYear()} ${time}`;
}

const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

export function isUuidLike(value?: string | null): boolean {
  return Boolean(value && UUID_RE.test(value.trim()));
}

function scopeTypeLabel(scopeType: string): string {
  switch (scopeType) {
    case 'task': return tr('common.task');
    case 'case':
    case 'caseInstance': return tr('common.case');
    case 'process':
    case 'processInstance': return tr('common.process');
    default: return scopeType;
  }
}

/**
 * Nhãn scope thân thiện: UUID không hiện ở bề mặt thường (nằm trong
 * details), id ngắn/đọc được thì giữ kèm để phân biệt.
 */
export function scopeLabel(scopeType: string, scopeId?: string | null): string {
  const label = scopeTypeLabel(scopeType);
  if (!scopeId || isUuidLike(scopeId)) return label;
  return `${label} · ${scopeId}`;
}

/** Tên definition nếu có; không thì key trình bày đọc được
 *  (cardOpeningSLA -> Card Opening SLA), không mã camelCase thô. */
export function definitionLabel(
  definitions: Pick<SlaDefinition, 'key' | 'name'>[], key: string,
): string {
  const found = definitions.find((d) => d.key === key);
  if (found?.name?.trim()) return found.name;
  const words = key.replace(/[-_]+/g, ' ')
    .replace(/([a-z0-9])([A-Z])/g, '$1 $2')
    .replace(/([A-Z]+)([A-Z][a-z])/g, '$1 $2')
    .trim();
  return words ? words.charAt(0).toUpperCase() + words.slice(1) : key;
}

/**
 * Nhãn trạng thái SLA instance/clock theo locale: enum thô của API
 * (ACTIVE/SUSPENDED/PAUSED…) không bao giờ render trực tiếp; trạng
 * thái lạ từ backend mới hiện câu trung tính thay vì mã thô (F5-D).
 */
export function slaStateLabel(state?: string | null): string {
  switch ((state ?? '').trim().toUpperCase()) {
    case 'ACTIVE':
    case 'RUNNING':
      return tr('common.running');
    case 'SUSPENDED':
    case 'PAUSED':
      return tr('sla.statusSuspended');
    case 'COMPLETED':
    case 'DONE':
      return tr('sla.statusCompleted');
    case 'BREACHED':
      return tr('sla.statusBreached');
    case 'CANCELLED':
    case 'CANCELED':
      return tr('sla.stateCancelled');
    case 'PENDING':
      return tr('sla.statePending');
    case 'WAITING':
      return tr('sla.stateWaiting');
    case 'FAILED':
    case 'ERROR':
      return tr('sla.stateFailed');
    default:
      return tr('sla.stateUnknown');
  }
}

// --- Holidays: semantics khớp backend HolidayCalendar.Holiday ---
// recurring = recurring=true HOẶC year=null; offStart/offEnd rỗng = nghỉ
// cả ngày, có giờ = nghỉ một phần ngày. Sửa một hàng chỉ chạm hàng đó,
// hàng không sửa giữ nguyên từng field khi lưu lại.

export function isRecurringHoliday(holiday: Holiday): boolean {
  return holiday.recurring === true || holiday.year == null;
}

/** dd/MM cho lễ hằng năm, dd/MM/yyyy cho lễ một lần. */
export function holidayDateLabel(holiday: Holiday): string {
  const base = `${pad(holiday.day)}/${pad(holiday.month)}`;
  return isRecurringHoliday(holiday) || holiday.year == null
    ? base : `${base}/${holiday.year}`;
}

/**
 * Năm đưa vào date picker: lễ hằng năm không có năm thật nên mượn năm
 * hiện tại (29/02 mượn năm nhuận để picker không tự nhảy sang 01/03).
 */
export function holidayPickerYear(holiday: Holiday, currentYear: number): number {
  if (holiday.year != null) return holiday.year;
  return holiday.month === 2 && holiday.day === 29 ? 2024 : currentYear;
}

/** Đổi ngày của một hàng; lễ hằng năm giữ year/recurring như cũ. */
export function withHolidayDate(
  holiday: Holiday, picked: { year: number; month: number; day: number },
): Holiday {
  return {
    ...holiday,
    month: picked.month,
    day: picked.day,
    year: isRecurringHoliday(holiday) ? holiday.year ?? null : picked.year,
  };
}

/** Bật/tắt hằng năm: bật xoá năm, tắt chốt năm đang hiển thị. */
export function withHolidayRecurring(
  holiday: Holiday, recurring: boolean, currentYear: number,
): Holiday {
  return recurring
    ? { ...holiday, recurring: true, year: null }
    : { ...holiday, recurring: false, year: holiday.year ?? currentYear };
}

export function newHoliday(today: Date): Holiday {
  return {
    name: '',
    month: today.getMonth() + 1,
    day: today.getDate(),
    year: today.getFullYear(),
    recurring: false,
    offStart: null,
    offEnd: null,
  };
}

/** Chỉ số các hàng chưa hợp lệ để lưu (thiếu ngày, giờ nghỉ sai dạng). */
export function invalidHolidayRows(holidays: Holiday[]): number[] {
  const timeOk = (v?: string | null) => !v || /^\d{2}:\d{2}$/.test(v);
  return holidays.flatMap((h, i) => (
    h.month >= 1 && h.month <= 12 && h.day >= 1 && h.day <= 31
    && timeOk(h.offStart) && timeOk(h.offEnd) ? [] : [i]
  ));
}

/**
 * Nội dung import JSON gửi backend: giữ nguyên name/month/day/year/
 * recurring/offStart/offEnd từng hàng (chuỗi rỗng -> null, cùng nghĩa
 * nghỉ cả ngày ở backend).
 */
export function holidaysToImportContent(holidays: Holiday[]): string {
  return JSON.stringify(holidays.map((h) => ({
    name: h.name,
    month: h.month,
    day: h.day,
    year: h.year ?? null,
    recurring: h.recurring ?? null,
    offStart: h.offStart || null,
    offEnd: h.offEnd || null,
  })));
}
