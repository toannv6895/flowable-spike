import { t as tr } from '../i18n';
import {
  ComponentType,
  CustomExposedProp,
  Condition,
  ConditionNode,
  FormAction,
  FormComponent,
  FormOutcome,
  FormTab,
  FormSchema,
  isContainerComponent,
  isDisplayComponent, isPageOnlyComponent,
  Locale,
  LocalizedText,
  resolveLabel,
} from './schema';

// Logic cây component thuần cho builder kéo-thả: không React, không fetch,
// mọi thao tác trả mảng/object mới (không mutate input) để unit test được
// và preview antd cập nhật theo state. Builder chỉ sửa schema của mình;
// editor ngoài không dùng vì nó sửa antd schema (nguồn sự thật là schema này).

export interface PaletteItem {
  type: ComponentType;
  label: { vi: string; en: string };
  /** Chỉ hiện ở palette Page (hợp nhất Page/Form). */
  pageOnly?: boolean;
  /** Tiền tố variable mặc định khi tạo mới (display component không có). */
  variableBase?: string;
}

export const PALETTE: PaletteItem[] = [
  { type: 'text', label: { vi: 'Văn bản', en: 'Text' }, variableBase: 'text' },
  { type: 'textarea', label: { vi: 'Văn bản dài', en: 'Textarea' }, variableBase: 'textarea' },
  { type: 'number', label: { vi: 'Số', en: 'Number' }, variableBase: 'number' },
  { type: 'date', label: { vi: 'Ngày', en: 'Date' }, variableBase: 'date' },
  { type: 'select', label: { vi: 'Danh sách chọn', en: 'Select' }, variableBase: 'select' },
  { type: 'radio', label: { vi: 'Radio', en: 'Radio' }, variableBase: 'radio' },
  { type: 'checkbox', label: { vi: 'Hộp kiểm', en: 'Checkbox' }, variableBase: 'checkbox' },
  { type: 'switch', label: { vi: 'Công tắc', en: 'Switch' }, variableBase: 'switch' },
  { type: 'file', label: { vi: 'Tệp đính kèm', en: 'File' }, variableBase: 'file' },
  { type: 'userPicker', label: { vi: 'Chọn người/nhóm', en: 'User picker' }, variableBase: 'user' },
  { type: 'subform', label: { vi: 'Biểu mẫu phụ / lặp', en: 'Subform / repeat' }, variableBase: 'items' },
  { type: 'richText', label: { vi: 'Văn bản giàu', en: 'Rich text' }, variableBase: 'richText' },
  { type: 'queryBuilder', label: { vi: 'Điều kiện lọc', en: 'Query builder' }, variableBase: 'filter' },
  { type: 'signature', label: { vi: 'Chữ ký', en: 'Signature' }, variableBase: 'signature' },
  { type: 'slider', label: { vi: 'Thanh trượt', en: 'Slider' }, variableBase: 'slider' },
  { type: 'password', label: { vi: 'Mật khẩu', en: 'Password' }, variableBase: 'password' },
  { type: 'checkboxGroup', label: { vi: 'Nhóm ô chọn', en: 'Checkbox group' }, variableBase: 'choices' },
  { type: 'multiSelect', label: { vi: 'Chọn nhiều', en: 'Multi-select' }, variableBase: 'selection' },
  { type: 'groupOfPeople', label: { vi: 'Nhóm người', en: 'Group of people' }, variableBase: 'groups' },
  { type: 'panel', label: { vi: 'Khung nhóm', en: 'Panel' } },
  { type: 'tabs', label: { vi: 'Thẻ', en: 'Tabs' } },
  { type: 'wizard', label: { vi: 'Các bước', en: 'Wizard' } },
  { type: 'accordion', label: { vi: 'Gập/mở', en: 'Accordion' } },
  { type: 'modal', label: { vi: 'Hộp thoại', en: 'Modal' } },
  { type: 'alert', label: { vi: 'Cảnh báo', en: 'Alert' } },
  { type: 'actionButton', label: { vi: 'Nút hành động', en: 'Action button' } },
  { type: 'chart', label: { vi: 'Biểu đồ', en: 'Chart' } },
  { type: 'validationPanel', label: { vi: 'Panel lỗi kiểm tra', en: 'Validation panel' } },
  { type: 'taskList', label: { vi: 'Danh sách việc', en: 'Task list' } },
  { type: 'processList', label: { vi: 'Danh sách quy trình', en: 'Process list' } },
  { type: 'caseList', label: { vi: 'Danh sách hồ sơ', en: 'Case list' } },
  { type: 'queryTable', label: { vi: 'Bảng truy vấn', en: 'Query table' } },
  { type: 'masterDetail', label: { vi: 'Danh sách – chi tiết', en: 'Master-detail' } },
  { type: 'gridData', label: { vi: 'Bảng dữ liệu máy chủ', en: 'Server data grid' }, variableBase: 'selectedId' },
  { type: 'propertyGrid', label: { vi: 'Lưới thuộc tính', en: 'Property grid' }, variableBase: 'properties' },
  { type: 'splitter', label: { vi: 'Chia hai khung', en: 'Splitter' } },
  { type: 'documentGallery', label: { vi: 'Thư viện tài liệu', en: 'Document gallery' } },
  { type: 'pdfViewer', label: { vi: 'Xem PDF', en: 'PDF viewer' } },
  { type: 'textDisplay', label: { vi: 'Hiển thị chữ', en: 'Text display' } },
  { type: 'textList', label: { vi: 'Danh sách chữ', en: 'Text list' } },
  { type: 'blankSpace', label: { vi: 'Khoảng trống', en: 'Blank space' } },
  { type: 'iframe', label: { vi: 'Nhúng trang', en: 'Iframe' } },
  { type: 'image', label: { vi: 'Ảnh', en: 'Image' } },
  { type: 'badge', label: { vi: 'Nhãn trạng thái', en: 'Badge' } },
  { type: 'progress', label: { vi: 'Tiến độ', en: 'Progress' } },
  { type: 'heading', label: { vi: 'Tiêu đề', en: 'Heading' } },
  { type: 'label', label: { vi: 'Nhãn / đoạn chữ', en: 'Label' } },
  { type: 'divider', label: { vi: 'Đường kẻ', en: 'Divider' } },
  { type: 'person', label: { vi: 'Người', en: 'Person' }, variableBase: 'person' },
  { type: 'dataObjectSelect', label: { vi: 'Chọn đối tượng dữ liệu', en: 'Data object select' }, variableBase: 'dataObject' },
  { type: 'serviceModelSelect', label: { vi: 'Chọn dịch vụ', en: 'Service model select' }, variableBase: 'serviceModel' },
  { type: 'button', label: { vi: 'Nút', en: 'Button' } },
  { type: 'link', label: { vi: 'Liên kết', en: 'Link' } },
  { type: 'list', label: { vi: 'Danh sách', en: 'List' } },
  { type: 'createInstanceButton', label: { vi: 'Nút tạo hồ sơ', en: 'Create instance button' } },
  { type: 'userEventListenerButton', label: { vi: 'Nút sự kiện', en: 'User event listener button' } },
  { type: 'expressionButton', label: { vi: 'Nút biểu thức', en: 'Expression button' } },
  { type: 'serviceButton', label: { vi: 'Nút gọi dịch vụ', en: 'Service button' } },
  { type: 'dataObjectTable', label: { vi: 'Bảng đối tượng dữ liệu', en: 'Data object table' } },
  { type: 'serviceModelTable', label: { vi: 'Bảng dịch vụ', en: 'Service model table' } },
  { type: 'attachmentList', label: { vi: 'Danh sách đính kèm', en: 'Attachment list' } },
  { type: 'imageGallery', label: { vi: 'Thư viện ảnh', en: 'Image gallery' } },
  { type: 'datatable', label: { vi: 'Bảng dữ liệu', en: 'Data table' }, pageOnly: true },
  { type: 'kpi', label: { vi: 'KPI', en: 'KPI' }, pageOnly: true },
  { type: 'scopeDetail', label: { vi: 'Chi tiết hồ sơ', en: 'Scope detail' }, pageOnly: true },
  { type: 'work-action', label: { vi: 'Thao tác Work', en: 'Work action' } },
  { type: 'record', label: { vi: 'Bản ghi', en: 'Record' } },
  { type: 'lookup', label: { vi: 'Tra cứu', en: 'Lookup' }, variableBase: 'lookup' },
  { type: 'tagbox', label: { vi: 'Thẻ chọn', en: 'Tag box' }, variableBase: 'tags' },
  { type: 'treeSelect', label: { vi: 'Chọn cây', en: 'Tree select' }, variableBase: 'treeNode' },
  { type: 'masked', label: { vi: 'Nhập theo mẫu', en: 'Masked input' }, variableBase: 'masked' },
  { type: 'currency', label: { vi: 'Tiền tệ', en: 'Currency' }, variableBase: 'amount' },
  { type: 'dateRange', label: { vi: 'Khoảng ngày', en: 'Date range' }, variableBase: 'dateRange' },
  { type: 'kanban', label: { vi: 'Bảng giai đoạn', en: 'Kanban board' } },
  { type: 'calendar', label: { vi: 'Lịch', en: 'Calendar' } },
  { type: 'savedView', label: { vi: 'Góc nhìn đã lưu', en: 'Saved view' }, variableBase: 'filter' },
  { type: 'activityTimeline', label: { vi: 'Dòng hoạt động', en: 'Activity timeline' } },
  { type: 'approvalChecklist', label: { vi: 'Phê duyệt kiểm tra', en: 'Approval checklist' }, variableBase: 'approval' },
  { type: 'importWizard', label: { vi: 'Nhập dữ liệu', en: 'Import wizard' }, variableBase: 'importResult' },
  { type: 'auditDiff', label: { vi: 'Đối chiếu thay đổi', en: 'Audit diff' } },
  { type: 'notificationCenter', label: { vi: 'Thông báo', en: 'Notification center' } },
  { type: 'cardList', label: { vi: 'Danh sách thẻ', en: 'Card list' }, variableBase: 'selectedCard' },
  { type: 'smartInput', label: { vi: 'Nhập thông minh', en: 'Smart input' }, variableBase: 'smartInput' },
  { type: 'barcode', label: { vi: 'Mã QR / mã vạch', en: 'QR / barcode' }, variableBase: 'barcode' },
  { type: 'mapPicker', label: { vi: 'Chọn vị trí', en: 'Map picker' }, variableBase: 'location' },
  { type: 'unitDuration', label: { vi: 'Đơn vị / thời lượng', en: 'Unit / duration' }, variableBase: 'unitDuration' },
  { type: 'codeEditor', label: { vi: 'Soạn công thức / mã', en: 'Code editor' }, variableBase: 'code' },
  { type: 'miniChart', label: { vi: 'Biểu đồ nhỏ', en: 'Mini chart' } },
  { type: 'orgChart', label: { vi: 'Sơ đồ tổ chức', en: 'Org chart' } },
  { type: 'chatThread', label: { vi: 'Trao đổi', en: 'Chat thread' }, variableBase: 'messages' },
  { type: 'a11yToolbar', label: { vi: 'Thanh trợ năng', en: 'Accessibility toolbar' } },
  { type: 'navigationBar', label: { vi: 'Điều hướng / lọc', en: 'Navigation / filters' }, variableBase: 'navigation' },
  { type: 'recordSummary', label: { vi: 'Tóm tắt bản ghi', en: 'Record summary' } },
  { type: 'mediaViewer', label: { vi: 'Xem phương tiện', en: 'Media viewer' }, variableBase: 'annotations' },
  { type: 'operationsPanel', label: { vi: 'Vận hành / duyệt', en: 'Operations / approval' }, variableBase: 'selectedOperations' },
  { type: 'ledgerHistory', label: { vi: 'Lịch sử sổ cái', en: 'Ledger history' } },
  { type: 'commandBar', label: { vi: 'Thanh công cụ', en: 'Toolbar' } },
  { type: 'sidePanel', label: { vi: 'Panel bên', en: 'Side panel' } },
  { type: 'allocationPanel', label: { vi: 'Phân bổ / giữ chỗ', en: 'Allocation / reservation' } },
  { type: 'rating', label: { vi: 'Đánh giá sao', en: 'Rating' }, variableBase: 'rating' },
  { type: 'dynamicPanel', label: { vi: 'Nhóm lặp lại', en: 'Dynamic panel' }, variableBase: 'items' },
  { type: 'calculated', label: { vi: 'Tính toán', en: 'Calculated' }, variableBase: 'calculated' },
  { type: 'matrix', label: { vi: 'Ma trận nhập liệu', en: 'Matrix input' }, variableBase: 'matrix' },
];

/** Palette theo model type: Form 88, Page 90 (kanban/calendar/queryBuilder + P1 cả hai). Page trừ
 *  pageOnly datatable/kpi/scopeDetail. work-action có ở cả hai:
 *  component [observed], đặt ở cả hai palette là [own-decision]
 *  (chốt nhãn 2026-12-21, finding form-page-qa-ui-4; số 58/60 cũ là
 *  trước khi work-action vào palette; +1 record field-first A2;
 *  +3 lát B P0 gridData/propertyGrid/splitter; +6 P1 cụm A, +6 cụm B, +4 cụm C). */
export function paletteFor(modelType: 'form' | 'page' = 'form'): PaletteItem[] {
  return PALETTE.filter((item) => modelType === 'page'
    ? item.type !== 'userEventListenerButton'
    : !item.pageOnly && !isPageOnlyComponent(item.type));
}


/** Nhóm palette theo mục đích để editor thân thiện (88/90 type không còn một danh sách dài). */
export type PaletteGroupId = 'input' | 'choice' | 'display' | 'container' | 'data' | 'action';
export interface PaletteGroup { id: PaletteGroupId; label: { vi: string; en: string }; types: ComponentType[] }
export const PALETTE_GROUPS: PaletteGroup[] = [
  { id: 'input', label: { vi: 'Nhập liệu', en: 'Input' }, types: ['text','textarea','number','date','password','richText','signature','slider','file','userPicker','person','groupOfPeople','masked','currency','dateRange','smartInput','barcode','mapPicker','unitDuration','codeEditor','chatThread','rating','matrix'] },
  { id: 'choice', label: { vi: 'Lựa chọn', en: 'Choice' }, types: ['select','radio','checkbox','switch','checkboxGroup','multiSelect','dataObjectSelect','serviceModelSelect','lookup','tagbox','treeSelect'] },
  { id: 'display', label: { vi: 'Hiển thị', en: 'Display' }, types: ['heading','label','divider','blankSpace','image','badge','progress','alert','textDisplay','textList','list','chart','validationPanel','iframe','cardList','miniChart','orgChart','a11yToolbar','recordSummary','calculated'] },
  { id: 'container', label: { vi: 'Bố cục', en: 'Layout' }, types: ['panel','tabs','wizard','accordion','modal','subform','masterDetail','splitter','sidePanel','dynamicPanel'] },
  { id: 'data', label: { vi: 'Dữ liệu', en: 'Data' }, types: ['queryBuilder','taskList','processList','caseList','queryTable','gridData','propertyGrid','dataObjectTable','serviceModelTable','documentGallery','pdfViewer','attachmentList','imageGallery','datatable','kpi','scopeDetail','record','kanban','calendar','savedView','activityTimeline','approvalChecklist','importWizard','auditDiff','notificationCenter','navigationBar','mediaViewer','operationsPanel','allocationPanel','ledgerHistory'] },
  { id: 'action', label: { vi: 'Hành động', en: 'Action' }, types: ['button','link','actionButton','createInstanceButton','userEventListenerButton','expressionButton','serviceButton','work-action','commandBar'] },
];
/**
 * Chế độ palette Cơ bản/Nâng cao (UI loop v7.4, pilot slice 1):
 * Cơ bản chỉ hiện nhóm Phổ biến + các nhóm thường; 8 thành phần
 * nâng cao (biểu thức/dịch vụ/sự kiện/truy vấn/nhúng...) chỉ xuất
 * hiện trong nhóm "Nâng cao" có tiêu đề khi bật chế độ Nâng cao,
 * để bấm Nâng cao thấy thay đổi rõ ràng. Tìm kiếm luôn tra toàn bộ
 * palette bất kể chế độ (không giấu kết quả người dùng đang tìm).
 */
/**
 * R52 (Robert 10:29): bỏ tab Nghiệp vụ — palette còn Cơ bản |
 * Nâng cao | Custom. Element nghiệp vụ nhu cầu cao thành Custom
 * Làm sẵn (block declarative/plugin mẫu), còn lại user tự define
 * trong Custom, biến thể control gốc về properties. Type nghiệp
 * vụ cũ trong definition vẫn render/sửa được (không xoá type
 * đang dùng); palette/tìm kiếm không tạo mới type nghiệp vụ nữa.
 */
export type PaletteMode = 'basic' | 'advanced' | 'custom';
/**
 * R44 (Robert 09:38): element nghiệp vụ/composite (Hồ sơ, danh
 * sách việc/hồ sơ/quy trình, vận hành...) không lẫn vào Cơ bản
 * gây rối — tab Nghiệp vụ riêng; Custom là chỗ cho plugin/tái
 * sử dụng do user/AI đóng gói sau này (chưa có runtime plugin).
 * Tìm kiếm vẫn tra toàn bộ palette. Đếm: Page 98 = Phổ biến 12
 * + Nghiệp vụ 28 + Nâng cao 7 + nhóm thường 41; Form 96 = 12 +
 * 27 + 8 + 49. Không mất element nào.
 */
export const PALETTE_BUSINESS_TYPES: ComponentType[] = [
  'record', 'recordSummary', 'scopeDetail', 'caseList', 'taskList',
  'processList', 'propertyGrid', 'documentGallery',
  'pdfViewer', 'attachmentList', 'imageGallery', 'kanban',
  'calendar', 'savedView', 'activityTimeline', 'approvalChecklist',
  'importWizard', 'notificationCenter', 'navigationBar',
  'mediaViewer', 'operationsPanel', 'allocationPanel',
  'ledgerHistory', 'work-action',
];
export function isBusinessPaletteType(type: ComponentType): boolean {
  return PALETTE_BUSINESS_TYPES.includes(type);
}
/**
 * R52 kiểm kê 24 type tab Nghiệp vụ cũ (Page 24/Form 23, scopeDetail
 * pageOnly) theo tiêu chí: tần suất dùng, tái sử dụng xuyên quy
 * trình, độ phức tạp cấu hình, binding dữ liệu chuẩn.
 * (a) prebuilt: nhu cầu/tái sử dụng cao -> Custom Làm sẵn.
 * (b) user: chuyên biệt theo quy trình -> user tự define Custom,
 *     không làm sẵn.
 * (c) root: thực ra biến thể control gốc -> Cơ bản/properties.
 */
export type BusinessDisposition = 'prebuilt' | 'user' | 'root';
export const BUSINESS_MIGRATION: Partial<Record<ComponentType, {
  disposition: BusinessDisposition; target: string; keywords: string;
}>> = {
  record: { disposition: 'prebuilt', target: 'block:record-summary + plugin:record-summary', keywords: 'ho so ban ghi record chi tiet ho so' },
  recordSummary: { disposition: 'prebuilt', target: 'block:record-summary + plugin:record-summary', keywords: 'tom tat ho so ho so tom tat trang thai chi nhanh' },
  scopeDetail: { disposition: 'prebuilt', target: 'block:record-summary', keywords: 'chi tiet ho so ho so scope detail' },
  taskList: { disposition: 'prebuilt', target: 'block:task-list-basic', keywords: 'danh sach viec viec can lam task list cong viec' },
  approvalChecklist: { disposition: 'prebuilt', target: 'block:approval-record', keywords: 'phe duyet kiem tra phe duyet ho so duyet approval checklist' },
  operationsPanel: { disposition: 'prebuilt', target: 'block:approval-record', keywords: 'van hanh duyet phe duyet operations approval' },
  'work-action': { disposition: 'prebuilt', target: 'block:approval-record (nut hanh dong)', keywords: 'thao tac work phe duyet tu choi work action' },
  activityTimeline: { disposition: 'prebuilt', target: 'block:progress-sla', keywords: 'dong hoat dong tien do sla timeline lich su xu ly' },
  documentGallery: { disposition: 'prebuilt', target: 'block:documents-attachment', keywords: 'thu vien tai lieu tai lieu dinh kem document gallery' },
  attachmentList: { disposition: 'prebuilt', target: 'block:documents-attachment', keywords: 'danh sach dinh kem dinh kem tep attachment' },
  pdfViewer: { disposition: 'prebuilt', target: 'block:documents-attachment', keywords: 'xem pdf tai lieu pdf viewer' },
  imageGallery: { disposition: 'root', target: 'documentGallery variant / block:documents-attachment', keywords: 'thu vien anh anh dinh kem image gallery' },
  caseList: { disposition: 'user', target: 'Custom user define (bang + loc)', keywords: 'danh sach ho so case list' },
  processList: { disposition: 'user', target: 'Custom user define (bang + loc)', keywords: 'danh sach quy trinh process list' },
  propertyGrid: { disposition: 'user', target: 'Custom user define (nhom truong)', keywords: 'luoi thuoc tinh property grid' },
  kanban: { disposition: 'user', target: 'Custom/plugin user define', keywords: 'bang giai doan kanban' },
  calendar: { disposition: 'user', target: 'Custom/plugin user define', keywords: 'lich calendar' },
  savedView: { disposition: 'user', target: 'Custom user define (loc + bang)', keywords: 'goc nhin da luu saved view loc' },
  importWizard: { disposition: 'user', target: 'Custom/plugin user define', keywords: 'nhap du lieu import wizard' },
  notificationCenter: { disposition: 'user', target: 'Custom/plugin user define', keywords: 'thong bao notification center' },
  navigationBar: { disposition: 'user', target: 'Custom user define (tabs + nut loc)', keywords: 'dieu huong loc navigation bar' },
  mediaViewer: { disposition: 'user', target: 'Custom/plugin user define', keywords: 'xem phuong tien media viewer' },
  allocationPanel: { disposition: 'user', target: 'Custom/plugin user define', keywords: 'phan bo giu cho allocation' },
  ledgerHistory: { disposition: 'user', target: 'Custom/plugin user define', keywords: 'lich su so cai ledger history' },
};
/** Từ khoá nghiệp vụ cũ -> block Làm sẵn (tìm kiếm palette R52). */
const BLOCK_SEARCH_KEYWORDS: Record<string, string> = {
  'borrower-info': 'thong tin nguoi vay nguoi vay ho ten cccd so tien vay',
  'record-summary': 'ho so tom tat ho so ban ghi chi tiet ho so trang thai chi nhanh ma ho so',
  'task-list-basic': 'danh sach viec viec can lam task list cong viec',
  'approval-record': 'phe duyet duyet ho so approval checklist van hanh thao tac work tu choi',
  'progress-sla': 'tien do sla dong hoat dong timeline han xu ly tien do xu ly',
  'documents-attachment': 'tai lieu dinh kem tep pdf thu vien tai lieu thu vien anh attachment document',
};
/**
 * Tìm block Làm sẵn theo tên/mô tả/từ khoá nghiệp vụ cũ: gõ "hồ sơ",
 * "phê duyệt", "danh sách việc" ra Custom Làm sẵn thay vì tile type
 * nghiệp vụ cũ. Khớp nguyên cụm > chứa.
 */
export function searchPrebuiltBlocks(query: string): CustomBlock[] {
  const q = foldText(query.trim());
  if (!q) return [];
  const scored = STARTER_BLOCKS.map((block) => {
    const hay = foldText(`${block.name.vi} ${block.name.en} `
      + `${block.description?.vi ?? ''} ${block.id} `
      + `${BLOCK_SEARCH_KEYWORDS[block.id] ?? ''}`);
    const score = hay === q ? 3 : hay.includes(q) ? 2
      : q.split(' ').every((word) => hay.includes(word)) ? 1 : 0;
    return { block, score };
  }).filter((entry) => entry.score > 0);
  scored.sort((a, b) => b.score - a.score);
  return scored.map((entry) => entry.block);
}
export const PALETTE_ADVANCED_TYPES: ComponentType[] = [
  'codeEditor', 'queryBuilder', 'iframe', 'validationPanel',
  'auditDiff',
  // R47: type nâng cao thật chưa thay bằng property được chuyển
  // khỏi Cơ bản sang Nâng cao (SurveyJS/Appsmith không có ở toolbox
  // cơ bản): soạn giàu, trao đổi, thanh trợ năng.
  'richText', 'chatThread', 'a11yToolbar',
  // R49: layout/composite chuyên biệt không nằm toolbox cơ bản
  // SurveyJS/Appsmith; vẫn tạo được ở Nâng cao + tìm kiếm.
  'wizard', 'accordion', 'splitter', 'masterDetail', 'cardList',
  'orgChart', 'blankSpace', 'subform',
];
export const PALETTE_POPULAR_TYPES: Record<'form' | 'page', ComponentType[]> = {
  form: ['text', 'number', 'date', 'select', 'radio', 'rating',
    'checkbox', 'switch', 'file', 'heading', 'panel', 'button'],
  page: ['heading', 'commandBar', 'textDisplay', 'badge', 'datatable',
    'kpi', 'chart', 'list', 'link', 'panel', 'tabs', 'image', 'button'],
};
export function isAdvancedPaletteType(type: ComponentType): boolean {
  return PALETTE_ADVANCED_TYPES.includes(type);
}
export function popularPaletteItems(
  modelType: 'form' | 'page' = 'form',
): PaletteItem[] {
  const byType = new Map(paletteFor(modelType).map((item) => [item.type, item]));
  return PALETTE_POPULAR_TYPES[modelType]
    .map((type) => byType.get(type))
    .filter((item): item is PaletteItem => Boolean(item));
}
export function advancedPaletteItems(
  modelType: 'form' | 'page' = 'form',
): PaletteItem[] {
  const byType = new Map(paletteFor(modelType).map((item) => [item.type, item]));
  return PALETTE_ADVANCED_TYPES
    .map((type) => byType.get(type))
    .filter((item): item is PaletteItem => Boolean(item));
}
/**
 * Tile tab Cơ bản (Phổ biến + nhóm thường, trừ Nghiệp vụ/Nâng
 * cao/type ẩn) — đếm trước/sau mỗi vòng gọn palette.
 */
export function basicPaletteItems(
  modelType: 'form' | 'page' = 'form',
): PaletteItem[] {
  return paletteFor(modelType).filter((item) =>
    !isPaletteHiddenType(item.type)
    && !isBusinessPaletteType(item.type)
    && !isAdvancedPaletteType(item.type));
}
/**
 * R45 (Robert 2027-01-01 10:06/10:07): phân loại element thành
 * primitive thật / preset của primitive / composite-block nghiệp
 * vụ / legacy trùng lặp. Element specific như họ tên người vay,
 * số tiền vay, CCCD, số điện thoại KHÔNG cần type riêng — chỉ là
 * textbox/numeric + cấu hình ở properties (nhãn, placeholder,
 * mask/pattern, validation, format, min/max). Preset là lối tắt
 * điền hộ cấu hình, không khoá, không tạo type mới; type cũ vẫn
 * render/validate được (legacy alias), chỉ ẩn khỏi palette.
 */
export type ElementClass = 'primitive' | 'preset' | 'composite' | 'legacy';
export const ELEMENT_CLASS: Record<string, ElementClass> = {
  // (a) Primitive thật: hành vi/render riêng.
  text: 'primitive', textarea: 'preset', number: 'primitive',
  date: 'primitive', select: 'primitive', radio: 'primitive',
  checkbox: 'primitive', switch: 'primitive', file: 'primitive',
  userPicker: 'primitive', richText: 'preset',
  signature: 'primitive', slider: 'preset', panel: 'primitive',
  tabs: 'primitive', wizard: 'primitive', accordion: 'primitive',
  modal: 'primitive', chart: 'primitive',
  splitter: 'primitive', textDisplay: 'primitive',
  blankSpace: 'legacy', iframe: 'primitive', image: 'primitive',
  heading: 'primitive',
  divider: 'primitive', button: 'primitive',
  list: 'primitive', subform: 'primitive', treeSelect: 'primitive',
  barcode: 'primitive', mapPicker: 'primitive',
  codeEditor: 'primitive', rating: 'primitive',
  dynamicPanel: 'primitive', calculated: 'primitive', matrix: 'primitive',
  // (b) Preset của primitive: chỉ khác cấu hình mặc định.
  password: 'preset', checkboxGroup: 'preset', multiSelect: 'preset',
  groupOfPeople: 'preset', person: 'preset',
  dataObjectSelect: 'preset', serviceModelSelect: 'preset',
  lookup: 'preset', tagbox: 'preset', masked: 'preset',
  currency: 'preset', dateRange: 'preset', smartInput: 'preset',
  unitDuration: 'preset', miniChart: 'preset',
  actionButton: 'preset', createInstanceButton: 'preset',
  userEventListenerButton: 'preset', expressionButton: 'preset',
  serviceButton: 'preset', queryTable: 'preset',
  gridData: 'preset', dataObjectTable: 'preset',
  serviceModelTable: 'preset', imageGallery: 'preset',
  sidePanel: 'preset', alert: 'preset', badge: 'preset',
  progress: 'preset', link: 'preset',
  // (c) Composite/block nghiệp vụ: nhóm element + binding đóng gói.
  queryBuilder: 'composite', validationPanel: 'composite',
  taskList: 'composite', processList: 'composite',
  caseList: 'composite', masterDetail: 'composite',
  propertyGrid: 'composite', documentGallery: 'composite',
  pdfViewer: 'composite', attachmentList: 'composite',
  datatable: 'composite', kpi: 'composite',
  scopeDetail: 'composite', 'work-action': 'composite',
  record: 'composite', kanban: 'composite', calendar: 'composite',
  savedView: 'composite', activityTimeline: 'composite',
  approvalChecklist: 'composite', importWizard: 'composite',
  auditDiff: 'composite', notificationCenter: 'composite',
  cardList: 'composite', orgChart: 'composite',
  chatThread: 'composite', a11yToolbar: 'composite',
  navigationBar: 'composite', recordSummary: 'composite',
  mediaViewer: 'composite', operationsPanel: 'composite',
  ledgerHistory: 'composite', commandBar: 'primitive',
  allocationPanel: 'composite',
  // (d) Legacy/trùng lặp: ẩn khỏi palette, định nghĩa cũ vẫn chạy.
  label: 'legacy', textList: 'legacy',
};
/** Preset type cũ -> primitive gốc (mapping legacy khi sửa/tạo mới). */
export const PRESET_BASE_TYPE: Partial<Record<ComponentType, ComponentType>> = {
  password: 'text', masked: 'text', smartInput: 'text',
  currency: 'number', unitDuration: 'number', dateRange: 'date',
  multiSelect: 'select', checkboxGroup: 'select', lookup: 'select',
  tagbox: 'select', dataObjectSelect: 'select',
  serviceModelSelect: 'select', person: 'userPicker',
  groupOfPeople: 'userPicker', miniChart: 'chart',
  actionButton: 'button', createInstanceButton: 'button',
  userEventListenerButton: 'button', expressionButton: 'button',
  serviceButton: 'button', queryTable: 'datatable',
  gridData: 'datatable', dataObjectTable: 'datatable',
  serviceModelTable: 'datatable', imageGallery: 'documentGallery',
  sidePanel: 'panel', label: 'textDisplay', textList: 'list',
  alert: 'textDisplay', badge: 'textDisplay',
  progress: 'textDisplay', link: 'button',
};
/**
 * Type preset/legacy ẩn khỏi palette từ R45 (R46: không còn mục
 * "Mẫu nhanh" ở panel trái — định dạng nhanh nằm ở property
 * "Loại" panel phải, như SurveyJS inputType / Appsmith Data type;
 * tìm kiếm palette theo từ đồng nghĩa vẫn hiện control gốc kèm
 * Loại sẽ áp). Định nghĩa đã lưu dùng các type này vẫn
 * render/validate như cũ.
 */
export const PALETTE_HIDDEN_TYPES: ComponentType[] = [
  'currency', 'masked', 'dateRange', 'multiSelect', 'password', 'textarea',
  'smartInput', 'person', 'groupOfPeople', 'checkboxGroup',
  'unitDuration', 'label', 'textList',
  // R47: variant khác nguồn dữ liệu/hành động/kiểu hiển thị ẩn
  // khỏi palette — cấu hình ở properties của control gốc
  // (Nguồn dữ liệu/Hành động/Kiểu), như SurveyJS/Appsmith.
  // Định nghĩa cũ dùng các type này vẫn render/validate.
  'lookup', 'tagbox', 'treeSelect', 'dataObjectSelect',
  'serviceModelSelect', 'actionButton', 'createInstanceButton',
  'userEventListenerButton', 'expressionButton', 'serviceButton',
  'queryTable', 'gridData', 'dataObjectTable', 'serviceModelTable',
  'miniChart', 'sidePanel',
  // R49: hiển thị/link là Kiểu của textDisplay/button ở properties.
  'alert', 'badge', 'progress', 'link',
];
export function isPaletteHiddenType(type: ComponentType): boolean {
  return PALETTE_HIDDEN_TYPES.includes(type);
}

export interface DataPreset {
  id: string;
  baseType: ComponentType;
  label: { vi: string; en: string };
  /** Patch cấu hình điền hộ; mọi giá trị sửa tiếp ở properties. */
  patch: Partial<FormComponent>;
  variableBase: string;
}
/**
 * Preset dữ liệu cho primitive (R45, R46 đổi vị trí): chọn ở
 * property "Loại" trên cùng tab Cơ bản của panel properties bên
 * phải — panel trái chỉ còn control gốc kéo thả mượt. Áp preset
 * chỉ điền nhãn gợi ý/placeholder/mask/validation/format/min-max;
 * user sửa tiếp như cấu hình thường, không khoá, không đổi type
 * gốc trong định nghĩa. Nhãn user đã tự sửa không bị ghi đè.
 */
export const DATA_PRESETS: DataPreset[] = [
  { id: 'text', baseType: 'text', variableBase: 'text',
    label: { vi: 'Cơ bản', en: 'Basic' },
    patch: { masked: undefined, secret: undefined, validations: [] } },
  { id: 'borrowerName', baseType: 'text', variableBase: 'borrowerName',
    label: { vi: 'Họ tên người vay', en: 'Borrower name' },
    patch: {
      label: { vi: 'Họ tên người vay', en: 'Borrower name' },
      placeholder: { vi: 'Nhập họ tên đầy đủ', en: 'Full name' },
      required: true, masked: undefined, secret: undefined,
      validations: [{ type: 'minLength', value: 3,
        message: { vi: 'Họ tên tối thiểu 3 ký tự', en: 'At least 3 characters' } }],
    } },
  { id: 'cccd', baseType: 'text', variableBase: 'cccd',
    label: { vi: 'CCCD', en: 'National ID' },
    patch: {
      label: { vi: 'Số CCCD', en: 'National ID number' },
      placeholder: { vi: '12 chữ số', en: '12 digits' },
      required: true, secret: undefined,
      masked: { mask: '0000 0000 0000', sensitive: true },
      validations: [{ type: 'pattern', pattern: '^\\d{12}$',
        message: { vi: 'CCCD phải gồm đúng 12 chữ số', en: 'ID must be 12 digits' } }],
    } },
  { id: 'phone', baseType: 'text', variableBase: 'phone',
    label: { vi: 'Số điện thoại', en: 'Phone number' },
    patch: {
      label: { vi: 'Số điện thoại', en: 'Phone number' },
      placeholder: { vi: '09xx xxx xxx', en: 'Phone' },
      required: true, masked: undefined, secret: undefined,
      validations: [{ type: 'pattern', pattern: '^0\\d{9}$',
        message: { vi: 'Số điện thoại phải gồm 10 chữ số, bắt đầu bằng 0', en: '10 digits starting with 0' } }],
    } },
  { id: 'email', baseType: 'text', variableBase: 'email',
    label: { vi: 'Email', en: 'Email' },
    patch: {
      label: { vi: 'Email', en: 'Email' },
      placeholder: { vi: 'ten@congty.vn', en: 'name@company.com' },
      masked: undefined, secret: undefined,
      validations: [{ type: 'email',
        message: { vi: 'Email chưa đúng định dạng', en: 'Invalid email' } }],
    } },
  { id: 'password', baseType: 'text', variableBase: 'password',
    label: { vi: 'Mật khẩu', en: 'Password' },
    patch: {
      label: { vi: 'Mật khẩu', en: 'Password' },
      secret: true, masked: undefined,
      validations: [{ type: 'minLength', value: 8,
        message: { vi: 'Mật khẩu tối thiểu 8 ký tự', en: 'At least 8 characters' } }],
    } },
  { id: 'number', baseType: 'number', variableBase: 'number',
    label: { vi: 'Số', en: 'Number' },
    patch: { currency: undefined, percent: undefined, validations: [] } },
  { id: 'loanAmount', baseType: 'number', variableBase: 'loanAmount',
    label: { vi: 'Số tiền vay', en: 'Loan amount' },
    patch: {
      label: { vi: 'Số tiền vay', en: 'Loan amount' },
      placeholder: { vi: 'Ví dụ: 250.000.000', en: 'e.g. 250,000,000' },
      required: true, percent: undefined,
      currency: { code: 'VND', decimals: 0, min: '1000000' },
      validations: [{ type: 'min', value: 1000000,
        message: { vi: 'Số tiền vay tối thiểu 1.000.000', en: 'Minimum 1,000,000' } }],
    } },
  { id: 'currency', baseType: 'number', variableBase: 'amount',
    label: { vi: 'Tiền tệ', en: 'Currency' },
    patch: {
      label: { vi: 'Số tiền', en: 'Amount' },
      percent: undefined, currency: { code: 'VND', decimals: 0 },
      validations: [],
    } },
  { id: 'percent', baseType: 'number', variableBase: 'percent',
    label: { vi: 'Phần trăm', en: 'Percent' },
    patch: {
      label: { vi: 'Tỷ lệ (%)', en: 'Rate (%)' },
      currency: undefined, percent: true, min: 0, max: 100,
      validations: [
        { type: 'min', value: 0, message: { vi: 'Không nhỏ hơn 0%', en: 'At least 0%' } },
        { type: 'max', value: 100, message: { vi: 'Không lớn hơn 100%', en: 'At most 100%' } },
      ],
    } },
  { id: 'date', baseType: 'date', variableBase: 'date',
    label: { vi: 'Ngày', en: 'Date' },
    patch: { dateRange: undefined, validations: [] } },
  { id: 'dateRange', baseType: 'date', variableBase: 'dateRange',
    label: { vi: 'Khoảng ngày', en: 'Date range' },
    patch: { label: { vi: 'Khoảng ngày', en: 'Date range' },
      dateRange: {} } },
  { id: 'singleSelect', baseType: 'select', variableBase: 'selection',
    label: { vi: 'Chọn một', en: 'Single select' },
    patch: { multiple: undefined } },
  { id: 'multiSelect', baseType: 'select', variableBase: 'selection',
    label: { vi: 'Chọn nhiều', en: 'Multi-select' },
    patch: { label: { vi: 'Chọn nhiều', en: 'Multi-select' },
      multiple: true } },
];
export function dataPresetsFor(type: ComponentType): DataPreset[] {
  return DATA_PRESETS.filter((preset) => preset.baseType === type);
}
/** Loại mặc định của control gốc khi chưa chọn preset nào. */
export function defaultDataPresetId(type: ComponentType): string {
  return DATA_PRESETS.find((preset) => preset.baseType === type)?.id
    ?? '';
}
/**
 * Patch áp preset (đổi property "Loại") lên component hiện có
 * (giữ id/biến/span/type gốc). Nhãn chỉ bị ghi đè khi còn là
 * nhãn mặc định của control gốc hoặc nhãn của Loại trước đó —
 * nhãn user đã tự sửa được giữ nguyên.
 */
export function applyDataPreset(
  component: FormComponent,
  presetId: string,
): Partial<FormComponent> {
  const preset = DATA_PRESETS.find((entry) => entry.id === presetId);
  if (!preset) return {};
  const patch: Partial<FormComponent> = {
    ...preset.patch, dataPreset: preset.id,
  };
  if (patch.label) {
    const norm = (label: FormComponent['label'] | undefined) => typeof label === 'string'
      ? { vi: label, en: label } : label;
    const baseLabel = PALETTE.find(
      (item) => item.type === component.type)?.label;
    const prevLabel = norm(DATA_PRESETS.find(
      (entry) => entry.id === component.dataPreset)?.patch.label);
    const current = norm(component.label);
    const isDefaultLabel = !current
      || (baseLabel && current.vi === baseLabel.vi
        && current.en === baseLabel.en)
      || (prevLabel && current.vi === prevLabel.vi
        && current.en === prevLabel.en);
    if (!isDefaultLabel) delete patch.label;
  }
  return patch;
}
/** Từ đồng nghĩa tìm kiếm cho từng Loại (không dấu khi so khớp). */
const DATA_PRESET_SYNONYMS: Record<string, string> = {
  text: 'van ban textbox o nhap text co ban',
  borrowerName: 'ho ten nguoi vay ho ten ten nguoi vay',
  cccd: 'cccd can cuoc chung minh nhan dan so dinh danh',
  phone: 'so dien thoai dien thoai phone sdt di dong',
  email: 'email thu dien tu',
  password: 'mat khau password',
  number: 'so numeric o so',
  loanAmount: 'so tien vay tien vay khoan vay',
  currency: 'tien te tien amount vnd dong',
  percent: 'phan tram ty le percent %',
  date: 'ngay date lich',
  dateRange: 'khoang ngay tu ngay den ngay date range',
  singleSelect: 'chon mot dropdown select',
  multiSelect: 'chon nhieu multi select',
};
/**
 * Tìm Loại theo từ đồng nghĩa cho tìm kiếm palette (R46): gõ
 * "cccd"/"số điện thoại"/"email"/"tiền" hiện control gốc kèm
 * Loại sẽ áp — không phải mục Mẫu nhanh thường trực. Xếp hạng:
 * khớp nguyên cụm > bắt đầu bằng > chứa.
 */
export function searchDataPresets(query: string): DataPreset[] {
  const q = foldText(query.trim());
  if (!q) return [];
  const scored = DATA_PRESETS.map((preset) => {
    const hay = foldText(`${preset.label.vi} ${preset.label.en} `
      + `${preset.id} ${DATA_PRESET_SYNONYMS[preset.id] ?? ''}`);
    const score = hay === q ? 3
      : hay.split(' ').some((word) => word === q) ? 2
      : hay.startsWith(q) ? 2
      : hay.includes(q) ? 1 : 0;
    return { preset, score };
  }).filter((entry) => entry.score > 0);
  scored.sort((a, b) => b.score - a.score);
  return scored.map((entry) => entry.preset);
}
/** Tạo primitive mới đã đặt Loại (kết quả tìm kiếm palette). */
export function createPresetComponent(
  presetId: string,
  existing: FormComponent[] = [],
): FormComponent {
  const preset = DATA_PRESETS.find((entry) => entry.id === presetId)
    ?? VARIANT_PRESETS.find((entry) => entry.id === presetId)
    ?? DATA_PRESETS[0];
  const component = createComponent(preset.baseType, existing);
  Object.assign(component, preset.patch);
  if (DATA_PRESETS.includes(preset)) {
    component.dataPreset = preset.id;
  }
  component.variable = uniqueVariable(existing, preset.variableBase);
  return component;
}

/**
 * R47 variant preset: select/button/table/chart/panel khác nhau
 * chỉ ở nguồn dữ liệu/hành động/kiểu hiển thị thì không cần type
 * riêng — chọn ở property Nguồn dữ liệu/Hành động/Kiểu trong
 * panel phải (SurveyJS choicesByUrl + triggers, Appsmith Source
 * Data + Events). Áp preset điền cấu hình variant, xoá cấu hình
 * variant khác, sửa tiếp được, không đổi type gốc, không ghi đè
 * nhãn user tự sửa. Runtime suy type hiệu dụng từ cấu hình
 * (schema.effectiveComponentType); type variant cũ vẫn render.
 */
const SAMPLE_OPTIONS = [
  { label: { vi: 'Hà Nội', en: 'Hanoi' }, value: 'ha-noi' },
  { label: { vi: 'Đà Nẵng', en: 'Da Nang' }, value: 'da-nang' },
  { label: { vi: 'TP. Hồ Chí Minh', en: 'Ho Chi Minh City' },
    value: 'tp-hcm' },
  { label: { vi: 'Cần Thơ', en: 'Can Tho' }, value: 'can-tho' },
];
const TABLE_COLUMNS = [
  { name: 'id', label: { vi: 'ID', en: 'ID' } },
  { name: 'name', label: { vi: 'Tên', en: 'Name' } },
];
export const VARIANT_PRESETS: DataPreset[] = [
  // text — Hiển thị một/nhiều dòng (R54 gộp Văn bản dài)
  { id: 'textSingle', baseType: 'text', variableBase: 'text',
    label: { vi: 'Một dòng', en: 'Single line' },
    patch: { textConfig: undefined } },
  { id: 'textMultiline', baseType: 'text', variableBase: 'note',
    label: { vi: 'Nhiều dòng', en: 'Multiline' },
    patch: { label: { vi: 'Văn bản dài', en: 'Long text' },
      textConfig: { multiline: true, rows: 4, autoGrow: true,
        showCount: true } } },
  // select — Nguồn dữ liệu
  { id: 'selectStatic', baseType: 'select', variableBase: 'selection',
    label: { vi: 'Danh sách cố định', en: 'Static list' },
    patch: { label: { vi: 'Chọn một', en: 'Select' },
      lookup: undefined, tagbox: undefined, treeSelect: undefined,
      definitionKey: undefined, serviceKey: undefined,
      operationKey: undefined,
      datasource: { type: 'static', options: SAMPLE_OPTIONS } } },
  { id: 'selectLookup', baseType: 'select', variableBase: 'lookup',
    label: { vi: 'Tra cứu (autocomplete)', en: 'Lookup' },
    patch: { label: { vi: 'Tra cứu', en: 'Lookup' },
      tagbox: undefined, treeSelect: undefined,
      definitionKey: undefined, serviceKey: undefined,
      operationKey: undefined,
      lookup: { minChars: 1, serverSearch: true },
      datasource: { type: 'static', options: SAMPLE_OPTIONS } } },
  { id: 'selectDataObject', baseType: 'select',
    variableBase: 'dataObject',
    label: { vi: 'Data Object', en: 'Data object' },
    patch: { label: { vi: 'Chọn đối tượng dữ liệu', en: 'Data object' },
      lookup: undefined, tagbox: undefined, treeSelect: undefined,
      serviceKey: undefined, operationKey: undefined,
      definitionKey: '',
      datasource: { type: 'dataObject', definitionKey: '' } } },
  { id: 'selectService', baseType: 'select',
    variableBase: 'serviceModel',
    label: { vi: 'Service', en: 'Service' },
    patch: { label: { vi: 'Chọn dịch vụ', en: 'Service' },
      lookup: undefined, tagbox: undefined, treeSelect: undefined,
      definitionKey: undefined, serviceKey: undefined,
      operationKey: undefined,
      datasource: { type: 'serviceRegistry', serviceKey: '',
        operationKey: '' } } },
  { id: 'selectTree', baseType: 'select', variableBase: 'treeNode',
    label: { vi: 'Cây (tree)', en: 'Tree' },
    patch: { label: { vi: 'Chọn cây', en: 'Tree select' },
      lookup: undefined, tagbox: undefined,
      definitionKey: undefined, serviceKey: undefined,
      operationKey: undefined, datasource: undefined,
      treeSelect: { treeOptions: [
        { label: { vi: 'Nhóm 1', en: 'Group 1' }, value: 'group1',
          children: [
            { label: { vi: 'Mục 1.1', en: 'Item 1.1' },
              value: 'item11' },
            { label: { vi: 'Mục 1.2', en: 'Item 1.2' },
              value: 'item12' },
          ] },
        { label: { vi: 'Nhóm 2', en: 'Group 2' }, value: 'group2',
          children: [
            { label: { vi: 'Mục 2.1', en: 'Item 2.1' },
              value: 'item21' },
          ] },
      ] } } },
  { id: 'selectTags', baseType: 'select', variableBase: 'tags',
    label: { vi: 'Thẻ (tagbox)', en: 'Tags' },
    patch: { label: { vi: 'Thẻ chọn', en: 'Tag box' },
      lookup: undefined, treeSelect: undefined,
      definitionKey: undefined, serviceKey: undefined,
      operationKey: undefined, multiple: true,
      tagbox: { allowCustom: true },
      datasource: { type: 'static', options: SAMPLE_OPTIONS } } },
  // button — Hành động
  { id: 'buttonNormal', baseType: 'button', variableBase: 'button',
    label: { vi: 'Thường', en: 'Normal' },
    patch: { label: { vi: 'Nút', en: 'Button' },
      action: undefined, actions: undefined, expression: undefined,
      definitionKey: undefined, instanceKind: undefined,
      planItemDefinitionId: undefined, datasource: undefined,
      serviceKey: undefined, operationKey: undefined,
      href: undefined } },
  { id: 'buttonScript', baseType: 'button', variableBase: 'button',
    label: { vi: 'Biểu thức / script', en: 'Expression / script' },
    patch: { label: { vi: 'Nút hành động', en: 'Action button' },
      actions: undefined, definitionKey: undefined,
      instanceKind: undefined, planItemDefinitionId: undefined,
      datasource: undefined, serviceKey: undefined,
      operationKey: undefined,
      expression: "status = 'done'",
      action: { kind: 'script', script: "status = 'done'" } } },
  { id: 'buttonCreateInstance', baseType: 'button',
    variableBase: 'button',
    label: { vi: 'Tạo hồ sơ / quy trình', en: 'Create instance' },
    patch: { label: { vi: 'Nút tạo hồ sơ', en: 'Create instance' },
      action: undefined, actions: undefined, expression: undefined,
      planItemDefinitionId: undefined, datasource: undefined,
      serviceKey: undefined, operationKey: undefined,
      instanceKind: 'process', definitionKey: '' } },
  { id: 'buttonService', baseType: 'button', variableBase: 'button',
    label: { vi: 'Gọi service', en: 'Call service' },
    patch: { label: { vi: 'Nút gọi dịch vụ', en: 'Service button' },
      action: undefined, actions: undefined, expression: undefined,
      definitionKey: undefined, instanceKind: undefined,
      planItemDefinitionId: undefined,
      datasource: { type: 'serviceRegistry', serviceKey: '',
        operationKey: '' } } },
  { id: 'buttonUserEvent', baseType: 'button',
    variableBase: 'button',
    label: { vi: 'Sự kiện người dùng', en: 'User event' },
    patch: { label: { vi: 'Nút sự kiện', en: 'User event button' },
      action: undefined, actions: undefined, expression: undefined,
      definitionKey: undefined, instanceKind: undefined,
      datasource: undefined, serviceKey: undefined,
      operationKey: undefined, planItemDefinitionId: '',
      caseInstanceIdVariable: 'caseInstanceId' } },
  { id: 'buttonLink', baseType: 'button', variableBase: 'button',
    label: { vi: 'Liên kết', en: 'Link' },
    patch: { label: { vi: 'Liên kết', en: 'Link' },
      action: undefined, actions: undefined, expression: undefined,
      definitionKey: undefined, instanceKind: undefined,
      planItemDefinitionId: undefined, datasource: undefined,
      serviceKey: undefined, operationKey: undefined,
      href: 'https://example.com', variant: 'link' } },
  // datatable — Nguồn dữ liệu
  { id: 'tablePage', baseType: 'datatable', variableBase: 'table',
    label: { vi: 'Dữ liệu trang', en: 'Page data' },
    patch: { label: { vi: 'Bảng dữ liệu', en: 'Data table' },
      query: undefined, gridData: undefined,
      definitionKey: undefined, datasource: undefined,
      serviceKey: undefined, operationKey: undefined,
      pageDatasource: { type: 'tasks' }, columns: TABLE_COLUMNS } },
  { id: 'tableQuery', baseType: 'datatable', variableBase: 'table',
    label: { vi: 'Truy vấn', en: 'Query' },
    patch: { label: { vi: 'Bảng truy vấn', en: 'Query table' },
      gridData: undefined, definitionKey: undefined,
      datasource: undefined, serviceKey: undefined,
      operationKey: undefined, pageDatasource: undefined,
      query: { source: 'dataObject', definitionKey: '',
        filters: [] },
      columns: TABLE_COLUMNS, maxRows: 10 } },
  { id: 'tableServer', baseType: 'datatable',
    variableBase: 'selectedId',
    label: { vi: 'Máy chủ (server grid)', en: 'Server grid' },
    patch: { label: { vi: 'Bảng dữ liệu máy chủ', en: 'Server grid' },
      query: undefined, definitionKey: undefined,
      datasource: undefined, serviceKey: undefined,
      operationKey: undefined, pageDatasource: undefined,
      gridData: {}, columns: TABLE_COLUMNS } },
  { id: 'tableDataObject', baseType: 'datatable',
    variableBase: 'table',
    label: { vi: 'Data Object', en: 'Data object' },
    patch: { label: { vi: 'Bảng đối tượng dữ liệu', en: 'Data object table' },
      gridData: undefined, datasource: undefined,
      serviceKey: undefined, operationKey: undefined,
      pageDatasource: undefined, definitionKey: '',
      query: { source: 'dataObject', definitionKey: '',
        filters: [] },
      columns: TABLE_COLUMNS, maxRows: 10 } },
  { id: 'tableService', baseType: 'datatable',
    variableBase: 'table',
    label: { vi: 'Service', en: 'Service' },
    patch: { label: { vi: 'Bảng dịch vụ', en: 'Service table' },
      query: undefined, gridData: undefined,
      definitionKey: undefined, pageDatasource: undefined,
      datasource: { type: 'serviceRegistry', serviceKey: '',
        operationKey: '' },
      columns: [
        { name: 'label', label: { vi: 'Tên', en: 'Label' } },
        { name: 'value', label: { vi: 'Giá trị', en: 'Value' } },
      ], maxRows: 10 } },
  // chart — Kiểu hiển thị
  { id: 'chartFull', baseType: 'chart', variableBase: 'chart',
    label: { vi: 'Đầy đủ', en: 'Full' },
    patch: { label: { vi: 'Biểu đồ', en: 'Chart' },
      miniChart: undefined, chartType: 'bar',
      data: [
        { label: { vi: 'Mục A', en: 'A' }, value: 10 },
        { label: { vi: 'Mục B', en: 'B' }, value: 25 },
        { label: { vi: 'Mục C', en: 'C' }, value: 15 },
      ] } },
  { id: 'chartMini', baseType: 'chart', variableBase: 'chart',
    label: { vi: 'Gọn (mini)', en: 'Compact (mini)' },
    patch: { label: { vi: 'Biểu đồ nhỏ', en: 'Mini chart' },
      miniChart: { kind: 'gauge', min: 0, max: 100, unit: '%',
        showValues: true,
        points: [{ label: { vi: 'Đạt', en: 'Met' }, value: 72 }] } } },
  // panel — Kiểu
  { id: 'panelNormal', baseType: 'panel', variableBase: 'panel',
    label: { vi: 'Thường', en: 'Normal' },
    patch: { label: { vi: 'Khung nhóm', en: 'Panel' },
      sidePanel: undefined } },
  { id: 'panelSide', baseType: 'panel', variableBase: 'panel',
    label: { vi: 'Bên (side)', en: 'Side' },
    patch: { label: { vi: 'Panel bên', en: 'Side panel' },
      span: 3,
      sidePanel: { side: 'left', width: 280, collapsible: true,
        defaultOpen: true, sticky: true } } },
  { id: 'panelDynamic', baseType: 'panel', variableBase: 'items',
    label: { vi: 'Nhóm lặp lại', en: 'Dynamic / repeat' },
    patch: { label: { vi: 'Nhóm lặp lại', en: 'Dynamic panel' },
      type: 'dynamicPanel', sidePanel: undefined, repeat: true,
      repeatConfig: { minRows: 1, maxRows: 5 } } },
  // textDisplay — Kiểu hiển thị (alert/badge/progress/calculated cũ)
  { id: 'displayText', baseType: 'textDisplay', variableBase: 'display',
    label: { vi: 'Chữ', en: 'Text' },
    patch: { label: { vi: 'Hiển thị chữ', en: 'Text display' },
      displayKind: 'text', level: undefined, value: undefined,
      computed: undefined, readonly: undefined,
      text: { vi: 'Nội dung hiển thị', en: 'Display text' } } },
  { id: 'displayAlert', baseType: 'textDisplay', variableBase: 'display',
    label: { vi: 'Cảnh báo', en: 'Alert' },
    patch: { label: { vi: 'Cảnh báo', en: 'Alert' },
      displayKind: 'alert', level: 'info', value: undefined,
      computed: undefined,
      text: { vi: 'Nội dung cảnh báo', en: 'Alert message' } } },
  { id: 'displayBadge', baseType: 'textDisplay', variableBase: 'display',
    label: { vi: 'Nhãn trạng thái', en: 'Badge' },
    patch: { label: { vi: 'Nhãn trạng thái', en: 'Badge' },
      displayKind: 'badge', level: 'info', value: undefined,
      computed: undefined,
      text: { vi: 'Nhãn', en: 'Badge' } } },
  { id: 'displayProgress', baseType: 'textDisplay',
    variableBase: 'progress',
    label: { vi: 'Tiến độ', en: 'Progress' },
    patch: { label: { vi: 'Tiến độ', en: 'Progress' },
      displayKind: 'progress', level: undefined, value: 50,
      computed: undefined } },
  { id: 'displayCalculated', baseType: 'textDisplay',
    variableBase: 'calculated',
    label: { vi: 'Tính toán', en: 'Calculated' },
    patch: { label: { vi: 'Tính toán', en: 'Calculated' },
      type: 'calculated', displayKind: 'calculated',
      level: undefined, value: undefined, readonly: true,
      computed: 'amount * qty' } },
];
export function variantPresetsFor(type: ComponentType): DataPreset[] {
  const base = type === 'dynamicPanel' ? 'panel'
    : type === 'calculated' ? 'textDisplay' : type;
  return VARIANT_PRESETS.filter((preset) => preset.baseType === base);
}
/** Variant hiện tại suy từ cấu hình (không cần marker riêng). */
export function currentVariantId(component: FormComponent): string {
  const legacy = LEGACY_VARIANT_TYPES[component.type];
  if (legacy?.presetId) return legacy.presetId;
  const ds = component.datasource;
  const dsType = ds && 'type' in ds ? ds.type : undefined;
  switch (component.type) {
    case 'text':
      return component.textConfig?.multiline
        ? 'textMultiline' : 'textSingle';
    case 'select':
      if (component.treeSelect) return 'selectTree';
      if (component.tagbox) return 'selectTags';
      if (component.lookup) return 'selectLookup';
      if (dsType === 'dataObject'
        || component.definitionKey?.trim()) return 'selectDataObject';
      if (dsType === 'serviceRegistry'
        || (component.serviceKey?.trim()
          && component.operationKey?.trim())) return 'selectService';
      return 'selectStatic';
    case 'button':
      if (component.href) return 'buttonLink';
      if (component.planItemDefinitionId !== undefined) {
        return 'buttonUserEvent';
      }
      if (component.actions?.[0]?.kind === 'createInstance'
        || component.definitionKey !== undefined) {
        return 'buttonCreateInstance';
      }
      if (component.actions?.[0]?.kind === 'service'
        || dsType === 'serviceRegistry'
        || (component.serviceKey?.trim()
          && component.operationKey?.trim())) return 'buttonService';
      if (component.actions?.length || component.action
        || component.expression) return 'buttonScript';
      return 'buttonNormal';
    case 'datatable':
      if (component.gridData) return 'tableServer';
      if (dsType === 'serviceRegistry'
        || (component.serviceKey?.trim()
          && component.operationKey?.trim())) return 'tableService';
      if (component.definitionKey !== undefined) {
        return 'tableDataObject';
      }
      if (component.query) return 'tableQuery';
      return 'tablePage';
    case 'chart':
      return component.miniChart ? 'chartMini' : 'chartFull';
    case 'panel':
      return component.sidePanel ? 'panelSide' : 'panelNormal';
    case 'dynamicPanel':
      return 'panelDynamic';
    case 'textDisplay':
      return component.displayKind === 'alert' ? 'displayAlert'
        : component.displayKind === 'badge' ? 'displayBadge'
          : component.displayKind === 'progress' ? 'displayProgress'
            : 'displayText';
    case 'calculated':
      return 'displayCalculated';
    default:
      return '';
  }
}
/**
 * Patch áp variant preset lên component hiện có: điền cấu hình
 * variant, giữ id/biến/type gốc, nhãn user tự sửa không ghi đè
 * (cùng quy tắc property Loại).
 */
export function applyVariantPreset(
  component: FormComponent,
  presetId: string,
): Partial<FormComponent> {
  const preset = VARIANT_PRESETS.find((entry) => entry.id === presetId);
  if (!preset) return {};
  const patch: Partial<FormComponent> = { ...preset.patch };
  if (patch.label) {
    const norm = (label: FormComponent['label'] | undefined) =>
      typeof label === 'string' ? { vi: label, en: label } : label;
    const baseLabel = PALETTE.find(
      (item) => item.type === component.type)?.label;
    const prevLabel = norm(VARIANT_PRESETS.find(
      (entry) => entry.id === currentVariantId(component))?.patch.label);
    const current = norm(component.label);
    const isDefaultLabel = !current
      || (baseLabel && current.vi === baseLabel.vi
        && current.en === baseLabel.en)
      || (prevLabel && current.vi === prevLabel.vi
        && current.en === prevLabel.en);
    if (!isDefaultLabel) delete patch.label;
  }
  return patch;
}
/**
 * R48 type variant cũ (lookup/tagbox/button-action/table-datasource
 * ...) không còn tile/tạo mới từ R47; chức năng sống tiếp dạng
 * control gốc + property Nguồn dữ liệu/Hành động/Kiểu. Definition
 * cũ chứa type này vẫn render (effectiveComponentType); mở
 * inspector hiện đúng control gốc + variant tương ứng, sửa/lưu
 * lại chuyển thành type gốc + cấu hình (migrateLegacyPatch),
 * giữ nguyên cấu hình/nhãn/biến đã có. Chỉ bỏ type cũ khỏi code
 * sau giai đoạn chuyển đổi khi definition đang dùng đã migrate
 * hết — không xoá đột ngột làm vỡ definition cũ.
 */
export const LEGACY_VARIANT_TYPES: Partial<Record<ComponentType,
  { baseType: ComponentType; presetId?: string;
    dataPresetId?: string }>> = {
  textarea: { baseType: 'text', presetId: 'textMultiline' },
  lookup: { baseType: 'select', presetId: 'selectLookup' },
  tagbox: { baseType: 'select', presetId: 'selectTags' },
  treeSelect: { baseType: 'select', presetId: 'selectTree' },
  dataObjectSelect: { baseType: 'select', presetId: 'selectDataObject' },
  serviceModelSelect: { baseType: 'select', presetId: 'selectService' },
  multiSelect: { baseType: 'select', presetId: 'selectStatic' },
  actionButton: { baseType: 'button', presetId: 'buttonScript' },
  expressionButton: { baseType: 'button', presetId: 'buttonScript' },
  createInstanceButton: { baseType: 'button',
    presetId: 'buttonCreateInstance' },
  serviceButton: { baseType: 'button', presetId: 'buttonService' },
  userEventListenerButton: { baseType: 'button',
    presetId: 'buttonUserEvent' },
  queryTable: { baseType: 'datatable', presetId: 'tableQuery' },
  gridData: { baseType: 'datatable', presetId: 'tableServer' },
  dataObjectTable: { baseType: 'datatable', presetId: 'tableDataObject' },
  serviceModelTable: { baseType: 'datatable', presetId: 'tableService' },
  miniChart: { baseType: 'chart', presetId: 'chartMini' },
  sidePanel: { baseType: 'panel', presetId: 'panelSide' },
  // R49 preset cũ: mở inspector hiện control gốc + Loại, sửa/lưu
  // chuyển type gốc + cấu hình (masked/currency/... không còn type).
  masked: { baseType: 'text' },
  currency: { baseType: 'number', dataPresetId: 'currency' },
  password: { baseType: 'text', dataPresetId: 'password' },
  smartInput: { baseType: 'text' },
  dateRange: { baseType: 'date', dataPresetId: 'dateRange' },
  checkboxGroup: { baseType: 'select', dataPresetId: 'multiSelect' },
  person: { baseType: 'userPicker' },
  groupOfPeople: { baseType: 'userPicker' },
  unitDuration: { baseType: 'number' },
  label: { baseType: 'textDisplay', presetId: 'displayText' },
  textList: { baseType: 'list' },
  alert: { baseType: 'textDisplay', presetId: 'displayAlert' },
  badge: { baseType: 'textDisplay', presetId: 'displayBadge' },
  progress: { baseType: 'textDisplay', presetId: 'displayProgress' },
  link: { baseType: 'button', presetId: 'buttonLink' },
};
export function legacyVariantOf(component: FormComponent) {
  return LEGACY_VARIANT_TYPES[component.type];
}
/** Patch chuyển type cũ -> gốc, chỉ điền cấu hình còn thiếu. */
export function migrateLegacyPatch(
  component: FormComponent,
): Partial<FormComponent> {
  const legacy = legacyVariantOf(component);
  if (!legacy) return {};
  const patch: Record<string, unknown> = { type: legacy.baseType };
  if (component.type === 'multiSelect'
    || component.type === 'checkboxGroup') patch.multiple = true;
  if (component.type === 'password') patch.secret = true;
  if (component.type === 'person') patch.pickerKind = 'user';
  if (component.type === 'groupOfPeople') patch.pickerKind = 'group';
  if (!component.dataPreset) {
    // masked generic không nhất thiết CCCD: chỉ gắn preset khi mask
    // khớp CCCD, còn lại giữ mask cấu hình tự do trên text gốc.
    if (component.type === 'masked'
      && component.masked?.mask === '0000 0000 0000') {
      patch.dataPreset = 'cccd';
    } else if (legacy.dataPresetId) {
      patch.dataPreset = legacy.dataPresetId;
    }
  }
  const preset = VARIANT_PRESETS.find(
    (entry) => entry.id === legacy.presetId);
  // R93: nút cũ mang actionKey/recordBinding (template seed) đã có
  // hành động thật — không gắn thêm script mẫu của preset.
  const hasRealAction = Boolean(
    (component as { actionKey?: string }).actionKey
    || component.recordBinding || component.action
    || component.actions?.length || component.expression);
  for (const [key, value] of Object.entries(preset?.patch ?? {})) {
    if (hasRealAction && (key === 'action' || key === 'expression')) {
      continue;
    }
    if (key === 'label' || key === 'type') continue;
    if ((component as unknown as Record<string, unknown>)[key] === undefined
      && value !== undefined) {
      patch[key] = value;
    }
  }
  return patch as Partial<FormComponent>;
}
const VARIANT_SYNONYMS: Record<string, string> = {
  textMultiline: 'van ban dai textarea doan dai ghi chu nhieu dong multiline',
  selectLookup: 'tra cuu lookup autocomplete tim kiem goi y',
  selectTree: 'cay tree chon cay phan cap',
  selectTags: 'the tag tagbox chon nhieu the',
  selectDataObject: 'doi tuong du lieu data object chon',
  selectService: 'dich vu service chon',
  buttonCreateInstance: 'tao ho so tao quy trinh create instance',
  buttonService: 'goi dich vu service button',
  buttonScript: 'bieu thuc script hanh dong expression',
  buttonUserEvent: 'su kien user event listener',
  tableQuery: 'bang truy van query table',
  tableServer: 'bang du lieu may chu server grid',
  tableDataObject: 'bang doi tuong du lieu data object table',
  tableService: 'bang dich vu service table',
  chartMini: 'bieu do nho mini chart gauge',
  panelSide: 'panel ben side panel thanh ben',
  panelDynamic: 'nhom lap dynamic panel repeat them dong xoa dong',
  buttonLink: 'lien ket link url',
  displayAlert: 'canh bao alert thong bao',
  displayBadge: 'nhan trang thai badge status',
  displayProgress: 'tien do progress phan tram hoan thanh',
  displayCalculated: 'tinh toan calculated expression bieu thuc cong thuc',
};
/** Tìm variant theo đồng nghĩa: ra control gốc + cấu hình đặt sẵn. */
export function searchVariantPresets(query: string): DataPreset[] {
  const q = foldText(query.trim());
  if (!q) return [];
  const scored = VARIANT_PRESETS
    .filter((preset) => VARIANT_SYNONYMS[preset.id])
    .map((preset) => {
      const hay = foldText(`${preset.label.vi} ${preset.label.en} `
        + `${preset.id} ${VARIANT_SYNONYMS[preset.id]}`);
      const score = hay === q ? 3
        : hay.split(' ').some((word) => word === q) ? 2
        : hay.startsWith(q) ? 2
        : hay.includes(q) ? 1 : 0;
      return { preset, score };
    }).filter((entry) => entry.score > 0);
  scored.sort((a, b) => b.score - a.score);
  return scored.map((entry) => entry.preset);
}

/**
 * R45 Custom = nhóm element (block), không phải element đơn lẻ:
 * user cấu hình element đơn lẻ khá dễ, giá trị tái sử dụng nằm ở
 * nhóm. Block declarative: cây component đóng gói, kéo vào canvas
 * ra đúng nhóm (panel chứa các element con, id/biến cấp mới).
 * Plugin code React đơn lẻ là ngoại lệ cho UI thật sự thiếu.
 */
export type CustomBlockCategory = 'mine' | 'workspace' | 'prebuilt';
export type CustomBlockAccess = 'view' | 'use' | 'edit';
/**
 * R50 contract đề xuất cho backend Custom (Olivia khớp phía server):
 * {id, name, description, category mine|workspace|prebuilt, version,
 * definition {elements[]}, exposedProps[{key,label,type,default,
 * target}], thumbnail, updatedAt, owner, permissions{scope,access}}.
 * Frontend giữ thêm root (panel bọc elements) để render/instantiate;
 * adapter customBlocks.ts là chỗ duy nhất dịch root <-> definition.
 */
export interface CustomBlock {
  id: string;
  name: { vi: string; en: string };
  description?: { vi: string; en: string };
  category: CustomBlockCategory;
  version: number;
  /** Element gốc của nhóm (panel chứa definition.elements). */
  root: FormComponent;
  exposedProps: CustomExposedProp[];
  thumbnail?: string | null;
  updatedAt: string;
  owner: string;
  permissions: { scope: 'private' | 'workspace' | 'prebuilt';
    access: CustomBlockAccess };
  builtin?: boolean;
}
const prebuiltMeta = {
  category: 'prebuilt' as const, version: 1, builtin: true,
  updatedAt: '2027-01-01T00:00:00.000Z', owner: 'prebuilt',
  permissions: { scope: 'prebuilt' as const, access: 'use' as const },
};
export const STARTER_BLOCKS: CustomBlock[] = [
  {
    ...prebuiltMeta,
    id: 'borrower-info',
    name: { vi: 'Thông tin người vay', en: 'Borrower information' },
    description: { vi: 'Họ tên, CCCD, điện thoại, số tiền vay — mẫu Làm sẵn',
      en: 'Name, national ID, phone, loan amount — prebuilt sample' },
    exposedProps: [
      { key: 'amountLabel', label: { vi: 'Nhãn số tiền', en: 'Amount label' },
        type: 'text', default: 'Số tiền vay', target: 'loanAmount.label' },
      { key: 'amountRequired',
        label: { vi: 'Số tiền bắt buộc', en: 'Amount required' },
        type: 'boolean', default: true, target: 'loanAmount.required' },
    ],
    root: {
      id: 'block-borrower', type: 'panel',
      label: { vi: 'Thông tin người vay', en: 'Borrower information' },
      components: [
        { id: 'bb-name', type: 'text', dataPreset: 'borrowerName',
          label: { vi: 'Họ tên người vay', en: 'Borrower name' },
          variable: 'borrowerName', required: true, span: 6,
          placeholder: { vi: 'Nhập họ tên đầy đủ', en: 'Full name' },
          validations: [{ type: 'minLength', value: 3 }] },
        { id: 'bb-cccd', type: 'text', dataPreset: 'cccd',
          label: { vi: 'Số CCCD', en: 'National ID number' },
          variable: 'cccd', required: true, span: 6,
          masked: { mask: '0000 0000 0000', sensitive: true },
          validations: [{ type: 'pattern', pattern: '^\\d{12}$' }] },
        { id: 'bb-phone', type: 'text', dataPreset: 'phone',
          label: { vi: 'Số điện thoại', en: 'Phone number' },
          variable: 'phone', required: true, span: 6,
          validations: [{ type: 'pattern', pattern: '^0\\d{9}$' }] },
        { id: 'bb-amount', type: 'number', dataPreset: 'loanAmount',
          label: { vi: 'Số tiền vay', en: 'Loan amount' },
          variable: 'loanAmount', required: true, span: 6,
          currency: { code: 'VND', decimals: 0, min: '1000000' },
          validations: [{ type: 'min', value: 1000000 }] },
      ],
    },
  },
  {
    ...prebuiltMeta,
    id: 'record-summary',
    name: { vi: 'Hồ sơ tóm tắt', en: 'Record summary' },
    description: { vi: 'Mã hồ sơ, trạng thái, chi nhánh, số tiền — mẫu Làm sẵn',
      en: 'Record code, status, branch, amount — prebuilt sample' },
    exposedProps: [
      { key: 'statusLabel', label: { vi: 'Nhãn trạng thái', en: 'Status label' },
        type: 'text', default: 'Trạng thái', target: 'status.label' },
    ],
    root: {
      id: 'block-record', type: 'panel',
      label: { vi: 'Hồ sơ tóm tắt', en: 'Record summary' },
      components: [
        { id: 'br-code', type: 'text', disabled: true, span: 6,
          label: { vi: 'Mã hồ sơ', en: 'Record code' },
          variable: 'applicationCode' },
        { id: 'br-status', type: 'text', disabled: true, span: 6,
          label: { vi: 'Trạng thái', en: 'Status' }, variable: 'status' },
        { id: 'br-branch', type: 'text', disabled: true, span: 6,
          label: { vi: 'Chi nhánh', en: 'Branch' }, variable: 'branch' },
        { id: 'br-amount', type: 'number', disabled: true, span: 6,
          label: { vi: 'Số tiền', en: 'Amount' }, variable: 'amount',
          currency: { code: 'VND', decimals: 0 } },
      ],
    },
  },
  {
    ...prebuiltMeta,
    id: 'task-list-basic',
    name: { vi: 'Danh sách việc', en: 'Task list' },
    description: { vi: 'Lọc trạng thái + danh sách việc — mẫu Làm sẵn',
      en: 'Status filter + task list — prebuilt sample' },
    exposedProps: [
      { key: 'filterLabel', label: { vi: 'Nhãn lọc', en: 'Filter label' },
        type: 'text', default: 'Trạng thái việc', target: 'taskStatus.label' },
    ],
    root: {
      id: 'block-tasks', type: 'panel',
      label: { vi: 'Danh sách việc', en: 'Task list' },
      components: [
        { id: 'bt-filter', type: 'select', span: 6,
          label: { vi: 'Trạng thái việc', en: 'Task status' },
          variable: 'taskStatus',
          datasource: { type: 'static', options: [
            { label: { vi: 'Tất cả', en: 'All' }, value: 'all' },
            { label: { vi: 'Đang xử lý', en: 'In progress' },
              value: 'inProgress' },
            { label: { vi: 'Hoàn thành', en: 'Done' }, value: 'done' },
          ] } },
        { id: 'bt-list', type: 'list', span: 12,
          label: { vi: 'Việc cần làm', en: 'Tasks' }, variable: 'tasks',
          items: [
            { vi: 'Kiểm tra hồ sơ vay', en: 'Review loan record' },
            { vi: 'Gọi xác minh khách hàng', en: 'Call customer to verify' },
            { vi: 'Phê duyệt hạn mức', en: 'Approve credit limit' },
          ] },
      ],
    },
  },
  {
    ...prebuiltMeta,
    id: 'approval-record',
    name: { vi: 'Phê duyệt hồ sơ', en: 'Record approval' },
    description: { vi: 'Checklist kiểm tra, ghi chú, nút Duyệt/Từ chối — mẫu Làm sẵn',
      en: 'Checklist, note, Approve/Reject buttons — prebuilt sample' },
    exposedProps: [
      { key: 'noteLabel', label: { vi: 'Nhãn ghi chú', en: 'Note label' },
        type: 'text', default: 'Ghi chú phê duyệt', target: 'approvalNote.label' },
      { key: 'noteRequired',
        label: { vi: 'Ghi chú bắt buộc', en: 'Note required' },
        type: 'boolean', default: false, target: 'approvalNote.required' },
    ],
    root: {
      id: 'block-approval', type: 'panel',
      label: { vi: 'Phê duyệt hồ sơ', en: 'Record approval' },
      components: [
        { id: 'ba-check-docs', type: 'checkbox', span: 12,
          label: { vi: 'Đã kiểm tra đủ giấy tờ', en: 'Documents checked' },
          variable: 'approvalDocsChecked' },
        { id: 'ba-check-credit', type: 'checkbox', span: 12,
          label: { vi: 'Đã thẩm định khả năng trả nợ',
            en: 'Creditworthiness assessed' },
          variable: 'approvalCreditChecked' },
        { id: 'ba-note', type: 'textarea', span: 12,
          label: { vi: 'Ghi chú phê duyệt', en: 'Approval note' },
          variable: 'approvalNote',
          placeholder: { vi: 'Lý do duyệt / từ chối…',
            en: 'Reason to approve / reject…' } },
        { id: 'ba-approve', type: 'button', span: 6,
          label: { vi: 'Duyệt', en: 'Approve' },
          actions: [{ kind: 'assign', targetVariable: 'approvalStatus',
            expression: "'approved'" }] },
        { id: 'ba-reject', type: 'button', span: 6,
          label: { vi: 'Từ chối', en: 'Reject' },
          actions: [{ kind: 'assign', targetVariable: 'approvalStatus',
            expression: "'rejected'" }] },
      ],
    },
  },
  {
    ...prebuiltMeta,
    id: 'progress-sla',
    name: { vi: 'Tiến độ xử lý / SLA', en: 'Processing progress / SLA' },
    description: { vi: 'Thanh tiến độ, hạn xử lý, các mốc đã qua — mẫu Làm sẵn',
      en: 'Progress bar, deadline, milestones — prebuilt sample' },
    exposedProps: [
      { key: 'progressLabel',
        label: { vi: 'Nhãn tiến độ', en: 'Progress label' },
        type: 'text', default: 'Tiến độ xử lý', target: 'slaProgress.label' },
      { key: 'progressValue',
        label: { vi: 'Phần trăm tiến độ', en: 'Progress percent' },
        type: 'number', default: 65, target: 'slaProgress.value' },
    ],
    root: {
      id: 'block-sla', type: 'panel',
      label: { vi: 'Tiến độ xử lý / SLA', en: 'Processing progress / SLA' },
      components: [
        { id: 'bs-progress', type: 'textDisplay', span: 12,
          displayKind: 'progress', value: 65,
          label: { vi: 'Tiến độ xử lý', en: 'Processing progress' },
          variable: 'slaProgress' },
        { id: 'bs-deadline', type: 'date', disabled: true, span: 6,
          label: { vi: 'Hạn xử lý (SLA)', en: 'SLA deadline' },
          variable: 'slaDeadline' },
        { id: 'bs-status', type: 'text', disabled: true, span: 6,
          label: { vi: 'Trạng thái SLA', en: 'SLA status' },
          variable: 'slaStatus' },
        { id: 'bs-milestones', type: 'list', span: 12,
          label: { vi: 'Mốc đã qua', en: 'Milestones' },
          variable: 'slaMilestones',
          items: [
            { vi: 'Tiếp nhận hồ sơ', en: 'Record received' },
            { vi: 'Thẩm định', en: 'Assessment' },
            { vi: 'Chờ phê duyệt', en: 'Awaiting approval' },
          ] },
      ],
    },
  },
  {
    ...prebuiltMeta,
    id: 'documents-attachment',
    name: { vi: 'Tài liệu đính kèm', en: 'Attached documents' },
    description: { vi: 'Tải tệp lên + danh sách tài liệu — mẫu Làm sẵn',
      en: 'File upload + document list — prebuilt sample' },
    exposedProps: [
      { key: 'uploadLabel', label: { vi: 'Nhãn tải lên', en: 'Upload label' },
        type: 'text', default: 'Tệp đính kèm', target: 'attachments.label' },
      { key: 'uploadRequired',
        label: { vi: 'Bắt buộc đính kèm', en: 'Attachment required' },
        type: 'boolean', default: true, target: 'attachments.required' },
    ],
    root: {
      id: 'block-documents', type: 'panel',
      label: { vi: 'Tài liệu đính kèm', en: 'Attached documents' },
      components: [
        { id: 'bd-upload', type: 'file', span: 12, required: true,
          label: { vi: 'Tệp đính kèm', en: 'Attachments' },
          variable: 'attachments' },
        { id: 'bd-list', type: 'list', span: 12,
          label: { vi: 'Tài liệu đã nộp', en: 'Submitted documents' },
          variable: 'submittedDocuments',
          items: [
            { vi: 'CCCD (bản chụp)', en: 'National ID (copy)' },
            { vi: 'Sao kê lương 3 tháng', en: '3-month payslips' },
          ] },
      ],
    },
  }
];
/** Chuẩn hoá block cũ (localStorage R45, thiếu field contract). */
export function normalizeCustomBlock(raw: Partial<CustomBlock>
  & { root: FormComponent }): CustomBlock {
  return {
    id: raw.id ?? `block-${Date.now().toString(36)}`,
    name: raw.name ?? { vi: 'Block', en: 'Block' },
    description: raw.description,
    category: raw.category ?? (raw.builtin ? 'prebuilt' : 'mine'),
    version: raw.version ?? 1,
    root: raw.root,
    exposedProps: raw.exposedProps ?? [],
    thumbnail: raw.thumbnail ?? null,
    updatedAt: raw.updatedAt ?? new Date().toISOString(),
    owner: raw.owner ?? 'me',
    permissions: raw.permissions ?? { scope: 'private', access: 'edit' },
    builtin: raw.builtin,
  };
}
export function countBlockElements(block: CustomBlock): number {
  let count = 0;
  const walk = (node: FormComponent) => {
    count += 1;
    for (const list of childLists(node)) list.forEach(walk);
  };
  (block.root.components ?? []).forEach(walk);
  return count;
}
/** Gợi ý exposed props từ element con: nhãn/biến/mặc định/bắt buộc. */
export function suggestExposedProps(root: FormComponent): Array<{
  prop: CustomExposedProp; childLabel: string;
}> {
  const out: Array<{ prop: CustomExposedProp; childLabel: string }> = [];
  const walk = (node: FormComponent) => {
    if (node.variable) {
      const label = typeof node.label === 'string' ? node.label
        : node.label?.vi ?? node.variable;
      out.push({ childLabel: label, prop: {
        key: `${node.variable}Label`,
        label: { vi: `Nhãn ${label}`, en: `${label} label` },
        type: 'text', default: label, target: `${node.variable}.label` } });
      out.push({ childLabel: label, prop: {
        key: `${node.variable}Required`,
        label: { vi: `${label} bắt buộc`, en: `${label} required` },
        type: 'boolean', default: Boolean(node.required),
        target: `${node.variable}.required` } });
      if (node.defaultValue !== undefined) {
        out.push({ childLabel: label, prop: {
          key: `${node.variable}Default`,
          label: { vi: `Mặc định ${label}`, en: `${label} default` },
          type: typeof node.defaultValue === 'number' ? 'number' : 'text',
          default: node.defaultValue,
          target: `${node.variable}.defaultValue` } });
      }
    }
    for (const list of childLists(node)) list.forEach(walk);
  };
  (root.components ?? [root]).forEach(walk);
  return out;
}
/** Áp giá trị exposed prop vào element con đích (trả cây mới). */
export function applyExposedProp(instance: FormComponent,
  prop: CustomExposedProp, value: unknown): FormComponent {
  const clone = JSON.parse(JSON.stringify(instance)) as FormComponent;
  const dot = prop.target.lastIndexOf('.');
  const variable = prop.target.slice(0, dot);
  const property = prop.target.slice(dot + 1);
  const walk = (node: FormComponent) => {
    // Biến con có thể bị đổi tên khi instantiate (trùng) — khớp cả
    // dạng variable, variable2... qua values key gốc lưu ở ref.
    if (node.variable === variable
      || node.variable?.startsWith(`${variable}`)) {
      if (property === 'label') {
        node.label = { vi: String(value ?? ''), en: String(value ?? '') };
      } else if (property === 'required') {
        node.required = Boolean(value);
      } else if (property === 'defaultValue') {
        node.defaultValue = value as FormComponent['defaultValue'];
      } else if (property === 'placeholder') {
        node.placeholder = { vi: String(value ?? ''),
          en: String(value ?? '') };
      } else if (property === 'value') {
        // R52: exposed số (vd % tiến độ block SLA) ghi thẳng value.
        node.value = Number(value ?? 0);
      } else if (property === 'variable') {
        node.variable = String(value ?? node.variable);
      }
    }
    for (const list of childLists(node)) list.forEach(walk);
  };
  walk(clone);
  clone.customBlockRef = {
    ...(clone.customBlockRef ?? { blockId: '', version: 1 }),
    values: { ...(clone.customBlockRef?.values ?? {}),
      [prop.key]: value },
  };
  return clone;
}
/** Tách block thành element thường: bỏ pin/boundary, giữ cấu hình. */
export function detachBlock(instance: FormComponent): FormComponent {
  const clone = JSON.parse(JSON.stringify(instance)) as FormComponent;
  delete clone.customBlock;
  delete clone.customBlockRef;
  return clone;
}
/** Đóng gói component đang chọn thành block tái sử dụng. */
export function makeCustomBlock(
  component: FormComponent,
  name: string,
  options: { description?: string; exposedProps?: CustomExposedProp[];
    owner?: string } = {},
): CustomBlock {
  return {
    id: `block-${Date.now().toString(36)}`,
    name: { vi: name, en: name },
    description: options.description
      ? { vi: options.description, en: options.description } : undefined,
    category: 'mine', version: 1,
    root: JSON.parse(JSON.stringify(component)) as FormComponent,
    exposedProps: options.exposedProps ?? [],
    thumbnail: null, updatedAt: new Date().toISOString(),
    owner: options.owner ?? 'me',
    permissions: { scope: 'private', access: 'edit' },
  };
}
/** Nhân bản block vào canvas: id mới, biến không trùng cây hiện có. */
export function instantiateBlock(
  block: CustomBlock,
  existing: FormComponent[] = [],
): FormComponent {
  const clone = JSON.parse(JSON.stringify(block.root)) as FormComponent;
  const takenIds = collectIds(existing);
  const takenVars = new Set<string>();
  const collectVars = (list: FormComponent[]) => {
    for (const entry of list) {
      if (entry.variable) takenVars.add(entry.variable);
      for (const child of childLists(entry)) collectVars(child);
    }
  };
  collectVars(existing);
  const reassign = (node: FormComponent) => {
    let n = 1;
    while (takenIds.has(`c${n}`)) n += 1;
    node.id = `c${n}`;
    takenIds.add(node.id);
    if (node.variable) {
      let variable = node.variable;
      let k = 2;
      while (takenVars.has(variable)) {
        variable = `${node.variable}${k}`;
        k += 1;
      }
      node.variable = variable;
      takenVars.add(variable);
    }
    for (const list of childLists(node)) list.forEach(reassign);
  };
  reassign(clone);
  clone.customBlock = true;
  clone.customBlockRef = {
    blockId: block.id, version: block.version, category: block.category,
    exposedProps: JSON.parse(JSON.stringify(block.exposedProps ?? [])),
    values: Object.fromEntries((block.exposedProps ?? [])
      .map((prop) => [prop.key, prop.default])),
  };
  return clone;
}
/**
 * Tab inspector đã có cấu hình hay chưa (UI loop R17): chấm nhỏ
 * trên nhãn tab để người dùng thấy ngay tab nào đang chứa thiết
 * lập, không phải mở từng tab kiểm tra. Chỉ tính giá trị người
 * dùng thật sự đặt; tab Cơ bản không chấm vì luôn có nội dung.
 */
export type InspectorTabId = 'basic' | 'advanced' | 'condition'
  | 'datasource' | 'style' | 'validation' | 'event';
export function inspectorTabConfigured(
  component: FormComponent,
  tab: InspectorTabId,
): boolean {
  switch (tab) {
    case 'condition':
      return Boolean(component.visibleWhen || component.enabledWhen
        || component.requiredWhen);
    case 'validation':
      return Boolean(component.required
        || component.validations?.length);
    case 'datasource':
      return Boolean(component.datasource || component.recordBinding
        || component.assignmentTarget);
    case 'event':
      return Boolean(component.onChange?.length || component.onBlur?.length
        || component.onFocus?.length || component.onClick?.length
        || component.confirm
        || component.navigationUrl || component.actions?.length
        || component.events?.onRowSelect?.length
        || component.events?.onActionDone?.length
        || component.events?.onRecordSaved?.length
        || (component.responseMapping
          && Object.keys(component.responseMapping).length > 0));
    case 'style':
      return Boolean(component.style
        && Object.values(component.style).some(
          (value) => value !== undefined && value !== ''));
    case 'advanced':
      return Boolean(component.tooltip || component.description
        || component.labelPosition || component.tabIndex !== undefined
        || component.disabled || component.ignored);
    default:
      return false;
  }
}
/**
 * Diff thành phần cho modal Thay đổi (UI loop R12/R18): theo id,
 * đệ quy container/tab/bước. So sánh bỏ danh sách con để sửa một
 * trường con không đếm trùng cả container cha là "~Sửa"; nhãn tab/
 * bước vẫn tính vì giữ metadata section không kèm components.
 */
export interface ComponentDiff {
  added: FormComponent[];
  changed: { before: FormComponent; after: FormComponent }[];
  removed: FormComponent[];
}
function flattenForDiff(
  list: FormComponent[],
  into: Map<string, FormComponent>,
): Map<string, FormComponent> {
  for (const component of list) {
    into.set(component.id, component);
    if (component.components) flattenForDiff(component.components, into);
    if (component.detailComponents) {
      flattenForDiff(component.detailComponents, into);
    }
    for (const section of component.tabs ?? component.steps
      ?? component.sections ?? []) {
      flattenForDiff(section.components, into);
    }
  }
  return into;
}
function ownPropsKey(component: FormComponent): string {
  const rest: Record<string, unknown> = { ...component };
  delete rest.components;
  delete rest.detailComponents;
  delete rest.tabs;
  delete rest.steps;
  delete rest.sections;
  const sections = component.tabs ?? component.steps
    ?? component.sections ?? [];
  const sectionMeta = sections.map((section) => {
    const meta: Record<string, unknown> = { ...section };
    delete meta.components;
    return meta;
  });
  return JSON.stringify({ ...rest, sectionMeta });
}
export function diffComponents(
  beforeList: FormComponent[],
  afterList: FormComponent[],
): ComponentDiff {
  const before = flattenForDiff(beforeList, new Map());
  const after = flattenForDiff(afterList, new Map());
  const added: FormComponent[] = [];
  const changed: ComponentDiff['changed'] = [];
  const removed: FormComponent[] = [];
  for (const [id, component] of after) {
    const old = before.get(id);
    if (!old) added.push(component);
    else if (ownPropsKey(old) !== ownPropsKey(component)) {
      changed.push({ before: old, after: component });
    }
  }
  for (const [id, component] of before) {
    if (!after.has(id)) removed.push(component);
  }
  return { added, changed, removed };
}
/** Nhãn ngắn cho ô palette lưới icon+text; tên đầy đủ vẫn ở label/tooltip. */
const PALETTE_SHORT_LABELS: Partial<Record<ComponentType, { vi: string; en: string }>> = {
  text: { vi: 'Văn bản', en: 'Text' }, textarea: { vi: 'Văn bản dài', en: 'Textarea' },
  number: { vi: 'Số', en: 'Number' }, date: { vi: 'Ngày', en: 'Date' },
  password: { vi: 'Mật khẩu', en: 'Password' }, richText: { vi: 'Định dạng', en: 'Rich text' },
  signature: { vi: 'Chữ ký', en: 'Signature' }, slider: { vi: 'Thanh trượt', en: 'Slider' },
  file: { vi: 'Tệp', en: 'File' }, userPicker: { vi: 'Chọn người', en: 'User picker' },
  person: { vi: 'Người', en: 'Person' }, groupOfPeople: { vi: 'Nhóm', en: 'People group' },
  select: { vi: 'Danh sách chọn', en: 'Select' }, radio: { vi: 'Radio', en: 'Radio' },
  checkbox: { vi: 'Hộp kiểm', en: 'Checkbox' }, switch: { vi: 'Công tắc', en: 'Switch' },
  checkboxGroup: { vi: 'Nhóm chọn', en: 'Checkbox grp' },
  multiSelect: { vi: 'Chọn nhiều', en: 'Multi-select' },
  dataObjectSelect: { vi: 'Đối tượng', en: 'Data object' },
  serviceModelSelect: { vi: 'Dịch vụ', en: 'Service' },
  heading: { vi: 'Tiêu đề', en: 'Heading' }, label: { vi: 'Nhãn', en: 'Label' },
  divider: { vi: 'Đường kẻ', en: 'Divider' }, blankSpace: { vi: 'Trống', en: 'Blank' },
  image: { vi: 'Ảnh', en: 'Image' }, badge: { vi: 'Trạng thái', en: 'Badge' },
  progress: { vi: 'Tiến độ', en: 'Progress' }, alert: { vi: 'Cảnh báo', en: 'Alert' },
  textDisplay: { vi: 'Hiển thị', en: 'Text' }, textList: { vi: 'Danh sách chữ', en: 'Text list' },
  list: { vi: 'Danh sách', en: 'List' }, chart: { vi: 'Biểu đồ', en: 'Chart' },
  validationPanel: { vi: 'Kiểm tra', en: 'Validation' }, iframe: { vi: 'Nhúng', en: 'Iframe' },
  panel: { vi: 'Khung', en: 'Panel' }, tabs: { vi: 'Thẻ', en: 'Tabs' },
  wizard: { vi: 'Các bước', en: 'Wizard' }, accordion: { vi: 'Gập/mở', en: 'Accordion' },
  modal: { vi: 'Hộp thoại', en: 'Modal' }, subform: { vi: 'Mẫu phụ', en: 'Subform' },
  masterDetail: { vi: 'Chi tiết', en: 'Master-detail' },
  gridData: { vi: 'Bảng máy chủ', en: 'Server grid' },
  propertyGrid: { vi: 'Thuộc tính', en: 'Properties' },
  splitter: { vi: 'Chia khung', en: 'Splitter' },
  taskList: { vi: 'Việc', en: 'Tasks' }, processList: { vi: 'Quy trình', en: 'Processes' },
  caseList: { vi: 'Hồ sơ', en: 'Cases' }, queryTable: { vi: 'Truy vấn', en: 'Query table' },
  queryBuilder: { vi: 'Điều kiện', en: 'Filter' },
  dataObjectTable: { vi: 'Đối tượng', en: 'Data table' },
  serviceModelTable: { vi: 'Dịch vụ', en: 'Service table' },
  documentGallery: { vi: 'Tài liệu', en: 'Documents' }, pdfViewer: { vi: 'PDF', en: 'PDF' },
  ledgerHistory: { vi: 'Sổ cái', en: 'Ledger' },
  attachmentList: { vi: 'Đính kèm', en: 'Attachments' },
  imageGallery: { vi: 'Ảnh', en: 'Image gallery' },
  button: { vi: 'Nút', en: 'Button' }, link: { vi: 'Liên kết', en: 'Link' },
  actionButton: { vi: 'Hành động', en: 'Action' },
  createInstanceButton: { vi: 'Tạo hồ sơ', en: 'Create instance' },
  userEventListenerButton: { vi: 'Sự kiện', en: 'User event' },
  expressionButton: { vi: 'Biểu thức', en: 'Expression' },
  serviceButton: { vi: 'Gọi dịch vụ', en: 'Service call' },
  datatable: { vi: 'Bảng', en: 'Data table' }, kpi: { vi: 'KPI', en: 'KPI' },
  scopeDetail: { vi: 'Phạm vi', en: 'Scope' },
  'work-action': { vi: 'Thao tác', en: 'Work action' },
  record: { vi: 'Bản ghi', en: 'Record' },
  lookup: { vi: 'Tra cứu', en: 'Lookup' },
  tagbox: { vi: 'Thẻ chọn', en: 'Tag box' },
  treeSelect: { vi: 'Chọn cây', en: 'Tree select' },
  masked: { vi: 'Theo mẫu', en: 'Masked' },
  currency: { vi: 'Tiền tệ', en: 'Currency' },
  dateRange: { vi: 'Khoảng ngày', en: 'Date range' },
  savedView: { vi: 'Góc nhìn', en: 'Saved view' },
  activityTimeline: { vi: 'Hoạt động', en: 'Activity' },
  approvalChecklist: { vi: 'Phê duyệt', en: 'Approval' },
  importWizard: { vi: 'Nhập liệu', en: 'Import' },
  auditDiff: { vi: 'Đối chiếu', en: 'Audit diff' },
  notificationCenter: { vi: 'Thông báo', en: 'Notifications' },
  cardList: { vi: 'Thẻ', en: 'Cards' },
  smartInput: { vi: 'Nhập nhanh', en: 'Smart input' },
  barcode: { vi: 'Mã quét', en: 'Barcode' },
  mapPicker: { vi: 'Vị trí', en: 'Map' },
  unitDuration: { vi: 'Đơn vị', en: 'Unit' },
  codeEditor: { vi: 'Công thức', en: 'Code' },
  miniChart: { vi: 'Biểu đồ nhỏ', en: 'Mini chart' },
  orgChart: { vi: 'Sơ đồ tổ chức', en: 'Org chart' },
  chatThread: { vi: 'Trao đổi', en: 'Chat' },
  a11yToolbar: { vi: 'Trợ năng', en: 'Accessibility' },
  navigationBar: { vi: 'Điều hướng', en: 'Navigation' },
  commandBar: { vi: 'Thanh công cụ', en: 'Toolbar' },
  sidePanel: { vi: 'Panel bên', en: 'Side panel' },
  recordSummary: { vi: 'Tóm tắt', en: 'Summary' },
  mediaViewer: { vi: 'Phương tiện', en: 'Media' },
  operationsPanel: { vi: 'Vận hành', en: 'Operations' },
  allocationPanel: { vi: 'Phân bổ', en: 'Allocation' },
  rating: { vi: 'Đánh giá', en: 'Rating' },
  dynamicPanel: { vi: 'Nhóm lặp lại', en: 'Dynamic panel' },
  calculated: { vi: 'Tính toán', en: 'Calculated' },
  matrix: { vi: 'Ma trận', en: 'Matrix' },
  kanban: { vi: 'Giai đoạn', en: 'Kanban' },
  calendar: { vi: 'Lịch', en: 'Calendar' },
};
/**
 * Chữ hiển thị trên canvas: binding {{...}} được thay bằng giá trị mẫu
 * như preview/runtime (người dùng hiện tại), không bao giờ lộ biến hệ
 * thống thô (sổ tay §2/§4, finding form-page-qa-ui-2). Binding chưa biết
 * giá trị mẫu thì hiện "…" thay cho biểu thức.
 */
export function canvasDisplayText(text: string, currentUser?: string): string {
  return text.replace(/\{\{\s*([^}]+?)\s*\}\}/g, (_match, expr: string) => {
    const e = expr.trim();
    if (e === '$currentUser.id' || e === '$currentUser.name'
      || e === '$currentUser.username') {
      return currentUser || '…';
    }
    return '…';
  });
}

export function shortPaletteLabel(item: PaletteItem, locale: Locale): string {
  return PALETTE_SHORT_LABELS[item.type]?.[locale] ?? item.label[locale];
}
const PALETTE_ICONS: Partial<Record<ComponentType,string>> = {
  text:'T', textarea:'¶', number:'#', date:'▦', password:'••', richText:'B', signature:'✎', slider:'↔', file:'⇪',
  userPicker:'◎', person:'◎', groupOfPeople:'◎◎', select:'▾', radio:'◉', checkbox:'☑', switch:'⏻', checkboxGroup:'☑☑', multiSelect:'▾▾',
  heading:'H', label:'≡', divider:'—', blankSpace:'␣', image:'▣', badge:'◆', progress:'▰', alert:'!', textDisplay:'≡', textList:'☰', list:'☰', chart:'▥', validationPanel:'⚠', iframe:'▭',
  panel:'▢', tabs:'▤', wizard:'①', accordion:'≣', modal:'▣', subform:'⊞', masterDetail:'◧', splitter:'◫', gridData:'▦', propertyGrid:'≣',
  taskList:'☰', processList:'☰', caseList:'☰', queryTable:'▦', queryBuilder:'⧩', dataObjectTable:'▦', serviceModelTable:'▦', documentGallery:'▦', pdfViewer:'PDF', attachmentList:'⇪', imageGallery:'▦',
  button:'⬭', link:'↗', actionButton:'▶', createInstanceButton:'＋', userEventListenerButton:'⚡', expressionButton:'ƒx', serviceButton:'⇄', 'work-action':'⚡',
  dataObjectSelect:'▾', serviceModelSelect:'▾', datatable:'▦', kpi:'#', scopeDetail:'◧', record:'▤',
  lookup:'⌕', tagbox:'◇◇', treeSelect:'⑂', masked:'▭', currency:'₫', dateRange:'▦↔',
  savedView:'▤', activityTimeline:'≣', approvalChecklist:'☑', importWizard:'⇪', auditDiff:'⇄', notificationCenter:'◔',
  cardList:'▦', smartInput:'✎', barcode:'▥', mapPicker:'◎', unitDuration:'◷', codeEditor:'ƒx',
  miniChart:'◔', orgChart:'⑂', chatThread:'◍', a11yToolbar:'◎',
  rating:'★', dynamicPanel:'⊞+', calculated:'ƒx=', matrix:'▞', kanban:'▥', calendar:'▦', navigationBar:'☰', recordSummary:'◧', mediaViewer:'▣', operationsPanel:'☑', commandBar:'⌘', sidePanel:'◨', allocationPanel:'◫',
};
export function paletteIcon(type: ComponentType): string { return PALETTE_ICONS[type] ?? '▢'; }
function foldText(v:string):string{return v.toLowerCase().normalize('NFD').replace(/[\u0300-\u036f]/g,'').replace(/đ/g,'d');}
/** Từ người dùng hay gõ khác tên chính thức (dropdown, upload...). */
const PALETTE_SYNONYMS: Partial<Record<ComponentType,string>> = {
  select:'dropdown combobox o chon danh sach chon chon mot',
  multiSelect:'dropdown combobox chon nhieu',
  text:'textbox input o nhap chu',
  textarea:'textbox o nhap dai ghi chu',
  number:'input so',
  currency:'tien vnd money',
  date:'lich ngay thang calendar',
  file:'upload tai len dinh kem attachment',
  attachmentList:'upload tai len dinh kem attachment',
  checkbox:'o tich tick o chon hop kiem',
  switch:'cong tac bat tat toggle',
  radio:'chon mot nut chon radio',
  datatable:'bang table luoi grid datagrid data grid bang du lieu',
  gridData:'bang table luoi grid',
  queryTable:'bang table truy van',
  chart:'bieu do do thi',
  kpi:'chi so thong ke',
  heading:'tieu de title',
  button:'nut bam',
  image:'anh hinh picture',
  signature:'ky ten chu ky',
  panel:'khung nhom group card the',
  tabs:'tab the',
  subform:'bang con danh sach con',
  person:'nguoi dung nhan vien user',
  userPicker:'nguoi dung nhan vien user',
  rating:'danh gia sao rating diem hai long',
  dynamicPanel:'nhom lap lai nhom lap dynamic panel repeat them dong container lap',
  calculated:'tinh toan calculated bieu thuc cong thuc expression',
  matrix:'ma tran matrix bang nhap lieu hang cot danh gia muc do',
  alert:'canh bao alert', badge:'nhan trang thai badge',
  progress:'tien do progress', link:'lien ket link',
  commandBar:'toolbar thanh cong cu thanh lenh command bar menu nut hanh dong search tim kiem',
};
/** Tìm palette theo tên vi/en/type + từ đồng nghĩa, không dấu. */
export function searchPalette(query:string, modelType:'form'|'page'='form'): PaletteItem[] {
  const items=paletteFor(modelType);
  const q=foldText(query.trim()); if(!q) return items;
  return items.filter(i=>foldText(
    `${i.label.vi} ${i.label.en} ${i.type} ${PALETTE_SYNONYMS[i.type] ?? ''}`,
  ).includes(q));
}
export function paletteGroupOf(type:ComponentType):PaletteGroupId{
  return PALETTE_GROUPS.find(g=>g.types.includes(type))?.id ?? 'display';
}
/** Di chuyển component lên/xuống trong cùng danh sách cha. */
export function moveSibling(components:FormComponent[], id:string, direction:-1|1):FormComponent[]{
  const found=findParentList(components,id); if(!found) return components;
  const target=found.index+direction; if(target<0||target>=found.list.length) return components;
  const next=[...found.list]; const [item]=next.splice(found.index,1); next.splice(target,0,item);
  return applyList(components, found.parent?.id ?? null, found.tabIndex, next, found.listKey);
}
/** Breadcrumb component từ gốc tới id (để chọn lại tổ tiên). */
export function componentBreadcrumb(components:FormComponent[], id:string|null):FormComponent[]{
  if(!id) return []; const path=componentPath(components,id); if(!path) return [];
  return path.map(cid=>findComponent(components,cid)).filter((c):c is FormComponent=>Boolean(c));
}

/** Các danh sách con có nhãn (tabs/steps/sections) của một component. */
export type SectionListKey = 'tabs' | 'steps' | 'sections';

export function sectionListKey(component: FormComponent): SectionListKey | null {
  if (component.type === 'tabs') return 'tabs';
  if (component.type === 'wizard') return 'steps';
  if (component.type === 'accordion' || component.type === 'splitter') return 'sections';
  return null;
}

/**
 * ui-3: patch một mục tabs/wizard/accordion (label/visibleWhen/
 * enabledWhen/disabled/components) trả patch cho onPatch của builder;
 * null khi component không có section hoặc index ngoài phạm vi.
 * Không mutate input; field patch = undefined nghĩa là xoá điều kiện.
 */
export function patchSection(
  component: FormComponent, index: number, patch: Partial<FormTab>,
): Partial<FormComponent> | null {
  const key = sectionListKey(component);
  const sections = key ? component[key] : undefined;
  if (!key || !sections || index < 0 || index >= sections.length) {
    return null;
  }
  return {
    [key]: sections.map((section, i) => (i === index
      ? { ...section, ...patch } : section)),
  } as Partial<FormComponent>;
}

/** Mọi danh sách con trực tiếp của một component (panel/subform/modal:
 *  components; tabs/wizard/accordion: components của từng mục). */
export function childLists(component: FormComponent): FormComponent[][] {
  const lists: FormComponent[][] = [];
  if (component.components) lists.push(component.components);
  if (component.detailComponents) lists.push(component.detailComponents);
  for (const tab of component.tabs ?? []) lists.push(tab.components);
  for (const step of component.steps ?? []) lists.push(step.components);
  for (const section of component.sections ?? []) lists.push(section.components);
  return lists;
}

/** Container biến phẳng (con nằm cùng scope form): panel/tabs/wizard/
 *  accordion/modal. Subform là scope riêng. */
export function isFlatContainer(component: FormComponent): boolean {
  return component.type === 'panel' || component.type === 'tabs'
    || component.type === 'wizard' || component.type === 'accordion'
    || component.type === 'modal' || component.type === 'splitter'
    || component.type === 'sidePanel';
}

/** Áp dụng hàm lên mọi danh sách con, trả component mới (không mutate). */
function mapChildren(
  component: FormComponent,
  fn: (list: FormComponent[]) => FormComponent[],
): FormComponent {
  let next = component;
  if (component.components) {
    next = { ...next, components: fn(component.components) };
  }
  if (component.detailComponents) {
    next = { ...next, detailComponents: fn(component.detailComponents) };
  }
  const key = sectionListKey(component);
  if (key && component[key]) {
    next = {
      ...next,
      [key]: component[key]!.map((section) => ({
        ...section, components: fn(section.components),
      })),
    };
  }
  return next;
}

function collectIds(components: FormComponent[], into = new Set<string>()): Set<string> {
  for (const component of components) {
    into.add(component.id);
    for (const list of childLists(component)) {
      collectIds(list, into);
    }
  }
  return into;
}

export function uniqueId(components: FormComponent[], base = 'c'): string {
  const ids = collectIds(components);
  let n = components.length + 1;
  while (ids.has(`${base}${n}`)) {
    n += 1;
  }
  return `${base}${n}`;
}

/**
 * Variable phẳng cấp form: component thường + con của container phẳng
 * panel/tabs/wizard/accordion/modal (đệ quy) + chính subform (mảng).
 * Không gồm variable con của subform (scope riêng) và không gồm progress
 * (display đọc variable, không ghi payload). Component ignored vẫn tính
 * (giá trị còn trong form, điều kiện tham chiếu được, tên phải duy nhất).
 */
export function collectVariables(components: FormComponent[]): string[] {
  const variables: string[] = [];
  for (const component of components) {
    if (isFlatContainer(component)) {
      for (const list of childLists(component)) {
        variables.push(...collectVariables(list));
      }
    } else if (component.variable && !isDisplayComponent(component.type)) {
      variables.push(component.variable);
    }
  }
  return variables;
}

export function uniqueVariable(components: FormComponent[], base: string): string {
  const taken = new Set(collectVariables(components));
  if (!taken.has(base)) {
    return base;
  }
  let n = 2;
  while (taken.has(`${base}${n}`)) {
    n += 1;
  }
  return `${base}${n}`;
}

/**
 * Quy tắc lồng container: không lồng container nào trong subform (combo
 * của antd chỉ chứa form item, biến con của container phẳng phải nằm cấp
 * form nên không có nghĩa trong một dòng lặp). Subform trong container
 * phẳng (panel/tabs/wizard/accordion/modal) được phép.
 */
export function canInsertInto(
  parentType: ComponentType | null,
  childType: ComponentType,
): boolean {
  if (parentType === 'subform' || parentType === 'dynamicPanel') {
    return !isContainerComponent(childType);
  }
  if (parentType === 'masterDetail') {
    // Detail field chỉ là field hiển thị của dòng master, không container.
    return !isContainerComponent(childType);
  }
  return true;
}

const PLACEHOLDER_IMAGE_SRC = 'data:image/svg+xml;utf8,'
  + '%3Csvg xmlns=%22http://www.w3.org/2000/svg%22 width=%22320%22 height=%22120%22%3E'
  + '%3Crect width=%22320%22 height=%22120%22 fill=%22%2364748b%22/%3E'
  + '%3Ctext x=%2216%22 y=%2264%22 fill=%22white%22 font-size=%2220%22%3EImage%3C/text%3E'
  + '%3C/svg%3E';

/** Tạo component mặc định từ palette, id/variable không trùng với cây hiện có. */
export function createComponent(
  type: ComponentType,
  existing: FormComponent[] = [],
): FormComponent {
  const palette = PALETTE.find((item) => item.type === type);
  const label = palette
    ? { vi: palette.label.vi, en: palette.label.en }
    : { vi: type, en: type };
  const component: FormComponent = { id: uniqueId(existing), type, label };
  if (isDisplayComponent(type)) {
    switch (type) {
      case 'image':
        component.src = PLACEHOLDER_IMAGE_SRC;
        break;
      case 'badge':
        component.text = { vi: 'Nhãn', en: 'Badge' };
        component.level = 'info';
        break;
      case 'progress':
        component.value = 50;
        break;
      case 'panel':
        component.components = [{
          id: uniqueId([...existing, component]),
          type: 'text',
          label: { vi: 'Trường trong panel', en: 'Panel field' },
          variable: uniqueVariable(existing, 'panelField'),
        }];
        break;
      case 'tabs':
        component.tabs = [
          {
            key: 'tab-1',
            label: { vi: 'Tab 1', en: 'Tab 1' },
            components: [{
              id: uniqueId([...existing, component]),
              type: 'text',
              label: { vi: 'Trường tab 1', en: 'Tab 1 field' },
              variable: uniqueVariable(existing, 'tabField'),
            }],
          },
          { key: 'tab-2', label: { vi: 'Tab 2', en: 'Tab 2' }, components: [] },
        ];
        break;
      case 'wizard':
        component.wizard = {
          orientation: 'horizontal', allowJump: true, showProgress: true,
          validateOnNext: true,
        };
        component.steps = [
          {
            label: { vi: 'Bước 1', en: 'Step 1' },
            components: [{
              id: uniqueId([...existing, component]),
              type: 'text',
              label: { vi: 'Trường bước 1', en: 'Step 1 field' },
              variable: uniqueVariable(existing, 'stepField'),
            }],
          },
          { label: { vi: 'Bước 2', en: 'Step 2' }, components: [] },
        ];
        break;
      case 'accordion':
        component.sections = [
          {
            label: { vi: 'Mục 1', en: 'Section 1' },
            components: [{
              id: uniqueId([...existing, component]),
              type: 'text',
              label: { vi: 'Trường mục 1', en: 'Section 1 field' },
              variable: uniqueVariable(existing, 'sectionField'),
            }],
          },
          { label: { vi: 'Mục 2', en: 'Section 2' }, components: [] },
        ];
        break;
      case 'modal':
        component.triggerLabel = { vi: 'Mở dialog', en: 'Open dialog' };
        component.components = [{
          id: uniqueId([...existing, component]),
          type: 'text',
          label: { vi: 'Trường trong modal', en: 'Modal field' },
          variable: uniqueVariable(existing, 'modalField'),
        }];
        break;
      case 'alert':
        component.text = { vi: 'Nội dung cảnh báo', en: 'Alert message' };
        component.level = 'info';
        break;
      case 'actionButton':
        component.action = { kind: 'script', script: "status = 'done'" };
        break;
      case 'taskList':
        component.columns = [
          { name: 'name', label: { vi: 'Việc', en: 'Task' } },
          { name: 'assignee', label: { vi: 'Người thực hiện', en: 'Assignee' } },
          { name: 'dueDate', label: { vi: 'Hạn', en: 'Due date' } },
        ];
        component.maxRows = 10;
        break;
      case 'processList':
        component.columns = [
          { name: 'id', label: { vi: 'Process instance', en: 'Process instance' } },
          { name: 'processDefinitionKey', label: { vi: 'Định nghĩa', en: 'Definition' } },
          { name: 'name', label: { vi: 'Tên', en: 'Name' } },
          { name: 'startTime', label: { vi: 'Bắt đầu', en: 'Start time' } },
        ];
        component.maxRows = 10;
        break;
      case 'caseList':
        component.columns = [
          { name: 'id', label: { vi: 'Lượt chạy hồ sơ', en: 'Case instance' } },
          { name: 'caseDefinitionKey', label: { vi: 'Định nghĩa', en: 'Definition' } },
          { name: 'name', label: { vi: 'Tên', en: 'Name' } },
          { name: 'startTime', label: { vi: 'Bắt đầu', en: 'Start time' } },
        ];
        component.maxRows = 10;
        break;
      case 'queryTable':
        component.query = { source: 'dataObject', definitionKey: '', filters: [] };
        component.columns = [
          { name: 'id', label: { vi: 'ID', en: 'ID' } },
          { name: 'name', label: { vi: 'Tên', en: 'Name' } },
        ];
        component.maxRows = 10;
        break;
      case 'masterDetail':
        component.masterDetail = {
          layout: 'splitter', orientation: 'horizontal',
          sizes: [45, 55], minSizes: [25, 25],
          collapsible: [false, false], height: 420,
          searchFields: ['label', 'value'], rowKeyField: 'value',
        };
        component.pageSize = 10;
        component.datasource = {
          type: 'static',
          options: [
            { label: { vi: 'Mục 1', en: 'Item 1' }, value: 'item1' },
            { label: { vi: 'Mục 2', en: 'Item 2' }, value: 'item2' },
          ],
        };
        component.columns = [
          { name: 'label', label: { vi: 'Tên', en: 'Label' } },
          { name: 'value', label: { vi: 'Giá trị', en: 'Value' } },
        ];
        component.detailComponents = [
          {
            id: uniqueId([...existing, component]),
            type: 'text',
            label: { vi: 'Tên', en: 'Label' },
            variable: 'label',
          },
          {
            id: uniqueId([...existing, component], 'd'),
            type: 'text',
            label: { vi: 'Giá trị', en: 'Value' },
            variable: 'value',
          },
        ];
        break;
      case 'documentGallery':
        component.fileIds = [];
        component.previewType = 'gallery';
        component.openDocument = true;
        component.documentGallery = {
          layout: 'grid', filterByType: true, search: true,
          lightbox: true, pageSize: 12,
        };
        break;
      case 'ledgerHistory':
        component.ledgerHistory = { bookKey: 'main' };
        break;
      case 'pdfViewer':
        component.src = '';
        component.height = 480;
        break;
      case 'textDisplay':
        component.text = { vi: 'Nội dung hiển thị', en: 'Display text' };
        break;
      case 'textList':
        component.items = [
          { vi: 'Dòng 1', en: 'Item 1' },
          { vi: 'Dòng 2', en: 'Item 2' },
        ];
        break;
      case 'blankSpace':
        component.height = 24;
        break;
      case 'iframe':
        component.src = '';
        component.height = 400;
        break;
      case 'chart':
        component.chartType = 'bar';
        component.data = [
          { label: { vi: 'Mục A', en: 'A' }, value: 10 },
          { label: { vi: 'Mục B', en: 'B' }, value: 25 },
          { label: { vi: 'Mục C', en: 'C' }, value: 15 },
        ];
        break;
      case 'button':
        // Nút thường; thêm action (script/service) trong panel thuộc tính
        // hoặc JSON nếu muốn hành động như actionButton.
        break;
      case 'link':
        component.href = 'https://example.com';
        break;
      case 'list':
        component.items = [
          { vi: 'Mục 1', en: 'Item 1' },
          { vi: 'Mục 2', en: 'Item 2' },
        ];
        break;
      case 'createInstanceButton':
        component.instanceKind = 'process';
        component.definitionKey = '';
        break;
      case 'userEventListenerButton':
        component.planItemDefinitionId = '';
        component.caseInstanceIdVariable = 'caseInstanceId';
        break;
      case 'expressionButton':
        component.expression = "status = 'done'";
        break;
      case 'serviceButton':
        component.datasource = {
          type: 'serviceRegistry', serviceKey: '', operationKey: '',
        };
        break;
      case 'dataObjectTable':
        component.definitionKey = '';
        component.query = { source: 'dataObject', definitionKey: '', filters: [] };
        component.columns = [
          { name: 'id', label: { vi: 'ID', en: 'ID' } },
          { name: 'name', label: { vi: 'Tên', en: 'Name' } },
        ];
        component.maxRows = 10;
        break;
      case 'serviceModelTable':
        component.datasource = {
          type: 'serviceRegistry', serviceKey: '', operationKey: '',
        };
        component.columns = [
          { name: 'label', label: { vi: 'Tên', en: 'Label' } },
          { name: 'value', label: { vi: 'Giá trị', en: 'Value' } },
        ];
        component.maxRows = 10;
        break;
      case 'attachmentList':
        component.fileIds = [];
        break;
      case 'imageGallery':
        component.fileIds = [];
        component.height = 160;
        break;
      case 'activityTimeline':
        component.activityTimeline = {
          showActor: true,
          events: [
            { id: 'created', kind: 'info',
              title: { vi: 'Tạo hồ sơ', en: 'Case created' },
              at: '2026-12-24 09:00' },
            { id: 'approved', kind: 'success',
              title: { vi: 'Phê duyệt', en: 'Approved' },
              at: '2026-12-24 10:30' },
          ],
        };
        break;
      case 'auditDiff':
        component.auditDiff = {
          mode: 'audit-diff',
          entries: [
            { id: 'status', label: { vi: 'Trạng thái', en: 'Status' },
              before: 'Mới', after: 'Đang xử lý' },
            { id: 'assignee', label: { vi: 'Người xử lý', en: 'Assignee' },
              before: '—', after: 'Nhóm vận hành' },
          ],
        };
        break;
      case 'notificationCenter':
        component.notificationCenter = {
          allowMarkAll: true,
          items: [
            { id: 'n1', level: 'info', read: false,
              title: { vi: 'Việc mới được giao', en: 'New task assigned' },
              at: '2026-12-24 09:15' },
            { id: 'n2', level: 'warning', read: true,
              title: { vi: 'Sắp đến hạn', en: 'Due soon' },
              at: '2026-12-24 08:00' },
          ],
        };
        break;
      case 'splitter':
        component.splitter = {
          orientation: 'horizontal', sizes: [50, 50],
          minSizes: [20, 20], collapsible: [false, false], height: 420,
        };
        component.sections = [
          {
            label: { vi: 'Khung trái', en: 'Left pane' },
            components: [{
              id: uniqueId([...existing, component]),
              type: 'text',
              label: { vi: 'Trường khung trái', en: 'Left pane field' },
              variable: uniqueVariable(existing, 'leftField'),
            }],
          },
          {
            label: { vi: 'Khung phải', en: 'Right pane' },
            components: [{
              id: uniqueId([...existing, component], 'd'),
              type: 'text',
              label: { vi: 'Trường khung phải', en: 'Right pane field' },
              variable: uniqueVariable(existing, 'rightField'),
            }],
          },
        ];
        break;
      case 'datatable':
        component.pageDatasource = { type: 'tasks' };
        component.columns = [
          { name: 'name', label: { vi: 'Tên', en: 'Name' }, sortable: true },
          { name: 'assignee', label: { vi: 'Người xử lý', en: 'Assignee' } },
        ];
        component.exportCsv = true;
        break;
      case 'kpi':
        component.pageDatasource = { type: 'tasks' };
        component.aggregate = 'count';
        component.span = 4;
        break;
      case 'scopeDetail':
        component.scopeType = 'case';
        break;
      case 'work-action':
        component.actionKey = '';
        break;
      case 'record':
        component.recordBinding = { view: 'list', typeKey: '' };
        break;
      case 'miniChart':
        component.miniChart = {
          kind: 'gauge', min: 0, max: 100, unit: '%', showValues: true,
          points: [{ label: { vi: 'Đạt', en: 'Met' }, value: 72 }],
        };
        break;
      case 'orgChart':
        component.orgChart = {
          orientation: 'vertical', showPresence: true,
          nodes: [
            { id: 'lead', name: { vi: 'Trưởng nhóm', en: 'Team lead' },
              title: { vi: 'Quản lý', en: 'Manager' }, presence: 'online' },
            { id: 'member1', name: { vi: 'Thành viên 1', en: 'Member 1' },
              title: { vi: 'Chuyên viên', en: 'Specialist' },
              parentId: 'lead', presence: 'online' },
            { id: 'member2', name: { vi: 'Thành viên 2', en: 'Member 2' },
              title: { vi: 'Chuyên viên', en: 'Specialist' },
              parentId: 'lead', presence: 'away' },
          ],
        };
        break;
      case 'a11yToolbar':
        component.a11yToolbar = {
          fontScale: true, contrast: true, reducedMotion: true,
          focusHighlight: true, shortcutHelp: true, persist: true,
        };
        break;
      case 'kanban':
        component.kanban = { typeKey: '', cardFields: [] };
        break;
      case 'calendar':
        component.calendar = {
          typeKey: '', startField: 'startsAt', view: 'month',
        };
        component.height = 560;
        break;
      case 'recordSummary':
        component.recordSummary = {
          rating: 4.5, progress: 65, maxPeople: 5,
          fields: [
            { key: 'code', label: { vi: 'Mã', en: 'Code' }, value: 'HS-001' },
            { key: 'status', label: { vi: 'Trạng thái', en: 'Status' }, value: 'Đang xử lý' },
          ],
          people: [
            { id: 'owner', name: { vi: 'An Nguyễn', en: 'An Nguyen' },
              role: { vi: 'Phụ trách', en: 'Owner' }, presence: 'online' },
            { id: 'approver', name: { vi: 'Bình Trần', en: 'Binh Tran' },
              role: { vi: 'Phê duyệt', en: 'Approver' }, presence: 'away' },
          ],
          related: [
            { id: 'related-1', label: { vi: 'Hồ sơ liên quan', en: 'Related record' }, status: 'Đang mở' },
          ],
          activity: [
            { id: 'created', label: { vi: 'Tạo hồ sơ', en: 'Created' }, at: '2026-12-25 08:00' },
          ],
        };
        break;
      case 'commandBar':
        component.commandBar = {
          variant: 'toolbar', position: 'sticky-top', maxVisible: 6,
          searchVariable: 'keyword',
          items: [
            { id: 'create', label: { vi: 'Tạo mới', en: 'Create' },
              icon: 'plus', primary: true, priority: 100,
              action: { kind: 'customEvent', eventName: 'create' } },
            { id: 'search', label: { vi: 'Tìm kiếm', en: 'Search' },
              kind: 'search', icon: 'search', priority: 90 },
            { id: 'refresh', label: { vi: 'Tải lại', en: 'Refresh' },
              icon: 'refresh', action: { kind: 'refresh' } },
            { id: 'more', label: { vi: 'Thao tác khác', en: 'More actions' },
              kind: 'menu', icon: 'more', children: [
                { id: 'export', label: { vi: 'Xuất', en: 'Export' },
                  icon: 'download',
                  action: { kind: 'customEvent', eventName: 'export' } },
                { id: 'print', label: { vi: 'In', en: 'Print' },
                  icon: 'print',
                  action: { kind: 'customEvent', eventName: 'print' } },
              ] },
          ],
        };
        break;
      case 'sidePanel':
        // Panel bên chiếm cột hẹp mặc định (3/12); không seed span
        // thì layoutSpan=12 mà panel max-width 280 để dead-gap.
        component.span = 3;
        component.sidePanel = {
          side: 'left', width: 280, collapsible: true,
          defaultOpen: true, sticky: true,
        };
        component.components = [{
          id: uniqueId([...existing, component]), type: 'navigationBar',
          label: { vi: 'Điều hướng', en: 'Navigation' },
          variable: uniqueVariable(existing, 'navigation'),
          navigationBar: {
            mode: 'menu', orientation: 'vertical', variant: 'rail',
            maxVisible: 12,
            items: [
              { id: 'overview', label: { vi: 'Tổng quan', en: 'Overview' },
                icon: 'home', href: '#/work' },
              { id: 'records', label: { vi: 'Bản ghi', en: 'Records' },
                icon: 'file', href: '#/work' },
            ],
          },
        }];
        break;
      default:
        break;
    }
    return component;
  }
  component.variable = uniqueVariable(existing, palette?.variableBase ?? type);
  switch (type) {
    case 'select':
    case 'radio':
    case 'checkboxGroup':
    case 'multiSelect':
    case 'lookup':
    case 'tagbox':
      component.datasource = {
        type: 'static',
        options: [
          { label: { vi: 'Lựa chọn 1', en: 'Option 1' }, value: 'option1' },
          { label: { vi: 'Lựa chọn 2', en: 'Option 2' }, value: 'option2' },
        ],
      };
      break;
    case 'treeSelect':
      component.treeSelect = {
        treeOptions: [
          { label: { vi: 'Nhóm 1', en: 'Group 1' }, value: 'group1', children: [
            { label: { vi: 'Mục 1.1', en: 'Item 1.1' }, value: 'item11' },
            { label: { vi: 'Mục 1.2', en: 'Item 1.2' }, value: 'item12' },
          ] },
          { label: { vi: 'Nhóm 2', en: 'Group 2' }, value: 'group2', children: [
            { label: { vi: 'Mục 2.1', en: 'Item 2.1' }, value: 'item21' },
          ] },
        ],
      };
      break;
    case 'masked':
      component.masked = { mask: '0000 0000 0000' };
      break;
    case 'currency':
      component.currency = { code: 'VND', decimals: 0 };
      break;
    case 'dateRange':
      component.dateRange = {};
      break;
    case 'savedView':
      component.savedView = {
        allowSave: true,
        fields: [
          { name: 'status', label: { vi: 'Trạng thái', en: 'Status' } },
          { name: 'assignee', label: { vi: 'Người xử lý', en: 'Assignee' } },
        ],
        views: [
          { id: 'mine', label: { vi: 'Việc của tôi', en: 'My work' },
            filters: [{ field: 'assignee', operator: 'eq', value: 'me' }] },
          { id: 'open', label: { vi: 'Đang mở', en: 'Open' },
            filters: [{ field: 'status', operator: 'eq', value: 'open' }] },
        ],
      };
      break;
    case 'approvalChecklist':
      component.approvalChecklist = {
        steps: [
          { id: 'check-docs', required: true,
            label: { vi: 'Kiểm tra chứng từ', en: 'Check documents' } },
          { id: 'confirm-amount', required: true,
            label: { vi: 'Xác nhận số tiền', en: 'Confirm amount' } },
          { id: 'notify', label: { vi: 'Thông báo liên quan', en: 'Notify stakeholders' } },
        ],
      };
      break;
    case 'importWizard':
      component.importWizard = {
        maxRows: 1000, showJobCenter: true,
        fields: [
          { name: 'code', label: { vi: 'Mã', en: 'Code' }, required: true },
          { name: 'name', label: { vi: 'Tên', en: 'Name' }, required: true },
          { name: 'note', label: { vi: 'Ghi chú', en: 'Note' } },
        ],
      };
      break;
    case 'cardList':
      // Không thẻ mẫu giả: trống cho tới khi khai thẻ/nguồn dữ liệu.
      component.cardList = {
        layout: 'card', columns: 3, selectable: true, items: [],
      };
      break;
    case 'smartInput':
      component.smartInput = { kind: 'phone' };
      break;
    case 'barcode':
      component.barcode = { format: 'qr', showScanInput: true, size: 160 };
      break;
    case 'mapPicker':
      component.mapPicker = {
        centerLat: 10.7769, centerLng: 106.7009, spanDegrees: 0.05,
        height: 280,
      };
      break;
    case 'unitDuration':
      component.unitDuration = {
        mode: 'unit', min: 0, step: 1,
        units: [
          { label: { vi: 'Cái', en: 'Piece' }, value: 'piece' },
          { label: { vi: 'Kg', en: 'Kg' }, value: 'kg' },
          { label: { vi: 'Giờ', en: 'Hour' }, value: 'hour' },
        ],
      };
      break;
    case 'codeEditor':
      component.codeEditor = { kind: 'formula', rows: 8, refs: [] };
      break;
    case 'chatThread':
      component.chatThread = {
        participants: [], allowMention: true,
        maxMessages: 200, maxLength: 1000,
      };
      break;
    case 'navigationBar':
      component.navigationBar = {
        mode: 'filters', maxVisible: 5, multiSelect: true, clearable: true,
        items: [
          { id: 'open', label: { vi: 'Đang mở', en: 'Open' }, badge: '12',
            badgeTone: 'neutral' },
          { id: 'mine', label: { vi: 'Của tôi', en: 'Mine' } },
          { id: 'overdue', label: { vi: 'Quá hạn', en: 'Overdue' }, badge: '2',
            badgeTone: 'danger' },
          { id: 'done', label: { vi: 'Hoàn thành', en: 'Done' } },
        ],
      };
      break;
    case 'mediaViewer':
      component.mediaViewer = {
        layout: 'gallery', allowAnnotate: true, maxAnnotations: 50,
        items: [
          { id: 'sheet-1', kind: 'spreadsheet',
            title: { vi: 'Bảng tính', en: 'Spreadsheet' },
            rows: [['Mã', 'Tên', 'Số lượng'], ['HH-A', 'Hàng A', '8'],
              ['HH-B', 'Hàng B', '9']] },
          { id: 'doc-1', kind: 'document',
            title: { vi: 'Tài liệu', en: 'Document' } },
        ],
      };
      break;
    case 'operationsPanel':
      component.operationsPanel = {
        mode: 'jobs', selectable: true, maxVisible: 20,
        items: [
          { id: 'job-1', label: { vi: 'Nhập dữ liệu', en: 'Import' },
            status: 'running', progress: 65 },
          { id: 'job-2', label: { vi: 'Xuất báo cáo', en: 'Export report' },
            status: 'done', progress: 100 },
          { id: 'job-3', label: { vi: 'Đồng bộ', en: 'Sync' },
            status: 'pending', progress: 0 },
        ],
      };
      break;
    case 'allocationPanel':
      component.allocationPanel = { poolKey: 'pool-1' };
      break;
    case 'richText':
      component.richText = {
        toolbar: ['bold', 'italic', 'underline', 'heading2', 'bulletList',
          'orderedList', 'blockquote', 'link', 'undo', 'redo'],
        minHeight: 120,
      };
      break;
    case 'queryBuilder':
      component.queryBuilder = {
        maxDepth: 3, maxRules: 50, allowGroups: true,
        fields: [
          { name: 'status', label: { vi: 'Trạng thái', en: 'Status' },
            type: 'select',
            options: [
              { label: { vi: 'Mở', en: 'Open' }, value: 'open' },
              { label: { vi: 'Đóng', en: 'Closed' }, value: 'closed' },
            ] },
          { name: 'amount', label: { vi: 'Số tiền', en: 'Amount' },
            type: 'number' },
          { name: 'name', label: { vi: 'Tên', en: 'Name' }, type: 'text' },
        ],
      };
      break;
    case 'slider':
      component.min = 0;
      component.max = 100;
      component.step = 1;
      break;
    case 'userPicker':
      component.pickerKind = 'userGroup';
      break;
    case 'dataObjectSelect':
      component.datasource = { type: 'dataObject', definitionKey: '' };
      break;
    case 'serviceModelSelect':
      component.datasource = {
        type: 'serviceRegistry', serviceKey: '', operationKey: '',
      };
      break;
    case 'file':
      component.maxSize = 5_000_000;
      component.previewType = 'thumbnail';
      component.autoupload = true;
      component.allowDelete = 'newOnly';
      break;
    case 'gridData':
      component.query = { source: 'dataObject', definitionKey: '', filters: [] };
      component.columns = [
        { name: 'id', label: { vi: 'Mã', en: 'Code' }, sortable: true },
        { name: 'name', label: { vi: 'Tên', en: 'Name' }, sortable: true },
      ];
      component.gridData = { rowKeyField: 'id', searchFields: ['id', 'name'] };
      component.selectable = 'single';
      component.pageSize = 10;
      component.showTotal = true;
      break;
    case 'propertyGrid':
      component.propertyGrid = {
        columns: 1,
        fields: [
          {
            name: 'name', label: { vi: 'Tên', en: 'Name' },
            type: 'text', required: true,
            group: { vi: 'Chung', en: 'General' },
          },
          {
            name: 'quantity', label: { vi: 'Số lượng', en: 'Quantity' },
            type: 'number', min: 0,
            group: { vi: 'Chung', en: 'General' },
          },
          {
            name: 'active', label: { vi: 'Đang dùng', en: 'Active' },
            type: 'switch', group: { vi: 'Chung', en: 'General' },
          },
        ],
      };
      break;
    case 'rating':
      component.rating = { max: 5, allowHalf: false, showValue: true };
      component.defaultValue = 0;
      break;
    case 'dynamicPanel':
      component.repeat = true;
      component.repeatConfig = { minRows: 1, maxRows: 5 };
      component.components = [
        { id: uniqueId([...existing, component], 'c'), type: 'text',
          label: { vi: 'Tên', en: 'Name' }, variable: 'name',
          required: true, span: 6 },
        { id: uniqueId([...existing, component], 'd'), type: 'number',
          label: { vi: 'Số lượng', en: 'Quantity' },
          variable: 'quantity', span: 6 },
      ];
      break;
    case 'matrix':
      component.repeat = true;
      component.matrixConfig = {
        requireEachRow: true,
        rows: [
          { key: 'speed', label: { vi: 'Tốc độ xử lý', en: 'Speed' } },
          { key: 'quality', label: { vi: 'Chất lượng', en: 'Quality' } },
          { key: 'support', label: { vi: 'Hỗ trợ', en: 'Support' } },
        ],
        columns: [
          { key: 'score', label: { vi: 'Mức đánh giá', en: 'Rating' },
            cellType: 'radio', required: true,
            options: [
              { label: { vi: 'Kém', en: 'Poor' }, value: 'poor' },
              { label: { vi: 'Khá', en: 'Fair' }, value: 'fair' },
              { label: { vi: 'Tốt', en: 'Good' }, value: 'good' },
              { label: { vi: 'Rất tốt', en: 'Excellent' }, value: 'excellent' },
            ] },
          { key: 'note', label: { vi: 'Ghi chú', en: 'Note' },
            cellType: 'text' },
        ],
      };
      break;
    case 'calculated':
      component.displayKind = 'calculated';
      component.computed = 'amount * qty';
      component.readonly = true;
      break;
    case 'subform':
      component.repeat = true;
      component.components = [{
        id: uniqueId([...existing, component], 'c'),
        type: 'text',
        label: { vi: 'Tên', en: 'Name' },
        variable: 'name',
        required: true,
      }];
      break;
    default:
      break;
  }
  if (type === 'lookup') component.lookup = { allowClear: true };
  if (type === 'tagbox') component.tagbox = { allowCustom: false, maxTags: 20 };
  return component;
}

function clampIndex(index: number, length: number): number {
  return Math.max(0, Math.min(index, length));
}

/** Chèn component tại vị trí index (0..length), ngoài khoảng thì kẹp lại. */
export function insertComponent(
  components: FormComponent[],
  component: FormComponent,
  index: number,
): FormComponent[] {
  const at = clampIndex(index, components.length);
  return [...components.slice(0, at), component, ...components.slice(at)];
}

/**
 * Di chuyển component từ vị trí from tới vị trí đích to (vị trí cuối cùng
 * trong mảng kết quả). UI kéo-thả tính to từ điểm thả (trước/sau item).
 */
export function moveComponent(
  components: FormComponent[],
  from: number,
  to: number,
): FormComponent[] {
  if (from < 0 || from >= components.length) {
    return components;
  }
  const target = clampIndex(to, components.length - 1);
  if (target === from) {
    return components;
  }
  const next = [...components];
  const [moved] = next.splice(from, 1);
  next.splice(target, 0, moved);
  return next;
}

export interface DeployConfigIssue {
  componentId: string;
  label: string;
  message: string;
}

/**
 * R54: chặn deploy khi nguồn dữ liệu/hành động thiếu cấu hình bắt
 * buộc, lỗi tiếng Việt nêu đúng trường + chỗ sửa (trước đây deploy
 * vẫn qua hoặc backend trả 400 tiếng Anh thô). Quét đệ quy mọi cấp.
 */
export function deployConfigIssues(
  components: FormComponent[],
): DeployConfigIssue[] {
  const issues: DeployConfigIssue[] = [];
  const blank = (v: unknown) => typeof v !== 'string' || v.trim() === '';
  const walk = (list: FormComponent[]) => {
    for (const c of list) {
      const label = resolveLabel(c.label, 'vi') || c.variable || c.type;
      const ds = c.datasource as Record<string, unknown> | undefined;
      if (ds && typeof ds.type === 'string') {
        if (ds.type === 'dataObject' && blank(ds.definitionKey)
          && blank(c.definitionKey)) {
          issues.push({ componentId: c.id, label,
            message: `“${label}”: chưa chọn đối tượng dữ liệu `
              + '(Nguồn dữ liệu → Đối tượng dữ liệu).' });
        }
        if (ds.type === 'serviceRegistry'
          && (blank(ds.serviceKey) || blank(ds.operationKey))) {
          issues.push({ componentId: c.id, label,
            message: `“${label}”: chưa chọn dịch vụ/thao tác `
              + '(Nguồn dữ liệu → Service).' });
        }
        if (ds.type === 'masterData' && blank(ds.collectionKey)) {
          issues.push({ componentId: c.id, label,
            message: `“${label}”: chưa chọn bộ dữ liệu gốc `
              + '(Nguồn dữ liệu → Dữ liệu gốc).' });
        }
        if (ds.type === 'record' && blank(ds.typeKey)) {
          issues.push({ componentId: c.id, label,
            message: `“${label}”: chưa chọn loại bản ghi `
              + '(Nguồn dữ liệu → Bản ghi).' });
        }
        if (ds.type === 'dictionary'
          && (blank(ds.dictionaryKey) || blank(ds.typeName))) {
          issues.push({ componentId: c.id, label,
            message: `“${label}”: chưa chọn từ điển/loại mục `
              + '(Nguồn dữ liệu → Từ điển).' });
        }
        if (ds.type === 'registry' && blank(ds.sourceId)) {
          issues.push({ componentId: c.id, label,
            message: `“${label}”: chưa chọn nguồn đăng ký `
              + '(Nguồn dữ liệu → Nguồn đăng ký).' });
        }
      }
      // R59: type cũ typed select/table không có datasource vẫn phải
      // có key trần, nếu không deploy qua mà runtime trống lặng lẽ.
      const dsType = ds && typeof ds.type === 'string' ? ds.type : '';
      if ((c.type === 'dataObjectSelect' || c.type === 'dataObjectTable')
        && dsType !== 'dataObject' && blank(c.definitionKey)) {
        issues.push({ componentId: c.id, label,
          message: `“${label}”: chưa chọn đối tượng dữ liệu `
            + '(Nguồn dữ liệu → Đối tượng dữ liệu).' });
      }
      if ((c.type === 'serviceModelSelect'
          || c.type === 'serviceModelTable')
        && dsType !== 'serviceRegistry'
        && (blank(c.serviceKey) || blank(c.operationKey))) {
        issues.push({ componentId: c.id, label,
          message: `“${label}”: chưa chọn dịch vụ/thao tác `
            + '(Nguồn dữ liệu → Service).' });
      }
      // Select gốc khai key trần một nửa (serviceKey không operationKey
      // hoặc ngược lại) là cấu hình dở dang, chặn rõ thay vì im lặng.
      if (c.type === 'select' && dsType !== 'serviceRegistry'
        && blank(c.serviceKey) !== blank(c.operationKey)) {
        issues.push({ componentId: c.id, label,
          message: `“${label}”: chưa chọn đủ dịch vụ/thao tác `
            + '(Nguồn dữ liệu → Service).' });
      }
      const checkAction = (a: FormAction | undefined) => {
        if (!a) return;
        if (a.kind === 'service'
          && (blank(a.serviceKey) || blank(a.operationKey))) {
          issues.push({ componentId: c.id, label,
            message: `“${label}”: hành động gọi service chưa chọn `
              + 'dịch vụ/thao tác (Sự kiện).' });
        }
        if (a.kind === 'createInstance' && blank(a.definitionKey)
          && blank(c.definitionKey)) {
          issues.push({ componentId: c.id, label,
            message: `“${label}”: chưa chọn định nghĩa tạo hồ sơ `
              + '(Sự kiện).' });
        }
        a.onSuccess?.forEach(checkAction);
        a.onFailure?.forEach(checkAction);
      };
      checkAction(c.action);
      c.onChange?.forEach(checkAction);
      for (const list2 of childLists(c)) walk(list2);
    }
  };
  walk(components);
  return issues;
}

/** Tìm component theo id ở mọi cấp (subform/panel/tabs). */
export function findComponent(
  components: FormComponent[],
  id: string | null,
): FormComponent | null {
  if (!id) {
    return null;
  }
  for (const component of components) {
    if (component.id === id) {
      return component;
    }
    for (const list of childLists(component)) {
      const found = findComponent(list, id);
      if (found) {
        return found;
      }
    }
  }
  return null;
}

/** Đường id từ gốc tới component (địa chỉ đệ quy), null nếu không có. */
export function componentPath(
  components: FormComponent[],
  id: string,
): string[] | null {
  for (const component of components) {
    if (component.id === id) {
      return [component.id];
    }
    for (const list of childLists(component)) {
      const sub = componentPath(list, id);
      if (sub) {
        return [component.id, ...sub];
      }
    }
  }
  return null;
}

export interface ParentList {
  /** Component cha chứa danh sách; null = cấp gốc của form. */
  parent: FormComponent | null;
  /** Chỉ số mục khi cha là tabs/wizard/accordion. */
  tabIndex?: number;
  /** Danh sách con nào của cha (masterDetail: detailComponents). */
  listKey?: 'components' | 'detailComponents';
  list: FormComponent[];
  index: number;
}

/** Danh sách trực tiếp chứa component id (để sắp xếp/nhân bản đúng scope). */
export function findParentList(
  components: FormComponent[],
  id: string,
): ParentList | null {
  const search = (
    list: FormComponent[],
    parent: FormComponent | null,
    tabIndex?: number,
    listKey?: ParentList['listKey'],
  ): ParentList | null => {
    const index = list.findIndex((c) => c.id === id);
    if (index >= 0) {
      return { parent, tabIndex, listKey, list, index };
    }
    for (const component of list) {
      if (component.components) {
        const found = search(component.components, component);
        if (found) return found;
      }
      if (component.detailComponents) {
        const found = search(
          component.detailComponents, component, undefined, 'detailComponents');
        if (found) return found;
      }
      const key = sectionListKey(component);
      for (const [i, section] of (key ? component[key] ?? [] : []).entries()) {
        const found = search(section.components, component, i);
        if (found) return found;
      }
    }
    return null;
  };
  return search(components, null);
}

/** Thay một danh sách con (theo parentId/tabIndex) trong cây, không mutate. */
function applyList(
  components: FormComponent[],
  parentId: string | null,
  tabIndex: number | undefined,
  nextList: FormComponent[],
  listKey?: ParentList['listKey'],
): FormComponent[] {
  if (parentId === null) {
    return nextList;
  }
  return components.map((component) => {
    if (component.id === parentId) {
      const key = sectionListKey(component);
      if (key && tabIndex !== undefined) {
        return {
          ...component,
          [key]: (component[key] ?? []).map((section, i) => (i === tabIndex
            ? { ...section, components: nextList }
            : section)),
        };
      }
      return listKey === 'detailComponents'
        ? { ...component, detailComponents: nextList }
        : { ...component, components: nextList };
    }
    return mapChildren(component, (list) =>
      applyList(list, parentId, tabIndex, nextList, listKey));
  });
}

function listOf(
  components: FormComponent[],
  parentId: string | null,
  tabIndex?: number,
  listKey?: ParentList['listKey'],
): FormComponent[] | null {
  if (parentId === null) {
    return components;
  }
  const parent = findComponent(components, parentId);
  if (!parent) {
    return null;
  }
  const key = sectionListKey(parent);
  if (key) {
    return parent[key]?.[tabIndex ?? 0]?.components ?? null;
  }
  return listKey === 'detailComponents'
    ? parent.detailComponents ?? []
    : parent.components ?? [];
}

/**
 * Chèn component mới vào gốc hoặc vào container (subform/panel/tab cụ thể).
 * Vi phạm quy tắc lồng (canInsertInto) thì trả nguyên cây để UI báo lỗi.
 */
export function insertComponentAt(
  components: FormComponent[],
  component: FormComponent,
  parentId: string | null,
  index: number,
  tabIndex?: number,
  listKey?: ParentList['listKey'],
): FormComponent[] {
  const parent = parentId ? findComponent(components, parentId) : null;
  if (parentId && !parent) {
    return components;
  }
  if (!canInsertInto(parent?.type ?? null, component.type)) {
    return components;
  }
  const list = listOf(components, parentId, tabIndex, listKey);
  if (!list) {
    return components;
  }
  return applyList(
    components, parentId, tabIndex, insertComponent(list, component, index),
    listKey);
}

/**
 * Kéo component có sẵn tới vị trí chèn index trong danh sách đích
 * (gốc/container/tab). Chặn thả vào chính hậu duệ của nó và chặn lồng
 * container sai quy tắc; không hợp lệ thì trả nguyên cây.
 */
export function moveComponentTo(
  components: FormComponent[],
  id: string,
  parentId: string | null,
  index: number,
  tabIndex?: number,
  listKey?: ParentList['listKey'],
): FormComponent[] {
  const moving = findComponent(components, id);
  const from = findParentList(components, id);
  if (!moving || !from) {
    return components;
  }
  if (parentId && collectIds([moving]).has(parentId)) {
    return components;
  }
  const parent = parentId ? findComponent(components, parentId) : null;
  if (parentId && !parent) {
    return components;
  }
  if (!canInsertInto(parent?.type ?? null, moving.type)) {
    return components;
  }
  const sameList = (from.parent?.id ?? null) === parentId
    && (from.tabIndex ?? undefined) === (tabIndex ?? undefined)
    && (from.listKey ?? undefined) === (listKey ?? undefined);
  const without = removeComponent(components, id);
  const targetIndex = sameList && from.index < index ? index - 1 : index;
  return insertComponentAt(
    without, moving, parentId, targetIndex, tabIndex, listKey);
}

export function removeComponent(
  components: FormComponent[],
  id: string,
): FormComponent[] {
  return components
    .filter((c) => c.id !== id)
    .map((component) => mapChildren(component, (list) => removeComponent(list, id)));
}

function cloneWithNewIds(
  component: FormComponent,
  existing: FormComponent[],
): FormComponent {
  const clone: FormComponent = JSON.parse(JSON.stringify(component)) as FormComponent;
  const taken = collectIds(existing);
  const reassign = (node: FormComponent): void => {
    let n = 1;
    while (taken.has(`c${n}`)) {
      n += 1;
    }
    node.id = `c${n}`;
    taken.add(node.id);
    for (const list of childLists(node)) {
      list.forEach(reassign);
    }
  };
  reassign(clone);
  return clone;
}

/**
 * Nhân bản component ngay sau bản gốc trong cùng danh sách (gốc hoặc trong
 * container): id mới đệ quy; variable mới không trùng trong scope của nó
 * (con subform: scope anh em; còn lại: scope phẳng cấp form).
 */
export function duplicateComponent(
  components: FormComponent[],
  id: string,
): { components: FormComponent[]; duplicateId: string | null } {
  const found = findParentList(components, id);
  if (!found) {
    return { components, duplicateId: null };
  }
  const original = found.list[found.index];
  const clone = cloneWithNewIds(original, components);
  // Đổi variable duy nhất cho gốc và mọi field con phẳng: nhân bản
  // container không được trùng variable con với bản gốc. Con của
  // subform giữ tên (scope dòng riêng của bản sao), detail của
  // masterDetail giữ tên (field của dòng master).
  const inRowScope = found.parent?.type === 'subform'
    || found.parent?.type === 'masterDetail';
  const taken = new Set(inRowScope
    ? collectVariables(found.list)
    : collectVariables(components));
  const renameUnique = (node: FormComponent): void => {
    if (node.variable && !isDisplayComponent(node.type)) {
      let candidate = `${node.variable}Copy`;
      let n = 2;
      while (taken.has(candidate)) {
        candidate = `${node.variable}Copy${n}`;
        n += 1;
      }
      node.variable = candidate;
      taken.add(candidate);
    }
  };
  const renameTree = (node: FormComponent): void => {
    renameUnique(node);
    if (node.type === 'subform' || node.type === 'masterDetail') return;
    for (const list of childLists(node)) {
      list.forEach(renameTree);
    }
  };
  renameTree(clone);
  const nextList = insertComponent(found.list, clone, found.index + 1);
  return {
    components: applyList(
      components, found.parent?.id ?? null, found.tabIndex, nextList,
      found.listKey),
    duplicateId: clone.id,
  };
}

/** Cập nhật thuộc tính một component theo id ở mọi cấp; patch undefined = xóa field. */
export function updateComponent(
  components: FormComponent[],
  id: string,
  patch: Partial<FormComponent>,
): FormComponent[] {
  return components.map((component) => {
    if (component.id === id) {
      const next: Record<string, unknown> = { ...component };
      for (const [field, value] of Object.entries(patch)) {
        if (value === undefined) {
          delete next[field];
        } else {
          next[field] = value;
        }
      }
      return next as unknown as FormComponent;
    }
    return mapChildren(component, (list) => updateComponent(list, id, patch));
  });
}

// --- Dữ liệu nhập thử của preview -------------------------------------------
// Giữ dữ liệu đã nhập khi sửa thuộc tính (label/required/điều kiện...):
// chỉ giữ giá trị của component còn tồn tại với cùng id + variable + type.
// Đổi variable/type, xoá component, hoặc mở definition khác (key khác)
// thì giá trị tương ứng bị bỏ/reset.

export interface BoundComponentRef {
  id: string;
  variable: string;
  type: ComponentType;
}

/**
 * Component bind variable phẳng cấp form (container phẳng đệ quy, subform
 * là một biến). Component ignored bị loại khỏi payload submit nên mặc
 * định không tính; preview dữ liệu nhập thử truyền includeIgnored để giữ
 * giá trị đang nhập khi sửa thuộc tính.
 */
export function boundComponents(
  components: FormComponent[],
  includeIgnored = false,
): BoundComponentRef[] {
  const refs: BoundComponentRef[] = [];
  for (const component of components) {
    if (isFlatContainer(component)) {
      for (const list of childLists(component)) {
        refs.push(...boundComponents(list, includeIgnored));
      }
    } else if (component.variable && !isDisplayComponent(component.type)
      && (includeIgnored || !component.ignored)) {
      refs.push({ id: component.id, variable: component.variable, type: component.type });
    }
  }
  return refs;
}

/** Lọc values antd trả về (kèm outcome/__super...) còn biến của form. */
export function previewDataFromValues(
  values: Record<string, unknown>,
  schema: FormSchema,
): Record<string, unknown> {
  const data: Record<string, unknown> = {};
  for (const ref of boundComponents(schema.components, true)) {
    if (ref.variable in values) {
      data[ref.variable] = values[ref.variable];
    }
  }
  return data;
}

export function reconcilePreviewData(
  previousData: Record<string, unknown>,
  previousSchema: FormSchema | null,
  nextSchema: FormSchema,
): Record<string, unknown> {
  if (!previousSchema || previousSchema.key !== nextSchema.key) {
    return {};
  }
  const previousById = new Map(
    boundComponents(previousSchema.components, true).map((ref) => [ref.id, ref]));
  const data: Record<string, unknown> = {};
  for (const ref of boundComponents(nextSchema.components, true)) {
    const previous = previousById.get(ref.id);
    if (previous
      && previous.variable === ref.variable
      && previous.type === ref.type
      && ref.variable in previousData) {
      data[ref.variable] = previousData[ref.variable];
    }
  }
  return data;
}

/** Đọc một locale của LocalizedText (chuỗi trần coi như cả hai locale). */
export function localizedValue(
  text: LocalizedText | undefined,
  locale: Locale,
): string {
  if (text === undefined || text === null) {
    return '';
  }
  return typeof text === 'string' ? text : (text[locale] ?? '');
}

/** Ghi một locale, giữ nguyên locale còn lại; chuỗi trần được nâng thành {vi,en}. */
export function withLocalizedValue(
  text: LocalizedText | undefined,
  locale: Locale,
  value: string,
): LocalizedText {
  if (typeof text === 'string') {
    return { vi: text, en: text, [locale]: value };
  }
  return { ...(text ?? {}), [locale]: value };
}

/** Text đơn của nhãn: ưu tiên vi (label cũ), rồi en, rồi chuỗi trần. */
export function singleTextValue(text: LocalizedText | undefined): string {
  if (text === undefined || text === null) return '';
  return typeof text === 'string' ? text : (text.vi ?? text.en ?? '');
}

/** Ghi text đơn vào cả vi/en để renderer/seed cũ không vỡ;
 * khi có UI Dictionary sẽ thay bằng tham chiếu id. */
export function withSingleText(value: string): LocalizedText {
  return { vi: value, en: value };
}

// --- Điều kiện đơn giản cho panel thuộc tính -------------------------------
// Chỉ một phép so sánh: variable + toán tử + giá trị. Điều kiện phức tạp
// (and/or/not/in/gte/lte/chuỗi trần) không parse được thành dạng đơn giản
// thì panel hiển thị nguyên trạng và giữ nguyên nếu người dùng không sửa.

export type SimpleConditionOp = 'eq' | 'ne' | 'gt' | 'lt' | 'empty' | 'notEmpty';

export const SIMPLE_CONDITION_OPS: { op: SimpleConditionOp; label: string }[] = [
  { op: 'eq', get label() { return tr('form.eq'); } },
  { op: 'ne', get label() { return tr('form.ne'); } },
  { op: 'gt', get label() { return tr('form.gt'); } },
  { op: 'lt', get label() { return tr('form.lt'); } },
  { op: 'empty', get label() { return tr('form.emptyEmpty'); } },
  { op: 'notEmpty', get label() { return tr('form.notEmptyNotEmpty'); } },
];

export interface SimpleCondition {
  variable: string;
  op: SimpleConditionOp;
  /** Giá trị dạng text trong UI; buildSimpleCondition tự suy boolean/number. */
  value: string;
}

export function parseSimpleCondition(
  condition: Condition | undefined,
): SimpleCondition | null {
  if (!condition || typeof condition === 'string') {
    return null;
  }
  const node = condition as ConditionNode;
  if (node.op === 'empty' || node.op === 'notEmpty') {
    return { variable: node.variable, op: node.op, value: '' };
  }
  if (node.op === 'eq' || node.op === 'ne' || node.op === 'gt' || node.op === 'lt') {
    return { variable: node.variable, op: node.op, value: String(node.value) };
  }
  return null;
}

export function isComplexCondition(condition: Condition | undefined): boolean {
  return condition !== undefined && condition !== ''
    && parseSimpleCondition(condition) === null;
}

function coerceConditionValue(value: string): string | number | boolean {
  const trimmed = value.trim();
  if (trimmed === 'true') return true;
  if (trimmed === 'false') return false;
  if (trimmed !== '' && !Number.isNaN(Number(trimmed))) return Number(trimmed);
  return value;
}

export function buildSimpleCondition(simple: SimpleCondition): ConditionNode {
  if (simple.op === 'empty' || simple.op === 'notEmpty') {
    return { op: simple.op, variable: simple.variable };
  }
  return {
    op: simple.op,
    variable: simple.variable,
    value: coerceConditionValue(simple.value),
  };
}

// --- Outcome ----------------------------------------------------------------

export function createOutcome(existing: FormOutcome[]): FormOutcome {
  const taken = new Set(existing.map((o) => o.value));
  let n = existing.length + 1;
  while (taken.has(`outcome${n}`)) {
    n += 1;
  }
  return {
    value: `outcome${n}`,
    label: { vi: `Kết quả ${n}`, en: `Outcome ${n}` },
  };
}

export function updateOutcome(
  outcomes: FormOutcome[],
  index: number,
  patch: Partial<FormOutcome>,
): FormOutcome[] {
  return outcomes.map((outcome, i) => {
    if (i !== index) {
      // Chỉ một outcome primary: chọn primary mới thì bỏ primary cũ.
      return patch.primary ? { ...outcome, primary: undefined } : outcome;
    }
    const next: Record<string, unknown> = { ...outcome };
    for (const [field, value] of Object.entries(patch)) {
      if (value === undefined) {
        delete next[field];
      } else {
        next[field] = value;
      }
    }
    return next as unknown as FormOutcome;
  });
}

export function removeOutcome(outcomes: FormOutcome[], index: number): FormOutcome[] {
  return outcomes.filter((_, i) => i !== index);
}
