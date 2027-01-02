import { t as tr } from '../i18n';
import type {
  DateColumnConfig, NumericColumnConfig,
} from './columnFormat';

export type { DateColumnConfig, NumericColumnConfig };
// Schema form/page của mình (stencil-like) — nguồn sự thật.
// Adapter chuyển sang antd schema; đổi renderer sau này không đổi model này.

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
  | 'userPicker' | 'subform' | 'richText' | 'signature' | 'queryBuilder'
  | 'slider' | 'password' | 'checkboxGroup' | 'multiSelect'
  // Display-only: chỉ hiển thị, không vào payload submit. progress có thể
  // đọc variable (0-100) nhưng không ghi; panel/tabs/wizard/accordion/modal
  // là container, biến của component con nằm phẳng ở cấp form.
  | 'heading' | 'label' | 'divider' | 'image' | 'badge' | 'progress'
  | 'panel' | 'tabs' | 'wizard' | 'accordion' | 'modal'
  | 'alert' | 'actionButton' | 'chart' | 'validationPanel'
  // Parity +12: groupOfPeople bind variable (mảng group id);
  // 11 type còn lại display-only (documentGallery/pdfViewer/textDisplay
  // có thể đọc variable nhưng không ghi payload, như progress).
  | 'taskList' | 'processList' | 'caseList' | 'documentGallery'
  | 'pdfViewer' | 'queryTable' | 'blankSpace' | 'textDisplay'
  | 'textList' | 'groupOfPeople' | 'iframe' | 'masterDetail'
  // Parity +14 (tổng 59 gồm hidden): person/dataObjectSelect/
  // serviceModelSelect bind variable (chuỗi); 11 type còn lại display-only
  // (list/attachmentList/imageGallery có thể đọc variable nhưng không ghi
  // payload, như progress/documentGallery).
  | 'button' | 'link' | 'list' | 'person' | 'createInstanceButton'
  | 'userEventListenerButton' | 'expressionButton' | 'serviceButton'
  | 'dataObjectSelect' | 'dataObjectTable' | 'serviceModelSelect'
  | 'serviceModelTable' | 'attachmentList' | 'imageGallery'
  // Page-only (hợp nhất Page/Form): datatable generic + KPI + scope detail,
  // đăng ký palette dùng chung với cờ pageOnly, không hiện ở Form.
  | 'datatable' | 'kpi' | 'scopeDetail'
  // Action model (đợt 1): nút chạy action theo actionKey /
  // actiondefinitionkey:{key} (shape observed), form + page.
  | 'work-action'
  // Element bản ghi tối thiểu (field-first A2): không builder riêng,
  // chỉ field recordBinding tham chiếu model Design (loại bản ghi /
  // hành động / báo cáo / mẫu in) + runtime render component sẵn có.
  | 'record'
  // Element P0 đợt 1 lát A (own-decision, schema/adapter riêng):
  // lookup/tagbox/treeSelect chọn từ datasource đã đăng ký;
  // masked/currency/dateRange nhập liệu có định dạng. Giá trị:
  // lookup chuỗi, tagbox mảng chuỗi, treeSelect chuỗi|mảng chuỗi,
  // masked chuỗi thô, currency decimal string, dateRange {from,to}.
  | 'lookup' | 'tagbox' | 'treeSelect' | 'masked' | 'currency'
  | 'dateRange'
  // P0 desktop lát B: gridData/propertyGrid bind variable;
  // splitter là container hai pane (sections), biến con phẳng.
  | 'gridData' | 'propertyGrid' | 'splitter'
  // Element P1 cụm A workflow/data (own-decision, desktop): savedView/
  // approvalChecklist/importWizard bind variable; activityTimeline/
  // auditDiff/notificationCenter display-only (không vào payload).
  | 'savedView' | 'activityTimeline' | 'approvalChecklist'
  | 'importWizard' | 'auditDiff' | 'notificationCenter'
  // Element P1 cụm B layout/input (own-decision): cardList thẻ chọn
  // (giá trị chuỗi id thẻ, tắt selectable = chỉ hiển thị + ignored),
  // smartInput chuỗi theo kind, barcode chuỗi mã quét/nhập,
  // mapPicker {lat,lng,address}, unitDuration object theo mode,
  // codeEditor chuỗi formula/json/markdown.
  | 'cardList' | 'smartInput' | 'barcode' | 'mapPicker'
  | 'unitDuration' | 'codeEditor'
  // P1 cụm C viz/collab/a11y (own-decision): miniChart/orgChart/
  // a11yToolbar display (variable tuỳ chọn chỉ đọc như progress),
  // chatThread bind mảng tin nhắn (append ở runtime).
  | 'miniChart' | 'orgChart' | 'chatThread' | 'a11yToolbar'
  // P0 workflow desktop: kanban cột giai đoạn + lịch/lịch nguồn lực
  // trên bản ghi; display-only, chuyển thẻ/sự kiện ghi qua API bản
  // ghi (transition/update, rowVersion, phân quyền + lịch sử phía
  // server), không vào payload submit.
  | 'kanban' | 'calendar'
  // P1 bổ sung hợp nhất: navigationBar/mediaViewer/operationsPanel
  // bind variable; recordSummary display-only (nguồn thật tuỳ chọn).
  | 'navigationBar' | 'recordSummary' | 'mediaViewer'
  | 'operationsPanel'
  // Toolbar/navigation supplement (own-decision): commandBar là
  // toolbar/menubar hợp nhất theo variant; sidePanel là container
  // trái/phải, không tạo toolbar/menubar/leftPanel rời trùng shell.
  | 'commandBar' | 'sidePanel'
  // Allocation P0 (ADR-0014): panel pool/giữ chỗ/cấn trừ bind API thật,
  // display-only, không vào payload submit.
  | 'allocationPanel'
  // P0 ledger: lịch sử/số dư sổ cái display-only, bind book/account/template.
  | 'ledgerHistory'
  // R49 control gốc SurveyJS/Appsmith còn thiếu: rating nhập điểm,
  // dynamicPanel nhóm trường lặp thêm/xoá dòng, calculated biểu thức
  // chỉ đọc tự tính lại và bind biến kết quả.
  | 'rating' | 'dynamicPanel' | 'calculated'
  // R61 matrix nhập liệu hàng×cột kiểu SurveyJS: payload mảng dòng
  // [{row, <cột>: giá trị}], deploy serialize subform+repeat.
  | 'matrix';

export const DISPLAY_COMPONENT_TYPES: readonly ComponentType[] = [
  'heading', 'label', 'divider', 'image', 'badge', 'progress', 'panel', 'tabs',
  'wizard', 'accordion', 'modal', 'alert', 'actionButton', 'chart',
  'validationPanel', 'taskList', 'processList', 'caseList',
  'documentGallery', 'pdfViewer', 'queryTable', 'blankSpace',
  'textDisplay', 'textList', 'iframe', 'masterDetail',
  'button', 'link', 'list', 'createInstanceButton',
  'userEventListenerButton', 'expressionButton', 'serviceButton',
  'dataObjectTable', 'serviceModelTable', 'attachmentList', 'imageGallery',
  'datatable', 'kpi', 'scopeDetail', 'work-action', 'record', 'splitter',
  'activityTimeline', 'auditDiff', 'notificationCenter',
  'miniChart', 'orgChart', 'a11yToolbar',
  'kanban', 'calendar', 'recordSummary', 'commandBar', 'sidePanel',
  'allocationPanel',
  'ledgerHistory',
];

export const PAGE_ONLY_COMPONENT_TYPES: readonly ComponentType[] = [
  'datatable', 'kpi', 'scopeDetail',
];

export function isPageOnlyComponent(type: ComponentType): boolean {
  return PAGE_ONLY_COMPONENT_TYPES.includes(type);
}

export function isDisplayComponent(type: ComponentType): boolean {
  return DISPLAY_COMPONENT_TYPES.includes(type);
}

/** Container chứa component con: subform (scope riêng, repeat được),
 *  panel/tabs/wizard/accordion/modal (biến con phẳng ở cấp form). */
export const CONTAINER_COMPONENT_TYPES: readonly ComponentType[] = [
  'subform', 'panel', 'tabs', 'wizard', 'accordion', 'modal', 'masterDetail',
  'splitter', 'sidePanel', 'dynamicPanel',
];

export function isContainerComponent(type: ComponentType): boolean {
  return CONTAINER_COMPONENT_TYPES.includes(type);
}

export type BadgeLevel = 'info' | 'success' | 'warning' | 'danger';

/** Variant nút (antd Button type/danger). Mặc định 'default' = trắng. */
export type ButtonVariant = 'primary' | 'default' | 'danger' | 'dashed' | 'link' | 'text';
export type ButtonSize = 'small' | 'middle' | 'large';

export const BUTTON_VARIANTS: readonly ButtonVariant[] = [
  'primary', 'default', 'danger', 'dashed', 'link', 'text',
];
export const BUTTON_SIZES: readonly ButtonSize[] = ['small', 'middle', 'large'];

/** Style class định sẵn (CSS thật trong styles.css .flw-style-*).
 *  Không nhận class/CSS tùy ý từ definition. */
export const STYLE_CLASSES = [
  'card-shadow', 'muted', 'highlight', 'compact', 'bordered', 'rounded',
] as const;
export type StyleClass = (typeof STYLE_CLASSES)[number];

/** Styling an toàn cho component: màu hex (#rgb/#rrggbb/#rrggbbaa),
 *  align, viền/bo góc giới hạn, style class định sẵn. Backend validate
 *  cùng contract lúc deploy; renderer bỏ qua giá trị không hợp lệ. */
export interface ComponentStyle {
  background?: string;
  borderColor?: string;
  textColor?: string;
  borderWidth?: number;
  borderRadius?: number;
  align?: 'left' | 'center' | 'right';
  styleClass?: StyleClass;
  /** R57 style depth: chữ + khoảng cách từng cạnh + bóng/độ mờ. */
  fontSize?: number;
  fontWeight?: 400 | 500 | 600 | 700;
  paddingTop?: number;
  paddingRight?: number;
  paddingBottom?: number;
  paddingLeft?: number;
  marginTop?: number;
  marginBottom?: number;
  opacity?: number;
  shadow?: 'none' | 'sm' | 'md';
  /** R75 Appli Text B/I/U. */
  italic?: boolean;
  underline?: boolean;
  /** R81 button hover colors (hex, sanitized like base colors). */
  hoverBackground?: string;
  hoverTextColor?: string;
  hoverBorderColor?: string;
}

/** R57 chart series/axis/legend/format (kiểu Retool/Appsmith). */
export interface ChartConfig {
  seriesName?: string;
  legend?: boolean;
  legendPosition?: 'top' | 'bottom' | 'right';
  showValues?: boolean;
  valueFormat?: 'number' | 'currency' | 'percent' | 'compact';
  xLabel?: string;
  yLabel?: string;
  color?: string;
}

/** R57 hành động trên từng dòng bảng. */
export interface TableRowAction {
  label: string;
  kind: 'navigation' | 'event' | 'assign';
  /** navigation: mẫu URL {field}; event: tên sự kiện; assign: biến đích. */
  target?: string;
}

/** R57 cấu hình bảng: sort/filter/pagination mặc định + row action. */
export interface TableConfig {
  defaultSortField?: string;
  defaultSortDir?: 'asc' | 'desc';
  filterMode?: 'toolbar' | 'column' | 'none';
  paginationMode?: 'pager' | 'infinite' | 'none';
  rowActions?: TableRowAction[];
  /** R71 Appsmith/Retool: ô tìm kiếm toolbar (mặc định bật). */
  searchEnabled?: boolean;
  /** R71 mật độ dòng. */
  density?: 'compact' | 'default';
  /** R123 container dock/height như GridControl Form. */
  container?: GridContainerConfig;
  /** R136 đường kẻ grid: mặc định 'both' (ngang + dọc phân tách cột). */
  gridLines?: GridLines;
  /** R137 icon header cột: mặc định 'menu' (chỉ ⋮, trong menu có
   *  sort/filter/columns — không trùng phễu). */
  headerIconMode?: GridHeaderIconMode;
}

export interface FormTab {
  label: LocalizedText;
  components: FormComponent[];
  /** Khóa ổn định của tab (deep-link/biến active/badge); thiếu = tab-{n}. */
  key?: string;
  /** Badge tĩnh cạnh nhãn; ưu tiên hơn badgeVariable. */
  badgeText?: string;
  /** Biến form cấp badge: mảng = độ dài, số/chuỗi hiện nguyên. */
  badgeVariable?: string;
  /** Chỉ hiện tab khi user thuộc một trong các nhóm này. */
  permissionGroups?: string[];
  /** Cho đóng tab lúc chạy (chỉ khi tabConfig.type editable-card). */
  closable?: boolean;
  description?: LocalizedText;
  /** R120 icon cạnh nhãn tab (XAF detail tabs), cùng allowlist
   *  CommandIcon của Toolbar. */
  icon?: CommandIcon;
  /** Điều kiện hiện tab (backend tôn trọng khi submit: ẩn = loại biến con). */
  visibleWhen?: Condition;
  /** Bật khi điều kiện đúng; sai thì con chỉ đọc, không bắt required. */
  enabledWhen?: Condition;
  disabled?: boolean;
}

/** Cấu hình tab container doanh nghiệp (component type tabs). */
export interface TabConfig {
  position?: 'top' | 'bottom' | 'left' | 'right';
  type?: 'line' | 'card' | 'editable-card';
  size?: 'small' | 'middle' | 'large';
  /** Tab mở mặc định theo FormTab.key. */
  defaultTabKey?: string;
  /** Biến form giữ khóa tab đang mở (đọc lúc vào, ghi khi chuyển). */
  activeVariable?: string;
  /** Chỉ render nội dung tab khi mở lần đầu (mặc định render hết). */
  lazy?: boolean;
  /** Hủy nội dung tab khi rời tab (mất state con; mặc định giữ). */
  destroyInactive?: boolean;
  /** Cho đóng mọi tab (editable-card); từng tab ghi đè bằng closable. */
  closable?: boolean;
  /** Hiện nút thêm tab lúc chạy (editable-card). */
  addable?: boolean;
  centered?: boolean;
}

/** Một bước wizard / một mục accordion: biến con phẳng ở cấp form. */
export interface FormStepSection {
  label: LocalizedText;
  components: FormComponent[];
  visibleWhen?: Condition;
  enabledWhen?: Condition;
  disabled?: boolean;
  /** wizard: mô tả ngắn dưới tiêu đề bước (runtime + builder). */
  description?: LocalizedText;
}

/** Công cụ thanh định dạng richText (allowlist, khớp sanitizer server). */
export type RichTextTool =
  | 'bold' | 'italic' | 'underline' | 'strike' | 'heading2' | 'heading3'
  | 'bulletList' | 'orderedList' | 'blockquote' | 'codeBlock' | 'link'
  | 'undo' | 'redo';

/** Cấu hình richText: giá trị vẫn là chuỗi HTML đã sanitize phía server. */
export interface RichTextConfig {
  toolbar?: RichTextTool[];
  /** Giới hạn ký tự text thuần; server kiểm lại lúc nộp. */
  maxLength?: number;
  minHeight?: number;
  /** Che giá trị trong bản ghi kiểm toán như mật khẩu. */
  sensitive?: boolean;
}

export type QueryFieldType = 'text' | 'number' | 'date' | 'boolean' | 'select';

export type QueryOperator =
  | '=' | '!=' | '<' | '<=' | '>' | '>=' | 'contains' | 'beginsWith'
  | 'endsWith' | 'in' | 'notIn' | 'between' | 'null' | 'notNull';

export interface QueryField {
  name: string;
  label: LocalizedText;
  type: QueryFieldType;
  /** Thu hẹp operator cho phép; vắng = mặc định theo type. */
  operators?: QueryOperator[];
  options?: { label: LocalizedText; value: string | number }[];
}

/** Cấu hình queryBuilder: trường/operator là allowlist phía server. */
export interface QueryBuilderConfig {
  fields: QueryField[];
  maxDepth?: number;
  maxRules?: number;
  allowGroups?: boolean;
  sensitive?: boolean;
}

export interface QueryRule {
  field: string;
  operator: QueryOperator;
  value?: string | number | boolean | (string | number)[];
}

/** AST điều kiện canonical (giá trị biến queryBuilder). */
export interface QueryGroup {
  combinator: 'and' | 'or';
  not?: boolean;
  rules: (QueryRule | QueryGroup)[];
}

/** Cấu hình wizard (container các bước, biến con phẳng). */
export interface WizardConfig {
  orientation?: 'horizontal' | 'vertical';
  /** Cho nhảy tới bước đã qua bằng cách bấm tiêu đề bước. */
  allowJump?: boolean;
  showProgress?: boolean;
  /** Mặc định true: Next kiểm bước hiện tại trước khi qua. */
  validateOnNext?: boolean;
  nextLabel?: LocalizedText;
  backLabel?: LocalizedText;
}

/** Một rule validation cấu hình trên component (ngoài required/type-check
 *  sẵn có). custom: condition (cây điều kiện hoặc chuỗi biểu thức an toàn
 *  đọc biến + `value`) phải đúng thì mới hợp lệ. */
export interface ComponentValidation {
  type: 'pattern' | 'min' | 'max' | 'minLength' | 'maxLength'
    | 'email' | 'url' | 'custom';
  /** type pattern: regex (không kèm cờ). */
  pattern?: string;
  /** min/max/minLength/maxLength: ngưỡng số. */
  value?: number;
  /** type custom: điều kiện phải đúng. */
  condition?: ConditionNode | string;
  message?: LocalizedText;
}

export type ValidationType = ComponentValidation['type'];

export const VALIDATION_TYPES: readonly ValidationType[] = [
  'pattern', 'min', 'max', 'minLength', 'maxLength', 'email', 'url', 'custom',
];

/** Hành động của nút/input: script gán biểu thức an toàn (xem
 *  expression.parseAssignments), assign (targetVariable = expression),
 *  service/event/createInstance gọi backend, navigation chuyển trang,
 *  reload tải lại datasource của component đích. R107 model ứng dụng:
 *  menu chính là Page — openForm mở Form từ Page dạng modal/drawer
 *  (parameters = context record/biến truyền vào), exportReport xuất
 *  Report từ Page (parameters = filter context). Chuỗi actions[] chạy
 *  tuần tự, dừng khi lỗi. */
export interface FormAction {
  kind: 'script' | 'service' | 'event' | 'assign' | 'createInstance'
    | 'navigation' | 'reload' | 'openForm' | 'exportReport' | 'submit';
  /** openForm: key định nghĩa Form mở trong modal/drawer. */
  formKey?: string;
  /** submit: outcome chạy (mặc định primary), vd saveAndNew. */
  outcomeValue?: string;
  /** exportReport: key định nghĩa Report xuất từ Page. */
  reportKey?: string;
  /** openForm: cách trình bày (mặc định modal). */
  presentation?: 'modal' | 'drawer';
  /** exportReport: định dạng xuất (mặc định PDF, có preview). */
  exportFormat?: 'PDF' | 'XLSX' | 'DOCX' | 'HTML' | 'CSV';
  script?: string;
  serviceKey?: string;
  operationKey?: string;
  /** kind event: publish vào channel nội bộ (Channel/Event). */
  channelKey?: string;
  eventKey?: string;
  /** Tham số tĩnh gửi kèm operation (backend validator đã hỗ trợ). */
  parameters?: Record<string, unknown>;
  /** assign: biểu thức an toàn; createInstance/navigation cũng dùng
   *  navigationUrl riêng bên dưới. */
  expression?: string;
  /** assign: biến đích (trần hoặc $temp.x). */
  targetVariable?: string;
  /** reload: id component đích (datatable/select/list...). */
  targetComponentId?: string;
  /** createInstance: key định nghĩa + loại instance. */
  definitionKey?: string;
  instanceKind?: 'process' | 'case';
  /** navigation/createInstance: URL đích ({{...}} bind biến/$response). */
  navigationUrl?: string;
  /** service/event/createInstance: biến -> đường dẫn response
   *  (vd "id", "data.items[0].name"). */
  responseMapping?: Record<string, string>;
  /** R54 chaining kiểu Appsmith onSuccess/onFailure: chạy sau khi
   *  action này thành công/thất bại. Có onFailure thì lỗi được coi
   *  đã xử lý, chuỗi chính chạy tiếp. */
  onSuccess?: FormAction[];
  onFailure?: FormAction[];
}

export type FormActionKind = FormAction['kind'];

export const FORM_ACTION_KINDS: readonly FormActionKind[] = [
  'script', 'assign', 'service', 'event', 'createInstance', 'navigation',
  'reload', 'openForm', 'exportReport', 'submit',
];

export interface ChartPoint {
  label: LocalizedText;
  value: number;
}

/**
 * Vị trí nhãn ngữ nghĩa của FieldWrapper contract
 * (formspike/fieldWrapper.ts): 'hidden' ẩn nhãn nhìn thấy nhưng
 * vẫn giữ accessible name cho screen reader. Giá trị lạ bị
 * validator server chặn lúc deploy, renderer fallback 'top'.
 */
export type LabelPosition = 'top' | 'left' | 'hidden';

/** DOC-06 attachment (file) + documentGallery config. Defaults keep
 *  legacy single-file forms unchanged (see formspike/attachment.ts). */
export type AttachmentPreviewType =
  | 'none' | 'icon' | 'thumbnail' | 'list' | 'gallery';
export const ATTACHMENT_PREVIEW_TYPES: readonly AttachmentPreviewType[] = [
  'none', 'icon', 'thumbnail', 'list', 'gallery',
];
/** newOnly: only files not yet submitted; all: creator any file;
 *  none: no delete. Boolean legacy form maps true->all, false->none. */
export type AttachmentAllowDelete = 'newOnly' | 'all' | 'none';
export const ATTACHMENT_ALLOW_DELETE: readonly AttachmentAllowDelete[] = [
  'newOnly', 'all', 'none',
];
export type GalleryScopeType = 'task' | 'cmmn' | 'bpmn' | 'user';
export interface ContentQuery {
  scopeType?: GalleryScopeType;
  /** Empty / {{variable}} / variable name resolves to runtime scope. */
  scopeId?: string;
  definitionKeys?: string[];
  nameLike?: string;
  mimeType?: string;
}

/** Nhãn song ngữ: chuỗi trần (mọi locale) hoặc {vi, en}. */
export type Locale = 'vi' | 'en';
export type LocalizedText = string | { vi?: string; en?: string };

/** Chọn nhãn theo locale; thiếu bản dịch thì lùi về locale còn lại.
 * Builder hiện nhập 1 text ghi cả vi/en (tạm bỏ chọn ngôn ngữ, chờ
 * UI Dictionary); label cũ {vi,en} vẫn đọc đúng, ưu tiên vi khi sửa. */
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
/** Autocomplete dùng chung mọi nguồn: searchFields = trường nguồn khớp
 *  chuỗi gõ (mặc định mã/tên), fill = biến đích <- trường nguồn nạp khi
 *  chọn (vd productName <- name, unit <- unit, price <- price),
 *  limit = số gợi ý tối đa. parameters lọc phụ thuộc biến form. */
/** Enum hybrid: value/label + màu nền/chữ/icon mặc định từ
 *  dictionary/master data/static; properties override theo value. */
export interface EnumBadgeStyle {
  background?: string; color?: string; icon?: string;
}
export interface EnumOption {
  label: LocalizedText; value: string;
  background?: string; color?: string; icon?: string;
}

export interface AutocompleteFields {
  /** Hiện badge màu/icon trong dropdown + ô đã chọn. */
  showBadge?: boolean;
  /** Override badge theo value, thắng mặc định dictionary/master. */
  badgeStyles?: Record<string, EnumBadgeStyle>;
  searchFields?: string[];
  /** R124 cách khớp chuỗi gõ phía server (debounce + limit/paging):
   *  contains = LIKE %x% (mặc định, không dùng B-tree index thường,
   *  bảng lớn cần trigram/full-text), prefix/startsWith = LIKE x%
   *  (dùng được index), endsWith = LIKE %x, exact = =. */
  matchMode?: 'contains' | 'prefix' | 'startsWith' | 'endsWith' | 'exact';
  /** R116 lookup grid (DevExpress/Telerik): cột hiển thị trong
   *  dropdown listview/grid nhiều cột khi gõ autocomplete. */
  displayColumns?: { field: string; label: LocalizedText;
    width?: number; align?: 'left' | 'right' | 'center' }[];
  /** R125 vị trí popup autocomplete (designer cấu hình): auto neo
   *  trái-dưới tự lật khi tràn mép; bottomLeft/Right, topLeft/Right
   *  cố định. popupWidth px, clamp trong viewport. */
  popupPlacement?: 'auto' | 'bottomLeft' | 'bottomRight'
    | 'topLeft' | 'topRight';
  popupWidth?: number;
  fill?: Record<string, string>;
  limit?: number;
  parameters?: Record<string, unknown>;
  labelField?: string;
  valueField?: string;
}

export type Datasource =
  | { type: 'static'; options: EnumOption[];
      matchMode?: AutocompleteFields['matchMode'];
      showBadge?: boolean;
      badgeStyles?: Record<string, EnumBadgeStyle> }
  | ({ type: 'masterData'; collectionKey: string } & AutocompleteFields)
  | ({ type: 'serviceRegistry'; serviceKey: string; operationKey: string }
      & AutocompleteFields)
  | ({ type: 'dataObject'; definitionKey: string } & AutocompleteFields)
  | ({ type: 'dictionary'; dictionaryKey: string; typeName: string }
      & AutocompleteFields)
  | ({ type: 'record'; typeKey: string } & AutocompleteFields)
  | ({ type: 'registry'; sourceId: string; fields?: string[] }
      & AutocompleteFields);

/** Định dạng cũ ({kind: ...}) còn trong definition đã deploy trước đây. */
export type LegacyDatasource =
  | { kind: 'static'; options: EnumOption[] }
  | {
      kind: 'masterData'; collectionKey: string; labelField?: string;
      valueField?: string; parameters?: Record<string, unknown>;
    };

/** userPicker lấy từ /api/identity/users, /api/identity/groups, hoặc cả hai. */
export type PickerKind = 'user' | 'group' | 'userGroup';

/** queryTable: truy vấn backend POST /api/forms/query-table. */
export interface QueryFilter {
  field: string;
  operator: string;
  value: unknown;
}

export interface FormQuery {
  source: 'dataObject' | 'processVariables' | 'record';
  definitionKey?: string;
  filters: QueryFilter[];
}

/** Nguồn cập nhật giá trị của một field (field-first A2).
 *  static: giá trị tĩnh lúc khởi tạo (đồng bộ defaultValue);
 *  variable/expression: tự cập nhật, chỉ đọc (đồng bộ computed);
 *  record: nạp toàn bộ data của một bản ghi vào biến;
 *  recordField: nạp một trường của bản ghi, tự cập nhật khi
 *  recordId đổi. recordId lấy từ biến form (recordIdVariable)
 *  hoặc giá trị tĩnh/template {{variable}} (recordId). */
export type ValueSourceKind =
  | 'static' | 'variable' | 'record' | 'recordField' | 'expression'
  | 'system' | 'custom';

/** Nguồn hệ thống khai ngay trên field Trang mẫu/Biểu mẫu. */
export type SystemValueSource =
  | 'currentUser' | 'currentCase' | 'currentTask' | 'orgUnit'
  | 'process' | 'document';

export const SYSTEM_VALUE_SOURCES: readonly SystemValueSource[] = [
  'currentUser', 'currentCase', 'currentTask', 'orgUnit',
  'process', 'document',
];

/** Nguồn custom khai ngay trên field (không trang nguồn dữ liệu riêng). */
export type CustomValueSourceType =
  | 'recordType' | 'dataObject' | 'dataDictionary' | 'masterData'
  | 'service';

export const CUSTOM_VALUE_SOURCE_TYPES:
  readonly CustomValueSourceType[] = [
  'recordType', 'dataObject', 'dataDictionary', 'masterData',
  'service',
];

export interface ValueSource {
  kind: ValueSourceKind;
  /** kind static: giá trị tĩnh (số/chuỗi/boolean/JSON). */
  value?: unknown;
  /** kind variable: tên biến form nguồn. */
  variable?: string;
  /** kind expression: biểu thức an toàn như computed. */
  expression?: string;
  /** kind record/recordField: key loại bản ghi (model Design). */
  typeKey?: string;
  /** kind record/recordField: biến form chứa id bản ghi. */
  recordIdVariable?: string;
  /** kind record/recordField: id tĩnh hoặc {{variable}}. */
  recordId?: string;
  /** kind recordField/custom/system: tên trường nguồn. */
  field?: string;
  /** kind system: nguồn hệ thống. */
  source?: SystemValueSource;
  /** kind custom: loại nguồn custom. */
  sourceType?: CustomValueSourceType;
  /** kind custom: key nguồn (loại bản ghi/đối tượng/dịch vụ...). */
  sourceKey?: string;
  /** Móc sự kiện nối element làm mới giá trị: chọn dòng trên bảng,
   *  hành động bản ghi xong, chi tiết bản ghi lưu xong. */
  refreshOn?: RefreshTrigger[];
}

/** Sự kiện nối element bản ghi làm mới valueSource / chạy events. */
export type RefreshTrigger = 'rowSelect' | 'actionDone' | 'recordSaved';

export const REFRESH_TRIGGERS: readonly RefreshTrigger[] = [
  'rowSelect', 'actionDone', 'recordSaved',
];

export const VALUE_SOURCE_KINDS: readonly ValueSourceKind[] = [
  'static', 'variable', 'record', 'recordField', 'expression',
  'system', 'custom',
];

/** Mặt hiển thị của binding bản ghi trên element hiện có. */
export type RecordBindingView =
  | 'list' | 'detail' | 'action' | 'excelExport' | 'excelImport'
  | 'report' | 'print' | 'balances' | 'history' | 'kanban' | 'timeline';

/** Một nguồn của timeline hợp nhất: bản ghi loại typeKey mà trường
 *  tham chiếu referenceField trỏ tới bản ghi neo (vd khách hàng). */
export interface RecordTimelineSource {
  typeKey: string;
  referenceField: string;
  /** Trường tiêu đề mục; trống = name/subject/code đầu tiên có giá trị. */
  titleField?: string;
  /** Trường ngày xếp timeline; trống = updatedAt của bản ghi. */
  dateField?: string;
  /** Nhãn nguồn hiện trên chip; trống = nhãn loại bản ghi. */
  label?: LocalizedText;
}

/** Binding bản ghi gắn field trên element bảng/chi tiết/nút/link
 *  hiện có hoặc element `record` tối thiểu. Mọi đích đều là model
 *  Design mở được từ element (lối mở nhanh), không cấu hình sao
 *  chép định nghĩa vào form/page. */
/** Trường chi tiết khai trong recordBinding.fields (thứ tự hiển thị). */
export interface RecordBindingField {
  name: string;
  label?: LocalizedText;
  readOnly?: boolean;
}

/** Đầu vào khai kèm nút hành động (recordBinding.inputs). */
export interface RecordBindingInput {
  name: string;
  label?: LocalizedText;
  required?: boolean;
  validations?: ComponentValidation[];
}

export type RecordSelectable = 'none' | 'single' | 'multiple';
export type RecordDetailMode = 'view' | 'edit' | 'create';
/** Excel trực tiếp trên bảng: nút Xuất/Nhập trên thanh công cụ bảng. */
export type ExcelMode = 'export' | 'import' | 'both';

export interface RecordBinding {
  view: RecordBindingView;
  /** Key loại bản ghi; bắt buộc trừ view report. */
  typeKey?: string;
  /** Biến form chứa id bản ghi (detail/action/print/balances/history). */
  recordIdVariable?: string;
  /** Id bản ghi tĩnh hoặc {{variable}} khi không dùng biến riêng. */
  recordId?: string;
  /** view action: chỉ hiện hành động này; trống = mọi hành động khả dụng. */
  actionKey?: string;
  /** view report: key báo cáo bản ghi đã publish. */
  reportKey?: string;
  /** view print: key mẫu in; trống = mẫu đầu tiên khớp loại. */
  printTemplateKey?: string;
  /** view balances: trường biến động cần hiện số dư. */
  field?: string;
  /** view list: cột bảng (PageColumn dùng chung datatable). */
  columns?: PageColumn[];
  /** view list: trường tìm kiếm theo từ khoá. */
  searchFields?: string[];
  /** view list: biến form nhận id dòng đang chọn. */
  selectionVariable?: string;
  /** view list: số dòng mỗi trang. */
  pageSize?: number;
  /** view list: hiện tổng số bản ghi cạnh pager. */
  showTotal?: boolean;
  /** view list: cách chọn dòng. */
  selectable?: RecordSelectable;
  /** view list: embedded = grid trong Page, Page sở hữu toolbar/title/create. */
  chrome?: 'full' | 'embedded';
  hideRowActions?: boolean;
  /** R119: biến từ khoá do Toolbar của Page sở hữu; grid không hiện
   *  ô tìm kiếm riêng, lọc theo biến này. */
  searchVariable?: string;
  /** R119: ẩn ô tìm kiếm của grid (Toolbar Page đã có search). */
  hideSearch?: boolean;
  /** R137 view list: icon header cột, mặc định 'menu' (chỉ ⋮). */
  headerIconMode?: GridHeaderIconMode;
  /** view detail: trường hiện theo thứ tự; trống = mọi trường thấy được. */
  fields?: RecordBindingField[];
  /** view detail: view chỉ xem, edit sửa được, create tạo mới. */
  mode?: RecordDetailMode;
  /** view history: số mục lịch sử tối đa. */
  limit?: number;
  /** view action: đầu vào nhập kèm khi chạy hành động. */
  inputs?: RecordBindingInput[];
  /** view kanban: thứ tự cột trạng thái; trống = initialStatus +
   *  toStatus của transitions theo thứ tự khai. */
  statusOrder?: string[];
  /** view kanban: nhãn cột theo trạng thái (vd NEW -> Mới). */
  statusLabels?: Record<string, LocalizedText>;
  /** view kanban: trường tiêu đề thẻ; trống = name/subject/code. */
  titleField?: string;
  /** view kanban: trường phụ hiện trên thẻ (tối đa 3 dòng). */
  cardFields?: string[];
  /** view kanban: trường số cộng tổng trên đầu cột (vd giá trị). */
  sumField?: string;
  /** view timeline: các nguồn hợp nhất quanh bản ghi neo. */
  sources?: RecordTimelineSource[];
  /** view list: lọc cố định theo bản ghi neo (vd tab 360) — trường
   *  của loại này bằng giá trị biến form (id bản ghi đang chọn)
   *  hoặc giá trị tĩnh; biến rỗng thì bảng trống trung tính. */
  filter?: { field: string; valueVariable?: string; value?: string };
}

/** Móc nối element bản ghi: chuỗi FormAction như onChange (reload
 *  element đích được phép). */
export interface RecordComponentEvents {
  onRowSelect?: FormAction[];
  onActionDone?: FormAction[];
  onRecordSaved?: FormAction[];
}

/** Ghi đè một cột grid theo variable của component con. */
export interface GridColumnConfig {
  variable: string;
  label?: LocalizedText;
  width?: number;
  /** R126 kiểu UWP/MAUI/DevExpress: fixed px, auto theo nội dung,
   *  star chia phần còn lại theo tỉ lệ width (mặc định 1). */
  widthMode?: 'fixed' | 'auto' | 'star';
  minWidth?: number;
  maxWidth?: number;
  resizable?: boolean;
  pinned?: 'none' | 'left' | 'right';
  align?: 'left' | 'center' | 'right';
  /** Cộng tổng cột ở chân bảng. */
  total?: boolean;
  /** R138 cột date: format dd/MM/yyyy + showTime; thắng
   *  dateConfig của component con. Editor calendar cuối ô. */
  date?: DateColumnConfig;
  /** R138 cột số: kind integer/float/currency/percent +
   *  decimals + rounding; thắng numberConfig component con. */
  numeric?: NumericColumnConfig;
}

export type GridDirtyIndicatorStyle = 'triangle' | 'dot' | 'none';

export interface GridEditingConfig {
  bulkEdit?: boolean;
  fillHandle?: boolean;
  /** Legacy bật/tắt; dirtyIndicatorStyle ưu tiên hơn khi có. */
  dirtyIndicator?: boolean;
  /** Một loại chỉ báo đã sửa duy nhất cho cả ô và dòng. */
  dirtyIndicatorStyle?: GridDirtyIndicatorStyle;
  columnResize?: boolean;
}

export interface GridToolbarButtonConfig {
  enabled?: boolean;
  label?: LocalizedText;
  /** Hành động khi bấm; trống = hành vi mặc định của template
   *  (Lưu: nộp biểu mẫu, Huỷ: xoá thay đổi lưới, Thêm dòng: thêm). */
  actions?: FormAction[];
}
export interface GridToolbarConfig {
  /** Nút nhập file trên toolbar; kế thừa importable cũ khi trống. */
  import?: boolean;
  importLabel?: LocalizedText;
  importFormats?: ('csv' | 'tsv' | 'xlsx')[];
  addRow?: GridToolbarButtonConfig;
  save?: GridToolbarButtonConfig;
  cancel?: GridToolbarButtonConfig;
}
export interface GridKeyboardConfig {
  enterNext?: boolean;
  tabNext?: boolean;
  autoAddRow?: boolean;
}
export interface GridRowActionsConfig {
  label?: LocalizedText;
  delete?: boolean;
  duplicate?: boolean;
}

/** Grid master-detail trên subform repeat (chứng từ nhiều detail). */
/** R123 container GridControl kiểu DockPanel UWP/MAUI: designer
 *  chọn dock + chiều cao cố định/% form-page thay vì grid tự co
 *  theo nội dung. Áp cả lưới sửa Form lẫn GridControl Page. */
export interface GridContainerConfig {
  dock?: 'none' | 'fill' | 'top' | 'bottom' | 'left' | 'right';
  heightMode?: 'auto' | 'fixed' | 'percent';
  heightPx?: number;
  heightPercent?: number;
  widthPx?: number;
  widthPercent?: number;
  minHeightPx?: number;
  maxHeightPx?: number;
}

/** R130 preset theme học style Syncfusion (Material/Fluent) và
 *  DevExpress GridView; màu riêng bên dưới ghi đè preset. */
export type GridThemePreset =
  'default' | 'syncfusionMaterial' | 'syncfusionFluent' | 'devexpress';

/** R136 đường kẻ phân tách ô/cột grid (Syncfusion gridLines):
 *  both = ngang + dọc (mặc định), horizontal = chỉ kẻ dòng,
 *  vertical = chỉ kẻ cột, none = không kẻ trong (viền ngoài giữ). */
export type GridLines = 'both' | 'horizontal' | 'vertical' | 'none';

/** R137 icon header cột grid. Phễu và ⋮ trùng tính năng filter
 *  (menu ⋮ đã có Filter…), nên mặc định chỉ hiện một:
 *  menu = chỉ ⋮ sort/filter/columns (mặc định, gọn không trùng);
 *  filterOnly = chỉ phễu mở thẳng popup lọc;
 *  sortOnly = chỉ icon mũi tên lên/xuống (⇅) đảo chiều sort;
 *  both = phễu + ⋮ (kiểu Syncfusion/Excel cũ);
 *  none = không icon (sort vẫn bấm nhãn header). */
export type GridHeaderIconMode =
  'filterOnly' | 'sortOnly' | 'menu' | 'both' | 'none';

export interface GridStyleConfig {
  theme?: GridThemePreset;
  accentColor?: string;
  /** R136 mặc định 'both': border/dòng kẻ phân tách cột luôn hiện
   *  trừ khi designer chọn horizontal/none. */
  gridLines?: GridLines;
  /** R137 mặc định 'menu': chỉ ⋮, không trùng phễu filter. */
  headerIconMode?: GridHeaderIconMode;
  gridLineColor?: string;
  groupHeaderBackgroundColor?: string;
  groupHeaderColor?: string;
  borderRadius?: number;
  headerFontSize?: number;
  cellFontSize?: number;
  zebra?: boolean;
  oddRowColor?: string;
  evenRowColor?: string;
  headerBackgroundColor?: string;
  headerColor?: string;
  density?: 'compact' | 'comfortable';
  selectedRowColor?: string;
  hoverRowColor?: string;
  editingRowColor?: string;
  selectedCellColor?: string;
  selectedRowTextColor?: string;
  selectedBorderWidth?: number;
  selectedBorderColor?: string;
  /** Theme kiểu Syncfusion: nền toolbar + màu chỉ báo lọc header. */
  toolbarBackgroundColor?: string;
  filterIndicatorColor?: string;
}

/** R130 enterprise UI integration (logic R129): designer bật/tắt
 *  multi-sort (Shift+bấm header), lọc theo toán tử, đóng băng N dòng
 *  đầu, panel pivot tổng hợp. Mặc định bật multi-sort/operator/pivot,
 *  frozenRows mặc định 0. */
export interface GridEnterpriseConfig {
  multiSort?: boolean;
  operatorFilters?: boolean;
  frozenRows?: number;
  pivot?: boolean;
}

export interface SubformGridConfig {
  display?: 'cards' | 'grid';
  style?: GridStyleConfig;
  enterprise?: GridEnterpriseConfig;
  container?: GridContainerConfig;
  columns?: GridColumnConfig[];
  /** Cho nhập dòng từ CSV/TSV (dán hoặc file). Legacy của toolbar.import. */
  importable?: boolean;
  toolbar?: GridToolbarConfig;
  keyboard?: GridKeyboardConfig;
  rowActions?: GridRowActionsConfig;
  editing?: GridEditingConfig;
  minRows?: number;
  maxRows?: number;
  /** Binding child record: loại bản ghi detail + trường cha trên
   *  detail; lưu master kèm detail qua cùng payload biến form. */
  childTypeKey?: string;
  childParentField?: string;
}

/** lookup: tìm phía server qua datasource (không URL tùy ý trong
 *  schema — nguồn đã đăng ký, kiểm quyền/tenant ở backend). */
export interface LookupConfig {
  /** Số ký tự tối thiểu trước khi tìm (mặc định 0 = nạp gợi ý đầu). */
  minChars?: number;
  allowClear?: boolean;
  /** R47: tìm phía server khi gõ (Appsmith server-side filtering /
   *  SurveyJS lazy load); tắt = lọc danh sách đã nạp tại client. */
  serverSearch?: boolean;
  /** R47: biến trường cha phụ thuộc (tỉnh -> huyện): giá trị cha
   *  gửi kèm tham số lọc, cha đổi thì nạp lại + xoá giá trị con. */
  dependsOn?: string;
}

/** tagbox: chọn nhiều dạng thẻ; allowCustom cho nhập tag ngoài nguồn. */
export interface TagboxConfig {
  allowCustom?: boolean;
  maxTags?: number;
  maxTagLength?: number;
}

/** Một nút cây tĩnh của treeSelect (khi không dùng datasource). */
export interface TreeNodeOption {
  label: LocalizedText;
  value: string;
  disabled?: boolean;
  children?: TreeNodeOption[];
}

/** treeSelect: cây tĩnh treeOptions hoặc datasource dòng phẳng có
 *  trường cha parentField (mặc định parentId) trong raw row. */
export interface TreeSelectConfig {
  multiple?: boolean;
  checkable?: boolean;
  /** Chỉ cho chọn lá (node không có con). */
  onlyLeaf?: boolean;
  parentField?: string;
  treeOptions?: TreeNodeOption[];
  /** Bind graph dữ liệu generic (ADR-0013): cây nạp thật từ
   *  /api/data-graphs picker, resolve version hiệu lực theo asOf. */
  dataGraph?: TreeSelectDataGraphConfig;
}

/** Binding treeSelect -> graph dữ liệu versioned. */
export interface TreeSelectDataGraphConfig {
  graphKey: string;
  rootNodeKey: string;
  /** Loại quan hệ kỳ vọng (kiểm chứng hiển thị, server là nguồn thật). */
  relationType?: string;
  /** today = version hiệu lực hôm nay; fixed = pin ngày asOf. */
  asOfMode?: 'today' | 'fixed';
  asOf?: string;
  maxDepth?: number;
}

/** masked: mẫu nhập 0=số, A=chữ, *=chữ/số, còn lại literal.
 *  storeRaw (mặc định true) lưu chuỗi thô; sensitive che trong audit. */
export interface MaskedConfig {
  mask: string;
  placeholderChar?: string;
  storeRaw?: boolean;
  sensitive?: boolean;
}

/** currency: tiền lưu decimal string; code cố định hoặc chọn trong
 *  codes[] ghi vào biến anh em currencyVariable. min/max decimal string. */
export interface CurrencyConfig {
  code?: string;
  codes?: string[];
  currencyVariable?: string;
  decimals?: number;
  min?: string;
  max?: string;
  allowNegative?: boolean;
}

/** dateRange: {from,to} YYYY-MM-DD (showTime thêm THH:mm);
 *  fromVariable/toVariable là biến anh em gương hai đầu khi khai. */
export interface DateRangeConfig {
  showTime?: boolean;
  allowEmptyEnd?: boolean;
  maxDays?: number;
  fromVariable?: string;
  toVariable?: string;
}

/** savedView: góc nhìn đã lưu + chip lọc. Giá trị nộp là object lọc
 *  {viewId?, filters:[{field,operator,value}]}; field phải thuộc
 *  fields[] khi có khai (backend fail-closed). */
export type SavedViewOperator =
  | 'eq' | 'ne' | 'contains' | 'gt' | 'gte' | 'lt' | 'lte'
  | 'empty' | 'notEmpty';
export interface SavedViewFilter {
  field: string;
  operator: SavedViewOperator;
  value?: string;
}
export interface SavedViewField {
  name: string;
  label: LocalizedText;
  operators?: SavedViewOperator[];
}
export interface SavedViewDef {
  id: string;
  label: LocalizedText;
  filters: SavedViewFilter[];
}
export interface SavedViewConfig {
  views?: SavedViewDef[];
  fields?: SavedViewField[];
  allowSave?: boolean;
  maxFilters?: number;
}
export interface SavedViewValue {
  viewId?: string;
  filters: SavedViewFilter[];
}

/** activityTimeline: dòng thời gian hoạt động, display-only. */
export interface ActivityEvent {
  id: string;
  title: LocalizedText;
  description?: LocalizedText;
  actor?: string;
  at?: string;
  kind?: BadgeLevel;
}
/** activityTimeline: events là dữ liệu tĩnh trong cấu hình
 *  (own-decision, display-only), không phải lịch sử hoạt động thật. */
export interface ActivityTimelineConfig {
  events?: ActivityEvent[];
  maxItems?: number;
  showActor?: boolean;
}

/** approvalChecklist: bước phê duyệt + danh sách kiểm tra. Giá trị
 *  nộp là mảng trạng thái [{stepId, checked, note?}]; bước required
 *  chưa tích làm giá trị không hợp lệ khi nộp. Thẩm quyền
 *  (own-decision): bước có assignee chỉ actor/nhóm đó tích được,
 *  server đóng dấu checkedBy/checkedAt; không có actor thì đây là
 *  dữ liệu form tự khai, không phải sự thật quy trình phê duyệt. */
export interface ApprovalStep {
  id: string;
  label: LocalizedText;
  description?: LocalizedText;
  required?: boolean;
  assignee?: string;
}
export interface ApprovalChecklistConfig {
  steps?: ApprovalStep[];
  requireNote?: boolean;
}
export interface ApprovalChecklistItem {
  stepId: string;
  checked: boolean;
  note?: string;
  /** Server đóng dấu khi tích; client gửi bị ghi đè. */
  checkedBy?: string;
  checkedAt?: string;
}

/** importWizard: ánh xạ cột, xem trước, lỗi dòng và danh sách việc
 *  nhập. Giá trị nộp kèm rows (dữ liệu dòng theo tên cột) để server
 *  tính lại total/valid/error/status; counts client khai bị bỏ qua. */
export interface ImportField {
  name: string;
  label: LocalizedText;
  required?: boolean;
}
export interface ImportWizardConfig {
  fields?: ImportField[];
  maxRows?: number;
  allowErrors?: boolean;
  showJobCenter?: boolean;
}
export interface ImportWizardValue {
  fileName?: string;
  totalRows: number;
  validRows: number;
  errorRows: number;
  mapping: Record<string, string>;
  /** Dòng dữ liệu theo tên cột; server tính lại kết quả từ đây. */
  rows: Record<string, string>[];
  status: 'ready' | 'partial' | 'invalid';
}

/** auditDiff: so sánh/đối chiếu, display-only. mode quyết định cách
 *  đọc entries (trước/sau, quyền, chất lượng, trùng lặp). Entries là
 *  dữ liệu tĩnh trong cấu hình (own-decision), không phải bản ghi
 *  kiểm toán thật của hệ thống. */
export type AuditDiffMode =
  | 'audit-diff' | 'version-compare' | 'permission-preview'
  | 'data-quality' | 'duplicate';
export interface AuditDiffEntry {
  id: string;
  label: LocalizedText;
  before?: string;
  after?: string;
  detail?: LocalizedText;
  level?: BadgeLevel;
  score?: number;
}
export interface AuditDiffConfig {
  mode?: AuditDiffMode;
  entries?: AuditDiffEntry[];
  showUnchanged?: boolean;
}

/** notificationCenter: hộp thông báo, display-only; đánh dấu đã đọc
 *  là trạng thái phiên hiển thị, không ghi payload. Items là dữ liệu
 *  tĩnh trong cấu hình (own-decision), không phải hộp thư thật. */
export interface NotificationItem {
  id: string;
  title: LocalizedText;
  body?: LocalizedText;
  at?: string;
  level?: BadgeLevel;
  read?: boolean;
}
export interface NotificationCenterConfig {
  items?: NotificationItem[];
  maxItems?: number;
  allowMarkAll?: boolean;
}

/** Splitter hai pane: sizes/minSizes theo % (tổng 100), pane chứa
 *  component con ở sections[0]/sections[1], biến con phẳng cấp form. */
export type SplitterOrientation = 'horizontal' | 'vertical';
export interface SplitterConfig {
  orientation?: SplitterOrientation;
  sizes?: [number, number];
  minSizes?: [number, number];
  collapsible?: [boolean, boolean];
  height?: number;
}

/** gridData: bảng truy vấn phía server (POST /api/forms/query-table),
 *  chọn dòng ghi khoá dòng vào variable (mảng khi selectable multiple),
 *  fill nạp biến anh em từ dòng đang chọn như autocomplete. Cột ở
 *  columns, truy vấn ở query, cỡ trang ở pageSize. */
export interface GridDataConfig {
  selectable?: 'none' | 'single' | 'multiple';
  rowKeyField?: string;
  searchFields?: string[];
  fill?: Record<string, string>;
  showSearch?: boolean;
  /** Sửa ô/batch ngay trên bảng máy chủ: thay đổi staged tại client,
   *  Lưu batch ghi diff {updates, deletes} vào batchVariable (mặc
   *  định `<variable>Batch`) qua fill biến anh em để action/nộp biểu
   *  mẫu xử lý; lưu thẳng xuống nguồn dữ liệu cần contract backend. */
  editing?: {
    enabled?: boolean;
    /** Cột được sửa; trống = mọi cột không khai editable=false. */
    columns?: string[];
    batchVariable?: string;
  };
  /** Cuộn vô hạn thay pager (nạp thêm trang khi cuộn gần đáy). */
  infiniteScroll?: boolean;
  /** Trường cha cho tree grid (vd parentId); bật nút Cây ở runtime. */
  treeParentField?: string;
  /** Phân tích máy chủ (group/aggregate/checklist/filterTree/pivot/
   *  header-values/export/tree qua grid backend). Mặc định bật khi
   *  query máy chủ; đặt false để tính client trên dữ liệu đã cấp. */
  serverAnalysis?: boolean;
}

export type PropertyFieldType =
  | 'text' | 'number' | 'select' | 'switch' | 'date' | 'textarea'
  | 'password';
export const PROPERTY_FIELD_TYPES: readonly PropertyFieldType[] = [
  'text', 'number', 'select', 'switch', 'date', 'textarea', 'password',
];

/** Một thuộc tính trong propertyGrid: name là khoá trong object variable. */
export interface PropertyField {
  name: string;
  label?: LocalizedText;
  type?: PropertyFieldType;
  group?: LocalizedText;
  options?: EnumOption[];
  required?: boolean;
  readOnly?: boolean;
  /** Che trong audit như password (kể cả khi type không phải password). */
  sensitive?: boolean;
  /** Chỉ nhóm này thấy/sửa được; backend loại giá trị khi nộp trái quyền. */
  permissionGroups?: string[];
  min?: number;
  max?: number;
  placeholder?: LocalizedText;
}

/** propertyGrid MVP: lưới thuộc tính sửa được, bind một object variable. */
export interface PropertyGridConfig {
  fields: PropertyField[];
  columns?: 1 | 2;
}

/** masterDetail nâng cấp: layout splitter + truy vấn master phía server
 *  qua query (không khai masterDetail/query = hành vi cũ datasource). */
export interface MasterDetailConfig {
  layout?: 'splitter' | 'stacked';
  orientation?: SplitterOrientation;
  sizes?: [number, number];
  minSizes?: [number, number];
  collapsible?: [boolean, boolean];
  height?: number;
  searchFields?: string[];
  rowKeyField?: string;
  pageSize?: number;
  /** Lưu master+detail một giao dịch qua /grid/master-detail:
   *  definition chi tiết + trường cha trỏ về master. Thiếu = chỉ xem. */
  detailDefinitionKey?: string;
  detailParentField?: string;
}

/** Một thẻ của cardList: avatar chữ tắt / ảnh, badge, trạng thái,
 *  tiến độ 0-100. id là giá trị ghi vào variable khi chọn. */
export interface CardListItem {
  id: string;
  title: LocalizedText;
  subtitle?: LocalizedText;
  description?: LocalizedText;
  avatarText?: string;
  imageSrc?: string;
  badge?: LocalizedText;
  status?: BadgeLevel;
  progress?: number;
  disabled?: boolean;
}

/** cardList: bố cục thẻ/thư viện/đoạn; selectable=false chỉ hiển thị
 *  (builder đặt ignored để không vào payload, backend chặn giá trị). */
export interface CardListConfig {
  layout?: 'card' | 'gallery' | 'section';
  columns?: 1 | 2 | 3 | 4;
  selectable?: boolean;
  items?: CardListItem[];
}

export type SmartInputKind =
  | 'phone' | 'email' | 'address' | 'otp' | 'segmented' | 'color';

/** smartInput: một trường chuỗi theo kind. phone chuẩn hoá VN
 *  (+84/0 + 9 số, đầu 3/5/7/8/9); otp đúng otpLength chữ số;
 *  segmented chọn trong options; color #rrggbb (swatches tuỳ chọn). */
export interface SmartInputConfig {
  kind: SmartInputKind;
  otpLength?: number;
  options?: EnumOption[];
  swatches?: string[];
  maxLength?: number;
}

/** barcode: hiển thị QR svg (adapter antd QRCode) hoặc
 *  mã vạch Code39-subset svg tự vẽ từ displayValue/biến; ô quét/nhập ghi
 *  chuỗi vào variable. pattern tuỳ chọn kiểm mã quét (regex). */
/** pattern tối đa 200 ký tự, cấm lượng hoá lồng nhau/backreference
 *  (chống ReDoS); server kiểm lại và giới hạn bước khớp. */
export interface BarcodeConfig {
  format?: 'qr' | 'barcode';
  displayValue?: string;
  showScanInput?: boolean;
  pattern?: string;
  size?: number;
}

/** mapPicker: chọn toạ độ trên lưới toạ độ tự vẽ (không tile/CDN
 *  ngoài) quanh tâm center với bán kính span độ; địa chỉ nhập tay. */
export interface MapPickerConfig {
  centerLat?: number;
  centerLng?: number;
  spanDegrees?: number;
  requireAddress?: boolean;
  height?: number;
}

export type UnitDurationMode = 'unit' | 'duration' | 'recurring';

/** unitDuration: unit {quantity,unit} chọn trong units;
 *  duration {amount,unit minute|hour|day|week};
 *  recurring {frequency,interval,weekdays?,time?,endDate?}. */
export interface UnitDurationConfig {
  mode: UnitDurationMode;
  units?: { label: LocalizedText; value: string }[];
  min?: number;
  max?: number;
  step?: number;
}

export type CodeEditorKind = 'formula' | 'json' | 'markdown';

/** codeEditor: chuỗi formula/json/markdown. formula chỉ tham chiếu
 *  biến trong refs (khi khai) + hàm an toàn; json phải parse được;
 *  markdown xem trước đã khử HTML. rows = chiều cao ô soạn. */
export interface CodeEditorConfig {
  kind: CodeEditorKind;
  refs?: string[];
  rows?: number;
  maxLength?: number;
  showPreview?: boolean;
}

/** miniChart: biểu đồ nhỏ tĩnh/biến tham chiếu, không vào payload.
 *  points dùng chung ChartPoint; gauge lấy điểm đầu hoặc biến số.
 *  Điểm tĩnh là dữ liệu cấu hình (own-decision), không phải số đo thật. */
export type MiniChartKind = 'gauge' | 'sparkline' | 'heatmap' | 'funnel';
export const MINI_CHART_KINDS: readonly MiniChartKind[] = [
  'gauge', 'sparkline', 'heatmap', 'funnel',
];
export interface MiniChartConfig {
  kind?: MiniChartKind;
  points?: ChartPoint[];
  min?: number;
  max?: number;
  unit?: string;
  showValues?: boolean;
  height?: number;
}

export type PresenceState = 'online' | 'away' | 'offline';
export const PRESENCE_STATES: readonly PresenceState[] = [
  'online', 'away', 'offline',
];

/** Một người trong orgChart; parentId trống = gốc, id duy nhất. */
export interface OrgChartNode {
  id: string;
  name: LocalizedText;
  title?: LocalizedText;
  parentId?: string;
  presence?: PresenceState;
}
/** orgChart: nodes tĩnh trong cấu hình hoặc biến tham chiếu
 *  (own-decision, display-only), không phải cơ cấu tổ chức thật. */
export interface OrgChartConfig {
  nodes?: OrgChartNode[];
  orientation?: 'vertical' | 'horizontal';
  showPresence?: boolean;
}

export interface ChatParticipant {
  id: string;
  name: LocalizedText;
  presence?: PresenceState;
}
/** chatThread: giá trị là mảng ChatMessage, runtime chỉ thêm cuối.
 *  Thẩm quyền (own-decision): tin mới phải đúng authorId của actor,
 *  server đóng dấu lại tên; có bản đã lưu cùng scope thì append-only
 *  so với bản đó. Không actor/bản đã lưu = dữ liệu form tự khai. */
export interface ChatThreadConfig {
  participants?: ChatParticipant[];
  allowMention?: boolean;
  maxMessages?: number;
  maxLength?: number;
}
export interface ChatMessage {
  id: string;
  authorId: string;
  authorName?: string;
  text: string;
  /** ISO date-time lúc gửi. */
  at: string;
  mentions?: string[];
}

/** a11yToolbar: bật/tắt từng công cụ; lựa chọn người dùng lưu cục bộ
 *  (persist mặc định true), không vào payload. */
export interface A11yToolbarConfig {
  fontScale?: boolean;
  contrast?: boolean;
  reducedMotion?: boolean;
  focusHighlight?: boolean;
  shortcutHelp?: boolean;
  persist?: boolean;
}

/** documentGallery nâng cấp: lưới/danh sách, lọc theo loại, tìm kiếm,
 *  xem lớn (lightbox) có trước/sau. Vắng mặt = hành vi nâng cấp mặc
 *  định (lọc + tìm + xem lớn bật, layout theo previewType). */
export interface DocumentGalleryConfig {
  layout?: 'grid' | 'list';
  filterByType?: boolean;
  search?: boolean;
  lightbox?: boolean;
  pageSize?: number;
}

/** ledgerHistory: bind sổ cái generic; element chỉ đọc journal/số dư
 *  và ghi qua mẫu journal đã khai, không tự ghi số dư. */
export interface LedgerHistoryConfig {
  bookKey: string;
  accountKey?: string;
  templateKey?: string;
}

/** Kanban element: cột theo trạng thái vòng đời của loại bản ghi,
 *  chuyển cột chạy transition đã khai; wipLimits chặn nhận thêm thẻ
 *  ở runtime (giới hạn vận hành, server vẫn là nơi quyết transition),
 *  swimlaneField nhóm hàng theo giá trị trường. */
export interface KanbanConfig {
  typeKey: string;
  statusOrder?: string[];
  statusLabels?: Record<string, LocalizedText>;
  titleField?: string;
  cardFields?: string[];
  sumField?: string;
  swimlaneField?: string;
  wipLimits?: Record<string, number>;
  /** Mặc định true; false = chỉ xem (không kéo/nút chuyển). */
  allowMove?: boolean;
  /** Mặc định true: ô tìm thẻ theo tiêu đề/trường trên thẻ. */
  search?: boolean;
}

export type CalendarView = 'month' | 'week' | 'day' | 'list' | 'resource';
export const CALENDAR_VIEWS: readonly CalendarView[] = [
  'month', 'week', 'day', 'list', 'resource',
];

/** Calendar/scheduler element: sự kiện là bản ghi, startField/
 *  endField là trường ngày/giờ, resourceField là trường nguồn lực
 *  (phòng/người/máy) cho view resource (hàng nguồn lực × ngày).
 *  Kéo sự kiện ghi lại start/end (+resource) qua API bản ghi. */
export interface CalendarConfig {
  typeKey: string;
  titleField?: string;
  startField: string;
  endField?: string;
  resourceField?: string;
  /** View mở đầu; mặc định month (resource khi có resourceField
   *  và view khai resource). */
  view?: CalendarView;
  /** View cho phép chuyển; trống = month/week/day/list (+resource
   *  khi có resourceField). */
  views?: CalendarView[];
  allowMove?: boolean;
  allowResize?: boolean;
  firstDay?: 0 | 1;
  slotMinutes?: 15 | 30 | 60;
  /** Bind Lịch trình P0: khoá lịch giờ làm việc / schedule của
   *  module schedule; occurrence xem trước qua
   *  POST /api/schedules/preview (calendarKey + RRULE). */
  calendarKey?: string;
  scheduleKey?: string;
}


/** P1 bổ sung hợp nhất (own-decision): xem p1Supplement.ts. */
export type CommandIcon =
  | 'plus' | 'refresh' | 'search' | 'filter' | 'download' | 'upload'
  | 'print' | 'check' | 'close' | 'edit' | 'delete' | 'more'
  | 'settings' | 'home' | 'file' | 'menu'
  // R120 tab detail XAF: icon mỗi tab (grid/thanh toán/ghi chú/
  // đính kèm/ngày/khách hàng).
  | 'grid' | 'card' | 'note' | 'paperclip' | 'calendar' | 'user';
/** Tông màu badge đếm: mặc định trung tính, đỏ chỉ khi danger
 *  (adopt ngữ nghĩa CounterBadge của Fluent/antd Badge color,
 *  schema riêng là nguồn sự thật, không thêm dependency). */
export type BadgeTone =
  | 'neutral' | 'primary' | 'success' | 'warning' | 'danger';
export interface NavigationItem {
  id: string; label: LocalizedText; href?: string; badge?: string;
  badgeTone?: BadgeTone;
  disabled?: boolean; danger?: boolean; icon?: CommandIcon;
  permissionGroups?: string[]; children?: NavigationItem[];
}
export interface NavigationBarConfig {
  mode?: 'breadcrumb' | 'menu' | 'filters' | 'tabs' | 'rail';
  orientation?: 'horizontal' | 'vertical';
  variant?: 'breadcrumb' | 'tabs' | 'menu' | 'chips' | 'rail';
  items?: NavigationItem[]; maxVisible?: number;
  multiSelect?: boolean; clearable?: boolean; activeId?: string;
  collapsible?: boolean; defaultCollapsed?: boolean;
}
export interface CommandAction {
  kind: 'navigate' | 'refresh' | 'customEvent';
  href?: string; eventName?: string;
}
export interface CommandItem {
  id: string; label: LocalizedText;
  kind?: 'action' | 'menu' | 'toggle' | 'separator' | 'search' | 'filter';
  icon?: CommandIcon; action?: CommandAction;
  /** R119 Toolbar root: chuỗi FormAction như nút bấm (openForm/
   *  exportReport/reload/submit...) chạy qua runActions của Page/Form. */
  actions?: FormAction[];
  primary?: boolean; danger?: boolean; disabled?: boolean;
  disabledReason?: LocalizedText; confirm?: LocalizedText;
  badge?: string; badgeTone?: BadgeTone;
  priority?: number; shortcut?: string;
  permissionGroups?: string[]; children?: CommandItem[];
}
export interface CommandBarConfig {
  variant?: 'toolbar' | 'menu' | 'floating';
  position?: 'top' | 'inline' | 'sticky-top' | 'sticky-bottom';
  items?: CommandItem[]; maxVisible?: number; searchVariable?: string;
  /** R119: panel bao bọc toolbar (mặc định bật với variant toolbar). */
  panel?: boolean;
}
export interface SidePanelConfig {
  side?: 'left' | 'right';
  /** Bề rộng mong muốn (max-width) khi component không khai span;
   *  khi có span, panel fill 100% cột được cấp, width không cắt cột. */
  width?: number; collapsible?: boolean;
  defaultOpen?: boolean; sticky?: boolean;
}
export interface PersonaItem {
  id: string; name: LocalizedText; role?: LocalizedText;
  presence?: 'online' | 'away' | 'offline';
}
export interface SummaryField {
  key: string; label: LocalizedText; value?: string;
}
export interface RecordSummaryConfig {
  sourceTypeKey?: string; sourceIdVariable?: string;
  titleField?: string; statusField?: string;
  fields?: SummaryField[]; people?: PersonaItem[];
  rating?: number; progress?: number;
  related?: { id: string; label: LocalizedText; status?: string }[];
  activity?: { id: string; label: LocalizedText; at?: string }[];
  maxPeople?: number;
}
export interface MediaItem {
  id: string; kind: 'image' | 'video' | 'spreadsheet' | 'document';
  title: LocalizedText; src?: string; rows?: string[][];
}
export interface MediaAnnotation {
  id: string; mediaId: string; x: number; y: number;
  text: string;
}
export interface MediaViewerConfig {
  layout?: 'gallery' | 'single' | 'spreadsheet';
  items?: MediaItem[]; allowAnnotate?: boolean; maxAnnotations?: number;
}
export interface OperationItem {
  id: string; label: LocalizedText;
  status?: 'pending' | 'running' | 'done' | 'failed' | 'approved' | 'rejected';
  detail?: LocalizedText; progress?: number; version?: string;
  fingerprint?: string;
}
export interface OperationsPanelConfig {
  mode?: 'approval' | 'bulk' | 'jobs' | 'versions' | 'duplicates';
  items?: OperationItem[]; selectable?: boolean; maxVisible?: number;
  /** Mode approval bind thật: khai báo duyệt + biến chứa mã bản ghi. */
  approvalBindingKey?: string; recordIdVariable?: string;
}

export interface AllocationPanelConfig {
  poolKey?: string;
  /** Nhiều pool cách nhau dấu phẩy: giữ xuyên pool theo sortAt. */
  poolKeys?: string;
  /** Nhãn chiến lược template: FIFO ngày nhập, FEFO hạn dùng. */
  strategy?: 'FIFO' | 'FEFO';
  demandTypeKey?: string;
  demandRef?: string;
  /** Biến form/page chứa tham chiếu demand (ưu tiên hơn demandRef). */
  demandRefVariable?: string;
  matchGroupKey?: string;
}

export interface CustomExposedProp {
  key: string;
  label: LocalizedText;
  type: 'text' | 'number' | 'boolean';
  default?: unknown;
  /** Đích trong block: "<variable>.<property>", property thuộc
   * label|variable|defaultValue|required|placeholder. */
  target: string;
}
export type MatrixCellType = 'radio' | 'checkbox' | 'text' | 'number' | 'select';
export interface MatrixRow { key: string; label: LocalizedText }
export interface MatrixColumn {
  key: string; label: LocalizedText; cellType: MatrixCellType;
  required?: boolean;
  options?: EnumOption[];
}
export interface MatrixConfig {
  rows: MatrixRow[]; columns: MatrixColumn[];
  /** Mọi hàng phải có ít nhất một ô được chọn/điền. */
  requireEachRow?: boolean;
}
/** Component con sinh từ cột matrix khi serialize deploy: backend
 * validate từng dòng subform như form thường. */
export function matrixChildComponents(
  component: FormComponent,
): FormComponent[] {
  const cfg = component.matrixConfig;
  if (!cfg) return component.components ?? [];
  const children: FormComponent[] = [{
    id: `${component.id}-row`, type: 'text', variable: 'row',
    label: { vi: 'Hàng', en: 'Row' }, required: true, span: 12,
  }];
  for (const col of cfg.columns) {
    const base: FormComponent = {
      id: `${component.id}-${col.key}`,
      type: col.cellType === 'number' ? 'number'
        : col.cellType === 'select' ? 'select'
        : col.cellType === 'checkbox' ? 'checkbox' : 'text',
      variable: col.key, label: col.label,
      required: Boolean(col.required), span: 12,
    };
    if (col.cellType === 'select') {
      base.datasource = { type: 'static', options: (col.options ?? [])
        .map((o) => ({ label: o.label, value: o.value })) };
    }
    children.push(base);
  }
  return children;
}
export interface FormComponent {
  id: string;
  type: ComponentType;
  label: LocalizedText;
  /** Binding vào biến process/case; display component (heading/label/divider) không có. */
  variable?: string;
  required?: boolean;
  visibleWhen?: Condition;
  requiredWhen?: Condition;
  /** Bật (enabled) khi điều kiện đúng; sai thì disabled. */
  enabledWhen?: Condition;
  disabled?: boolean;
  /** Trợ giúp (help) cạnh label; tên lưu trữ cũ của contract. */
  tooltip?: LocalizedText;
  /** R81 vị trí tooltip khi rê chuột vào icon ?. */
  tooltipPosition?: 'top' | 'bottom' | 'left' | 'right';
  /** Hướng dẫn (instructions) dưới field, text thuần; tên lưu trữ
   *  cũ của contract FieldWrapper. */
  description?: LocalizedText;
  /** Văn bản cho screen reader khi nhãn nhìn thấy chưa đủ nghĩa
   *  (additive 2026-12-25; vắng mặt = hành vi cũ). */
  accessibilityText?: LocalizedText;
  labelPosition?: LabelPosition;
  /** heading: cấp ngữ nghĩa h1-h6 độc lập cỡ chữ (additive;
   *  vắng mặt = cấp 4 như runtime cũ). */
  headingLevel?: number;
  tabIndex?: number;
  /** Vẫn render + giữ giá trị trong form nhưng loại khỏi payload submit. */
  ignored?: boolean;
  placeholder?: LocalizedText;
  /** R45 preset cấu hình (Robert 10:06/10:07): lối tắt điền hộ
   *  nhãn/placeholder/mask/validation/format cho primitive
   *  text/number/select — không phải type mới, mọi giá trị điền
   *  sẵn sửa tiếp được ở properties. Chỉ ghi preset đã chọn để
   *  inspector hiện lại; runtime đọc cấu hình thật bên dưới. */
  dataPreset?: string;
  /** R46: root của Custom block nhóm chèn từ tab Custom — ngoại lệ
   *  duy nhất được giữ ranh giới nhóm nhẹ trên canvas; element
   *  thường không panel bao như runtime phẳng. */
  customBlock?: boolean;
  /** R50 Custom declarative: pin block + version đã chèn; exposedProps
   * là props lộ ra ngoài (SurveyJS ComponentCollection), values là
   * giá trị user đặt ở inspector block. Page/form cũ giữ version pin,
   * nâng version là thao tác tường minh. */
  customBlockRef?: {
    blockId: string;
    version: number;
    category?: 'mine' | 'workspace' | 'prebuilt';
    exposedProps?: CustomExposedProp[];
    values?: Record<string, unknown>;
  };
  /** R51 code plugin prototype: pin pluginId + version + props đã
   * đặt ở inspector tự sinh từ propsSchema. Type vẫn là panel để
   * không phá validator/backend cũ; runtime sandbox iframe. */
  pluginRef?: {
    pluginId: string;
    version: number;
    props?: Record<string, unknown>;
  };
  /** text: che ký tự như mật khẩu (preset password cũ). */
  secret?: boolean;
  /** R54 text một/nhiều dòng: Văn bản dài cũ là cấu hình của Văn
   *  bản (như SurveyJS inputType/Appsmith Input), không type riêng.
   *  Deploy serialize text+multiline -> textarea backend nhận. */
  textConfig?: {
    multiline?: boolean;
    rows?: number;
    autoGrow?: boolean;
    enterSubmits?: boolean;
    showCount?: boolean;
    maxLength?: number;
  };
  /** number: hiển thị hậu tố % (preset phần trăm). */
  percent?: boolean;
  /** R138 date: format hiển thị/nhập dd/MM/yyyy + showTime.
   *  Giá trị lưu vẫn ISO YYYY-MM-DD. */
  dateConfig?: DateColumnConfig;
  /** R138 number: kind integer/float/currency/percent +
   *  decimals + rounding (Syncfusion numericedit decimals). */
  numberConfig?: NumericColumnConfig;
  datasource?: Datasource | LegacyDatasource;
  /** userPicker: mặc định 'userGroup'. */
  pickerKind?: PickerKind;
  /** userPicker/person/groupOfPeople: AssignmentTarget JSON giới hạn
   *  nguồn chọn (type/key); pickerKind đồng bộ theo type. */
  assignmentTarget?: string;
  /** subform/panel: component con. subform repeat=true cho phép nhiều dòng;
   *  panel label là tiêu đề, biến con phẳng. */
  components?: FormComponent[];
  repeat?: boolean;
  /** R49 dynamicPanel/subform repeat: giới hạn số dòng nhóm trường. */
  repeatConfig?: { minRows?: number; maxRows?: number;
    addLabel?: LocalizedText };
  /** R49 rating: thang điểm + nửa sao + hiện số cạnh sao. */
  rating?: { max?: number; allowHalf?: boolean; showValue?: boolean };
  /** R61 matrix: hàng cố định × cột nhập liệu. Kiểu ô theo cột:
   * radio/checkbox chọn mức, text/number nhập, select danh sách.
   * Payload: mảng dòng [{row: key hàng, <key cột>: giá trị}]. */
  matrixConfig?: MatrixConfig;
  /** R49 textDisplay Kiểu: chữ/cảnh báo/trạng thái/tiến độ/tính toán.
   *  Type alert/badge/progress cũ migrate về textDisplay + displayKind. */
  displayKind?: 'text' | 'alert' | 'badge' | 'progress' | 'calculated';
  /** subform repeat: hiển thị thẻ xếp dọc (mặc định) hay grid
   *  master-detail nhập nhiều dòng detail trong một bảng. Cột suy
   *  từ component con; grid.columns ghi đè nhãn/rộng/căn/tổng. */
  grid?: SubformGridConfig;
  /** tabs: các tab, biến của component con trong mọi tab nằm phẳng. */
  tabs?: FormTab[];
  /** tabs: cấu hình vị trí/kiểu/lazy/đóng-thêm/tab mặc định. */
  tabConfig?: TabConfig;
  /** wizard: các bước, biến con phẳng. accordion: các mục, biến con phẳng. */
  steps?: FormStepSection[];
  sections?: FormStepSection[];
  /** modal: nhãn nút mở dialog (mặc định dùng label); component con ở
   *  `components`, biến phẳng. */
  triggerLabel?: LocalizedText;
  /** slider: khoảng giá trị. */
  min?: number;
  max?: number;
  step?: number;
  /** actionButton: hành động khi bấm. */
  action?: FormAction;
  /** chart: loại biểu đồ + dữ liệu tĩnh. */
  chartType?: 'bar' | 'line' | 'pie';
  data?: ChartPoint[];
  chartConfig?: ChartConfig;
  tableConfig?: TableConfig;
  /** image: URL/data URL ảnh; label là alt text. */
  src?: string;
  /** imageGallery: nhiều URL ảnh tĩnh (backend validate cùng items). */
  srcs?: string[];
  /** serviceButton/serviceModelTable: key trần (contract backend nhận
   *  ngoài action/datasource); renderer suy ra action/datasource. */
  serviceKey?: string;
  operationKey?: string;
  /** badge/alert: nội dung hiển thị + mức độ. */
  text?: LocalizedText;
  level?: BadgeLevel;
  /** progress: giá trị tĩnh 0-100 khi không bind variable. */
  value?: number;
  /** file: giới hạn dung lượng (byte) và accept. */
  maxSize?: number;
  accept?: string;
  /** DOC-06 file: multiple files, min/max count (max unset = 1 single,
   *  unlimited multiple), valid extensions (empty derives from accept),
   *  preview rendering, autoupload (false = upload on submit), delete
   *  policy, content-model (document definition) constraint by key. */
  multiple?: boolean;
  minFiles?: number;
  maxFiles?: number;
  validExtensions?: string[];
  previewType?: AttachmentPreviewType;
  autoupload?: boolean;
  allowDelete?: AttachmentAllowDelete | boolean;
  hasContentModel?: boolean;
  requireContentModel?: boolean;
  allowedContentModels?: string[];
  /** documentGallery/pdfViewer: content-store query + click opens doc. */
  contentQuery?: ContentQuery;
  openDocument?: boolean;
  /** taskList/processList/caseList/queryTable/masterDetail/dataObjectTable/
   *  serviceModelTable: cột bảng. */
  columns?: PageColumn[];
  /** Báo cáo RowDef x ColumnDef trên journal line (server tính). */
  rowDefs?: GridRowDef[];
  columnDefs?: GridReportColumnDef[];
  cellDefs?: GridCellDef[];
  /** Tham số đóng băng cho công thức: periodStart/periodEnd/businessDate. */
  gridParams?: Record<string, string | number | boolean>;
  /** Sổ chi tiết một tài khoản: running balance + TK đối ứng. */
  ledger?: {
    accountCode: string;
    periodStart: string;
    periodEnd: string;
  };
  /** taskList: chỉ task của user hiện tại (?mine=true). */
  mineOnly?: boolean;
  /** List/queryTable/masterDetail: số dòng tối đa hiển thị
   *  (queryTable dùng làm perPage khi phân trang). */
  maxRows?: number;
  /** documentGallery/pdfViewer/attachmentList/imageGallery: file id tĩnh
   *  (pdfViewer lấy phần tử đầu). */
  fileIds?: string[];
  /** blankSpace/iframe/pdfViewer/documentGallery/image/imageGallery:
   *  chiều cao px. */
  height?: number;
  /** pdfViewer: thanh công cụ trang/thu phóng (mặc định hiện) và trang
   *  mở đầu (1-based). Renderer là adapter thay được, schema không đổi. */
  pdfToolbar?: boolean;
  pdfInitialPage?: number;
  /** image/imageGallery: cách khớp khung và xem lớn khi bấm
   *  (mặc định cover + xem lớn). */
  imageFit?: 'cover' | 'contain';
  previewable?: boolean;
  /** queryTable: cấu hình truy vấn. */
  query?: FormQuery;
  /** textList/list: các dòng text; imageGallery: URL ảnh tĩnh (khi không
   *  có fileIds/variable). */
  items?: LocalizedText[];
  /** masterDetail: field chi tiết của dòng master đang chọn;
   *  variable của mỗi detail component là tên field trong dòng. */
  detailComponents?: FormComponent[];
  /** link: URL đích (http/https/mailto/tel hoặc đường dẫn tương đối;
   *  {variable} được thay bằng giá trị form, đã encode). */
  href?: string;
  /** createInstanceButton: loại instance tạo mới (mặc định 'process'). */
  instanceKind?: 'process' | 'case';
  /** createInstanceButton: key định nghĩa process/case cần tạo;
   *  dataObjectSelect/dataObjectTable: key định nghĩa data object
   *  (khi không khai datasource/query riêng). */
  definitionKey?: string;
  /** userEventListenerButton: plan item definition id của user event
   *  listener trong case. */
  planItemDefinitionId?: string;
  /** userEventListenerButton: tên biến form chứa caseInstanceId
   *  (mặc định đọc biến 'caseInstanceId'). */
  caseInstanceIdVariable?: string;
  /** expressionButton: script giới hạn chỉ gán literal như actionButton
   *  (xem adapter.parseScriptAction), không eval biểu thức tùy tiện. */
  expression?: string;
  /** Page datasource (datatable/kpi/chart/list trên page): resolve qua
   *  GET /api/pages/{key}/data?componentId=. parameters có thể chứa
   *  biểu thức {{...}} bind $temp/$currentUser/$route. */
  pageDatasource?: PageDatasource;
  /** Tham số bind động gửi kèm page data (field -> biểu thức/giá trị). */
  parameters?: Record<string, unknown>;
  filterField?: string;
  exportCsv?: boolean;
  sorts?: PageSort[];
  pollingSeconds?: number;
  /** Datatable depth (dùng chung Form+Page). */
  groupBy?: string;
  groupLabels?: Record<string, string>;
  expandableFields?: string[];
  /** Điều kiện hiện expand: "field=value" hoặc "field" (có giá trị). */
  expandableWhen?: string;
  selectable?: 'none' | 'single' | 'multiple';
  selectionVariable?: string;
  showTotal?: boolean;
  noDataMessage?: LocalizedText;
  pageSize?: number;
  pageSizeOptions?: number[];
  infiniteScroll?: boolean;
  showRefresh?: boolean;
  conditionalRules?: ConditionalRule[];
  aggregate?: 'count' | 'sum' | 'avg';
  labelField?: string;
  valueField?: string;
  scopeType?: 'none' | 'case' | 'process';
  scopeFormKey?: string;
  /** Datatable: click dòng mở detail scope (case/process/task) trong drawer. */
  rowClickScopeType?: 'case' | 'process' | 'task';
  rowClickIdField?: string;
  /** richText: thanh công cụ/giới hạn ký tự/chiều cao/che kiểm toán. */
  richText?: RichTextConfig;
  /** queryBuilder: trường + operator allowlist, trần độ sâu/số rule. */
  queryBuilder?: QueryBuilderConfig;
  /** wizard: hướng/nhảy bước/tiến độ/nhãn nút/kiểm khi Next. */
  wizard?: WizardConfig;
  /** work-action: key action model; actiondefinitionkey là shape
   *  observed {id,key} khi import. */
  actionKey?: string;
  actiondefinitionkey?: { id?: string; key: string };
  /** createInstanceButton: URL hash điều hướng sau khi tạo ({{...}}). */
  navigationUrl?: string;
  /** Button types + modal trigger: variant/size nút (mặc định default/middle). */
  variant?: ButtonVariant;
  size?: ButtonSize;
  /** R115 icon nút toolbar (print/plus/...), cùng allowlist commandBar. */
  icon?: CommandIcon;
  /** Rule validation cấu hình thêm (pattern/min/max/độ dài/email/url/custom). */
  validations?: ComponentValidation[];
  /** Giá trị mặc định lúc khởi tạo khi chưa có giá trị; chuỗi chứa
   *  {{expr}} là biểu thức ({{expr}} đơn lẻ giữ kiểu kết quả). */
  defaultValue?: unknown;
  /** R120 date: mặc định hôm nay theo timezone của user lúc mở
   *  form (chỉ khi chưa có giá trị; defaultValue tĩnh bị bỏ qua
   *  vì ngày đóng băng trong definition là sai). */
  defaultToday?: boolean;
  /** Biểu thức an toàn tự tính lại khi biến nguồn đổi; field read-only. */
  computed?: string;
  /** R48 fx từng property kiểu Appsmith JS toggle / SurveyJS
   *  visibleIf-requiredIf: biểu thức (không gồm {{}}) cho property
   *  boolean/số; nhãn/placeholder/mặc định chứa {{expr}} ngay trong
   *  giá trị. Runtime đánh giá qua resolveTemplateValue. */
  propertyExpressions?: Partial<Record<
    'required' | 'visible' | 'enabled' | 'min' | 'max' | 'pageSize',
    string>>;
  /** Nút: hộp xác nhận trước khi chạy action. */
  confirm?: { title?: LocalizedText; message?: LocalizedText };
  /** Nút/field: chỉ hiện khi user thuộc một trong các group này. */
  permissionGroups?: string[];
  /** Field: nhóm chỉ xem, không sửa (enterpriseCore.resolveFieldAccess). */
  readonlyGroups?: string[];
  /** Field: nếu khai, chỉ các nhóm này sửa được, còn lại chỉ xem. */
  editableGroups?: string[];
  /** Field: nhóm nhìn thấy giá trị đã che (vd sales xem lương đã che). */
  maskGroups?: string[];
  /** Field: mọi người bị che TRỪ các nhóm này (vd chỉ HR xem lương thật). */
  maskUnlessGroups?: string[];
  /** Cách che giá trị khi masked. */
  maskKind?: 'salary' | 'cccd' | 'phone' | 'email' | 'generic';
  /** Field chỉ đọc tĩnh (vẫn chọn/copy được, giá trị đi theo payload). */
  readonly?: boolean;
  /** Nút service/event/createInstance: biến -> đường dẫn response. */
  responseMapping?: Record<string, string>;
  /** Chuỗi hành động khi bấm nút (thay action đơn lẻ cũ khi có mặt). */
  actions?: FormAction[];
  /** Input: hành động khi giá trị đổi (assign/reload/service/event...). */
  onChange?: FormAction[];
  /** R47 select: hành động khi mở danh sách chọn (Appsmith
   *  onDropdownOpen). Cùng chuỗi FormAction như onChange. */
  onOpen?: FormAction[];
  /** R47 select/lookup: hành động khi gõ tìm (Appsmith
   *  onFilterUpdate, biến $filterText = chuỗi đang gõ). */
  onSearch?: FormAction[];
  /** Input: hành động khi rời field (blur). Cùng chuỗi FormAction
   *  như onChange; reload được phép như onChange. */
  onBlur?: FormAction[];
  /** Input: hành động khi vào field (focus). */
  onFocus?: FormAction[];
  /** Hành động khi bấm element không phải nút (input/link/bảng/
   *  chi tiết); nút dùng actions[] như cũ. */
  onClick?: FormAction[];
  /** Nguồn cập nhật giá trị (static/biến/bản ghi/trường/biểu thức). */
  valueSource?: ValueSource;
  /** Binding bản ghi (element bảng/chi tiết/nút/link/record). */
  recordBinding?: RecordBinding;
  /** Element kanban: cấu hình bảng giai đoạn trên bản ghi. */
  kanban?: KanbanConfig;
  /** Element calendar: cấu hình lịch/lịch nguồn lực trên bản ghi. */
  calendar?: CalendarConfig;
  /** Excel trực tiếp trên bảng mang recordBinding list. */
  excelMode?: ExcelMode;
  /** Móc nối element bản ghi (chọn dòng/hành động xong/lưu xong). */
  events?: RecordComponentEvents;
  /** Styling an toàn (màu hex/align/style class định sẵn). */
  style?: ComponentStyle;
  /** Element P0 lát A: cấu hình riêng theo type (xem interface trên). */
  lookup?: LookupConfig;
  tagbox?: TagboxConfig;
  treeSelect?: TreeSelectConfig;
  masked?: MaskedConfig;
  currency?: CurrencyConfig;
  dateRange?: DateRangeConfig;
  /** gridData: cấu hình bảng server-side (xem GridDataConfig). */
  gridData?: GridDataConfig;
  /** propertyGrid: danh sách thuộc tính (xem PropertyGridConfig). */
  propertyGrid?: PropertyGridConfig;
  /** splitter: cấu hình hai pane; pane con ở sections. */
  splitter?: SplitterConfig;
  /** Element P1 cụm A: cấu hình riêng theo type (xem interface trên). */
  savedView?: SavedViewConfig;
  activityTimeline?: ActivityTimelineConfig;
  approvalChecklist?: ApprovalChecklistConfig;
  importWizard?: ImportWizardConfig;
  auditDiff?: AuditDiffConfig;
  notificationCenter?: NotificationCenterConfig;
  /** masterDetail: layout splitter/truy vấn server (xem MasterDetailConfig). */
  masterDetail?: MasterDetailConfig;
  /** Element P1 cụm B: cấu hình riêng theo type (xem interface trên). */
  cardList?: CardListConfig;
  smartInput?: SmartInputConfig;
  barcode?: BarcodeConfig;
  mapPicker?: MapPickerConfig;
  unitDuration?: UnitDurationConfig;
  codeEditor?: CodeEditorConfig;
  /** P1 cụm C: cấu hình riêng theo type (xem interface trên). */
  miniChart?: MiniChartConfig;
  orgChart?: OrgChartConfig;
  chatThread?: ChatThreadConfig;
  a11yToolbar?: A11yToolbarConfig;
  documentGallery?: DocumentGalleryConfig;
  /** P1 bổ sung hợp nhất. */
  navigationBar?: NavigationBarConfig;
  recordSummary?: RecordSummaryConfig;
  mediaViewer?: MediaViewerConfig;
  operationsPanel?: OperationsPanelConfig;
  commandBar?: CommandBarConfig;
  /** Element allocationPanel: bind pool/demand/nhóm cấn trừ (ADR-0014). */
  allocationPanel?: AllocationPanelConfig;
  sidePanel?: SidePanelConfig;
  ledgerHistory?: LedgerHistoryConfig;
  /** Layout lưới 12 cột: bề rộng component (1-12, mặc định 12 = cả hàng)
   *  và số cột trống phía trước (0-11). Adapter đóng các component liên
   *  tiếp thành hàng grid antd; definition cũ không có layout render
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

/**
 * R53: backend validator chưa nhận type mới rating/dynamicPanel/
 * calculated (400 invalidComponentType trên backend thật). Khi gửi
 * deploy/validate, serialize sang type gốc backend nhận, giữ toàn
 * bộ cấu hình: rating -> slider + rating{}, dynamicPanel -> subform
 * + repeat/repeatConfig, calculated -> textDisplay +
 * displayKind/computed. Designer/runtime suy ngược từ cấu hình
 * (slider+rating render sao, panel+repeat thêm dòng,
 * textDisplay+calculated tính biểu thức). Bỏ mapping khi backend
 * nhận type mới (chờ Olivia).
 */
export function serializeComponentsForBackend(
  components: FormComponent[],
): FormComponent[] {
  return components.map((component) => {
    const clone: FormComponent = { ...component };
    if (clone.type === 'text' && clone.textConfig?.multiline) {
      clone.type = 'textarea';
    } else if (clone.type === 'rating') clone.type = 'slider';
    else if (clone.type === 'dynamicPanel') clone.type = 'subform';
    else if (clone.type === 'matrix') {
      // R61: backend chưa nhận type matrix -> subform repeat +
      // matrixConfig + component con theo cột để validator dòng
      // kiểm required/kiểu từng ô; runtime suy ngược matrix.
      clone.type = 'subform';
      clone.repeat = true;
      clone.components = matrixChildComponents(clone);
    }
    else if (clone.type === 'calculated') {
      clone.type = 'textDisplay';
      clone.displayKind = 'calculated';
    }
    if (clone.components) {
      clone.components = serializeComponentsForBackend(clone.components);
    }
    return clone;
  });
}

/**
 * R47: type hiệu dụng khi render. Control gốc + cấu hình variant
 * (chọn ở properties Nguồn dữ liệu/Hành động/Kiểu) render như type
 * variant cũ tương ứng — select+lookup config = lookup,
 * datatable+query = queryTable, chart+miniChart = miniChart,
 * panel+sidePanel = sidePanel. Type variant cũ trong định nghĩa
 * đã lưu giữ nguyên đường render cũ. Definition không đổi type gốc.
 */
export function effectiveComponentType(
  component: FormComponent,
): ComponentType {
  const ds = component.datasource;
  const dsType = ds && 'type' in ds ? ds.type : undefined;
  switch (component.type) {
    case 'text':
      return component.textConfig?.multiline ? 'textarea' : 'text';
    case 'select':
      if (component.treeSelect) return 'treeSelect';
      if (component.tagbox) return 'tagbox';
      if (component.lookup) return 'lookup';
      if (dsType === 'dataObject' || component.definitionKey?.trim()) {
        return 'dataObjectSelect';
      }
      if (dsType === 'serviceRegistry'
        || (component.serviceKey?.trim()
          && component.operationKey?.trim())) {
        return 'serviceModelSelect';
      }
      return 'select';
    case 'datatable':
      if (component.gridData) return 'gridData';
      if (dsType === 'serviceRegistry'
        || (component.serviceKey?.trim()
          && component.operationKey?.trim())) {
        return 'serviceModelTable';
      }
      if (component.definitionKey?.trim()) return 'dataObjectTable';
      if (component.query) return 'queryTable';
      return 'datatable';
    case 'chart':
      return component.miniChart ? 'miniChart' : 'chart';
    case 'subform':
      return component.matrixConfig ? 'matrix' : 'subform';
    case 'panel':
      // R53: dynamicPanel serialize thành panel+repeat khi deploy.
      if (component.repeat && component.repeatConfig) {
        return 'dynamicPanel';
      }
      return component.sidePanel ? 'sidePanel' : 'panel';
    case 'textDisplay':
      // R53: calculated serialize thành textDisplay+displayKind.
      if (component.displayKind === 'calculated') return 'calculated';
      return component.displayKind === 'alert' ? 'alert'
        : component.displayKind === 'badge' ? 'badge'
          : component.displayKind === 'progress' ? 'progress'
            : 'textDisplay';
    case 'button':
      return component.href ? 'link' : 'button';
    default:
      return component.type;
  }
}

export interface FormOutcome {
  value: string;
  label: LocalizedText;
  primary?: boolean;
  /** true: bấm outcome này bỏ qua validation (vd Reject). */
  ignoreValidation?: boolean;
  /** Điều kiện hiện nút outcome (condition tree / flw.* như component). */
  visibleWhen?: Condition;
  /** Điều kiện bật nút outcome; false thì nút disabled và server từ chối. */
  enabledWhen?: Condition;
  /** Form phụ mở kèm outcome (key definition), tuỳ chọn. */
  optionalOutcomeFormKey?: string;
  /** URL điều hướng sau submit thành công (tương đối hoặc http/https). */
  navigationUrl?: string;
  /** Style class định sẵn gắn vào nút outcome (xem STYLE_CLASSES). */
  styleClass?: StyleClass;
  /** true: không gửi/lưu payload biến, chỉ ghi outcome. */
  ignorePayload?: boolean;
}

export interface FormSchema {
  key: string;
  name: LocalizedText;
  /** Mô tả ngắn của biểu mẫu/trang mẫu (panel Thuộc tính khi chưa
   *  chọn thành phần); backend giữ nguyên trong definition JSON. */
  description?: LocalizedText;
  /** Nhóm được xem/dùng definition (rỗng/vắng = mọi nhóm có quyền
   *  Design/Work tương ứng); sửa ở panel Thuộc tính tổng quan. */
  allowedGroups?: string[];
  components: FormComponent[];
  outcomes: FormOutcome[];
  /** R100: chuỗi hành động chạy một lần khi mở form/page (Appsmith
   *  onPageLoad / SurveyJS onAfterRender): gán mặc định, reload
   *  datasource, gọi service. Sửa ở panel tổng quan designer. */
  onLoad?: FormAction[];
  /** Hiển thị lỗi validation khi Lưu: toast popup giữa màn hình
   *  (mặc định), inline chen hàng, hoặc cả hai. Designer cấu hình. */
  validationDisplay?: 'toast' | 'inline' | 'both';
  /**
   * Phiên bản ngữ nghĩa biểu thức của định nghĩa (core generic GĐ1):
   * vắng mặt/1 = evaluator v1 cũ (form đang chạy giữ nguyên kết quả),
   * 2 = decimal chính xác + null lan truyền + kiểu chặt + tổng hợp
   * dòng con sum(lines.amount). Form mới tạo mang 2; chuyển form cũ
   * lên 2 là quyết định tường minh của người thiết kế, không tự đổi.
   */
  expressionSemanticsVersion?: 1 | 2;
  /** Hợp nhất Page/Form: page dùng cùng cây component, modelType='page'. */
  modelType?: 'form' | 'page';
  schemaVersion?: number;
  favorite?: boolean;
  scopeType?: 'none' | 'case' | 'process';
  scopeFormKey?: string;
  /** Phiên bản đã tải; gửi kèm expectedVersion khi lưu để chống ghi đè. */
  version?: number;
  /** Lớp doanh nghiệp: chỉ báo chưa lưu, lưu nháp Ctrl+S, phím tắt lưu.
   *  draftKey khai = Ctrl+S lưu nháp localStorage theo user+form;
   *  không khai = Ctrl+S nộp outcome chính. saveShortcut=false tắt. */
  enterprise?: {
    showDirty?: boolean;
    draftKey?: string;
    saveShortcut?: string | false;
  };
}

/** Page hợp nhất: FormSchema + metadata page, outcomes luôn rỗng. */
export type UnifiedPageSchema = FormSchema & {
  modelType: 'page';
  schemaVersion: 2;
};

export type CellType = 'text' | 'badge' | 'link' | 'userId' | 'localDate'
  | 'number' | 'currency' | 'percent' | 'boolean' | 'custom';

/** Công thức cột grid tính phía server (structured reference
 *  [@field]/[field], row()/col()/cell(); không A1). Chuỗi ngắn suy
 *  scope: SUM([field]) = aggregate, còn lại row. */
export interface GridComputedDef {
  source: string;
  scope?: 'row' | 'column' | 'aggregate' | 'window' | 'control';
  currency?: string;
  scale?: number;
  semanticsVersion?: number;
}

/** Dòng báo cáo RowDef (mã số ổn định, selector tài khoản/formula). */
export interface GridRowDef {
  code: string;
  parentCode?: string;
  kind?: 'heading' | 'source' | 'formula' | 'total' | 'control';
  label?: LocalizedText;
  selector?: {
    source?: 'ledgerBalance' | 'journalLine';
    accounts: string[];
    dimensionFilter?: Record<string, string>;
    sign?: number;
    measure?: 'balance' | 'debit' | 'credit' | 'net';
  };
  formula?: string | GridComputedDef;
}

/** Cột báo cáo ColumnDef (dateScope/periodOffset/measure/sign). */
export interface GridReportColumnDef {
  code: string;
  label?: LocalizedText;
  kind?: 'data' | 'formula' | 'aggregate' | 'window' | 'attribute';
  measure?: 'balance' | 'debit' | 'credit' | 'net';
  dateScope?: 'beforePeriod' | 'inPeriod' | 'endPeriod';
  periodOffset?: number;
  sign?: number;
  format?: string;
}

export interface GridCellDef {
  rowCode: string;
  columnCode: string;
  formula?: string | GridComputedDef;
  value?: string | number | boolean | null;
}

export interface PageColumn {
  name: string;
  /** Cột computed server tính trước filter/sort/paginate. */
  computed?: string | GridComputedDef;
  label: LocalizedText;
  sortable?: boolean;
  /** Cách render ô (cell definition). Mặc định text. */
  cellType?: CellType;
  /** Mẫu URL cho cellType link; {field} hoặc ${field} lấy từ dòng. */
  linkTemplate?: string;
  /** Ẩn mặc định; user bật lại qua cấu hình cột runtime. */
  hidden?: boolean;
  width?: number;
  minWidth?: number;
  maxWidth?: number;
  align?: 'left' | 'center' | 'right';
  /** Lọc theo cột ở runtime (f_<field> contains phía server). */
  filterable?: boolean;
  /** localDate: mẫu DD/MM/YYYY HH:mm; number/currency: số thập phân.
   *  Legacy — date/numeric bên dưới ưu tiên hơn khi có. */
  format?: string;
  /** R138 cột date: format dd/MM/yyyy + showTime. */
  date?: DateColumnConfig;
  /** R138 cột số: kind/decimals/rounding/currencyCode. */
  numeric?: NumericColumnConfig;
  /** badge/custom: map giá trị -> màu antd (vd completion=green). */
  badgeColors?: Record<string, string>;
  /** R132 badge enum/status: map giá trị -> nền/chữ/icon
   *  (vd PAID={background:'#e6f4ea',color:'#137333',icon:'check'},
   *  PENDING={background:'#fef3c7',color:'#92400e',icon:'sync'}).
   *  Designer cấu hình; thiếu thì mặc định theo trạng thái. */
  badgeStyles?: Record<string, {
    background?: string; color?: string; icon?: string;
  }>;
  /** R132 icon canonical cạnh nhãn header (calendar/user/grid/...). */
  headerIcon?: string;
  /** Map giá trị thô -> nhãn hiển thị theo locale (vd completion -> Hoàn thành). */
  valueLabels?: Record<string, LocalizedText>;
  /** custom: template an toàn {{ $item.field }} (không HTML/eval). */
  template?: string;
  /** gridData editing: false = cột chỉ đọc khi bật sửa batch. */
  editable?: boolean;
}

/** Rule conditional formatting cho datatable (cột hoặc cả dòng). */
export interface ConditionalRule {
  field: string;
  operator: 'eq' | 'neq' | 'contains' | 'gt' | 'lt' | 'empty' | 'notEmpty';
  value?: string;
  /** Cột áp style; trống = cả dòng. */
  column?: string;
  color?: string;
  background?: string;
  badgeColor?: string;
}

/** Datasource của page: backend resolve tại GET /api/pages/{key}/data.
 *  url là endpoint data suy ra từ key (normalize điền), không deploy lên. */
export type PageDatasource =
  | { type: 'slaDefinitions'; url?: string; parameters?: Record<string, unknown> }
  | { type: 'dataObject'; definitionKey: string; labelField?: string; valueField?: string; url?: string; parameters?: Record<string, unknown> }
  | { type: 'query'; query: FormQuery; url?: string; parameters?: Record<string, unknown> }
  | { type: 'tasks' | 'cases' | 'processes'; url?: string; parameters?: Record<string, unknown> }
  | { type: 'masterData'; collectionKey: string; url?: string; parameters?: Record<string, unknown> }
  | {
      type: 'serviceRegistry';
      serviceKey: string;
      operationKey: string;
      parameters?: Record<string, unknown>;
      url?: string;
    }
  | { type: 'static'; items: Record<string, unknown>[]; url?: string; parameters?: Record<string, unknown> }
  | { type: 'queryModel'; queryKey: string; sourceIndex?: string; url?: string; parameters?: Record<string, unknown> }
  | { type: 'registry'; sourceId: string; fields?: string[]; url?: string; parameters?: Record<string, unknown> };

export type PageDatasourceType = PageDatasource['type'];

/** Một cột sort phụ của page (multi-sort): backend nhận
 *  sorts=field:asc,field2:desc; cột sort chính vẫn là orderBy/orderDir
 *  khi người dùng bấm tiêu đề cột trong antd CRUD. */
export interface PageSort {
  field: string;
  direction: 'asc' | 'desc';
}

export type PageBlockType =
  | 'datatable' | 'chart' | 'kpi' | 'list' | 'detail' | 'filterBar'
  | 'heading' | 'text';

/** Một block trên page: xếp lưới 12 cột (span/offset như form).
 *  Page cũ chỉ datatable = một block datatable span 12. */
export interface PageBlock {
  id: string;
  type: PageBlockType;
  label: LocalizedText;
  span?: number;
  offset?: number;
  text?: LocalizedText;
  datasource?: PageDatasource;
  columns?: PageColumn[];
  rowDefs?: GridRowDef[];
  columnDefs?: GridReportColumnDef[];
  cellDefs?: GridCellDef[];
  params?: Record<string, string | number | boolean>;
  ledger?: {
    accountCode: string;
    periodStart: string;
    periodEnd: string;
  };
  filterField?: string;
  exportCsv?: boolean;
  sorts?: PageSort[];
  pollingSeconds?: number;
  chartType?: 'bar' | 'line' | 'pie';
  labelField?: string;
  valueField?: string;
  aggregate?: 'count' | 'sum' | 'avg';
}

/**
 * Phiên bản ngữ nghĩa hiệu dụng của một định nghĩa form/page: chỉ
 * cờ 2 tường minh mới bật v2, mọi trường hợp còn lại là v1.
 */
export function expressionSemanticsOf(
  schema: { expressionSemanticsVersion?: number } | null | undefined,
): 1 | 2 {
  return schema?.expressionSemanticsVersion === 2 ? 2 : 1;
}

export interface PageSchema {
  key: string;
  name: LocalizedText;
  datasource: PageDatasource;
  columns: PageColumn[];
  filterField?: string;
  /** Nút xuất CSV: gọi backend GET /api/pages/{key}/data/export.csv
   *  xuất toàn bộ dữ liệu (không chỉ trang hiện tại). */
  exportCsv?: boolean;
  /** Cột sort phụ (multi-sort) gửi kèm data/export qua param sorts. */
  sorts?: PageSort[];
  /** Tự refresh data mỗi N giây (antd CRUD interval). */
  pollingSeconds?: number;
  /** Block layout; vắng mặt = page cũ một datatable (normalize tự suy). */
  blocks?: PageBlock[];
  favorite?: boolean;
  scopeType?: 'none' | 'case' | 'process';
  scopeFormKey?: string;
  version?: number;
  /** Như FormSchema.expressionSemanticsVersion. */
  expressionSemanticsVersion?: 1 | 2;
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
      id: 'c1', span: 6, type: 'text', label: { vi: 'Người vay', en: 'Applicant' },
      variable: 'applicant', required: true,
      placeholder: { vi: 'Họ và tên', en: 'Full name' },
    },
    {
      id: 'c2', span: 6, type: 'number', label: { vi: 'Số tiền', en: 'Amount' },
      variable: 'amount', required: true,
      validations: [{
        type: 'min', value: 0,
        message: { vi: 'Số tiền không được âm', en: 'Amount must not be negative' },
      }],
    },
    {
      id: 'c3', span: 6, type: 'select', label: { vi: 'Loại khoản vay', en: 'Loan type' },
      variable: 'loanType', required: true,
      // Giá trị mẫu 'personal' phải có nhãn theo locale; datasource
      // masterData businessTypes (RETAIL/...) không chứa nó nên select
      // hiện raw enum tiếng Anh trong locale VI (wave1 ui-7).
      datasource: { type: 'static', options: [
        { label: { vi: 'Cá nhân', en: 'Personal' }, value: 'personal' },
        { label: { vi: 'Doanh nghiệp', en: 'Business' }, value: 'business' },
      ] },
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
          validations: [{
            type: 'min', value: 0,
            message: {
              vi: 'Số tiền bảo lãnh không được âm',
              en: 'Guaranteed amount must not be negative',
            },
          }],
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
    { name: 'key', get label() { return tr('common.key'); }, sortable: true },
    { name: 'name', label: { vi: 'Tên', en: 'Name' }, sortable: true },
    { name: 'slaType', label: { vi: 'Loại SLA', en: 'SLA type' }, sortable: true },
    { name: 'businessCalendarType', label: { vi: 'Lịch', en: 'Calendar' } },
    { name: 'version', label: { vi: 'Phiên bản', en: 'Version' }, sortable: true },
  ],
};
