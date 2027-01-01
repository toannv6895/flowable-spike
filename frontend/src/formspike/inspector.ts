/**
 * P1-B Page/Form inspector — logic thuần cho panel thuộc tính một
 * cột (section gập thay 7 tab). Pattern mượn Report PropSection
 * (search xuyên section đóng, title-match, changed surface ở
 * Đơn giản, marker kế thừa) nhưng registry riêng Page/Form:
 * section/keys/relevance khai tại đây, component chỉ render.
 * Geometry chốt theo blueprint panel phải: 12 + 96 + 12 + 160
 * + 28 + 12 = 320; paired chia đôi control 74 + 12 + 74 = 160.
 */
export const INSPECTOR_GEOMETRY = {
  panel: 320,
  pad: 12,
  label: 96,
  gap: 12,
  control: 160,
  gutter: 28,
  paired: 74,
} as const;

export type InspectorSectionId =
  | 'basic' | 'datasource' | 'condition' | 'validation'
  | 'event' | 'style' | 'advanced';

export interface InspectorSectionDef {
  id: InspectorSectionId;
  /** simple = hiện ở Đơn giản; advanced = gập, hàng đã sửa
   *  surface lên Cơ bản (Đơn giản) kèm chấm đã đổi. */
  tier: 'simple' | 'advanced';
  defaultOpen: boolean;
  /** Keys thuộc section: changed/reset tính trên các key này
   *  so với component mặc định cùng type (createComponent). */
  keys: string[];
  /** Tên tìm kiếm phụ VI/EN không dấu hoá khi so khớp. */
  searchText: string;
}

export const INSPECTOR_SECTIONS: InspectorSectionDef[] = [
  {
    id: 'basic', tier: 'simple', defaultOpen: true,
    keys: ['placeholder', 'src', 'span', 'offset', 'required',
      'accessibilityText', 'headingLevel'],
    searchText: 'co ban basic don gian simple nhan bien label variable',
  },
  {
    id: 'datasource', tier: 'simple', defaultOpen: false,
    keys: ['datasource', 'recordBinding', 'pageDatasource',
      'scopeType', 'scopeFormKey', 'columns'],
    searchText: 'nguon du lieu datasource data source binding scope pham vi',
  },
  {
    id: 'condition', tier: 'advanced', defaultOpen: false,
    keys: ['visibleWhen', 'enabledWhen', 'requiredWhen'],
    searchText: 'dieu kien condition hien khi visible enable required when',
  },
  {
    id: 'validation', tier: 'simple', defaultOpen: false,
    keys: ['validations'],
    searchText: 'kiem tra validation rule bat buoc pattern',
  },
  {
    id: 'event', tier: 'advanced', defaultOpen: false,
    keys: ['events'],
    searchText: 'su kien event action hanh dong',
  },
  {
    id: 'style', tier: 'advanced', defaultOpen: false,
    keys: ['style', 'variant', 'size'],
    searchText: 'hien thi style mau nen vien chu display color',
  },
  {
    id: 'advanced', tier: 'advanced', defaultOpen: false,
    keys: ['tooltip', 'description', 'labelPosition', 'tabIndex',
      'disabled', 'ignored'],
    searchText: 'nang cao advanced tooltip mo ta vi tri nhan tab index vo hieu',
  },
];

export function inspectorSection(
  id: InspectorSectionId,
): InspectorSectionDef {
  return INSPECTOR_SECTIONS.find((s) => s.id === id)
    ?? INSPECTOR_SECTIONS[0];
}

/** Chỉ hiện section liên quan tới component đang chọn: nguồn dữ
 *  liệu chỉ khi type có datasource, kiểm tra chỉ khi không phải
 *  display, hiển thị chỉ khi type hỗ trợ style. */
export function relevantInspectorSections(ctx: {
  display: boolean;
  hasDatasource: boolean;
  supportsStyle: boolean;
}): InspectorSectionId[] {
  return INSPECTOR_SECTIONS
    .filter((section) => {
      if (section.id === 'datasource') return ctx.hasDatasource;
      if (section.id === 'validation') return !ctx.display;
      if (section.id === 'style') return ctx.supportsStyle;
      return true;
    })
    .map((section) => section.id);
}

/** Gấp dấu tiếng Việt (kể cả đ) + thường hoá để tìm không dấu. */
export function foldInspectorSearch(text: string): string {
  return text.toLowerCase()
    .normalize('NFD').replace(/[\u0300-\u036f]/g, '')
    .replace(/đ/g, 'd')
    .trim().replace(/\s+/g, ' ');
}

/** Title-match (tên section khớp) liệt kê cả nhóm; nhãn hàng
 *  khớp liệt kê hàng đó; query rỗng hiện tất cả. */
export function inspectorRowMatches(
  sectionTitle: string,
  rowText: string,
  query: string,
): boolean {
  const q = foldInspectorSearch(query);
  if (!q) return true;
  return foldInspectorSearch(sectionTitle).includes(q)
    || foldInspectorSearch(rowText).includes(q);
}

function sameValue(a: unknown, b: unknown): boolean {
  if (a === b) return true;
  if (a === undefined || b === undefined) return false;
  return JSON.stringify(a) === JSON.stringify(b);
}

/** Keys của section khác mặc định cùng type = đã sửa. Giá trị
 *  seeded bằng mặc định không tính đã sửa. */
export function sectionChangedKeys(
  component: Record<string, unknown>,
  sectionId: InspectorSectionId,
  defaults: Record<string, unknown>,
): string[] {
  return inspectorSection(sectionId).keys
    .filter((key) => !sameValue(component[key], defaults[key]));
}

/** Patch reset section về mặc định (undefined khi mặc định không
 *  khai). Không đụng key ngoài section. */
export function sectionResetPatch(
  component: Record<string, unknown>,
  sectionId: InspectorSectionId,
  defaults: Record<string, unknown>,
): Record<string, unknown> {
  const patch: Record<string, unknown> = {};
  for (const key of sectionChangedKeys(component, sectionId, defaults)) {
    patch[key] = defaults[key];
  }
  return patch;
}

/** Key có giá trị kế thừa/mặc định hiển thị mờ khi chưa ghi đè
 *  tại chỗ; ghi đè rồi thành marker đã đổi đặc. */
const INHERITED_KEYS = new Set(['labelPosition', 'span', 'offset']);

export function inheritedState(
  component: Record<string, unknown>,
  key: string,
): 'inherited' | 'overridden' | null {
  if (!INHERITED_KEYS.has(key)) return null;
  return component[key] === undefined ? 'inherited' : 'overridden';
}

/** Breadcrumb chỉ khi lồng sâu ≥2 cấp (crumbs gồm chính
 *  component: 1 = gốc, 2 = trong một container, ≥3 = sâu). */
export function breadcrumbVisible(crumbCount: number): boolean {
  return crumbCount >= 3;
}

/** Nhãn ngắn khi select đóng (paired ~74px); nhãn đầy đủ giữ ở
 *  dropdown/title/aria do caller truyền. Ưu tiên nhãn ngắn khai
 *  tường minh, không có thì cắt theo từ + … */
export function shortSelectLabel(full: string, short?: string): string {
  if (short) return short;
  if (full.length <= 14) return full;
  const cut = full.slice(0, 13);
  const atWord = cut.lastIndexOf(' ');
  return `${(atWord > 6 ? cut.slice(0, atWord) : cut).trim()}…`;
}
