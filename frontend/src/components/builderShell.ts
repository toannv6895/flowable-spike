import type { ComponentType, FormSchema } from '../formspike/schema';
import { paletteFor } from '../formspike/builder';

// P1-A shell+palette (31/12/2026): logic thuần cho một khung hai chế
// độ Trang/Biểu mẫu + Đơn giản/Nâng cao, tách khỏi FormBuilder để
// test seeded không cần DOM. Inspector sâu (làn B) và canvas (làn C)
// không nằm ở đây; module này chỉ chốt ranh giới shell/palette.

export type BuilderModelType = 'form' | 'page';
export type BuilderComplexity = 'simple' | 'advanced';

/** Hình học shell đóng băng: panel không nhảy theo viewport ≥1280. */
export const SHELL_GEOMETRY = {
  leftPanel: 252,
  rightPanel: 320,
  dockHeight: 32,
  paletteRowHeight: 40,
  leftPanelMin: 208,
  leftPanelMax: 360,
  rightPanelMin: 264,
  rightPanelMax: 440,
} as const;

export const COMPLEXITY_STORAGE_KEY = 'pageform.builder.complexity';
export const PANEL_WIDTH_STORAGE_KEY = 'pageform.builder.panelWidths';

/**
 * 12 mục Đơn giản mỗi chế độ. Căn cứ đếm thật (không bịa): quét 159
 * file JSON/SQL seed/template/definition trong repo tại fg2
 * 752dab90, 1185 lượt xuất hiện type thuộc palette. Top: actionButton
 * 172, text 146, list 126, datatable 104, number 93, heading 93,
 * chart 88, scopeDetail 84, button 48, date 41, record 35, lookup 32,
 * currency 30, select 22, masterDetail 17, textarea 16, work-action
 * 14, kpi 13, file 3, tabs 1. Chọn top đủ điều kiện của từng chế độ,
 * cộng ngoại lệ cấu trúc khai rõ để dựng trọn việc thường: Form thêm
 * radio/checkbox/file/panel (có trong loanForm mẫu cứng + cần cho
 * lựa chọn/đính kèm/gom nhóm), Page thêm panel/tabs (gom nhóm/chia
 * thẻ). Mọi mục còn lại ở Nâng cao và tìm kiếm xuyên vẫn ra kèm nhãn.
 */
export const SIMPLE_PALETTE_TYPES: Record<BuilderModelType, ComponentType[]> = {
  form: [
    'heading', 'text', 'textarea', 'number', 'currency', 'date',
    'select', 'radio', 'checkbox', 'file', 'panel', 'button',
  ],
  page: [
    'heading', 'datatable', 'chart', 'kpi', 'list', 'record',
    'scopeDetail', 'lookup', 'actionButton', 'button', 'panel', 'tabs',
  ],
};

/** Mô tả một dòng cho hàng palette 40px (nhãn + mô tả, không tile). */
export const SIMPLE_PALETTE_DESCRIPTIONS: Partial<
  Record<ComponentType, { vi: string; en: string }>> = {
  heading: { vi: 'Tiêu đề mục', en: 'Section heading' },
  text: { vi: 'Nhập một dòng', en: 'Single-line input' },
  textarea: { vi: 'Nhập nhiều dòng', en: 'Multi-line input' },
  number: { vi: 'Nhập số', en: 'Numeric input' },
  currency: { vi: 'Nhập số tiền', en: 'Money input' },
  date: { vi: 'Chọn ngày', en: 'Date picker' },
  select: { vi: 'Chọn từ danh sách', en: 'Pick from a list' },
  radio: { vi: 'Chọn một trong vài lựa chọn', en: 'One of a few options' },
  checkbox: { vi: 'Đánh dấu có/không', en: 'Yes/no tick' },
  file: { vi: 'Đính kèm tệp', en: 'Attach a file' },
  panel: { vi: 'Gom các trường thành nhóm', en: 'Group fields together' },
  button: { vi: 'Nút bấm trên màn hình', en: 'On-screen button' },
  datatable: { vi: 'Bảng dữ liệu có cột', en: 'Data table with columns' },
  chart: { vi: 'Biểu đồ cột/tròn/đường', en: 'Bar/pie/line chart' },
  kpi: { vi: 'Một con số nổi bật', en: 'One headline number' },
  list: { vi: 'Danh sách dòng dữ liệu', en: 'Rows of data' },
  record: { vi: 'Chi tiết một bản ghi', en: 'One record in detail' },
  scopeDetail: { vi: 'Chi tiết hồ sơ đang mở', en: 'Open case detail' },
  lookup: { vi: 'Tìm và chọn bản ghi', en: 'Search and pick a record' },
  actionButton: { vi: 'Nút chạy một hành động', en: 'Button that runs an action' },
  tabs: { vi: 'Chia nội dung thành thẻ', en: 'Split content into tabs' },
};

export interface PaletteBlockPart {
  type: ComponentType;
  label: { vi: string; en: string };
}
export interface PaletteBlock {
  id: string;
  label: { vi: string; en: string };
  description: { vi: string; en: string };
  parts: PaletteBlockPart[];
}

/** Khối dựng sẵn: chèn nhiều thành phần thường đi cùng nhau một lần. */
export const PALETTE_BLOCKS: Record<BuilderModelType, PaletteBlock[]> = {
  form: [
    {
      id: 'contact',
      label: { vi: 'Thông tin liên hệ', en: 'Contact details' },
      description: { vi: 'Họ tên, điện thoại, email', en: 'Name, phone, email' },
      parts: [
        { type: 'text', label: { vi: 'Họ tên', en: 'Full name' } },
        { type: 'text', label: { vi: 'Số điện thoại', en: 'Phone number' } },
        { type: 'text', label: { vi: 'Email', en: 'Email' } },
      ],
    },
    {
      id: 'address',
      label: { vi: 'Địa chỉ', en: 'Address' },
      description: { vi: 'Địa chỉ, tỉnh/thành, mã bưu chính', en: 'Address, province, postcode' },
      parts: [
        { type: 'text', label: { vi: 'Địa chỉ', en: 'Address' } },
        { type: 'select', label: { vi: 'Tỉnh/Thành phố', en: 'Province/City' } },
        { type: 'text', label: { vi: 'Mã bưu chính', en: 'Postcode' } },
      ],
    },
    {
      id: 'approval',
      label: { vi: 'Ý kiến phê duyệt', en: 'Approval opinion' },
      description: { vi: 'Ý kiến và quyết định', en: 'Opinion and decision' },
      parts: [
        { type: 'textarea', label: { vi: 'Ý kiến', en: 'Opinion' } },
        { type: 'radio', label: { vi: 'Quyết định', en: 'Decision' } },
      ],
    },
  ],
  page: [
    {
      id: 'overview',
      label: { vi: 'Tổng quan số liệu', en: 'Numbers overview' },
      description: { vi: 'Tiêu đề, KPI, biểu đồ', en: 'Heading, KPI, chart' },
      parts: [
        { type: 'heading', label: { vi: 'Tổng quan', en: 'Overview' } },
        { type: 'kpi', label: { vi: 'Chỉ số chính', en: 'Headline metric' } },
        { type: 'chart', label: { vi: 'Biểu đồ', en: 'Chart' } },
      ],
    },
    {
      id: 'dataList',
      label: { vi: 'Danh sách dữ liệu', en: 'Data list' },
      description: { vi: 'Tiêu đề và bảng dữ liệu', en: 'Heading and data table' },
      parts: [
        { type: 'heading', label: { vi: 'Danh sách', en: 'List' } },
        { type: 'datatable', label: { vi: 'Bảng dữ liệu', en: 'Data table' } },
      ],
    },
    {
      id: 'workList',
      label: { vi: 'Danh sách công việc', en: 'Work list' },
      description: { vi: 'Tiêu đề và việc cần làm', en: 'Heading and tasks' },
      parts: [
        { type: 'heading', label: { vi: 'Công việc', en: 'Work' } },
        { type: 'taskList', label: { vi: 'Việc cần làm', en: 'Tasks to do' } },
      ],
    },
  ],
};

/**
 * Ranh giới Đơn giản/Nâng cao công khai (D1 phương án B — Đơn giản
 * theo việc): Đơn giản dựng trọn form/trang thường gồm Outcome cơ
 * bản (giá trị/nhãn/nút chính/thêm/xoá) và nguồn dữ liệu cơ bản
 * (chọn nguồn, cột, lựa chọn tĩnh). Nâng cao mới có các phần dưới;
 * cấu hình nâng cao đã có sẵn không bị xoá hay giấu lặng ở Đơn giản:
 * badge + xem chỉ-đọc, chuyển Nâng cao để sửa.
 */
export const ADVANCED_BOUNDARY: { vi: string; en: string }[] = [
  { vi: 'Biểu thức và điều kiện hiện/bật/bắt buộc', en: 'Expressions and show/enable/required conditions' },
  { vi: 'Sự kiện và hành động khi thay đổi', en: 'Events and on-change actions' },
  { vi: 'Kiểu dáng chi tiết và lớp CSS riêng', en: 'Detailed styling and custom CSS classes' },
  { vi: 'Soạn JSON trực tiếp', en: 'Direct JSON editing' },
  { vi: 'Danh mục thành phần đầy đủ ngoài 12 mục thường dùng', en: 'Full component catalogue beyond the 12 common items' },
  { vi: 'Quyền theo nhóm, xác nhận và điều hướng của kết quả', en: 'Outcome group permissions, confirmation and navigation' },
  { vi: 'Tham số biểu thức của nguồn dữ liệu', en: 'Datasource expression parameters' },
];

export function isSimplePaletteType(
  type: ComponentType, modelType: BuilderModelType,
): boolean {
  return SIMPLE_PALETTE_TYPES[modelType].includes(type);
}

/** Mục palette hiện ở Đơn giản (không tìm kiếm): đúng 12, đúng thứ tự. */
export function simplePaletteItems(modelType: BuilderModelType) {
  const byType = new Map(paletteFor(modelType).map((item) => [item.type, item]));
  return SIMPLE_PALETTE_TYPES[modelType]
    .map((type) => byType.get(type))
    .filter((item): item is NonNullable<typeof item> => Boolean(item));
}

export interface AdvancedConfigEntry {
  /** Đường dẫn trong schema, ví dụ components[0].visibleWhen */
  path: string;
  kind: 'condition' | 'expression' | 'event' | 'style' | 'permission' | 'navigation';
  /** Trích ngắn chỉ-đọc, cắt 120 ký tự. */
  preview: string;
}

const ADVANCED_KEYS: Record<string, AdvancedConfigEntry['kind']> = {
  visibleWhen: 'condition',
  enabledWhen: 'condition',
  requiredWhen: 'condition',
  condition: 'condition',
  expression: 'expression',
  expressions: 'expression',
  valueExpression: 'expression',
  defaultExpression: 'expression',
  actions: 'event',
  onChange: 'event',
  events: 'event',
  style: 'style',
  styleClass: 'style',
  customStyle: 'style',
  permissionGroups: 'permission',
  allowedGroups: 'permission',
  navigationUrl: 'navigation',
  optionalOutcomeFormKey: 'navigation',
};

function hasValue(value: unknown): boolean {
  if (value == null) return false;
  if (typeof value === 'string') return value.trim() !== '';
  if (Array.isArray(value)) return value.length > 0;
  if (typeof value === 'object') return Object.keys(value).length > 0;
  return true;
}

function previewOf(value: unknown): string {
  const text = typeof value === 'string' ? value : JSON.stringify(value);
  return text.length > 120 ? `${text.slice(0, 117)}…` : text;
}

/**
 * Phát hiện cấu hình nâng cao đã cấu hình trong schema để Đơn giản
 * hiện badge + xem chỉ-đọc thay vì giấu lặng. Chỉ đọc, không sửa:
 * sửa thường ở Đơn giản không đổi các trường này.
 */
export function findAdvancedConfig(
  schema: FormSchema, limit = 50,
): AdvancedConfigEntry[] {
  const entries: AdvancedConfigEntry[] = [];
  const walk = (value: unknown, path: string): void => {
    if (entries.length >= limit || value == null) return;
    if (Array.isArray(value)) {
      value.forEach((item, index) => walk(item, `${path}[${index}]`));
      return;
    }
    if (typeof value !== 'object') return;
    for (const [key, child] of Object.entries(
      value as Record<string, unknown>)) {
      if (entries.length >= limit) return;
      const childPath = path ? `${path}.${key}` : key;
      const kind = ADVANCED_KEYS[key];
      if (kind && hasValue(child)) {
        entries.push({ path: childPath, kind, preview: previewOf(child) });
        continue;
      }
      // Tham số nguồn dữ liệu chứa biểu thức {{...}} là nâng cao;
      // chọn nguồn/cột/lựa chọn tĩnh vẫn là cơ bản.
      if (typeof child === 'string' && child.includes('{{')) {
        entries.push({
          path: childPath, kind: 'expression', preview: previewOf(child),
        });
        continue;
      }
      walk(child, childPath);
    }
  };
  walk(schema, '');
  return entries;
}

/** Đọc toggle đã nhớ; mặc định Đơn giản cho người mới (D1). */
export function readComplexity(
  storage: Pick<Storage, 'getItem'> | null | undefined,
): BuilderComplexity {
  try {
    return storage?.getItem(COMPLEXITY_STORAGE_KEY) === 'advanced'
      ? 'advanced' : 'simple';
  } catch {
    return 'simple';
  }
}

export function clampPanelWidth(
  side: 'left' | 'right', width: number,
): number {
  const min = side === 'left'
    ? SHELL_GEOMETRY.leftPanelMin : SHELL_GEOMETRY.rightPanelMin;
  const max = side === 'left'
    ? SHELL_GEOMETRY.leftPanelMax : SHELL_GEOMETRY.rightPanelMax;
  return Math.min(max, Math.max(min, Math.round(width)));
}

export function readPanelWidths(
  storage: Pick<Storage, 'getItem'> | null | undefined,
): { left: number; right: number } {
  const fallback = {
    left: SHELL_GEOMETRY.leftPanel, right: SHELL_GEOMETRY.rightPanel,
  };
  try {
    const raw = storage?.getItem(PANEL_WIDTH_STORAGE_KEY);
    if (!raw) return fallback;
    const parsed = JSON.parse(raw) as Partial<typeof fallback>;
    return {
      left: typeof parsed.left === 'number'
        ? clampPanelWidth('left', parsed.left) : fallback.left,
      right: typeof parsed.right === 'number'
        ? clampPanelWidth('right', parsed.right) : fallback.right,
    };
  } catch {
    return fallback;
  }
}

/**
 * Chuyển chế độ Trang/Biểu mẫu = điều hướng mở/tạo định nghĩa loại
 * kia cùng mã, không biến đổi schema tại chỗ (D3). Trả hash đích;
 * nơi gọi xác nhận trước khi rời nếu đang sửa dở.
 */
export function switchModelHash(
  current: BuilderModelType, key: string,
): string {
  const other: BuilderModelType = current === 'page' ? 'form' : 'page';
  return `#/design/${other}/${encodeURIComponent(key)}`;
}
