import type {
  GridHeaderIconMode, GridLines, GridStyleConfig, GridThemePreset,
} from './schema';

// R130 theme preset GridControl học style Syncfusion/DevExpress:
// Syncfusion Material (accent hồng #e3165b, header trắng, selected xám,
// gridline mảnh, toolbar trắng), Syncfusion Fluent (accent xanh
// #0f6cbd, selected xanh nhạt, header #fafafa), DevExpress GridView
// (header xám, selected xanh đậm chữ trắng, group header xanh nhạt,
// viền rõ). Preset chỉ là token mặc định: mọi màu designer cấu hình
// riêng trong properties đều ghi đè preset. Không copy CSS/asset của
// vendor — chỉ học bảng màu/độ tương phản/nhịp spacing.

export interface ResolvedGridTheme {
  preset: GridThemePreset;
  accentColor: string;
  headerBackgroundColor: string;
  headerColor: string;
  toolbarBackgroundColor: string;
  filterIndicatorColor: string;
  gridLines: GridLines;
  headerIconMode: GridHeaderIconMode;
  gridLineColor: string;
  groupHeaderBackgroundColor: string;
  groupHeaderColor: string;
  oddRowColor: string;
  evenRowColor: string;
  hoverRowColor: string;
  editingRowColor: string;
  selectedRowColor: string;
  selectedRowTextColor: string;
  selectedCellColor: string;
  borderRadius: number;
  headerFontSize: number;
  cellFontSize: number;
}

const PRESETS: Record<GridThemePreset, Omit<ResolvedGridTheme, 'preset'>> = {
  default: {
    accentColor: '#0f766e', headerBackgroundColor: '#f5f5f5',
    headerColor: '#434343', toolbarBackgroundColor: '#fafafa',
    filterIndicatorColor: '#0f766e', gridLines: 'both', headerIconMode: 'menu', gridLineColor: '#d7dee3',
    groupHeaderBackgroundColor: '#eef6f5', groupHeaderColor: '#134e4a',
    oddRowColor: '#ffffff', evenRowColor: '#f6f9fb',
    hoverRowColor: '#fafafa', editingRowColor: '#f0fdfa',
    selectedRowColor: '#fff7cc', selectedRowTextColor: '#1f1f1f',
    selectedCellColor: '#f3e2b3', borderRadius: 8,
    headerFontSize: 14, cellFontSize: 13.5,
  },
  syncfusionMaterial: {
    accentColor: '#e3165b', headerBackgroundColor: '#ffffff',
    headerColor: '#212121', toolbarBackgroundColor: '#ffffff',
    filterIndicatorColor: '#e3165b', gridLines: 'both', headerIconMode: 'menu', gridLineColor: '#d9d9d9',
    groupHeaderBackgroundColor: '#f5f5f5', groupHeaderColor: '#212121',
    oddRowColor: '#ffffff', evenRowColor: '#fafafa',
    hoverRowColor: '#eeeeee', editingRowColor: '#fce4ec',
    selectedRowColor: '#e0e0e0', selectedRowTextColor: '#212121',
    selectedCellColor: '#f8bbd0', borderRadius: 4,
    headerFontSize: 14, cellFontSize: 13.5,
  },
  syncfusionFluent: {
    accentColor: '#0f6cbd', headerBackgroundColor: '#fafafa',
    headerColor: '#242424', toolbarBackgroundColor: '#ffffff',
    filterIndicatorColor: '#0f6cbd', gridLines: 'both', headerIconMode: 'menu', gridLineColor: '#d9d9d9',
    groupHeaderBackgroundColor: '#f0f6fc', groupHeaderColor: '#0f3a5c',
    oddRowColor: '#ffffff', evenRowColor: '#f5f5f5',
    hoverRowColor: '#f0f0f0', editingRowColor: '#e5f1fb',
    selectedRowColor: '#cfe8fc', selectedRowTextColor: '#242424',
    selectedCellColor: '#b4d6fa', borderRadius: 4,
    headerFontSize: 14, cellFontSize: 13.5,
  },
  devexpress: {
    accentColor: '#0072c6', headerBackgroundColor: '#f2f2f2',
    headerColor: '#333333', toolbarBackgroundColor: '#f7f7f7',
    filterIndicatorColor: '#0072c6', gridLines: 'both', headerIconMode: 'menu', gridLineColor: '#cfcfcf',
    groupHeaderBackgroundColor: '#eaf2f8', groupHeaderColor: '#1f4e79',
    oddRowColor: '#ffffff', evenRowColor: '#f7f9fb',
    hoverRowColor: '#eaf2f8', editingRowColor: '#fff8e1',
    selectedRowColor: '#0072c6', selectedRowTextColor: '#ffffff',
    selectedCellColor: '#bcd9f2', borderRadius: 2,
    headerFontSize: 14, cellFontSize: 13.5,
  },
};

const HEX = /^#[0-9a-fA-F]{6}$/;
const pick = (value: string | undefined, fallback: string) =>
  (value && HEX.test(value) ? value : fallback);
const clamp = (value: number | undefined, fallback: number,
  min: number, max: number) => (Number.isFinite(value)
  ? Math.min(max, Math.max(min, Math.round(value as number))) : fallback);

export function resolveGridTheme(
  style: GridStyleConfig | undefined,
): ResolvedGridTheme {
  const preset = style?.theme && style.theme in PRESETS
    ? style.theme : 'default';
  const base = PRESETS[preset];
  return {
    preset,
    accentColor: pick(style?.accentColor, base.accentColor),
    headerBackgroundColor: pick(
      style?.headerBackgroundColor, base.headerBackgroundColor),
    headerColor: pick(style?.headerColor, base.headerColor),
    toolbarBackgroundColor: pick(
      style?.toolbarBackgroundColor, base.toolbarBackgroundColor),
    filterIndicatorColor: pick(
      style?.filterIndicatorColor, base.filterIndicatorColor),
    gridLines: style?.gridLines && ['both', 'horizontal', 'vertical', 'none']
      .includes(style.gridLines) ? style.gridLines : base.gridLines,
    headerIconMode: resolveHeaderIconMode(style?.headerIconMode),
    gridLineColor: pick(style?.gridLineColor, base.gridLineColor),
    groupHeaderBackgroundColor: pick(
      style?.groupHeaderBackgroundColor, base.groupHeaderBackgroundColor),
    groupHeaderColor: pick(style?.groupHeaderColor, base.groupHeaderColor),
    oddRowColor: pick(style?.oddRowColor, base.oddRowColor),
    evenRowColor: pick(style?.evenRowColor, base.evenRowColor),
    hoverRowColor: pick(style?.hoverRowColor, base.hoverRowColor),
    editingRowColor: pick(style?.editingRowColor, base.editingRowColor),
    selectedRowColor: pick(style?.selectedRowColor, base.selectedRowColor),
    selectedRowTextColor: pick(
      style?.selectedRowTextColor, base.selectedRowTextColor),
    selectedCellColor: pick(style?.selectedCellColor, base.selectedCellColor),
    borderRadius: clamp(style?.borderRadius, base.borderRadius, 0, 16),
    headerFontSize: clamp(style?.headerFontSize, base.headerFontSize, 12, 18),
    cellFontSize: clamp(style?.cellFontSize, base.cellFontSize, 12, 18),
  };
}

/** R136 border ô theo gridLines; cột cuối bỏ borderRight ở nơi gọi
 *  (last-child) để không kẻ đôi với viền ngoài. */
export function gridLineBorders(lines: GridLines, color: string): {
  borderRight: string; borderBottom: string;
} {
  return {
    borderRight: lines === 'both' || lines === 'vertical'
      ? `1px solid ${color}` : 'none',
    borderBottom: lines === 'both' || lines === 'horizontal'
      ? `1px solid ${color}` : 'none',
  };
}

/** R137 mặc định 'menu' (chỉ ⋮ sort/filter/columns, không trùng
 *  phễu); giá trị hỏng/thiếu rơi về 'menu'. */
export function resolveHeaderIconMode(
  mode: GridHeaderIconMode | undefined,
): GridHeaderIconMode {
  return mode && ['filterOnly', 'sortOnly', 'menu', 'both', 'none']
    .includes(mode)
    ? mode : 'menu';
}

/** R137 icon nào hiện trên header theo mode. */
export function gridHeaderIcons(mode: GridHeaderIconMode): {
  filter: boolean; menu: boolean; sort: boolean;
} {
  return {
    filter: mode === 'filterOnly' || mode === 'both',
    menu: mode === 'menu' || mode === 'both',
    sort: mode === 'sortOnly',
  };
}
