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
  | 'userPicker' | 'subform'
  // Display-only: chỉ hiển thị, không bind variable, không vào payload submit.
  | 'heading' | 'label' | 'divider';

export const DISPLAY_COMPONENT_TYPES: readonly ComponentType[] = [
  'heading', 'label', 'divider',
];

export function isDisplayComponent(type: ComponentType): boolean {
  return DISPLAY_COMPONENT_TYPES.includes(type);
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
  /** subform: component con; repeat=true cho phép nhiều dòng. */
  components?: FormComponent[];
  repeat?: boolean;
  /** file: giới hạn dung lượng (byte) và accept. */
  maxSize?: number;
  accept?: string;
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

export interface PageSchema {
  key: string;
  name: LocalizedText;
  datasource: { url: string };
  columns: PageColumn[];
  filterField?: string;
}

export const loanForm: FormSchema = {
  key: 'loanApplication',
  name: { vi: 'Đơn vay', en: 'Loan application' },
  components: [
    {
      id: 'c1', type: 'text', label: { vi: 'Người vay', en: 'Applicant' },
      variable: 'applicant', required: true,
      placeholder: { vi: 'Họ và tên', en: 'Full name' },
    },
    {
      id: 'c2', type: 'number', label: { vi: 'Số tiền', en: 'Amount' },
      variable: 'amount', required: true,
    },
    {
      id: 'c3', type: 'select', label: { vi: 'Loại khoản vay', en: 'Loan type' },
      variable: 'loanType', required: true,
      datasource: { type: 'masterData', collectionKey: 'businessTypes' },
    },
    {
      id: 'c6', type: 'date', label: { vi: 'Ngày giải ngân', en: 'Disbursement date' },
      variable: 'disbursementDate',
    },
    {
      id: 'c7', type: 'radio', label: { vi: 'Kênh nộp', en: 'Channel' }, variable: 'channel',
      datasource: { type: 'static', options: [
        { label: { vi: 'Chi nhánh', en: 'Branch' }, value: 'branch' },
        { label: { vi: 'Trực tuyến', en: 'Online' }, value: 'online' },
      ] },
    },
    {
      id: 'c8', type: 'switch', label: { vi: 'Có nợ hiện hữu', en: 'Has existing debt' },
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
      id: 'c10', type: 'userPicker', label: { vi: 'Người phê duyệt', en: 'Approver' },
      variable: 'approver',
    },
    {
      id: 'c11', type: 'file', label: { vi: 'Tài liệu kèm theo', en: 'Supporting document' },
      variable: 'document', maxSize: 5_000_000,
    },
    {
      id: 'c12', type: 'subform', label: { vi: 'Người bảo lãnh', en: 'Guarantors' },
      variable: 'guarantors', repeat: true,
      components: [
        {
          id: 'c12a', type: 'text', label: { vi: 'Tên người bảo lãnh', en: 'Guarantor name' },
          variable: 'name', required: true,
        },
        {
          id: 'c12b', type: 'number',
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
  datasource: { url: '/api/pages/slaDefinitionsPage/data' },
  filterField: 'keyword',
  columns: [
    { name: 'key', label: 'Key', sortable: true },
    { name: 'name', label: { vi: 'Tên', en: 'Name' }, sortable: true },
    { name: 'slaType', label: { vi: 'Loại SLA', en: 'SLA type' }, sortable: true },
    { name: 'businessCalendarType', label: { vi: 'Lịch', en: 'Calendar' } },
    { name: 'version', label: { vi: 'Phiên bản', en: 'Version' }, sortable: true },
  ],
};
