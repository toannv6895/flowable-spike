// F1 token một nguồn (refactor frontend 2026-12-23, design.md §3):
// DS_TOKENS là bảng token duy nhất. CSS đọc qua biến --ds-* do
// applyDesignTokens() bơm vào <html> trước render (main.tsx); antd
// đọc cùng bảng qua DS_ANTD_THEME. styles.css không còn định nghĩa
// biến :root nào (trừ --wa-* là theme runtime theo Workspace App).
//
// F1 giữ nguyên từng giá trị hiệu lực đang thắng cascade trước đây
// (computed diff = 0 là mục tiêu), chỉ tách ngữ nghĩa:
// - Khung panel/card/vùng đậm #8496a1 là `frame`; viền control/
//   divider antd #dde3e6 là `borderSubtle`. Hai giá trị khác nhau
//   có chủ đích, không hợp nhất trong lát cấu trúc này.
// - success/danger/warning tách fill (chấm/nền đặc, giá trị legacy)
//   khỏi text (chữ trạng thái đạt AA, giá trị --ds-* cũ).
// - Biến legacy (--border/--accent/...) giữ làm alias trỏ token mới
//   đúng giá trị cũ, để 778 lượt dùng trong styles.css (và các lượt
//   trong TSX) không đổi màu. Đổi tên lượt dùng là lát sau.
// - --ds-border cũ trong CSS mang màu khung #8496a1 (5 lượt dùng,
//   fallback #dde3e6 không bao giờ thắng) nên alias của nó trỏ
//   --ds-frame, KHÔNG trỏ --ds-border-subtle, để không đổi màu.
//   --ds-frame cũ là shorthand `1px solid var(--ds-border)` với
//   0 lượt dùng; từ F1 nó là màu khung theo design.md §3.2.
// §13/DC cũ: placeholder đạt AA, thang control 28/32/36, thang chữ
// 11/12/13/14/16, badge trạng thái đang chạy/đã giao là teal duy nhất.
export const DS_TOKENS = {
  color: {
    primary: '#0e7490',
    primaryHover: '#155e75',
    primaryActive: '#164e63',
    primaryTintSolid: '#e6f2f5',
    bg: '#f2f4f5',
    surface: '#ffffff',
    surface2: '#f7f9fa',
    text: '#24313a',
    textMuted: '#52616c',
    // Placeholder là chữ thường: cùng màu chữ phụ (6.39:1 trên trắng),
    // không dùng mặc định antd rgba(0,0,0,0.25) ≈ 1.84:1 (DC-1).
    placeholder: '#52616c',
    // Wave A T1: token ngữ nghĩa bổ sung, một nguồn DS_TOKENS.
    // textDisabled giữ giá trị AA của placeholder (6.39:1) thay vì
    // hạ xuống 3.06:1 — disabled vẫn phải đọc được lý do (DC-1).
    textDisabled: '#52616c',
    // Focus ring một kiểu toàn hệ (T2), cùng primary teal duy nhất.
    focusRing: '#0e7490',
    // Chấm đã-sửa (T3): amber 3.19:1 non-text, bắt buộc kèm
    // tooltip chữ (title) ở nơi render marker.
    changedDot: '#d97706',
    frame: '#8496a1',
    borderSubtle: '#dde3e6',
    borderMid: '#cbd5e1',
    borderStrong: '#64748b',
    // Chữ trạng thái (AA) tách khỏi fill đặc bên dưới.
    success: '#157347',
    successBg: '#eef7f1',
    successBorder: '#a3cbb2',
    danger: '#b42318',
    dangerHover: '#912018',
    dangerBg: '#fff5f5',
    dangerBorder: '#f0b4b4',
    // Badge warning AA: #92400e trên #fffbeb = 6.84:1.
    warning: '#92400e',
    warningBg: '#fffbeb',
    warningBorder: '#f0d48a',
    // Fill đặc: giá trị legacy --success/--danger/--warning cũ.
    successFill: '#1a9e54',
    dangerFill: '#c62f3b',
    warningFill: '#d9930d',
    scrollThumb: 'rgba(82,97,108,.55)',
    scrollThumbHover: 'rgba(82,97,108,.8)',
    // Minimap diagram (BPMN/CMMN, F5-C): SVG presentation attr
    // không qua CSS var tin cậy nên component đọc DS_TOKENS trực
    // tiếp; giữ nguyên màu minimap cũ.
    diagramNode: '#dbe7ec',
    diagramNodeStroke: '#7a8791',
    diagramEdge: '#b7c3cc',
    primaryTint08: 'rgba(14,116,144,0.08)',
  },
  // Palette biểu đồ 8 màu: DashboardsPanel đọc --ds-chart-1..8,
  // pie ở AntdDisplay đọc DS_TOKENS.chart (F5-C, thay palette
  // antd mặc định cũ).
  // Debt ghi rõ: #7c3aed (tím) và #db2777 (hồng) ngoài họ teal,
  // pie gán màu theo thứ tự dữ liệu — chốt palette + ánh xạ trạng
  // thái cố định là quyết định thị giác F5 (design.md §3.3/§13.1).
  chart: [
    '#0e7490', '#d97706', '#65a30d', '#7c3aed',
    '#dc2626', '#0891b2', '#db2777', '#52616c',
  ],
  radius: { sm: 4, md: 6, lg: 8, pill: 999 },
  // T2: focus ring + sàn vùng chạm (icon >=24, control >=32).
  focus: { width: 2, offset: 1 },
  target: { iconMin: 24, controlMin: 32 },
  // P1-C: bề rộng panel builder một nguồn token; >=1280 cố định
  // 252/292 không nhảy theo viewport, <1280 rail 56 + overlay palette.
  layout: { builderPalette: 252, builderInspector: 292, builderRail: 56 },
  control: { sm: 28, md: 32, lg: 36, mobile: 40 },
  // Tên khớp biến cũ: --ds-font=13 (base), --ds-font-md=14,
  // --ds-font-lg=16. Không đổi tên để giữ nguyên giá trị hiệu lực.
  font: { xs: 11, sm: 12, base: 13, md: 14, lg: 16 },
  space: { 1: 4, 2: 8, 3: 12, 4: 16, 6: 24 },
} as const;

// Alias legacy: tên cũ -> token mới mang đúng giá trị đang thắng
// cascade trước F1. Không thêm fallback hex ở bất kỳ đâu.
export const DS_LEGACY_ALIASES: Record<string, string> = {
  '--bg': 'var(--ds-bg)',
  '--surface': 'var(--ds-surface)',
  '--surface-2': 'var(--ds-surface-2)',
  '--border': 'var(--ds-frame)',
  '--text': 'var(--ds-text)',
  '--muted': 'var(--ds-text-muted)',
  '--accent': 'var(--ds-primary)',
  '--accent-2': 'var(--ds-primary)',
  '--success': 'var(--ds-success-fill)',
  '--danger': 'var(--ds-danger-fill)',
  '--warning': 'var(--ds-warning-fill)',
  '--radius': 'var(--ds-radius)',
};

/** Thuần, test được không cần DOM: token -> CSS custom properties. */
export function dsCssVars(): Record<string, string> {
  const c = DS_TOKENS.color;
  const px = (n: number) => `${n}px`;
  const vars: Record<string, string> = {
    '--ds-primary': c.primary,
    '--ds-primary-hover': c.primaryHover,
    '--ds-primary-active': c.primaryActive,
    // Tint đặc một giá trị palette (UI9 2026-12-24): color-mix cũ
    // tính ra màu ngoài palette, linter token-drift mọi màn.
    '--ds-primary-tint': c.primaryTintSolid,
    '--ds-primary-tint-solid': c.primaryTintSolid,
    '--ds-bg': c.bg,
    '--ds-surface': c.surface,
    '--ds-surface-2': c.surface2,
    '--ds-text': c.text,
    '--ds-text-muted': c.textMuted,
    '--ds-placeholder': c.placeholder,
    '--ds-text-disabled': c.textDisabled,
    '--ds-focus-ring': c.focusRing,
    '--ds-changed-dot': c.changedDot,
    '--ds-focus-width': px(DS_TOKENS.focus.width),
    '--ds-focus-offset': px(DS_TOKENS.focus.offset),
    '--ds-target-icon-min': px(DS_TOKENS.target.iconMin),
    '--ds-target-control-min': px(DS_TOKENS.target.controlMin),
    '--ds-builder-palette-w': px(DS_TOKENS.layout.builderPalette),
    '--ds-builder-inspector-w': px(DS_TOKENS.layout.builderInspector),
    '--ds-builder-rail-w': px(DS_TOKENS.layout.builderRail),
    '--ds-frame': c.frame,
    '--ds-border-subtle': c.borderSubtle,
    '--ds-border-mid': c.borderMid,
    '--ds-border-strong': c.borderStrong,
    // Alias giữ giá trị hiệu lực cũ của --ds-border (màu khung).
    '--ds-border': 'var(--ds-frame)',
    '--ds-success': c.success,
    '--ds-success-strong': c.success,
    '--ds-success-bg': c.successBg,
    '--ds-success-border': c.successBorder,
    '--ds-success-fill': c.successFill,
    '--ds-danger': c.danger,
    '--ds-danger-hover': c.dangerHover,
    '--ds-danger-bg': c.dangerBg,
    '--ds-danger-border': c.dangerBorder,
    '--ds-danger-fill': c.dangerFill,
    '--ds-warning': c.warning,
    '--ds-warning-strong': c.warning,
    '--ds-warning-bg': c.warningBg,
    '--ds-warning-border': c.warningBorder,
    '--ds-warning-fill': c.warningFill,
    '--ds-scroll-thumb': c.scrollThumb,
    '--ds-scroll-thumb-hover': c.scrollThumbHover,
    '--ds-diagram-node': c.diagramNode,
    '--ds-diagram-node-stroke': c.diagramNodeStroke,
    '--ds-diagram-edge': c.diagramEdge,
    '--ds-primary-tint-08': c.primaryTint08,
    '--ds-radius-sm': px(DS_TOKENS.radius.sm),
    '--ds-radius': px(DS_TOKENS.radius.md),
    '--ds-radius-lg': px(DS_TOKENS.radius.lg),
    '--ds-radius-pill': px(DS_TOKENS.radius.pill),
    '--ds-control-h-sm': px(DS_TOKENS.control.sm),
    '--ds-control-h': px(DS_TOKENS.control.md),
    '--ds-control-h-lg': px(DS_TOKENS.control.lg),
    '--ds-control-h-mobile': px(DS_TOKENS.control.mobile),
    '--ds-font-xs': px(DS_TOKENS.font.xs),
    '--ds-font-sm': px(DS_TOKENS.font.sm),
    '--ds-font': px(DS_TOKENS.font.base),
    '--ds-font-md': px(DS_TOKENS.font.md),
    '--ds-font-lg': px(DS_TOKENS.font.lg),
    '--ds-space-1': px(DS_TOKENS.space[1]),
    '--ds-space-2': px(DS_TOKENS.space[2]),
    '--ds-space-3': px(DS_TOKENS.space[3]),
    '--ds-space-4': px(DS_TOKENS.space[4]),
    '--ds-space-6': px(DS_TOKENS.space[6]),
  };
  DS_TOKENS.chart.forEach((color, i) => {
    vars[`--ds-chart-${i + 1}`] = color;
  });
  return { ...vars, ...DS_LEGACY_ALIASES };
}

/** Gọi một lần trong main.tsx trước createRoot().render(). */
export function applyDesignTokens(
  el: HTMLElement = document.documentElement,
): void {
  for (const [name, value] of Object.entries(dsCssVars())) {
    el.style.setProperty(name, value);
  }
}

// Tên export cũ giữ nguyên cho nơi đang import, suy từ DS_TOKENS.
export const DS_PRIMARY = DS_TOKENS.color.primary;
export const DS_PRIMARY_HOVER = DS_TOKENS.color.primaryHover;
export const DS_PRIMARY_ACTIVE = DS_TOKENS.color.primaryActive;
export const DS_DANGER = DS_TOKENS.color.danger;
export const DS_TEXT = DS_TOKENS.color.text;
export const DS_MUTED = DS_TOKENS.color.textMuted;
export const DS_PLACEHOLDER = DS_TOKENS.color.placeholder;
// DS_BORDER phía TS luôn là viền control nhạt #dde3e6 (colorBorder
// antd); màu khung đậm là DS_FRAME. Không trộn hai ngữ nghĩa này.
export const DS_BORDER = DS_TOKENS.color.borderSubtle;
export const DS_FRAME = DS_TOKENS.color.frame;
export const DS_RADIUS = DS_TOKENS.radius.md;
export const DS_CONTROL_HEIGHT = DS_TOKENS.control.md;
export const DS_CONTROL_HEIGHT_SM = DS_TOKENS.control.sm;
export const DS_CONTROL_HEIGHT_LG = DS_TOKENS.control.lg;
export const DS_FONT_SM = DS_TOKENS.font.sm;
export const DS_FONT = DS_TOKENS.font.base;
export const DS_FONT_MD = DS_TOKENS.font.md;

// Theme antd suy hoàn toàn từ DS_TOKENS, giữ nguyên đúng tập khóa
// và giá trị trước F1. Chưa đặt colorSuccess/colorWarning: antd đang
// dùng mặc định của nó, đặt thêm là đổi màu dẫn xuất — việc của lát
// thị giác riêng, không gộp vào lát giữ-nguyên-hiệu-lực này.
export const DS_ANTD_THEME = {
  token: {
    colorPrimary: DS_TOKENS.color.primary,
    colorPrimaryHover: DS_TOKENS.color.primaryHover,
    colorPrimaryActive: DS_TOKENS.color.primaryActive,
    colorLink: DS_TOKENS.color.primary,
    colorLinkHover: DS_TOKENS.color.primaryHover,
    colorError: DS_TOKENS.color.danger,
    // Info antd mặc định họ xanh dương (#e8f8fd trên Hub, token-drift
    // + primary thứ hai): chốt về teal duy nhất (UI9 2026-12-24).
    colorInfo: DS_TOKENS.color.primary,
    colorText: DS_TOKENS.color.text,
    colorTextSecondary: DS_TOKENS.color.textMuted,
    colorTextPlaceholder: DS_TOKENS.color.placeholder,
    // Disabled vẫn là chữ đọc được (lý do disabled ở title):
    // mặc định antd rgba(0,0,0,.25) = 1.82:1, chốt token phụ AA.
    colorTextDisabled: DS_TOKENS.color.textDisabled,
    colorBorder: DS_TOKENS.color.borderSubtle,
    borderRadius: DS_TOKENS.radius.md,
    controlHeight: DS_TOKENS.control.md,
    controlHeightSM: DS_TOKENS.control.sm,
    controlHeightLG: DS_TOKENS.control.lg,
    fontSize: DS_TOKENS.font.base,
    fontSizeSM: DS_TOKENS.font.sm,
    fontSizeLG: DS_TOKENS.font.md,
  },
  components: {
    Button: { fontWeight: 600 },
    Input: {
      activeBorderColor: DS_TOKENS.color.primary,
      hoverBorderColor: DS_TOKENS.color.primary,
    },
    Select: {
      activeBorderColor: DS_TOKENS.color.primary,
      hoverBorderColor: DS_TOKENS.color.primary,
    },
  },
} as const;
