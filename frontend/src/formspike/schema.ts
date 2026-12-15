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
  | 'userPicker' | 'subform';

export interface FormComponent {
  id: string;
  type: ComponentType;
  label: string;
  variable: string; // binding vào biến process/case
  required?: boolean;
  visibleWhen?: Condition;
  requiredWhen?: Condition;
  placeholder?: string;
  datasource?: { kind: 'static'; options: { label: string; value: string }[] }
    | { kind: 'masterData'; collectionKey: string };
  /** subform: component con; repeat=true cho phép nhiều dòng. */
  components?: FormComponent[];
  repeat?: boolean;
  /** file: giới hạn dung lượng (byte) và accept. */
  maxSize?: number;
  accept?: string;
}

export interface FormOutcome {
  value: string;
  label: string;
  primary?: boolean;
  /** true: bấm outcome này bỏ qua validation (vd Reject). */
  ignoreValidation?: boolean;
}

export interface FormSchema {
  key: string;
  name: string;
  components: FormComponent[];
  outcomes: FormOutcome[];
}

export interface PageColumn {
  name: string;
  label: string;
  sortable?: boolean;
}

export interface PageSchema {
  key: string;
  name: string;
  datasource: { url: string };
  columns: PageColumn[];
  filterField?: string;
}

export const loanForm: FormSchema = {
  key: 'loanApplication',
  name: 'Loan application',
  components: [
    { id: 'c1', type: 'text', label: 'Applicant', variable: 'applicant', required: true, placeholder: 'Full name' },
    { id: 'c2', type: 'number', label: 'Amount', variable: 'amount', required: true },
    {
      id: 'c3', type: 'select', label: 'Loan type', variable: 'loanType', required: true,
      datasource: { kind: 'masterData', collectionKey: 'businessTypes' },
    },
    { id: 'c6', type: 'date', label: 'Disbursement date', variable: 'disbursementDate' },
    {
      id: 'c7', type: 'radio', label: 'Channel', variable: 'channel',
      datasource: { kind: 'static', options: [
        { label: 'Branch', value: 'branch' }, { label: 'Online', value: 'online' },
      ] },
    },
    { id: 'c8', type: 'switch', label: 'Has existing debt', variable: 'hasDebt' },
    {
      id: 'c9', type: 'textarea', label: 'Debt details', variable: 'debtDetails',
      visibleWhen: { op: 'and', conditions: [
        { op: 'eq', variable: 'hasDebt', value: true },
        { op: 'notEmpty', variable: 'applicant' },
      ] },
      requiredWhen: { op: 'eq', variable: 'hasDebt', value: true },
    },
    { id: 'c10', type: 'userPicker', label: 'Approver', variable: 'approver' },
    { id: 'c11', type: 'file', label: 'Supporting document', variable: 'document', maxSize: 5_000_000 },
    {
      id: 'c12', type: 'subform', label: 'Guarantors', variable: 'guarantors', repeat: true,
      components: [
        { id: 'c12a', type: 'text', label: 'Guarantor name', variable: 'name', required: true },
        { id: 'c12b', type: 'number', label: 'Guaranteed amount', variable: 'guaranteedAmount' },
      ],
    },
    { id: 'c13', type: 'checkbox', label: 'Applicant confirms information is correct', variable: 'confirmed', required: true },
    {
      id: 'c4', type: 'textarea', label: 'Collateral description', variable: 'collateral',
      visibleWhen: { op: 'gt', variable: 'amount', value: 100000 },
      requiredWhen: { op: 'gt', variable: 'amount', value: 100000 },
      placeholder: 'Required for loans over 100,000',
    },
    { id: 'c5', type: 'hidden', label: '', variable: 'outcome' },
  ],
  outcomes: [
    { value: 'approve', label: 'Approve', primary: true },
    { value: 'reject', label: 'Reject', ignoreValidation: true },
  ],
};

export const slaDefinitionsPage: PageSchema = {
  key: 'slaDefinitions',
  name: 'SLA definitions',
  datasource: { url: '/api/sla/definitions' },
  filterField: 'keyword',
  columns: [
    { name: 'key', label: 'Key', sortable: true },
    { name: 'name', label: 'Name', sortable: true },
    { name: 'slaType', label: 'SLA type', sortable: true },
    { name: 'businessCalendarType', label: 'Calendar' },
    { name: 'version', label: 'Version', sortable: true },
  ],
};
