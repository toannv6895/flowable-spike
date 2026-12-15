import type { ComponentType as ReactComponentType } from 'react';
import {
  AlignLeftOutlined, ApiOutlined, AppstoreOutlined, BarChartOutlined,
  BarsOutlined, BlockOutlined, BorderOutlined, CalendarOutlined,
  CheckCircleOutlined, CheckSquareOutlined, CloudServerOutlined,
  ClusterOutlined, ColumnWidthOutlined, ContainerOutlined,
  DashboardOutlined, DatabaseOutlined, DownSquareOutlined, EditOutlined,
  FileImageOutlined, FilePdfOutlined, FileTextOutlined, FilterOutlined,
  FontSizeOutlined, FormOutlined, FunctionOutlined, IdcardOutlined,
  InsertRowBelowOutlined, LayoutOutlined, LinkOutlined, LockOutlined,
  MinusOutlined, NumberOutlined, OrderedListOutlined, PaperClipOutlined,
  PictureOutlined, PlayCircleOutlined, PlusCircleOutlined, ProfileOutlined,
  PushpinOutlined, ScheduleOutlined, SlidersOutlined, SnippetsOutlined,
  SolutionOutlined, TableOutlined, TagOutlined, TeamOutlined,
  ThunderboltOutlined, UnorderedListOutlined, UploadOutlined, UserOutlined,
  WarningOutlined,
} from '@ant-design/icons';
import type { ComponentType, PageBlockType } from '../formspike/schema';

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
  switch: ThunderboltOutlined,
  checkboxGroup: BarsOutlined,
  multiSelect: UnorderedListOutlined,
  dataObjectSelect: DatabaseOutlined,
  serviceModelSelect: CloudServerOutlined,
  heading: FontSizeOutlined,
  label: SnippetsOutlined,
  divider: MinusOutlined,
  blankSpace: BorderOutlined,
  image: PictureOutlined,
  badge: TagOutlined,
  progress: DashboardOutlined,
  alert: WarningOutlined,
  textDisplay: AlignLeftOutlined,
  textList: UnorderedListOutlined,
  list: BarsOutlined,
  chart: BarChartOutlined,
  validationPanel: WarningOutlined,
  iframe: LayoutOutlined,
  panel: BlockOutlined,
  tabs: AppstoreOutlined,
  wizard: OrderedListOutlined,
  accordion: BarsOutlined,
  modal: ContainerOutlined,
  subform: InsertRowBelowOutlined,
  masterDetail: ColumnWidthOutlined,
  taskList: ScheduleOutlined,
  processList: ClusterOutlined,
  caseList: SolutionOutlined,
  queryTable: TableOutlined,
  dataObjectTable: DatabaseOutlined,
  serviceModelTable: CloudServerOutlined,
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
};

export function PaletteTypeIcon({ type }: { type: ComponentType }) {
  const Icon = TYPE_ICONS[type] ?? BlockOutlined;
  return <Icon aria-hidden />;
}

const BLOCK_ICONS: Partial<Record<PageBlockType, ReactComponentType>> = {
  heading: FontSizeOutlined,
  text: AlignLeftOutlined,
  kpi: DashboardOutlined,
  chart: BarChartOutlined,
  datatable: TableOutlined,
  list: UnorderedListOutlined,
  detail: ProfileOutlined,
  filterBar: FilterOutlined,
};

export function PaletteBlockIcon({ type }: { type: PageBlockType }) {
  const Icon = BLOCK_ICONS[type] ?? BlockOutlined;
  return <Icon aria-hidden />;
}
