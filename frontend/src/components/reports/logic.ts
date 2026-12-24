import { getLocale, t as tr } from '../../i18n';
import type { ReportResult, SearchItem, WorkItemType } from './api';

// Logic thuần cho Reports + global search: preset ngày, group-by theo
// report, màu heat-map, nhãn trạng thái. Test ở logic.test.ts.

export const REPORT_KEYS = [
  'case-instance-count', 'case-instances',
  'process-instance-count', 'process-instances',
  'heat-map', 'human-tasks',
] as const;


function localized(vi: string, en: string): string {
  return getLocale() === 'vi' ? vi : en;
}

// Getter để nhãn theo locale hiện tại (chuẩn Case = Hồ sơ), không
// đóng băng tiếng Anh lúc import module.
export const REPORT_LABELS: Record<string, string> = {
  get 'case-instance-count'() { return localized('Số hồ sơ', 'Case count'); },
  get 'case-instances'() { return tr('modelTypes.caseInstances'); },
  get 'process-instance-count'() {
    return localized('Số quy trình', 'Process count');
  },
  get 'process-instances'() {
    return localized('Lượt chạy quy trình', 'Process instances');
  },
  get 'heat-map'() { return localized('Bản đồ nhiệt', 'Heat map'); },
  get 'human-tasks'() { return localized('Việc người dùng', 'Human tasks'); },
};

export function isInstancesReport(key: string): boolean {
  return key === 'case-instances' || key === 'process-instances'
    || key === 'human-tasks';
}

export const GROUP_BY_OPTIONS: { value: string; label: string }[] = [
  { value: 'definition', get label() { return tr('common.definition'); } },
  { value: 'status', get label() { return tr('common.status'); } },
  { value: 'state', get label() { return tr('reports.state'); } },
  { value: 'assignee', get label() { return tr('common.assignee'); } },
  { value: 'day', get label() { return tr('reports.day'); } },
  { value: 'week', get label() { return tr('reports.week'); } },
  { value: 'type', get label() { return tr('common.type'); } },
];

export function defaultGroupBy(key: string): string {
  if (key === 'human-tasks') return 'assignee';
  if (key === 'heat-map') return 'status';
  return 'definition';
}

export type RangePreset = '7d' | '30d' | '90d' | 'all' | 'custom';

export const RANGE_PRESETS: { value: RangePreset; label: string }[] = [
  { value: '7d', label: '7d' },
  { value: '30d', label: '30d' },
  { value: '90d', label: '90d' },
  { value: 'all', get label() { return tr('common.all'); } },
  { value: 'custom', get label() { return tr('reports.custom'); } },
];

function isoDate(date: Date): string {
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}`;
}

/** from/to dạng date-only (backend: from đầu ngày, to gồm trọn ngày). */
export function presetRange(preset: RangePreset, today = new Date()):
    { from?: string; to?: string } {
  if (preset === 'all' || preset === 'custom') return {};
  const days = preset === '7d' ? 7 : preset === '30d' ? 30 : 90;
  const from = new Date(today);
  from.setDate(from.getDate() - (days - 1));
  return { from: isoDate(from), to: isoDate(today) };
}

export const STATUS_OPTIONS: { value: string; label: string }[] = [
  { value: '', get label() { return tr('common.status'); } },
  { value: 'running', get label() { return tr('common.running'); } },
  { value: 'suspended', get label() { return tr('common.suspended'); } },
  { value: 'assigned', get label() { return tr('common.assigned'); } },
  { value: 'unassigned', get label() { return tr('common.unassigned'); } },
  { value: 'completed', get label() { return tr('common.completed'); } },
  { value: 'terminated', get label() { return tr('common.terminated'); } },
];

export function statusLabel(status?: string | null): string {
  if (!status) return '—';
  return STATUS_OPTIONS.find((o) => o.value === status)?.label
    ?? status.charAt(0).toUpperCase() + status.slice(1);
}

export function typeLabel(type: WorkItemType): string {
  return type === 'case' ? tr('common.case')
    : type === 'process' ? tr('common.process') : tr('common.task');
}

/** Tên hiển thị: không bao giờ rơi xuống UUID thô. */
export function itemTitle(item: SearchItem): string {
  return item.name?.trim() || item.definitionName?.trim()
    || item.definitionKey?.trim() || typeLabel(item.type);
}

export function itemSubtitle(item: SearchItem): string {
  // Không hiện mã định nghĩa thô (approve/phe-duyet-thanh-toan) —
  // người dùng đọc tên việc/quy trình, mã là chi tiết kỹ thuật.
  const parts = [typeLabel(item.type)];
  if (item.businessKey) parts.push(item.businessKey);
  if (item.assignee) parts.push(item.assignee);
  return parts.join(' · ');
}

/** Nút rebuild chỉ cho modeling-write/admin (gate backend). */
export function canRebuild(groups: string): boolean {
  const set = new Set(groups.split(',').map((g) => g.trim()).filter(Boolean));
  return set.has('access-modeling-write') || set.has('admin');
}

/**
 * Màu ô heat-map theo intensity [0,1]: thang xanh nhạt → đậm.
 * 0 = nền trung tính; chữ trắng khi đủ đậm.
 */
export function heatCellStyle(intensity: number):
    { background: string; color: string } {
  const t = Math.min(1, Math.max(0, intensity));
  if (t <= 0) return { background: '#f3f4f6', color: '#9ca3af' };
  // Nội suy #dbeafe (0) → #1d4ed8 (1).
  const from = [219, 234, 254];
  const to = [29, 78, 216];
  const rgb = from.map((v, i) => Math.round(v + (to[i] - v) * t));
  return {
    background: `rgb(${rgb[0]},${rgb[1]},${rgb[2]})`,
    color: t > 0.55 ? '#fff' : '#1e3a8a',
  };
}

export const HEAT_LEGEND = [0, 0.25, 0.5, 0.75, 1];

/** Tổng kiểm chứng ma trận (dùng cho test + hiển thị phụ). */
export function matrixTotal(result: ReportResult): number {
  return (result.matrix ?? []).reduce(
    (sum, row) => sum + row.reduce((a, b) => a + b, 0), 0);
}

/** Nhãn cột heat-map gọn: day giữ MM-DD, week giữ nguyên yyyy-Www. */
export function colLabel(label: string, bucket?: string): string {
  if (bucket === 'week') return label;
  const match = /^\d{4}-(\d{2}-\d{2})$/.exec(label);
  return match ? match[1] : label;
}
