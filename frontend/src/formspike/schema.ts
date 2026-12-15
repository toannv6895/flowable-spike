// Schema form/page của mình (stencil-like) — nguồn sự thật.
// Adapter chuyển sang amis schema; đổi renderer sau này không đổi model này.

export type Condition = string; // biểu thức trên biến form, ví dụ "amount > 100000"

export interface FormComponent {
  id: string;
  type: 'text' | 'number' | 'select' | 'textarea' | 'hidden';
  label: string;
  variable: string; // binding vào biến process/case
  required?: boolean;
  visibleWhen?: Condition;
  requiredWhen?: Condition;
  placeholder?: string;
  datasource?: { kind: 'static'; options: { label: string; value: string }[] }
    | { kind: 'masterData'; collectionKey: string };
}

export interface FormOutcome {
  value: string;
  label: string;
  primary?: boolean;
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
    {
      id: 'c4', type: 'textarea', label: 'Collateral description', variable: 'collateral',
      visibleWhen: 'amount > 100000', requiredWhen: 'amount > 100000',
      placeholder: 'Required for loans over 100,000',
    },
    { id: 'c5', type: 'hidden', label: '', variable: 'outcome' },
  ],
  outcomes: [
    { value: 'approve', label: 'Approve', primary: true },
    { value: 'reject', label: 'Reject' },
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
