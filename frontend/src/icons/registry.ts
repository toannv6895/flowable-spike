// Icon registry hành động (F3, constitution 2026-12-23 + design §5).
//
// Khoá là (action × context), KHÔNG phải tên icon đơn độc: cùng một
// hình đổi nghĩa theo ngữ cảnh (Check = phê duyệt ở nút, CheckCircle =
// trạng thái đã đạt; Star filled/outline là trạng thái chọn, không
// phải hai hành động). Icon miền (loại node BPMN/CMMN, component type
// biểu mẫu, model type) không vào bảng hành động này — chúng chỉ có
// bảng đối chiếu DOMAIN_ICON_CROSSWALK ở dưới, không ép alias khi
// nghĩa không tương ứng (adversarial bẫy 5).
//
// Bảng xuất cả dạng dữ liệu thuần (ICON_REGISTRY_DATA / ICON_ALIASES)
// để linter UI Gate đọc cùng một nguồn, không chép bảng tay lần hai.
// Thêm action/context mới = architect duyệt (hợp đồng đóng băng §5.1).
import { createElement, type ComponentType, type CSSProperties } from 'react';
import {
  AppstoreOutlined, ArrowDownOutlined, ArrowLeftOutlined,
  ArrowRightOutlined, ArrowUpOutlined, BellOutlined, CalendarOutlined, CaretDownOutlined,
  CaretRightOutlined, CheckCircleOutlined, CheckOutlined,
  CloseCircleOutlined, CloseOutlined, CompressOutlined, CopyOutlined,
  DeleteOutlined, DownloadOutlined, DragOutlined, EditOutlined,
  EllipsisOutlined, ExpandOutlined, ExportOutlined, EyeInvisibleOutlined,
  EyeOutlined, FilterOutlined, HolderOutlined, HomeOutlined,
  ImportOutlined, InfoCircleOutlined, LeftOutlined, LinkOutlined,
  LockOutlined, LogoutOutlined, PauseCircleOutlined, PlayCircleOutlined,
  PlusOutlined, PrinterOutlined, PushpinFilled, PushpinOutlined,
  QuestionCircleOutlined, RedoOutlined, ReloadOutlined, RightOutlined,
  RollbackOutlined, SaveOutlined, SearchOutlined, SendOutlined,
  RocketOutlined, DatabaseOutlined,
  SettingOutlined, ShareAltOutlined, StarFilled, StarOutlined,
  SyncOutlined, TeamOutlined, UndoOutlined, UnlockOutlined,
  UploadOutlined, UpOutlined, DownOutlined, UserOutlined,
  WarningOutlined, ExportOutlined as ExternalOutlined,
} from '@ant-design/icons';

/** Ngữ cảnh/cấp của icon hành động. `utility` là mặc định. */
export type IconContext =
  | 'utility'    // icon-only trong toolbar (constitution: + tooltip/aria)
  | 'primary'    // icon + label của hành động chính
  | 'status'     // trạng thái kết quả, không phải nút bấm
  | 'navigation' // pager / breadcrumb / cây / mở chi tiết
  | 'inline'     // icon kèm số/chữ trong dòng meta, nhãn
  | 'selected'   // trạng thái đã chọn của toggle (filled)
  | 'unselected';// trạng thái chưa chọn của toggle (outline)

/** Hành động chuẩn (design §5.1) + hành động chrome đã có glyph thật. */
export type CanonicalAction =
  | 'refresh' | 'sync' | 'retry' | 'filter' | 'search' | 'plus'
  | 'download' | 'upload' | 'import' | 'export' | 'trash' | 'edit'
  | 'eye' | 'eyeOff' | 'gear' | 'bell' | 'check' | 'x' | 'close'
  | 'save' | 'send' | 'play' | 'pause' | 'undo' | 'redo' | 'more'
  | 'star' | 'pin' | 'lock' | 'unlock' | 'copy' | 'link' | 'drag'
  | 'expand' | 'compress' | 'warning' | 'info' | 'question' | 'print'
  | 'calendar' | 'user' | 'team' | 'home' | 'logout' | 'share'
  | 'chevronLeft' | 'chevronRight' | 'chevronDown' | 'chevronUp'
  | 'external' | 'sortAsc' | 'sortDesc' | 'grid' | 'return'
  | 'deploy' | 'database'
  | 'arrowLeft' | 'arrowRight';

type IconComponent = ComponentType<{
  'aria-hidden'?: boolean | 'true' | 'false';
  className?: string;
  style?: CSSProperties;
  spin?: boolean;
}>;

interface RegistryEntry {
  /** Tên component antd (dữ liệu thuần cho linter). */
  antd: string;
  component: IconComponent;
  /** Vì sao hình này đúng nghĩa hành động (forced-choice). */
  meaning: string;
}

type EntrySpec = [antd: string, component: IconComponent, meaning: string];

const e = ([antd, component, meaning]: EntrySpec): RegistryEntry =>
  ({ antd, component, meaning });

/**
 * Bảng khoá (action × context). Chỉ khai context lệch khỏi mặc định;
 * context không khai rơi về `utility`. Phân biệt bắt buộc (design §5.1):
 * import/export ≠ upload/download; sync ≠ refresh; close (đóng hộp
 * thoại) ≠ x (từ chối); check status ≠ nút phê duyệt.
 */
const TABLE: Record<CanonicalAction, Partial<Record<IconContext, EntrySpec>>> = {
  refresh: { utility: ['ReloadOutlined', ReloadOutlined, 'mũi tên vòng = làm mới'] },
  sync: { utility: ['SyncOutlined', SyncOutlined, 'hai mũi tên vòng = đồng bộ dữ liệu, không phải làm mới màn'] },
  retry: {
    utility: ['RedoOutlined', RedoOutlined, 'mũi tên cong tới = thử lại'],
    inline: ['RedoOutlined', RedoOutlined, 'mũi tên cong tới kèm số lần thử lại'],
  },
  filter: { utility: ['FilterOutlined', FilterOutlined, 'phễu = lọc'] },
  search: { utility: ['SearchOutlined', SearchOutlined, 'kính lúp = tìm kiếm'] },
  plus: { utility: ['PlusOutlined', PlusOutlined, 'dấu cộng = thêm/tạo mới'] },
  download: { utility: ['DownloadOutlined', DownloadOutlined, 'mũi tên chúi xuống khay = tải xuống'] },
  upload: { utility: ['UploadOutlined', UploadOutlined, 'mũi tên hướng lên khỏi khay = tải lên'] },
  import: { utility: ['ImportOutlined', ImportOutlined, 'mũi tên vào hộp = nhập/đưa vào hệ thống, khác tải file lên'] },
  export: { utility: ['ExportOutlined', ExportOutlined, 'mũi tên ra khỏi hộp = xuất/đưa ra, khác tải file xuống'] },
  trash: { utility: ['DeleteOutlined', DeleteOutlined, 'thùng rác = xoá'] },
  edit: { utility: ['EditOutlined', EditOutlined, 'bút = sửa'] },
  eye: { utility: ['EyeOutlined', EyeOutlined, 'con mắt = xem trước/hiện'] },
  eyeOff: { utility: ['EyeInvisibleOutlined', EyeInvisibleOutlined, 'mắt gạch = ẩn'] },
  gear: { utility: ['SettingOutlined', SettingOutlined, 'bánh răng = cài đặt (cờ lê Tool là Hub/miền, không phải cài đặt)'] },
  bell: { utility: ['BellOutlined', BellOutlined, 'chuông = thông báo, không dùng cho bắt đầu'] },
  check: {
    utility: ['CheckOutlined', CheckOutlined, 'dấu tick = phê duyệt/chọn'],
    primary: ['CheckOutlined', CheckOutlined, 'dấu tick = phê duyệt'],
    status: ['CheckCircleOutlined', CheckCircleOutlined, 'tick trong vòng = đã đạt/hoàn thành (trạng thái, không phải nút)'],
    inline: ['CheckOutlined', CheckOutlined, 'dấu tick kèm số đạt'],
  },
  x: {
    utility: ['CloseCircleOutlined', CloseCircleOutlined, 'x trong vòng = từ chối, phân biệt đóng hộp thoại'],
    primary: ['CloseCircleOutlined', CloseCircleOutlined, 'x trong vòng = từ chối'],
    status: ['CloseCircleOutlined', CloseCircleOutlined, 'x trong vòng = không đạt/thất bại'],
    inline: ['CloseOutlined', CloseOutlined, 'x kèm số không đạt'],
  },
  close: { utility: ['CloseOutlined', CloseOutlined, 'x trần = đóng hộp thoại/panel'] },
  save: { utility: ['SaveOutlined', SaveOutlined, 'đĩa mềm = lưu'] },
  send: { utility: ['SendOutlined', SendOutlined, 'mũi tên giấy = gửi'] },
  play: { utility: ['PlayCircleOutlined', PlayCircleOutlined, 'tam giác trong vòng = chạy/bắt đầu'] },
  pause: { utility: ['PauseCircleOutlined', PauseCircleOutlined, 'hai vạch trong vòng = tạm dừng'] },
  undo: { utility: ['UndoOutlined', UndoOutlined, 'mũi tên cong ngược = hoàn tác'] },
  redo: { utility: ['RedoOutlined', RedoOutlined, 'mũi tên cong tới = làm lại'] },
  more: { utility: ['EllipsisOutlined', EllipsisOutlined, 'ba chấm ngang = thao tác khác'] },
  star: {
    utility: ['StarOutlined', StarOutlined, 'sao rỗng = đánh dấu yêu thích'],
    selected: ['StarFilled', StarFilled, 'sao đặc = đã yêu thích (trạng thái)'],
    unselected: ['StarOutlined', StarOutlined, 'sao rỗng = chưa yêu thích (trạng thái)'],
    inline: ['StarFilled', StarFilled, 'sao đặc kèm tên = mục yêu thích'],
  },
  pin: {
    utility: ['PushpinOutlined', PushpinOutlined, 'ghim rỗng = ghim'],
    selected: ['PushpinFilled', PushpinFilled, 'ghim đặc = đã ghim (trạng thái)'],
    unselected: ['PushpinOutlined', PushpinOutlined, 'ghim rỗng = chưa ghim (trạng thái)'],
  },
  lock: { utility: ['LockOutlined', LockOutlined, 'ổ khoá đóng = khoá'] },
  unlock: { utility: ['UnlockOutlined', UnlockOutlined, 'ổ khoá mở = mở khoá'] },
  copy: { utility: ['CopyOutlined', CopyOutlined, 'hai trang chồng = sao chép/nhân bản'] },
  link: { utility: ['LinkOutlined', LinkOutlined, 'mắt xích = liên kết'] },
  drag: { utility: ['HolderOutlined', HolderOutlined, 'chấm nắm = kéo-thả'] },
  expand: {
    utility: ['ExpandOutlined', ExpandOutlined, 'mũi tên ra góc = phóng to/toàn màn'],
    navigation: ['CaretRightOutlined', CaretRightOutlined, 'tam giác phải = mở rộng nút cây'],
  },
  compress: {
    utility: ['CompressOutlined', CompressOutlined, 'mũi tên vào góc = thu nhỏ'],
    navigation: ['CaretDownOutlined', CaretDownOutlined, 'tam giác xuống = thu gọn nút cây'],
  },
  warning: {
    utility: ['WarningOutlined', WarningOutlined, 'tam giác chấm than = cảnh báo'],
    status: ['WarningOutlined', WarningOutlined, 'tam giác chấm than = trạng thái cảnh báo'],
    inline: ['WarningOutlined', WarningOutlined, 'tam giác chấm than kèm dòng sự cố'],
  },
  info: { utility: ['InfoCircleOutlined', InfoCircleOutlined, 'chữ i trong vòng = thông tin'] },
  question: { utility: ['QuestionCircleOutlined', QuestionCircleOutlined, 'dấu hỏi trong vòng = trợ giúp'] },
  print: { utility: ['PrinterOutlined', PrinterOutlined, 'máy in = in'] },
  calendar: { utility: ['CalendarOutlined', CalendarOutlined, 'lịch = ngày/hẹn giờ'] },
  user: {
    utility: ['UserOutlined', UserOutlined, 'người = một người dùng'],
    inline: ['UserOutlined', UserOutlined, 'người kèm số thành viên'],
  },
  team: { utility: ['TeamOutlined', TeamOutlined, 'nhóm người = nhóm/đội'] },
  home: { utility: ['HomeOutlined', HomeOutlined, 'nhà = trang chủ'] },
  logout: { utility: ['LogoutOutlined', LogoutOutlined, 'mũi tên ra cửa = đăng xuất'] },
  share: { utility: ['ShareAltOutlined', ShareAltOutlined, 'nút nối = chia sẻ'] },
  chevronLeft: {
    utility: ['LeftOutlined', LeftOutlined, 'mũi tên trái = quay lại/trang trước'],
    navigation: ['LeftOutlined', LeftOutlined, 'mũi tên trái = trang trước'],
  },
  chevronRight: {
    utility: ['RightOutlined', RightOutlined, 'mũi tên phải = tiếp theo'],
    navigation: ['RightOutlined', RightOutlined, 'mũi tên phải = trang sau/mở chi tiết/phân cách breadcrumb'],
  },
  chevronDown: {
    utility: ['DownOutlined', DownOutlined, 'mũi tên xuống = mở danh sách'],
    inline: ['DownOutlined', DownOutlined, 'mũi tên xuống = rẽ vào giai đoạn thay thế'],
  },
  chevronUp: { utility: ['UpOutlined', UpOutlined, 'mũi tên lên = thu danh sách'] },
  external: { utility: ['ExportOutlined', ExternalOutlined, 'mũi tên ra hộp = mở ngoài/xuất'] },
  sortAsc: { inline: ['ArrowUpOutlined', ArrowUpOutlined, 'mũi tên lên = sắp xếp tăng dần'], utility: ['ArrowUpOutlined', ArrowUpOutlined, 'mũi tên lên = sắp xếp tăng dần'] },
  sortDesc: { inline: ['ArrowDownOutlined', ArrowDownOutlined, 'mũi tên xuống = sắp xếp giảm dần'], utility: ['ArrowDownOutlined', ArrowDownOutlined, 'mũi tên xuống = sắp xếp giảm dần'] },
  grid: { utility: ['AppstoreOutlined', AppstoreOutlined, 'lưới ô = lưới/bảng ô'] },
  return: { inline: ['RollbackOutlined', RollbackOutlined, 'mũi tên quay đầu = trở về giai đoạn chính'], utility: ['RollbackOutlined', RollbackOutlined, 'mũi tên quay đầu = trở về'] },
  arrowLeft: { inline: ['ArrowLeftOutlined', ArrowLeftOutlined, 'mũi tên trái = ánh xạ từ nguồn'], utility: ['ArrowLeftOutlined', ArrowLeftOutlined, 'mũi tên trái'] },
  deploy: { utility: ['RocketOutlined', RocketOutlined, 'tên lửa = triển khai/phát hành, không phải tải lên mây'], primary: ['RocketOutlined', RocketOutlined, 'tên lửa = triển khai'] },
  database: { utility: ['DatabaseOutlined', DatabaseOutlined, 'trụ cơ sở dữ liệu = dữ liệu/chỉ mục, không phải đồng bộ'] },
  arrowRight: { inline: ['ArrowRightOutlined', ArrowRightOutlined, 'mũi tên phải = chuyển tới'], utility: ['ArrowRightOutlined', ArrowRightOutlined, 'mũi tên phải'] },
};

/** Tra icon theo (action × context); context lạ rơi về utility. */
export function iconFor(
  action: CanonicalAction, context: IconContext = 'utility',
): RegistryEntry {
  const row = TABLE[action];
  return e(row[context] ?? row.utility ?? row.inline ?? row.navigation!);
}

/** Giá trị `data-icon` chuẩn cho linter: action, kèm context khi lệch. */
export function dataIconFor(
  action: CanonicalAction, context: IconContext = 'utility',
): string {
  return context === 'utility' ? action : `${action}:${context}`;
}

/**
 * Render icon chuẩn bọc span `data-icon` (linter không phụ thuộc
 * `svg[data-icon]` của antd). Icon luôn aria-hidden: tên truy cập nằm
 * ở nút/nhãn bao ngoài (aria-label/title giữ nguyên nơi gọi).
 */
export function CanonicalIcon(props: {
  action: CanonicalAction;
  context?: IconContext;
  className?: string;
  style?: CSSProperties;
  spin?: boolean;
}) {
  const context = props.context ?? 'utility';
  const { component: Icon } = iconFor(props.action, context);
  return createElement(
    'span',
    {
      'data-icon': dataIconFor(props.action, context),
      'aria-hidden': true,
      className: props.className,
      style: { display: 'inline-flex', alignItems: 'center', lineHeight: 0, flex: '0 0 auto', ...props.style },
    },
    createElement(Icon, { 'aria-hidden': true, spin: props.spin }),
  );
}

/** Dữ liệu thuần cho linter: `${action}:${context}` -> tên antd. */
export const ICON_REGISTRY_DATA: Readonly<Record<string, string>> =
  Object.freeze(Object.fromEntries(
    (Object.keys(TABLE) as CanonicalAction[]).flatMap((action) =>
      (Object.keys(TABLE[action]) as IconContext[]).map((context) => [
        dataIconFor(action, context), TABLE[action][context]![0],
      ])),
  ));

/**
 * Bảng alias: tên antd/glyph cũ -> cách dùng chuẩn. `forbidden` là
 * dùng sai nghĩa phải sửa; `alias` là tên cũ còn sống, di trú dần.
 * Linter đọc bảng này để bắt cùng hành động hai icon / sai nghĩa.
 */
export interface IconAlias {
  from: string;
  to: string;
  kind: 'forbidden' | 'alias' | 'domain-only';
  reason: string;
}
export const ICON_ALIASES: readonly IconAlias[] = Object.freeze([
  { from: 'SyncOutlined (làm mới màn)', to: 'refresh=ReloadOutlined', kind: 'forbidden', reason: 'Sync là đồng bộ dữ liệu (Identity/Access), đổi refresh thành Sync là nói dối người dùng' },
  { from: 'RetweetOutlined (làm mới)', to: 'refresh=ReloadOutlined', kind: 'forbidden', reason: 'Retweet là chia sẻ lại/lặp, không phải làm mới' },
  { from: 'PlusOutlined (tải file lên)', to: 'upload=UploadOutlined', kind: 'forbidden', reason: 'Cộng là tạo mới; tải lên là mũi tên hướng lên (constitution)' },
  { from: 'FormOutlined (Import OpenAPI)', to: 'import=ImportOutlined', kind: 'forbidden', reason: 'Form là biểu mẫu; Import OpenAPI là nhập định nghĩa vào hệ thống' },
  { from: 'BellOutlined (bắt đầu)', to: 'play=PlayCircleOutlined', kind: 'forbidden', reason: 'Chuông là thông báo; bắt đầu là tam giác chạy' },
  { from: 'ToolOutlined (cài đặt)', to: 'gear=SettingOutlined', kind: 'forbidden', reason: 'Cờ lê là Hub/miền, forced-choice trượt; cài đặt là bánh răng' },
  { from: 'SlidersOutlined (cài đặt/lọc)', to: 'gear=SettingOutlined / filter=FilterOutlined', kind: 'forbidden', reason: 'Thanh trượt là tinh chỉnh/slider miền, không phải cài đặt hay lọc' },
  { from: 'CloudDownloadOutlined', to: 'download=DownloadOutlined', kind: 'alias', reason: 'Một họ tải xuống duy nhất; mây chỉ khi nghĩa thật là đám mây' },
  { from: 'CloudUploadOutlined', to: 'upload=UploadOutlined', kind: 'alias', reason: 'Một họ tải lên duy nhất' },
  { from: 'CloudUploadOutlined (Triển khai)', to: 'deploy=RocketOutlined', kind: 'forbidden', reason: 'Triển khai là phát hành phiên bản, không phải tải file lên mây (finding Hub 2026-12-24)' },
  { from: 'ReloadOutlined (Thử lại)', to: 'retry=RedoOutlined', kind: 'forbidden', reason: 'Reload là làm mới màn; thử lại thao tác lỗi là mũi tên cong tới (finding Inspect 2026-12-24)' },
  { from: 'SyncOutlined (Dựng lại chỉ mục)', to: 'database=DatabaseOutlined', kind: 'forbidden', reason: 'Dựng lại chỉ mục là thao tác dữ liệu; Sync đọc thành đồng bộ/làm mới' },
  { from: 'MoreOutlined (ba chấm dọc)', to: 'more=EllipsisOutlined', kind: 'alias', reason: 'Thao tác khác chuẩn hoá ba chấm ngang; dọc chỉ khi hàng dọc có chủ đích' },
  { from: 'ExclamationCircleOutlined (cảnh báo)', to: 'warning=WarningOutlined', kind: 'alias', reason: 'Cảnh báo chuẩn là tam giác chấm than; vòng chấm than là trạng thái miền' },
  { from: 'DragOutlined', to: 'drag=HolderOutlined', kind: 'alias', reason: 'Tay nắm kéo-thả một hình duy nhất' },
  { from: 'glyph text (‹›★✓✗◆↻▸▾⊞…)', to: 'CanonicalIcon / icon antd svg', kind: 'forbidden', reason: 'Tâm mực glyph lệch quang học (+2,0px đo ở pilot), không phải svg design system' },
  { from: 'ImportOutlined (dataInput BPMN/DMN)', to: 'domain:bpmn.dataInput', kind: 'domain-only', reason: 'Icon miền loại node, không kiểm ngữ nghĩa hành động import' },
  { from: 'SyncOutlined (compensateEnd BPMN)', to: 'domain:bpmn.compensateEnd', kind: 'domain-only', reason: 'Icon miền loại node, không phải hành động đồng bộ' },
  { from: 'ThunderboltOutlined (event/action miền)', to: 'domain:*.event', kind: 'domain-only', reason: 'Tia chớp là loại sự kiện miền, không phải hành động' },
]);

/**
 * Đối chiếu icon miền palette (antd, React) ↔ canvas (canvasIcons.ts,
 * path stroke 24×24). Chỉ ghi cặp có nghĩa tương ứng thật; `canvas:
 * null` là palette không có hình canvas tương ứng (hình khối node tự
 * nó là dấu hiệu: gateway thoi, event vòng, stage khung) — không ép
 * alias. Nguồn: PALETTE_GLYPH (BpmnEditor), GLYPH (CmmnEditor),
 * drawCanvasIcon trong bpmn/cmmn diagram.ts, TYPE_ICONS (PaletteIcons).
 */
export interface DomainIconPair {
  domain: string;
  palette: string;
  canvas: string | null;
  note: string;
}
export const DOMAIN_ICON_CROSSWALK: readonly DomainIconPair[] = Object.freeze([
  // BPMN task: palette antd ↔ canvas kind (bpmn/diagram.ts)
  { domain: 'bpmn.userTask', palette: 'UserOutlined', canvas: '(vẽ tay: đầu+vai)', note: 'Cùng nghĩa người; canvas không dùng kind userEvent' },
  { domain: 'bpmn.serviceTask', palette: 'ApiOutlined', canvas: 'service', note: 'Bánh răng canvas = dịch vụ; palette Api — lệch hình, cùng miền, ghi nhận không ép' },
  { domain: 'bpmn.scriptTask', palette: 'CodeOutlined', canvas: 'code', note: 'Khớp nghĩa mã nguồn' },
  { domain: 'bpmn.dmnTask', palette: 'TableOutlined', canvas: 'table', note: 'Khớp nghĩa bảng' },
  { domain: 'bpmn.businessRuleTask', palette: 'SolutionOutlined', canvas: 'businessRule', note: 'Canvas bảng chia cột; palette khác hình' },
  { domain: 'bpmn.auditTask', palette: 'AuditOutlined', canvas: 'audit', note: 'Khớp nghĩa kiểm tra' },
  { domain: 'bpmn.callActivity', palette: 'DeploymentUnitOutlined', canvas: 'callActivity', note: 'Canvas hai khung chồng; palette khác hình' },
  { domain: 'bpmn.sendTask', palette: 'SendOutlined', canvas: 'send', note: 'Khớp nghĩa gửi' },
  { domain: 'bpmn.receiveTask', palette: 'InboxOutlined', canvas: 'receive', note: 'Khớp nghĩa nhận' },
  { domain: 'bpmn.manualTask', palette: 'CarryOutOutlined', canvas: 'manual', note: 'Canvas bàn tay; palette khác hình' },
  { domain: 'bpmn.task', palette: 'ProfileOutlined', canvas: 'task', note: 'Khớp nghĩa việc chung' },
  { domain: 'bpmn.gateway*', palette: 'GatewayOutlined/BranchesOutlined/NodeIndexOutlined/AimOutlined/PartitionOutlined', canvas: null, note: 'Hình thoi node + dấu trong thoi là dấu hiệu canvas, không có kind riêng' },
  { domain: 'bpmn.*Event', palette: 'PlayCircle/Mail/Clock/Thunderbolt/Stop…', canvas: null, note: 'Vòng event + marker envelope/plus là dấu hiệu canvas' },
  { domain: 'bpmn.dataInput/dataOutput', palette: 'ImportOutlined/ExportOutlined', canvas: null, note: 'Miền; trùng hình hành động import/export — data-icon phải là domain:' },
  { domain: 'bpmn.compensateEnd', palette: 'SyncOutlined', canvas: 'compensation (marker)', note: 'Miền; trùng hình sync — data-icon phải là domain:' },
  { domain: 'bpmn.loop/multiInstance', palette: '(thuộc tính, không palette)', canvas: 'loop/multiSequential/multiParallel', note: 'Marker canvas thuần' },
  // CMMN (CmmnEditor GLYPH ↔ cmmn/diagram.ts)
  { domain: 'cmmn.humanTask', palette: 'UserOutlined', canvas: '(vẽ tay: đầu+vai)', note: 'Khớp nghĩa người' },
  { domain: 'cmmn.caseTask', palette: 'BlockOutlined', canvas: 'caseTask', note: 'Canvas cặp hồ sơ; palette khối chung — ứng viên cấp icon riêng ở F4' },
  { domain: 'cmmn.decisionTask', palette: 'FormOutlined', canvas: 'table', note: 'Lệch nghĩa hình: palette biểu mẫu, canvas bảng quyết định — finding thiết kế, chưa đổi ở F3' },
  { domain: 'cmmn.auditTask', palette: 'AuditOutlined', canvas: 'audit', note: 'Khớp nghĩa hai phía' },
  { domain: 'cmmn.serviceTask', palette: 'ApiOutlined', canvas: 'service', note: 'Như bpmn.serviceTask' },
  { domain: 'cmmn.scriptTask', palette: 'CodeOutlined', canvas: 'code', note: 'Khớp nghĩa hai phía' },
  { domain: 'cmmn.httpTask', palette: 'SwapOutlined', canvas: 'http', note: 'Canvas hai mũi tên ngang; palette Swap cùng họ' },
  { domain: 'cmmn.processTask', palette: 'DeploymentUnitOutlined', canvas: 'callActivity (mặc định)', note: 'Canvas rơi về callActivity cho processTask — ghi nhận' },
  { domain: 'cmmn.milestone', palette: 'FlagOutlined', canvas: 'flag', note: 'Khớp nghĩa cờ mốc' },
  { domain: 'cmmn.caseFileItem', palette: 'FolderOutlined', canvas: 'document', note: 'Canvas tài liệu, palette thư mục — cùng miền hồ sơ' },
  { domain: 'cmmn.userEventListener', palette: 'AimOutlined', canvas: 'userEvent', note: 'Canvas người, palette tâm ngắm — lệch hình' },
  { domain: 'cmmn.signalEventListener', palette: 'RadarChartOutlined', canvas: 'signal', note: 'Cùng họ sóng' },
  { domain: 'cmmn.variableEventListener', palette: 'DatabaseOutlined', canvas: 'variable', note: 'Canvas dấu x biến; palette cơ sở dữ liệu — lệch hình' },
  { domain: 'cmmn.genericEventListener', palette: 'ThunderboltOutlined', canvas: 'bolt', note: 'Khớp tia chớp miền' },
  { domain: 'cmmn.timerEvent', palette: 'ClockCircleOutlined', canvas: '(vẽ tay: kim đồng hồ)', note: 'Khớp nghĩa giờ' },
  { domain: 'cmmn.stage/planFragment', palette: 'ContainerOutlined/PartitionOutlined', canvas: null, note: 'Khung stage là dấu hiệu canvas; planning/discretionary là marker' },
  // Form palette (PaletteIcons TYPE_ICONS): không có canvas tương ứng,
  // canvas builder là mock hình vẽ (data-mock), không ép cặp.
  { domain: 'form.componentType', palette: 'TYPE_ICONS (PaletteIcons.tsx)', canvas: null, note: 'Mock canvas giữ hình vẽ đại diện; tree/breadcrumb dùng chính TYPE_ICONS svg thay glyph paletteIcon' },
  { domain: 'form.fallback', palette: 'BlockOutlined', canvas: null, note: '6 type chưa có icon riêng rơi về Block: datatable/kpi/scopeDetail/work-action/tasks/dataObject (đo 2026-12-23)' },
]);

// DragOutlined giữ trong alias table; import để type-check tên tồn tại
// trong bản @ant-design/icons đang dùng (không render trực tiếp).
void DragOutlined;
