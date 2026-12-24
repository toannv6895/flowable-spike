import type { ComponentType as ReactComponentType } from 'react';
import {
  AlignLeftOutlined, ApiOutlined, AppstoreOutlined, AuditOutlined,
  BarChartOutlined, BoldOutlined, BorderOutlined,
  BarsOutlined, BlockOutlined, BorderInnerOutlined, CalendarOutlined,
  CarryOutOutlined,
  CheckCircleOutlined, CheckSquareOutlined, CloudServerOutlined,
  ClusterOutlined, ColumnWidthOutlined, ContainerOutlined,
  DashboardOutlined, DatabaseOutlined, DownSquareOutlined, EditOutlined,
  EyeInvisibleOutlined, FileImageOutlined, FilePdfOutlined,
  FileTextOutlined, FilterOutlined,
  FileSearchOutlined, FolderOutlined, FontSizeOutlined, FormOutlined,
  FunctionOutlined,
  GlobalOutlined, GroupOutlined, IdcardOutlined,
  InsertRowBelowOutlined, LayoutOutlined, LinkOutlined, LockOutlined,
  MenuOutlined, MinusOutlined, NumberOutlined, OrderedListOutlined,
  PaperClipOutlined, PartitionOutlined,
  PictureOutlined, PlayCircleOutlined, PlaySquareOutlined, PlusCircleOutlined,
  ProfileOutlined, ProjectOutlined, PushpinOutlined, ReadOutlined, RiseOutlined,
  ScheduleOutlined, SlidersOutlined,
  SnippetsOutlined,
  SolutionOutlined, SwapOutlined, TableOutlined, TagOutlined, TeamOutlined,
  ThunderboltOutlined, UnorderedListOutlined, UploadOutlined, UserOutlined,
  WarningOutlined,
} from '@ant-design/icons';
import type { ComponentType } from '../formspike/schema';

/** Icon antd nhất quán cho từng component type trong palette lưới. */
const TYPE_ICONS: Partial<Record<ComponentType, ReactComponentType>> = {
  text: FontSizeOutlined,
  textarea: AlignLeftOutlined,
  number: NumberOutlined,
  date: CalendarOutlined,
  password: LockOutlined,
  richText: FormOutlined,
  signature: EditOutlined,
  slider: SlidersOutlined,
  file: UploadOutlined,
  userPicker: UserOutlined,
  person: IdcardOutlined,
  groupOfPeople: TeamOutlined,
  select: DownSquareOutlined,
  radio: CheckCircleOutlined,
  checkbox: CheckSquareOutlined,
  switch: SwapOutlined,
  checkboxGroup: AppstoreOutlined,
  multiSelect: UnorderedListOutlined,
  dataObjectSelect: DatabaseOutlined,
  serviceModelSelect: CloudServerOutlined,
  heading: BoldOutlined,
  label: SnippetsOutlined,
  divider: MinusOutlined,
  blankSpace: BorderOutlined,
  image: PictureOutlined,
  badge: TagOutlined,
  progress: DashboardOutlined,
  alert: WarningOutlined,
  textDisplay: ReadOutlined,
  textList: OrderedListOutlined,
  list: BarsOutlined,
  chart: BarChartOutlined,
  validationPanel: AuditOutlined,
  iframe: LayoutOutlined,
  panel: GroupOutlined,
  tabs: FolderOutlined,
  wizard: PartitionOutlined,
  accordion: MenuOutlined,
  modal: ContainerOutlined,
  subform: InsertRowBelowOutlined,
  masterDetail: ColumnWidthOutlined,
  taskList: ScheduleOutlined,
  processList: ClusterOutlined,
  caseList: SolutionOutlined,
  queryTable: FilterOutlined,
  dataObjectTable: TableOutlined,
  serviceModelTable: GlobalOutlined,
  documentGallery: FileTextOutlined,
  pdfViewer: FilePdfOutlined,
  attachmentList: PaperClipOutlined,
  imageGallery: FileImageOutlined,
  button: PushpinOutlined,
  link: LinkOutlined,
  actionButton: PlayCircleOutlined,
  createInstanceButton: PlusCircleOutlined,
  userEventListenerButton: ThunderboltOutlined,
  expressionButton: FunctionOutlined,
  serviceButton: ApiOutlined,
  // F4A: 4 type trước rơi về BlockOutlined fallback trùng nhau —
  // icon miền phân biệt được theo nghĩa (bảng dữ liệu lưới / KPI
  // xu hướng / chi tiết hồ sơ / thao tác chạy trong khung).
  datatable: BorderInnerOutlined,
  kpi: RiseOutlined,
  scopeDetail: ProfileOutlined,
  'work-action': PlaySquareOutlined,
  record: FileSearchOutlined,
  // Kanban = cột giai đoạn (Project), lịch = ngày hẹn đã chốt
  // (CarryOut, phân biệt với date=Calendar).
  kanban: ProjectOutlined,
  calendar: CarryOutOutlined,
  hidden: EyeInvisibleOutlined,
};

export function PaletteTypeIcon({ type }: { type: ComponentType }) {
  const Icon = TYPE_ICONS[type] ?? BlockOutlined;
  return (
    <span data-icon={`domain:form.${type}`} aria-hidden
      style={{ display: 'inline-flex', alignItems: 'center' }}>
      <Icon aria-hidden />
    </span>
  );
}
