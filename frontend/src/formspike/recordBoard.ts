import type { RecordBinding, RecordTimelineSource } from './schema';

// Logic thuần cho hai mặt bản ghi dùng chung mọi loại bản ghi có
// vòng đời (không khái niệm nghiệp vụ nào trong core): kanban cột
// theo trạng thái, chuyển cột = transition đã khai trong định
// nghĩa; timeline hợp nhất nhiều loại bản ghi quanh một bản ghi neo
// qua trường tham chiếu. Runtime ở components/RecordBoardView.tsx.

export interface BoardTransition {
  name: string;
  fromStatuses: string[];
  toStatus: string;
}

export interface BoardRecord {
  id: string;
  status: string;
  rowVersion: number;
  data: Record<string, unknown>;
  updatedAt?: string;
}

/** Thứ tự cột: khai tường minh thắng; không khai thì initialStatus
 *  trước rồi toStatus của transitions theo thứ tự khai, trạng thái
 *  lạ có trong dữ liệu xếp cuối để không mất thẻ. */
export function kanbanStatuses(
  binding: Pick<RecordBinding, 'statusOrder'>,
  initialStatus: string | null | undefined,
  transitions: BoardTransition[],
  records: BoardRecord[],
): string[] {
  const order: string[] = [];
  const push = (status: string | null | undefined) => {
    if (status && !order.includes(status)) order.push(status);
  };
  (binding.statusOrder ?? []).forEach(push);
  if (order.length === 0) {
    push(initialStatus);
    transitions.forEach((item) => push(item.toStatus));
  }
  records.forEach((record) => push(record.status));
  return order;
}

/** Transition đưa bản ghi từ trạng thái hiện tại tới cột đích;
 *  không có = cột không nhận thẻ này (kéo-thả/nút đều bị chặn). */
export function transitionToStatus(
  transitions: BoardTransition[],
  fromStatus: string,
  toStatus: string,
): BoardTransition | undefined {
  if (fromStatus === toStatus) return undefined;
  return transitions.find((item) =>
    item.toStatus === toStatus && item.fromStatuses.includes(fromStatus));
}

/** Cột kề trước/sau mà bản ghi chuyển được bằng nút (kéo-thả vẫn
 *  tới mọi cột có transition, kể cả thắng/thua ngoài thứ tự kề). */
export function adjacentMove(
  statuses: string[],
  transitions: BoardTransition[],
  record: BoardRecord,
  direction: -1 | 1,
): { status: string; transition: BoardTransition } | undefined {
  const index = statuses.indexOf(record.status);
  if (index < 0) return undefined;
  for (let next = index + direction;
    next >= 0 && next < statuses.length; next += direction) {
    const transition = transitionToStatus(
      transitions, record.status, statuses[next]);
    if (transition) return { status: statuses[next], transition };
  }
  return undefined;
}

export function groupByStatus<T extends BoardRecord>(
  statuses: string[],
  records: T[],
): Map<string, T[]> {
  const groups = new Map<string, T[]>(
    statuses.map((status) => [status, []]));
  records.forEach((record) => {
    if (!groups.has(record.status)) groups.set(record.status, []);
    groups.get(record.status)!.push(record);
  });
  return groups;
}

/** Tổng trường số của một cột; giá trị không phải số bỏ qua. */
export function columnSum(
  records: BoardRecord[],
  sumField: string | undefined,
): number | undefined {
  if (!sumField) return undefined;
  let total = 0;
  let seen = false;
  records.forEach((record) => {
    const value = Number(record.data[sumField]);
    if (Number.isFinite(value)) { total += value; seen = true; }
  });
  return seen ? total : undefined;
}

const TITLE_FALLBACKS = ['name', 'subject', 'title', 'code', 'fullName'];

/** Tiêu đề thẻ/mục: trường khai trước, rồi name/subject/title/code;
 *  không bao giờ hiện id bản ghi. */
export function recordTitle(
  record: BoardRecord,
  titleField: string | undefined,
): string {
  const fields = [titleField, ...TITLE_FALLBACKS]
    .filter((field): field is string => Boolean(field));
  for (const field of fields) {
    const value = record.data[field];
    if (typeof value === 'string' && value.trim()) return value.trim();
    if (typeof value === 'number') return String(value);
  }
  return '—';
}

export interface TimelineItem<T extends BoardRecord = BoardRecord> {
  source: RecordTimelineSource;
  record: T;
  at: string;
}

/** Gộp các nguồn thành một dòng thời gian mới nhất trước; ngày lấy
 *  từ dateField của nguồn, thiếu/không đọc được thì updatedAt. */
export function mergeTimeline<T extends BoardRecord>(
  batches: { source: RecordTimelineSource; records: T[] }[],
  limit: number,
): TimelineItem<T>[] {
  const items: TimelineItem<T>[] = [];
  batches.forEach(({ source, records }) => {
    records.forEach((record) => {
      const raw = source.dateField
        ? record.data[source.dateField] : undefined;
      const at = typeof raw === 'string' && raw.trim()
        ? raw.trim() : (record.updatedAt ?? '');
      items.push({ source, record, at });
    });
  });
  const time = (item: TimelineItem<T>) => {
    const parsed = Date.parse(item.at);
    return Number.isFinite(parsed) ? parsed : 0;
  };
  return items
    .sort((a, b) => time(b) - time(a) || a.record.id.localeCompare(b.record.id))
    .slice(0, Math.max(1, limit));
}
