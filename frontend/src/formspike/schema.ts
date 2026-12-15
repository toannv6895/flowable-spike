// Schema form/page của mình (stencil-like) — nguồn sự thật.
// Adapter chuyển sang amis schema; đổi renderer sau này không đổi model này.

/** Cây điều kiện kiểu condition builder của Flowable. Chuỗi trần vẫn được
 *  chấp nhận để tương thích schema spike ban đầu. */
export type ConditionNode =
  | { op: 'and' | 'or'; conditions: ConditionNode[] }
  | { op: 'not'; condition: ConditionNode }
  | { op: 'eq' | 'ne' | 'gt' | 'gte' | 'lt' | 'lte'; variable: string; value: string | number | boolean }
  | { op: 'empty' | 'notEmpty'; variable: string }
  | { op: 'in'; variable: string; values: (string | number)[] };

export type Condition = string | ConditionNode;

export type ComponentType =
  | 'text' | 'number' | 'select' | 'textarea' | 'hidden'
  | 'date' | 'radio' | 'checkbox' | 'switch' | 'file'
  | 'userPicker' | 'subform' | 'richText' | 'signature'
  // Display-only: chỉ hiển thị, không vào payload submit. progress có thể
  // đọc variable (0-100) nhưng không ghi; panel/tabs là container, biến
  // của component con nằm phẳng ở cấp form.
  | 'heading' | 'label' | 'divider' | 'image' | 'badge' | 'progress'
  | 'panel' | 'tabs';

export const DISPLAY_COMPONENT_TYPES: readonly ComponentType[] = [
  'heading', 'label', 'divider', 'image', 'badge', 'progress', 'panel', 'tabs',
];

export function isDisplayComponent(type: ComponentType): boolean {
  return DISPLAY_COMPONENT_TYPES.includes(type);
}

/** Container chứa component con: subform (scope riêng, repeat được),
 *  panel/tabs (biến con phẳng ở cấp form). */
export const CONTAINER_COMPONENT_TYPES: readonly ComponentType[] = [
  'subform', 'panel', 'tabs',
];

export function isContainerComponent(type: ComponentType): boolean {
  return CONTAINER_COMPONENT_TYPES.includes(type);
}

export type BadgeLevel = 'info' | 'success' | 'warning' | 'danger';

export interface FormTab {
  label: LocalizedText;
  components: FormComponent[];
}

/** Nhãn song ngữ: chuỗi trần (mọi locale) hoặc {vi, en}. */
export type Locale = 'vi' | 'en';
export type LocalizedText = string | { vi?: string; en?: string };

/** Chọn nhãn theo locale; thiếu bản dịch thì lùi về locale còn lại. */
export function resolveLabel(label: LocalizedText | undefined, locale: Locale): string {
  if (label === undefined || label === null) {
    return '';
  }
  if (typeof label === 'string') {
    return label;
  }
  return label[locale] ?? label[locale === 'vi' ? 'en' : 'vi'] ?? '';
}

/** Datasource chuẩn hóa. Backend resolve masterData/serviceRegistry thành
 *  {items: [{label, value}]}; static giữ options ngay trong definition. */
export type Datasource =
  | { type: 'static'; options: { label: LocalizedText; value: string }[] }
  | { type: 'masterData'; collectionKey: string; labelField?: string; valueField?: string }
  | {
      type: 'serviceRegistry';
      serviceKey: string;
      operationKey: string;
      parameters?: Record<string, unknown>;
      labelField?: string;
      valueField?: string;
    };

/** Định dạng cũ ({kind: ...}) còn trong definition đã deploy trước đây. */
export type LegacyDatasource =
  | { kind: 'static'; options: { label: LocalizedText; value: string }[] }
  | { kind: 'masterData'; collectionKey: string; labelField?: string; valueField?: string };

/** userPicker lấy từ /api/identity/users, /api/identity/groups, hoặc cả hai. */
export type PickerKind = 'user' | 'group' | 'userGroup';

export interface FormComponent {
  id: string;
  type: ComponentType;
  label: LocalizedText;
  /** Binding vào biến process/case; display component (heading/label/divider) không có. */
  variable?: string;
  required?: boolean;
  visibleWhen?: Condition;
  requiredWhen?: Condition;
  placeholder?: LocalizedText;
  datasource?: Datasource | LegacyDatasource;
  /** userPicker: mặc định 'userGroup'. */
  pickerKind?: PickerKind;
  /** subform/panel: component con. subform repeat=true cho phép nhiều dòng;
   *  panel label là tiêu đề, biến con phẳng. */
  components?: FormComponent[];
  repeat?: boolean;
  /** tabs: các tab, biến của component con trong mọi tab nằm phẳng. */
  tabs?: FormTab[];
  /** image: URL/data URL ảnh; label là alt text. */
  src?: string;
  /** badge: nội dung hiển thị + mức độ. */
  text?: LocalizedText;
  level?: BadgeLevel;
  /** progress: giá trị tĩnh 0-100 khi không bind variable. */
  value?: number;
  /** file: giới hạn dung lượng (byte) và accept. */
  maxSize?: number;
  accept?: string;
  /** Layout lưới 12 cột: bề rộng component (1-12, mặc định 12 = cả hàng)
   *  và số cột trống phía trước (0-11). Adapter đóng các component liên
   *  tiếp thành hàng grid amis; definition cũ không có layout render
   *  như cũ (mỗi component một hàng). span+offset không được vượt 12. */
  span?: number;
  offset?: number;
}

/** Chuẩn hóa span về 1-12 (mặc định 12), offset về 0-11 (mặc định 0). */
export function layoutSpan(component: FormComponent): number {
  const span = component.span;
  if (typeof span !== 'number' || !Number.isFinite(span)) return 12;
  return Math.max(1, Math.min(12, Math.round(span)));
}

export function layoutOffset(component: FormComponent): number {
  const offset = component.offset;
  if (typeof offset !== 'number' || !Number.isFinite(offset)) return 0;
  return Math.max(0, Math.min(11, Math.round(offset)));
}

export interface FormOutcome {
  value: string;
  label: LocalizedText;
  primary?: boolean;
  /** true: bấm outcome này bỏ qua validation (vd Reject). */
  ignoreValidation?: boolean;
}

export interface FormSchema {
  key: string;
  name: LocalizedText;
  components: FormComponent[];
  outcomes: FormOutcome[];
}

export interface PageColumn {
  name: string;
  label: LocalizedText;
  sortable?: boolean;
}

/** Datasource của page: backend resolve tại GET /api/pages/{key}/data.
 *  url là endpoint data suy ra từ key (normalize điền), không deploy lên. */
export type PageDatasource =
  | { type: 'slaDefinitions'; url?: string }
  | { type: 'masterData'; collectionKey: string; url?: string }
  | {
      type: 'serviceRegistry';
      serviceKey: string;
      operationKey: string;
      parameters?: Record<string, unknown>;
      url?: string;
    }
  | { type: 'static'; items: Record<string, unknown>[]; url?: string };

export type PageDatasourceType = PageDatasource['type'];

export interface PageSchema {
  key: string;
  name: LocalizedText;
  datasource: PageDatasource;
  columns: PageColumn[];
  filterField?: string;
}

export const loanForm: FormSchema = {
  key: 'loanApplication',
  name: { vi: 'Đơn vay', en: 'Loan application' },
  components: [
    {
      id: 'c0badge', type: 'badge', label: { vi: 'Trạng thái', en: 'Status' },
      text: { vi: 'Hồ sơ mẫu', en: 'Sample application' }, level: 'info',
    },
    {
      id: 'c0progress', type: 'progress',
      label: { vi: 'Mức hoàn thiện hồ sơ', en: 'Application completeness' }, value: 40,
    },
    {
      id: 'c0image', type: 'image',
      label: { vi: 'Ảnh minh họa khoản vay', en: 'Loan illustration' },
      src: 'data:image/svg+xml;utf8,'
        + '%3Csvg xmlns=%22http://www.w3.org/2000/svg%22 width=%22320%22 height=%22120%22%3E'
        + '%3Crect width=%22320%22 height=%22120%22 fill=%22%232563eb%22/%3E'
        + '%3Ctext x=%2216%22 y=%2264%22 fill=%22white%22 font-size=%2220%22%3ELoan%3C/text%3E'
        + '%3C/svg%3E',
    },
    {
      id: 'c1', span: 6, type: 'text', label: { vi: 'Người vay', en: 'Applicant' },
      variable: 'applicant', required: true,
      placeholder: { vi: 'Họ và tên', en: 'Full name' },
    },
    {
      id: 'c2', span: 6, type: 'number', label: { vi: 'Số tiền', en: 'Amount' },
      variable: 'amount', required: true,
    },
    {
      id: 'c3', span: 6, type: 'select', label: { vi: 'Loại khoản vay', en: 'Loan type' },
      variable: 'loanType', required: true,
      datasource: { type: 'masterData', collectionKey: 'businessTypes' },
    },
    {
      id: 'c6', span: 6, type: 'date', label: { vi: 'Ngày giải ngân', en: 'Disbursement date' },
      variable: 'disbursementDate',
    },
    {
      id: 'c7', span: 6, type: 'radio', label: { vi: 'Kênh nộp', en: 'Channel' }, variable: 'channel',
      datasource: { type: 'static', options: [
        { label: { vi: 'Chi nhánh', en: 'Branch' }, value: 'branch' },
        { label: { vi: 'Trực tuyến', en: 'Online' }, value: 'online' },
      ] },
    },
    {
      id: 'c8', span: 6, type: 'switch', label: { vi: 'Có nợ hiện hữu', en: 'Has existing debt' },
      variable: 'hasDebt',
    },
    {
      id: 'c9', type: 'textarea', label: { vi: 'Chi tiết khoản nợ', en: 'Debt details' },
      variable: 'debtDetails',
      visibleWhen: { op: 'and', conditions: [
        { op: 'eq', variable: 'hasDebt', value: true },
        { op: 'notEmpty', variable: 'applicant' },
      ] },
      requiredWhen: { op: 'eq', variable: 'hasDebt', value: true },
    },
    {
      id: 'c10', span: 6, type: 'userPicker', label: { vi: 'Người phê duyệt', en: 'Approver' },
      variable: 'approver',
    },
    {
      id: 'c11', span: 6, type: 'file', label: { vi: 'Tài liệu kèm theo', en: 'Supporting document' },
      variable: 'document', maxSize: 5_000_000,
    },
    {
      id: 'c12', type: 'subform', label: { vi: 'Người bảo lãnh', en: 'Guarantors' },
      variable: 'guarantors', repeat: true,
      components: [
        {
          id: 'c12a', span: 6, type: 'text', label: { vi: 'Tên người bảo lãnh', en: 'Guarantor name' },
          variable: 'name', required: true,
        },
        {
          id: 'c12b', span: 6, type: 'number',
          label: { vi: 'Số tiền bảo lãnh', en: 'Guaranteed amount' },
          variable: 'guaranteedAmount',
        },
      ],
    },
    {
      id: 'c13', type: 'checkbox',
      label: {
        vi: 'Người vay xác nhận thông tin là đúng',
        en: 'Applicant confirms information is correct',
      },
      variable: 'confirmed', required: true,
    },
    {
      id: 'c4', type: 'textarea',
      label: { vi: 'Mô tả tài sản thế chấp', en: 'Collateral description' },
      variable: 'collateral',
      visibleWhen: { op: 'gt', variable: 'amount', value: 100000 },
      requiredWhen: { op: 'gt', variable: 'amount', value: 100000 },
      placeholder: {
        vi: 'Bắt buộc với khoản vay trên 100,000',
        en: 'Required for loans over 100,000',
      },
    },
    { id: 'c5', type: 'hidden', label: '', variable: 'outcome' },
  ],
  outcomes: [
    { value: 'approve', label: { vi: 'Phê duyệt', en: 'Approve' }, primary: true },
    { value: 'reject', label: { vi: 'Từ chối', en: 'Reject' }, ignoreValidation: true },
  ],
};

/** Fallback khi GET /api/pages/slaDefinitionsPage lỗi; data vẫn lấy từ
 *  /api/pages/slaDefinitionsPage/data theo contract. */
export const slaDefinitionsPage: PageSchema = {
  key: 'slaDefinitionsPage',
  name: { vi: 'Định nghĩa SLA', en: 'SLA definitions' },
  datasource: { type: 'slaDefinitions', url: '/api/pages/slaDefinitionsPage/data' },
  filterField: 'keyword',
  columns: [
    { name: 'key', label: 'Key', sortable: true },
    { name: 'name', label: { vi: 'Tên', en: 'Name' }, sortable: true },
    { name: 'slaType', label: { vi: 'Loại SLA', en: 'SLA type' }, sortable: true },
    { name: 'businessCalendarType', label: { vi: 'Lịch', en: 'Calendar' } },
    { name: 'version', label: { vi: 'Phiên bản', en: 'Version' }, sortable: true },
  ],
};
