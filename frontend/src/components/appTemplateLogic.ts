import { ShellLayout } from './workspaceapp/api';
import {
  applyShellTemplatePreset, createNavNode, createShellItem,
  toggleAppbarItem, type ShellTemplatePreset,
} from './workspaceapp/shellLogic';

// R108: template seed đúng model R107 cho Trống/Hồ sơ vay/CRM/Ticket.
// Menu chính chỉ có Page; Form mở bằng action openForm (modal/drawer,
// truyền context filter), Report bằng action exportReport PDF/XLSX.
// Mỗi template có trường nghiệp vụ + preset vỏ mặc định hợp lý:
// vay = App+Work/Task (hồ sơ/việc), CRM = App only, Ticket = Work
// portal (việc hệ thống lên đầu), Trống = App only tối giản.

export type AppTemplateKind = 'blank' | 'loan' | 'crm' | 'ticket' | 'invoice';

export interface AppTemplateField {
  variable: string;
  vi: string;
  en: string;
  type: 'text' | 'number';
  required?: boolean;
}

export interface AppTemplateSpec {
  kind: AppTemplateKind;
  preset: ShellTemplatePreset;
  presentation: 'modal' | 'drawer';
  pageVi: string;
  pageEn: string;
  formVi: string;
  formEn: string;
  reportVi: string;
  reportEn: string;
  fields: AppTemplateField[];
}

const f = (
  variable: string, vi: string, en: string,
  type: 'text' | 'number' = 'text', required = false,
): AppTemplateField => ({ variable, vi, en, type, required });

export const APP_TEMPLATES: Record<AppTemplateKind, AppTemplateSpec> = {
  blank: {
    kind: 'blank', preset: 'appOnly', presentation: 'modal',
    pageVi: 'Trang chính', pageEn: 'Home page',
    formVi: 'Biểu mẫu', formEn: 'Form',
    reportVi: 'Báo cáo', reportEn: 'Report',
    fields: [
      f('recordId', 'Mã', 'Code', 'text', true),
      f('title', 'Tiêu đề', 'Title'),
      f('status', 'Trạng thái', 'Status'),
    ],
  },
  loan: {
    kind: 'loan', preset: 'appWork', presentation: 'modal',
    pageVi: 'Hồ sơ vay', pageEn: 'Loan dossiers',
    formVi: 'Đăng ký vay', formEn: 'Loan application',
    reportVi: 'Báo cáo hồ sơ vay', reportEn: 'Loan report',
    fields: [
      f('recordId', 'Mã hồ sơ', 'Dossier code', 'text', true),
      f('customerName', 'Tên khách hàng', 'Customer name', 'text', true),
      f('amount', 'Số tiền vay', 'Loan amount', 'number'),
      f('branch', 'Chi nhánh', 'Branch'),
      f('status', 'Trạng thái', 'Status'),
    ],
  },
  crm: {
    kind: 'crm', preset: 'appOnly', presentation: 'drawer',
    pageVi: 'Khách hàng', pageEn: 'Customers',
    formVi: 'Khách hàng mới', formEn: 'New customer',
    reportVi: 'Báo cáo khách hàng', reportEn: 'Customer report',
    fields: [
      f('recordId', 'Mã khách hàng', 'Customer code', 'text', true),
      f('customerName', 'Tên khách hàng', 'Customer name', 'text', true),
      f('phone', 'Điện thoại', 'Phone'),
      f('owner', 'Phụ trách', 'Owner'),
      f('status', 'Trạng thái', 'Status'),
    ],
  },
  invoice: {
    kind: 'invoice', preset: 'appOnly', presentation: 'drawer',
    pageVi: 'Hoá đơn bán hàng', pageEn: 'Sales invoice',
    formVi: 'Chi tiết hoá đơn', formEn: 'Invoice detail',
    reportVi: 'Hoá đơn bán hàng', reportEn: 'Sales invoice',
    fields: [
      f('customerCode', 'Mã khách hàng', 'Customer code', 'text', true),
      f('customerName', 'Tên khách hàng', 'Customer name', 'text', true),
      f('phone', 'Điện thoại', 'Phone'),
      f('address', 'Địa chỉ', 'Address'),
      f('totalAmount', 'Tổng tiền', 'Total', 'number'),
    ],
  },
  ticket: {
    kind: 'ticket', preset: 'workPortal', presentation: 'drawer',
    pageVi: 'Yêu cầu hỗ trợ', pageEn: 'Support tickets',
    formVi: 'Tạo yêu cầu', formEn: 'New ticket',
    reportVi: 'Báo cáo yêu cầu', reportEn: 'Ticket report',
    fields: [
      f('recordId', 'Mã yêu cầu', 'Ticket code', 'text', true),
      f('title', 'Tiêu đề', 'Title', 'text', true),
      f('priority', 'Ưu tiên', 'Priority'),
      f('assignee', 'Người xử lý', 'Assignee'),
      f('status', 'Trạng thái', 'Status'),
    ],
  },
};

export function templateKeys(appKey: string) {
  return {
    pageKey: `${appKey}Home`,
    formKey: `${appKey}Form`,
    reportKey: `${appKey}Report`,
    // R112: loại bản ghi của app — bảng Page gắn recordBinding vào
    // đây, Report lấy dataset từ đây, CRUD chạy trên API records thật.
    recordTypeKey: `${appKey}Record`,
    customerTypeKey: `${appKey}Customer`,
    customerFormKey: `${appKey}CustomerForm`,
    invoiceLineTypeKey: `${appKey}InvoiceLine`,
    productTypeKey: `${appKey}Product`,
  };
}

/** Definition loại bản ghi của template (tạo draft + publish khi
 *  tạo app; trường nghiệp vụ của template thành field thật). */
export function templateRecordTypeDefinition(
  spec: AppTemplateSpec, recordTypeKey: string, appName: string,
) {
  return {
    tenantId: null,
    typeKey: recordTypeKey,
    version: 0,
    status: 'DRAFT',
    dictionaryKey: null,
    fields: spec.fields.map((field, index) => ({
      name: field.variable,
      typeRef: field.type === 'number' ? 'decimal' : 'string',
      kind: 'SCALAR',
      required: Boolean(field.required),
      unique: index === 0,
      indexed: index === 0,
      searchable: field.type === 'text',
      aggregatable: field.type === 'number',
      defaultExpression: null,
      computedExpression: null,
      pattern: null,
      minValue: field.type === 'number' ? '0' : null,
      maxValue: null,
      requiredWhen: null,
      reference: null,
      child: null,
      labels: { vi: field.vi, en: field.en },
      order: index,
      projectable: true,
      sensitive: false,
      movement: null,
      rollup: null,
    })),
    allowedGroups: [],
    initialStatus: 'active',
    contentHash: null,
    labels: { vi: `${appName} — ${spec.pageVi}`,
      en: `${appName} — ${spec.pageEn}` },
    transitions: [],
    constraints: [],
    lockedStatuses: [],
  };
}

function params(spec: AppTemplateSpec): Record<string, string> {
  return Object.fromEntries(spec.fields.map(
    (field) => [field.variable, `{{${field.variable}}}`]));
}

/** Definition Form của template (deploy qua workApi). */
export function templateFormDefinition(
  spec: AppTemplateSpec, formKey: string, appName: string,
  reportKey?: string,
) {
  if (spec.kind === 'invoice') {
    // R116: Form = chi tiết hoá đơn mở từ list Page (Thêm mới/Sửa),
    // Lưu/Huỷ góc dưới phải (outcomes), toolbar in + khách mới.
    const appKey = formKey.replace(/Form$/, '');
    const keys = templateKeys(appKey);
    const invoiceParams = {
      customerCode: '{{customerCode}}',
      customerName: '{{customerName}}', phone: '{{phone}}',
      address: '{{address}}', totalAmount: '{{totalAmount}}',
    };
    return {
      key: formKey,
      name: { vi: `${appName} — ${spec.formVi}`,
        en: `${appName} — ${spec.formEn}` },
      expressionSemanticsVersion: 2,
      components: [
        // R120 (Robert): bỏ 2 tab — master-detail một màn hình:
        // Toolbar panel một hàng trên cùng, thông tin khách hàng
        // (master) phía trên, GridControl dòng hàng phía dưới,
        // Lưu/Huỷ outcomes góc dưới phải. Không nút Lưu trùng
        // toolbar với outcome Lưu.
        { id: 'invoiceFormToolbar', type: 'commandBar', span: 12,
          variable: 'invoiceFormToolbar',
          label: { vi: 'Thanh công cụ chi tiết hoá đơn',
            en: 'Invoice detail toolbar' },
          commandBar: {
            variant: 'toolbar', position: 'sticky-top', panel: true,
            maxVisible: 6,
            items: [
              { id: 'xafNewBtn', kind: 'action', icon: 'plus',
                priority: 100,
                label: { vi: 'Mới', en: 'New' },
                actions: [{ kind: 'openForm', formKey,
                  presentation: 'drawer', parameters: {} }] },
              { id: 'xafDeleteBtn', kind: 'action', icon: 'delete',
                priority: 90,
                label: { vi: 'Xoá', en: 'Delete' },
                actions: [{ kind: 'submit', outcomeValue: 'delete' }] },
              { id: 'xafSaveNewBtn', kind: 'action', icon: 'save',
                priority: 80,
                label: { vi: 'Lưu và tạo mới', en: 'Save and New' },
                actions: [{ kind: 'submit',
                  outcomeValue: 'saveAndNew' }] },
              { id: 'newCustomerBtn', kind: 'action', icon: 'plus',
                priority: 70,
                label: { vi: 'Khách hàng mới', en: 'New customer' },
                actions: [{ kind: 'openForm',
                  formKey: keys.customerFormKey,
                  presentation: 'drawer', parameters: {} }] },
              { id: 'exportInvoiceBtn', kind: 'action', icon: 'print',
                primary: true, priority: 60,
                label: { vi: 'Xuất báo cáo', en: 'Export report' },
                actions: [{ kind: 'exportReport', reportKey,
                  exportFormat: 'PDF', parameters: invoiceParams }] },
            ],
          } },
        { id: 'customerHeading', type: 'heading',
          variable: 'customerHeading', span: 12,
          label: { vi: 'Thông tin khách hàng', en: 'Customer' } },
        // R120 XAF master: ảnh khách hàng + ngày hoá đơn mặc định
        // hôm nay theo timezone user (property defaultToday).
        { id: 'customerImage', type: 'file', variable: 'customerImage',
          span: 2, accept: 'image/*',
          label: { vi: 'Ảnh khách hàng', en: 'Customer image' } },
        { id: 'invoiceDate', type: 'date', variable: 'invoiceDate',
          span: 2, required: true, defaultToday: true,
          label: { vi: 'Ngày hoá đơn', en: 'Invoice date' } },
        { id: 'customerCode', type: 'select', variable: 'customerCode',
          span: 3, required: true,
          label: { vi: 'Mã khách hàng', en: 'Customer code' },
          placeholder: { vi: 'Gõ mã/tên khách hàng', en: 'Type code/name' },
          lookup: { serverSearch: true, minChars: 0 },
          datasource: { type: 'record', typeKey: keys.customerTypeKey,
            labelField: 'customerCode', valueField: 'customerCode',
            searchFields: ['customerCode', 'customerName', 'phone'],
            displayColumns: [
              { field: 'customerCode', label: { vi: 'Mã', en: 'Code' }, width: 110 },
              { field: 'customerName', label: { vi: 'Tên khách hàng', en: 'Customer' }, width: 220 },
              { field: 'phone', label: { vi: 'Điện thoại', en: 'Phone' }, width: 130 },
              { field: 'address', label: { vi: 'Địa chỉ', en: 'Address' }, width: 260 },
            ],
            fill: { customerName: 'customerName', phone: 'phone',
              address: 'address' } } },
        { id: 'customerName', type: 'text', variable: 'customerName',
          span: 3, label: { vi: 'Tên khách hàng', en: 'Customer name' } },
        { id: 'phone', type: 'text', variable: 'phone', span: 3,
          label: { vi: 'Điện thoại', en: 'Phone' } },
        { id: 'address', type: 'text', variable: 'address', span: 6,
          label: { vi: 'Địa chỉ', en: 'Address' } },
        // R120 XAF: group thông tin thêm expand/collapse (accordion,
        // mặc định thu gọn) ngay dưới master.
        { id: 'customerExtra', type: 'accordion', span: 12,
          label: { vi: 'Thông tin thêm', en: 'More information' },
          sections: [
            { label: { vi: 'Thông tin thêm', en: 'More information' },
              components: [
                { id: 'customerEmail', type: 'text',
                  variable: 'customerEmail', span: 4,
                  label: { vi: 'Email', en: 'Email' } },
                { id: 'customerTaxCode', type: 'text',
                  variable: 'customerTaxCode', span: 4,
                  label: { vi: 'Mã số thuế', en: 'Tax code' } },
                { id: 'customerNote', type: 'text',
                  variable: 'customerNote', span: 4,
                  label: { vi: 'Ghi chú khách hàng',
                    en: 'Customer note' } },
              ] },
          ] },
        // R120 XAF detail: nhiều tab có icon, mỗi tab chứa
        // GridControl/control tuỳ ý (dòng hàng grid, thanh toán
        // form, ghi chú text, đính kèm file).
        { id: 'invoiceDetailTabs', type: 'tabs', span: 12,
          label: { vi: 'Chi tiết', en: 'Detail' },
          tabConfig: { type: 'line', size: 'middle' },
          tabs: [
            { key: 'lines', icon: 'grid',
              label: { vi: 'Dòng hàng', en: 'Invoice lines' },
              components: [
        { id: 'lines', type: 'subform', variable: 'lines', repeat: true,
          defaultValue: [{ quantity: 1 }],
          span: 12, label: { vi: 'Dòng hàng', en: 'Lines' },
          grid: { display: 'grid',
            keyboard: { enterNext: true, tabNext: true, autoAddRow: true },
            toolbar: { addRow: { enabled: true }, save: { enabled: false },
              cancel: { enabled: false } },
            rowActions: { delete: true, duplicate: true },
            columns: [
              { variable: 'productCode', width: 170,
                label: { vi: 'Mã sản phẩm', en: 'Product code' } },
              { variable: 'productName', width: 260,
                label: { vi: 'Tên sản phẩm', en: 'Product name' } },
              { variable: 'unit', width: 100,
                label: { vi: 'Đơn vị', en: 'Unit' } },
              { variable: 'quantity', width: 110, align: 'right',
                label: { vi: 'Số lượng', en: 'Quantity' } },
              { variable: 'price', width: 140, align: 'right',
                label: { vi: 'Đơn giá', en: 'Price' } },
              { variable: 'amount', width: 160, align: 'right', total: true,
                label: { vi: 'Thành tiền', en: 'Amount' } },
            ] },
          components: [
            { id: 'productCode', type: 'select', variable: 'productCode',
              required: true,
              label: { vi: 'Mã sản phẩm', en: 'Product code' },
              placeholder: { vi: 'Gõ mã/tên sản phẩm', en: 'Type code/name' },
              lookup: { serverSearch: true, minChars: 0 },
              datasource: { type: 'record', typeKey: keys.productTypeKey,
                labelField: 'productCode', valueField: 'productCode',
                searchFields: ['productCode', 'productName'],
                displayColumns: [
                  { field: 'productCode', label: { vi: 'Mã', en: 'Code' }, width: 110 },
                  { field: 'productName', label: { vi: 'Tên sản phẩm', en: 'Product' }, width: 260 },
                  { field: 'unit', label: { vi: 'Đơn vị', en: 'Unit' }, width: 90 },
                  { field: 'price', label: { vi: 'Đơn giá', en: 'Price' }, width: 130, align: 'right' },
                ],
                fill: { productName: 'productName', unit: 'unit',
                  price: 'price' } } },
            { id: 'productName', type: 'text', variable: 'productName',
              label: { vi: 'Tên sản phẩm', en: 'Product name' } },
            { id: 'unit', type: 'text', variable: 'unit',
              label: { vi: 'Đơn vị', en: 'Unit' } },
            { id: 'quantity', type: 'number', variable: 'quantity',
              min: 0, defaultValue: 1,
              label: { vi: 'Số lượng', en: 'Quantity' } },
            { id: 'price', type: 'number', variable: 'price', min: 0,
              label: { vi: 'Đơn giá', en: 'Price' } },
            { id: 'amount', type: 'number', variable: 'amount',
              readonly: true, computed: 'price * quantity',
              label: { vi: 'Thành tiền', en: 'Amount' } },
          ] },
        { id: 'totalAmount', type: 'number', variable: 'totalAmount',
          span: 3, offset: 9, readonly: true,
          computed: 'sum(lines.amount)',
          label: { vi: 'Tổng tiền', en: 'Total' } },
              ] },
            { key: 'payment', icon: 'card',
              label: { vi: 'Thanh toán', en: 'Payment' },
              components: [
                { id: 'paymentMethod', type: 'select',
                  variable: 'paymentMethod', span: 4,
                  label: { vi: 'Phương thức', en: 'Method' },
                  datasource: { type: 'static', options: [
                    { value: 'cash',
                      label: { vi: 'Tiền mặt', en: 'Cash' } },
                    { value: 'transfer',
                      label: { vi: 'Chuyển khoản', en: 'Transfer' } },
                    { value: 'card',
                      label: { vi: 'Thẻ', en: 'Card' } },
                  ] } },
                { id: 'paidAmount', type: 'number',
                  variable: 'paidAmount', span: 4, min: 0,
                  label: { vi: 'Đã thanh toán', en: 'Paid' } },
                { id: 'dueDate', type: 'date', variable: 'dueDate',
                  span: 4,
                  label: { vi: 'Hạn thanh toán', en: 'Due date' } },
              ] },
            { key: 'note', icon: 'note',
              label: { vi: 'Ghi chú', en: 'Note' },
              components: [
                { id: 'invoiceNote', type: 'textarea',
                  variable: 'invoiceNote', span: 12,
                  label: { vi: 'Ghi chú hoá đơn',
                    en: 'Invoice note' } },
              ] },
            { key: 'attachments', icon: 'paperclip',
              label: { vi: 'Đính kèm', en: 'Attachments' },
              components: [
                { id: 'invoiceAttachments', type: 'file',
                  variable: 'invoiceAttachments', span: 12,
                  label: { vi: 'Tệp đính kèm', en: 'Attachments' } },
              ] },
          ] },
      ],
      outcomes: [
        { value: 'cancel', label: { vi: 'Huỷ', en: 'Cancel' },
          ignoreValidation: true, ignorePayload: true },
        { value: 'delete', label: { vi: 'Xoá', en: 'Delete' },
          ignoreValidation: true, visibleWhen: 'false' },
        { value: 'saveAndNew',
          label: { vi: 'Lưu và tạo mới', en: 'Save and New' },
          visibleWhen: 'false' },
        { value: 'submit', label: { vi: 'Lưu', en: 'Save' },
          primary: true },
      ],
    };
  }
  return {
    key: formKey,
    name: { vi: `${appName} — ${spec.formVi}`,
      en: `${appName} — ${spec.formEn}` },
    expressionSemanticsVersion: 2,
    components: [
      { id: 'heading', type: 'heading', variable: 'heading',
        label: { vi: spec.formVi, en: spec.formEn } },
      ...spec.fields.map((field) => ({
        id: field.variable, type: field.type, variable: field.variable,
        label: { vi: field.vi, en: field.en },
        ...(field.required ? { required: true } : {}),
      })),
      // R112 (Robert): Report gắn cả Form — in bản ghi của form này
      // (context recordId) bằng cùng report definition mà Page dùng
      // để export danh sách theo filter. Bấm sau khi gửi/xem chi
      // tiết; context khác nhau, definition một.
      ...(reportKey ? [{
        id: 'printReportBtn', type: 'button',
        label: { vi: 'In báo cáo bản ghi', en: 'Print record report' },
        actions: [{ kind: 'exportReport', reportKey,
          exportFormat: 'PDF',
          parameters: { recordId: '{{recordId}}' } }],
      }] : []),
    ],
    outcomes: [{ value: 'submit',
      label: { vi: 'Gửi', en: 'Submit' }, primary: true }],
  };
}

/** Form khách hàng mới mở từ toolbar chi tiết hoá đơn. */
export function templateCustomerFormDefinition(
  customerFormKey: string, appName: string,
) {
  const fields = [
    f('customerCode', 'Mã khách hàng', 'Customer code', 'text', true),
    f('customerName', 'Tên khách hàng', 'Customer name', 'text', true),
    f('phone', 'Điện thoại', 'Phone'),
    f('address', 'Địa chỉ', 'Address'),
  ];
  return {
    key: customerFormKey,
    name: { vi: `${appName} — Khách hàng mới`,
      en: `${appName} — New customer` },
    expressionSemanticsVersion: 2,
    components: [
      { id: 'heading', type: 'heading', variable: 'heading',
        label: { vi: 'Khách hàng mới', en: 'New customer' } },
      ...fields.map((field) => ({
        id: field.variable, type: field.type, variable: field.variable,
        label: { vi: field.vi, en: field.en },
        ...(field.required ? { required: true } : {}),
      })),
    ],
    outcomes: [
      { value: 'cancel', label: { vi: 'Huỷ', en: 'Cancel' },
        ignoreValidation: true, ignorePayload: true },
      { value: 'submit', label: { vi: 'Lưu khách hàng', en: 'Save customer' },
        primary: true },
    ],
  };
}

/** Definition Page: filter + action mở Form + action xuất Report. */
export function templatePageDefinition(
  spec: AppTemplateSpec, pageKey: string, formKey: string,
  reportKey: string, appName: string, recordTypeKey?: string,
) {
  const parameters = params(spec);
  if (spec.kind === 'invoice') {
    // R116: Page đầu là list hoá đơn đã tạo; Thêm mới/Sửa mở Form
    // chi tiết (drawer), Xuất báo cáo theo dòng/filter đang chọn.
    const invoiceParams = {
      customerCode: '{{customerCode}}',
      customerName: '{{customerName}}', phone: '{{phone}}',
      address: '{{address}}', totalAmount: '{{totalAmount}}',
    };
    return {
      key: pageKey,
      name: { vi: `${appName} — ${spec.pageVi}`,
        en: `${appName} — ${spec.pageEn}` },
      expressionSemanticsVersion: 2, modelType: 'page', outcomes: [],
      components: [
        { id: 'heading', type: 'heading', variable: 'heading', span: 12,
          label: { vi: 'Hoá đơn bán hàng', en: 'Sales invoices' } },
        // R119: Toolbar root thật (commandBar) thay heading+3 nút
        // hardcode: panel bao bọc một hàng, nút trái, search phải;
        // searchVariable nối vào grid master, không search trùng.
        { id: 'invoiceToolbar', type: 'commandBar', span: 12,
          variable: 'invoiceToolbar',
          label: { vi: 'Thanh công cụ hoá đơn', en: 'Invoice toolbar' },
          commandBar: {
            // R120: pin row — Toolbar dính trên cùng khi cuộn;
            // Reload nằm ở đây, không ở header GridControl.
            variant: 'toolbar', position: 'sticky-top', panel: true,
            maxVisible: 6, searchVariable: 'invoiceSearch',
            items: [
              { id: 'newInvoice', kind: 'action', icon: 'plus',
                primary: true, priority: 100,
                label: { vi: 'Thêm mới', en: 'New invoice' },
                actions: [{ kind: 'openForm', formKey,
                  presentation: 'drawer', parameters: {} }] },
              { id: 'editInvoice', kind: 'action', icon: 'edit',
                priority: 90,
                label: { vi: 'Sửa', en: 'Edit' },
                actions: [{ kind: 'openForm', formKey,
                  presentation: 'drawer',
                  parameters: { recordId: '{{selectedRecordId}}',
                    customerCode: '{{customerCode}}',
                    customerName: '{{customerName}}',
                    phone: '{{phone}}', address: '{{address}}',
                    totalAmount: '{{totalAmount}}' } }] },
              { id: 'exportInvoice', kind: 'action', icon: 'print',
                priority: 80,
                label: { vi: 'Xuất báo cáo', en: 'Export report' },
                actions: [{ kind: 'exportReport', reportKey,
                  exportFormat: 'PDF', parameters: invoiceParams }] },
              { id: 'reloadInvoices', kind: 'action', icon: 'refresh',
                priority: 75,
                label: { vi: 'Tải lại', en: 'Reload' },
                actions: [{ kind: 'reload',
                  targetComponentId: 'invoicesTable' }] },
              { id: 'invoiceSearch', kind: 'search', icon: 'search',
                priority: 70,
                label: { vi: 'Tìm hoá đơn', en: 'Search invoices' } },
            ],
          } },
        ...(recordTypeKey ? [{
          id: 'invoicesTable', type: 'datatable', span: 12,
          label: { vi: 'Danh sách hoá đơn', en: 'Invoices' },
          recordBinding: {
            view: 'list', typeKey: recordTypeKey,
            columns: spec.fields.map((field) => ({
              name: field.variable,
              label: { vi: field.vi, en: field.en },
              sortable: true, filterable: true,
              ...(field.type === 'number'
                ? { cellType: 'currency' } : {}),
            })),
            searchFields: ['customerCode', 'customerName', 'phone'],
            selectionVariable: 'selectedRecordId',
            selectable: 'single', pageSize: 5, showTotal: true, chrome: 'embedded', searchVariable: 'invoiceSearch',
          },
        }] : []),
        // R116 DevExpress master-detail: lưới dưới = dòng hoá đơn
        // của hoá đơn đang chọn ở lưới trên (filter theo selection).
        { id: 'detailHeading', type: 'heading', variable: 'detailHeading',
          span: 12,
          label: { vi: 'Chi tiết dòng hoá đơn', en: 'Invoice lines' } },
        ...(recordTypeKey ? [{
          id: 'invoiceLinesTable', type: 'datatable', span: 12,
          label: { vi: 'Dòng hoá đơn', en: 'Lines' },
          recordBinding: {
            view: 'list',
            typeKey: recordTypeKey.replace(/Record$/, 'InvoiceLine'),
            filter: { field: 'invoiceId',
              valueVariable: 'selectedRecordId' },
            columns: [
              { name: 'productCode', label: { vi: 'Mã sản phẩm', en: 'Product code' }, sortable: true, filterable: true },
              { name: 'productName', label: { vi: 'Tên sản phẩm', en: 'Product' }, sortable: true, filterable: true },
              { name: 'unit', label: { vi: 'Đơn vị', en: 'Unit' }, sortable: true, filterable: true },
              { name: 'quantity', label: { vi: 'Số lượng', en: 'Quantity' }, sortable: true, filterable: true },
              { name: 'price', label: { vi: 'Đơn giá', en: 'Price' }, cellType: 'currency', sortable: true, filterable: true },
              { name: 'amount', label: { vi: 'Thành tiền', en: 'Amount' }, cellType: 'currency', sortable: true, filterable: true },
            ],
            searchFields: ['productCode', 'productName'],
            selectable: 'none', pageSize: 5, showTotal: true, chrome: 'embedded', hideRowActions: true, hideSearch: true,
          },
        }] : []),
      ],
    };
  }
  return {
    key: pageKey,
    name: { vi: `${appName} — ${spec.pageVi}`,
      en: `${appName} — ${spec.pageEn}` },
    expressionSemanticsVersion: 2,
    modelType: 'page',
    outcomes: [],
    components: [
      { id: 'heading', type: 'heading', variable: 'heading',
        label: { vi: spec.pageVi, en: spec.pageEn } },
      ...spec.fields.map((field) => ({
        id: field.variable, type: field.type, variable: field.variable,
        label: { vi: field.vi, en: field.en }, span: 4,
      })),
      // R112: bảng dữ liệu thật của app (recordBinding list) — tạo/
      // sửa/xoá trên dòng, tìm kiếm, chọn dòng ghi recordId ra biến
      // để nút Form/Report nhận context dòng đang chọn.
      ...(recordTypeKey ? [{
        id: 'recordsTable', type: 'datatable',
        label: { vi: spec.pageVi, en: spec.pageEn },
        recordBinding: {
          view: 'list', typeKey: recordTypeKey,
          columns: spec.fields.map((field) => ({
            name: field.variable,
            label: { vi: field.vi, en: field.en },
            sortable: true, filterable: true,
            ...(field.type === 'number'
              ? { cellType: 'currency' } : {}),
          })),
          searchFields: spec.fields
            .filter((field) => field.type === 'text')
            .map((field) => field.variable),
          selectionVariable: 'selectedRecordId',
          selectable: 'single', pageSize: 10, showTotal: true,
        },
      }] : []),
      { id: 'openFormBtn', type: 'button',
        label: { vi: spec.formVi, en: spec.formEn },
        actions: [{ kind: 'openForm', formKey,
          presentation: spec.presentation, parameters }] },
      { id: 'exportPdfBtn', type: 'button',
        label: { vi: 'Xuất báo cáo PDF', en: 'Export PDF report' },
        actions: [{ kind: 'exportReport', reportKey,
          exportFormat: 'PDF', parameters }] },
      { id: 'exportXlsxBtn', type: 'button',
        label: { vi: 'Xuất Excel', en: 'Export Excel' },
        actions: [{ kind: 'exportReport', reportKey,
          exportFormat: 'XLSX', parameters }] },
    ],
  };
}

/** Definition Report: bảng theo trường template, header lặp, footer. */
export function templateReportDefinition(
  spec: AppTemplateSpec, reportKey: string, appName: string,
  recordTypeKey = 'loanApplicationRecord',
) {
  const mm = (value: number) => ({ value, unit: 'mm' });
  const columns = spec.fields.slice(0, 4);
  const width = Math.floor(180 / columns.length);
  return {
    schemaVersion: 1, layout: { version: 2, mode: 'FLOW' },
    key: reportKey, name: `${appName} — ${spec.reportVi}`,
    locale: 'vi-VN',
    page: { size: 'A4', orientation: 'PORTRAIT',
      margins: { top: mm(12), right: mm(12),
        bottom: mm(12), left: mm(12) } },
    parameters: [],
    dataset: { sourceType: 'RECORD_TYPE',
      sourceKey: recordTypeKey, maxRows: 10000, sort: [],
      fields: columns.map((field) => ({
        key: field.variable, label: field.vi,
        type: field.type === 'number' ? 'NUMBER' : 'STRING',
        sortable: true,
      })) },
    groups: spec.kind === 'invoice' ? [{
      key: 'byCustomer', field: 'customerName',
      label: 'Khách hàng', displayMode: 'MASTER_DETAIL',
    }] : [], variables: [],
    bands: [
      { key: 'title', type: 'TITLE', height: mm(14), elements: [
        { key: 'titleText', type: 'TEXT',
          text: `${appName} — ${spec.reportVi}`,
          x: mm(0), y: mm(0), width: mm(170), height: mm(10) }] },
      { key: 'detail', type: 'DETAIL', height: mm(40), elements: [
        { key: 'tbl', type: 'TABLE', x: mm(0), y: mm(0),
          width: mm(186), height: mm(38),
          table: { repeatHeader: true,
            style: { borderPreset: 'HORIZONTAL', zebra: true,
              oddRowColor: '#ffffff', evenRowColor: '#f6f9fb',
              headerBackgroundColor: '#ffffff',
              headerColor: '#0f172a', headerBold: true,
              footerBackgroundColor: '#f6f9fb', footerBold: true },
            columns: columns.map((field) => ({
              key: field.variable, label: field.vi, width: mm(width),
              field: field.variable,
              ...(field.type === 'number'
                ? { format: '#,##0', align: 'RIGHT' } : {}),
            })) } }] },
      { key: 'pageFooter', type: 'PAGE_FOOTER', height: mm(8),
        elements: [
          { key: 'footText', type: 'TEXT', text: 'Trang',
            x: mm(0), y: mm(1), width: mm(60), height: mm(6) },
          { key: 'pageNo', type: 'PAGE_NUMBER',
            x: mm(150), y: mm(1), width: mm(25), height: mm(6) }] },
    ],
  };
}

/** Shell seed: appbar đầy đủ + menu chỉ Page + preset hệ thống riêng. */
export function templateShell(
  spec: AppTemplateSpec, appName: string, pageKey: string,
): ShellLayout {
  let shell: ShellLayout = {
    version: 1, navigationMode: 'menu',
    header: [createShellItem('spacer')],
    navigation: [{
      ...createNavNode('item', 'page',
        { key: pageKey, refKey: pageKey, name: spec.pageVi,
          type: 'page' }),
      label: { vi: spec.pageVi, en: spec.pageEn },
      path: 'home',
    }],
  };
  shell = toggleAppbarItem(shell, 'logo', true);
  shell = toggleAppbarItem(shell, 'title', true, appName);
  shell = toggleAppbarItem(shell, 'search', true);
  shell = toggleAppbarItem(shell, 'notification', true);
  shell = toggleAppbarItem(shell, 'user', true);
  return applyShellTemplatePreset(shell, spec.preset);
}

/** R115 hoá đơn: master khách hàng + danh mục sản phẩm + hoá đơn. */
export function templateRecordTypeDefinitions(
  spec: AppTemplateSpec, appKey: string, appName: string,
) {
  const keys = templateKeys(appKey);
  if (spec.kind !== 'invoice') {
    return [templateRecordTypeDefinition(spec, keys.recordTypeKey, appName)];
  }
  const mk = (typeKey: string, vi: string, en: string,
    fields: AppTemplateField[]) => templateRecordTypeDefinition(
    { ...spec, fields, pageVi: vi, pageEn: en }, typeKey, appName);
  return [
    mk(keys.customerTypeKey, 'Khách hàng', 'Customers', [
      f('customerCode', 'Mã khách hàng', 'Customer code', 'text', true),
      f('customerName', 'Tên khách hàng', 'Customer name', 'text', true),
      f('phone', 'Điện thoại', 'Phone'),
      f('address', 'Địa chỉ', 'Address'),
    ]),
    mk(keys.productTypeKey, 'Sản phẩm', 'Products', [
      f('productCode', 'Mã sản phẩm', 'Product code', 'text', true),
      f('productName', 'Tên sản phẩm', 'Product name', 'text', true),
      f('unit', 'Đơn vị', 'Unit'),
      f('price', 'Đơn giá', 'Price', 'number'),
    ]),
    templateRecordTypeDefinition(spec, keys.recordTypeKey, appName),
    mk(keys.invoiceLineTypeKey, 'Dòng hoá đơn', 'Invoice lines', [
      f('invoiceId', 'Hoá đơn', 'Invoice', 'text', true),
      f('productCode', 'Mã sản phẩm', 'Product code', 'text', true),
      f('productName', 'Tên sản phẩm', 'Product name'),
      f('unit', 'Đơn vị', 'Unit'),
      f('quantity', 'Số lượng', 'Quantity', 'number'),
      f('price', 'Đơn giá', 'Price', 'number'),
      f('amount', 'Thành tiền', 'Amount', 'number'),
    ]),
  ];
}
