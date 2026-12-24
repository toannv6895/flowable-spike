import type {
  CalendarConfig, CalendarView, KanbanConfig, RecordBinding,
} from './schema';
import { recordTitle, type BoardRecord } from './recordBoard';

// Logic thuần cho element kanban + calendar/scheduler (P0 workflow
// desktop): schema canonical là KanbanConfig/CalendarConfig của
// mình, renderer (board tự dựng / FullCalendar) chỉ là adapter sau
// các hàm này. Không React, không fetch: unit test được, đổi
// renderer không đổi schema.

/** Adapter kanban element -> RecordBinding kanban sẵn có để dùng
 *  chung runtime board (transition/permission/audit phía server). */
export function kanbanBinding(config: KanbanConfig): RecordBinding {
  return {
    view: 'kanban',
    typeKey: config.typeKey,
    statusOrder: config.statusOrder,
    statusLabels: config.statusLabels,
    titleField: config.titleField,
    cardFields: config.cardFields,
    sumField: config.sumField,
  };
}

export interface WipState {
  count: number;
  limit?: number;
  /** Đã chạm/vượt giới hạn: cột không nhận thêm thẻ. */
  full: boolean;
  over: boolean;
}

export function wipState(
  count: number, limit: number | undefined,
): WipState {
  const valid = typeof limit === 'number' && Number.isFinite(limit)
    && limit > 0 ? Math.floor(limit) : undefined;
  return {
    count,
    limit: valid,
    full: valid !== undefined && count >= valid,
    over: valid !== undefined && count > valid,
  };
}

/** Chuyển thẻ vào cột đích có bị WIP chặn không (thẻ đã ở cột đó
 *  thì không tính là nhận thêm). */
export function wipBlocksMove(
  config: Pick<KanbanConfig, 'wipLimits'>,
  fromStatus: string,
  toStatus: string,
  targetCount: number,
): boolean {
  if (fromStatus === toStatus) return false;
  return wipState(targetCount, config.wipLimits?.[toStatus]).full;
}

export interface Swimlane<T extends BoardRecord> {
  /** Giá trị trường swimlane; '' = chưa gán. */
  key: string;
  records: T[];
}

/** Nhóm thẻ theo swimlane, giữ thứ tự xuất hiện đầu tiên; chưa gán
 *  xếp cuối. Không khai trường = một lane duy nhất. */
export function swimlaneGroups<T extends BoardRecord>(
  records: T[], swimlaneField: string | undefined,
): Swimlane<T>[] {
  if (!swimlaneField) return [{ key: '', records }];
  const lanes = new Map<string, T[]>();
  for (const record of records) {
    const raw = record.data[swimlaneField];
    const key = raw == null ? '' : String(raw).trim();
    if (!lanes.has(key)) lanes.set(key, []);
    lanes.get(key)!.push(record);
  }
  return [...lanes.entries()]
    .sort(([a], [b]) => (a === '' ? 1 : b === '' ? -1
      : a.localeCompare(b)))
    .map(([key, laneRecords]) => ({ key, records: laneRecords }));
}

function fold(value: string): string {
  return value.toLowerCase().normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '').replace(/đ/g, 'd');
}

/** Lọc thẻ theo từ khoá trên tiêu đề + trường trên thẻ + trạng
 *  thái, không phân biệt dấu tiếng Việt. */
export function filterCards<T extends BoardRecord>(
  records: T[],
  keyword: string,
  config: Pick<KanbanConfig, 'titleField' | 'cardFields'>,
): T[] {
  const query = fold(keyword.trim());
  if (!query) return records;
  return records.filter((record) => {
    const haystack = [
      recordTitle(record, config.titleField),
      record.status,
      ...(config.cardFields ?? []).map((field) =>
        String(record.data[field] ?? '')),
    ].join(' ');
    return fold(haystack).includes(query);
  });
}

// --- Calendar / scheduler -------------------------------------------

export interface CalendarEventItem {
  id: string;
  title: string;
  /** ISO date (all-day) hoặc datetime giữ nguyên múi giờ khai. */
  start: string;
  end?: string;
  allDay: boolean;
  resource?: string;
  record: BoardRecord;
}

const DATE_ONLY = /^\d{4}-\d{2}-\d{2}$/;

/** Giá trị trường ngày/giờ đọc được: yyyy-MM-dd hoặc ISO datetime.
 *  Trả chuỗi chuẩn hoá giữ nguyên dạng (date-only = cả ngày). */
export function calendarDateValue(value: unknown): string | undefined {
  if (typeof value !== 'string') return undefined;
  const text = value.trim();
  if (DATE_ONLY.test(text)) {
    return Number.isFinite(Date.parse(text)) ? text : undefined;
  }
  if (/^\d{4}-\d{2}-\d{2}[T ]\d{2}:\d{2}/.test(text)
    && Number.isFinite(Date.parse(text))) {
    return text.replace(' ', 'T');
  }
  return undefined;
}

/** Bản ghi -> sự kiện lịch; bản ghi thiếu ngày bắt đầu đọc được bị
 *  bỏ qua (không bịa ngày), end <= start thì bỏ end. */
export function calendarEvents(
  records: BoardRecord[], config: CalendarConfig,
): CalendarEventItem[] {
  const events: CalendarEventItem[] = [];
  for (const record of records) {
    const start = calendarDateValue(record.data[config.startField]);
    if (!start) continue;
    const rawEnd = config.endField
      ? calendarDateValue(record.data[config.endField]) : undefined;
    const end = rawEnd && Date.parse(rawEnd) > Date.parse(start)
      ? rawEnd : undefined;
    const resourceRaw = config.resourceField
      ? record.data[config.resourceField] : undefined;
    events.push({
      id: record.id,
      title: recordTitle(record, config.titleField),
      start,
      end,
      allDay: DATE_ONLY.test(start),
      resource: resourceRaw == null || String(resourceRaw).trim() === ''
        ? undefined : String(resourceRaw).trim(),
      record,
    });
  }
  return events.sort((a, b) =>
    Date.parse(a.start) - Date.parse(b.start)
    || a.title.localeCompare(b.title));
}

/** View hiệu dụng: khai tường minh thắng; resource chỉ khi có
 *  resourceField. */
export function calendarViews(config: CalendarConfig): CalendarView[] {
  const declared = (config.views ?? []).filter((view) =>
    view !== 'resource' || Boolean(config.resourceField));
  if (declared.length > 0) return [...new Set(declared)];
  const views: CalendarView[] = ['month', 'week', 'day', 'list'];
  if (config.resourceField) views.push('resource');
  return views;
}

export function calendarInitialView(
  config: CalendarConfig,
): CalendarView {
  const views = calendarViews(config);
  return config.view && views.includes(config.view)
    ? config.view : views[0];
}

function pad(value: number): string {
  return String(value).padStart(2, '0');
}

/** Định dạng lại mốc thời gian theo dạng của giá trị gốc: date-only
 *  giữ date-only, datetime giữ giờ địa phương yyyy-MM-ddTHH:mm
 *  (không tự đổi múi giờ của dữ liệu đã khai). */
export function formatLike(original: string, date: Date): string {
  const day = `${date.getFullYear()}-${pad(date.getMonth() + 1)}`
    + `-${pad(date.getDate())}`;
  if (DATE_ONLY.test(original)) return day;
  return `${day}T${pad(date.getHours())}:${pad(date.getMinutes())}`;
}

/** Kéo sự kiện tới mốc mới: giữ nguyên thời lượng, trả patch
 *  trường start/end để ghi qua API bản ghi. */
export function shiftEvent(
  event: Pick<CalendarEventItem, 'start' | 'end'>,
  newStart: Date,
  config: Pick<CalendarConfig, 'startField' | 'endField'>,
): Record<string, string> {
  const patch: Record<string, string> = {
    [config.startField]: formatLike(event.start, newStart),
  };
  if (config.endField && event.end) {
    const duration = Date.parse(event.end) - Date.parse(event.start);
    patch[config.endField] = formatLike(
      event.end, new Date(newStart.getTime() + duration));
  }
  return patch;
}

/** Kéo giãn sự kiện: chỉ ghi end mới, không cho end <= start. */
export function resizeEvent(
  event: Pick<CalendarEventItem, 'start' | 'end'>,
  newEnd: Date,
  config: Pick<CalendarConfig, 'endField'>,
): Record<string, string> | null {
  if (!config.endField) return null;
  if (newEnd.getTime() <= Date.parse(event.start)) return null;
  return {
    [config.endField]: formatLike(event.end ?? event.start, newEnd),
  };
}

export interface ResourceLane {
  resource: string;
  events: CalendarEventItem[];
}

/** Hàng nguồn lực cho view resource: thứ tự xuất hiện, chưa gán
 *  xếp cuối với nhãn rỗng để runtime hiện trạng thái trung tính. */
export function resourceLanes(
  events: CalendarEventItem[],
): ResourceLane[] {
  const lanes = new Map<string, CalendarEventItem[]>();
  for (const event of events) {
    const key = event.resource ?? '';
    if (!lanes.has(key)) lanes.set(key, []);
    lanes.get(key)!.push(event);
  }
  return [...lanes.entries()]
    .sort(([a], [b]) => (a === '' ? 1 : b === '' ? -1
      : a.localeCompare(b)))
    .map(([resource, laneEvents]) => ({ resource, events: laneEvents }));
}

/** 7 ngày của tuần chứa anchor theo firstDay (0 CN, 1 T2). */
export function weekDays(anchor: Date, firstDay: 0 | 1): Date[] {
  const start = new Date(anchor.getFullYear(), anchor.getMonth(),
    anchor.getDate());
  const shift = (start.getDay() - firstDay + 7) % 7;
  start.setDate(start.getDate() - shift);
  return Array.from({ length: 7 }, (_, index) => {
    const day = new Date(start);
    day.setDate(start.getDate() + index);
    return day;
  });
}

/** Sự kiện có chạm ngày này không (theo ngày địa phương của mốc
 *  bắt đầu/kết thúc; end date-only là mốc loại trừ như lịch chuẩn
 *  nên sự kiện cả ngày 1 ngày không tràn sang hôm sau). */
export function eventOnDay(event: CalendarEventItem, day: Date): boolean {
  const dayStart = new Date(day.getFullYear(), day.getMonth(),
    day.getDate()).getTime();
  const dayEnd = dayStart + 24 * 60 * 60 * 1000;
  const start = Date.parse(event.start);
  const end = event.end ? Date.parse(event.end) : start + 1;
  return start < dayEnd && end > dayStart;
}
