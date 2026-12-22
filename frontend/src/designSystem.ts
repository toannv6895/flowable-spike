// §13 design system chung (wave1b): một hệ token cho mọi bề mặt
// CMMN/Work/Hub/Inspect/shell. CSS .btn/.ui-btn/.icon-btn/chip/input
// trong styles.css đọc cùng giá trị qua biến --ds-*; antd nhận cùng
// token qua DS_ANTD_THEME để Button/Input/Select/Tabs không lệch hệ.
// DC-1/2/4/5/6 (design-critic 2026-12-22): placeholder đạt AA, thang
// control 28/32/36, thang chữ 11/12/13/14/16 + 3 độ đậm 400/600/700,
// badge trạng thái đang chạy/đã giao là teal primary duy nhất.
export const DS_PRIMARY = '#0e7490';
export const DS_PRIMARY_HOVER = '#155e75';
export const DS_PRIMARY_ACTIVE = '#164e63';
export const DS_PRIMARY_TINT = '#e6f2f5';
export const DS_DANGER = '#b42318';
export const DS_TEXT = '#24313a';
export const DS_MUTED = '#52616c';
// Placeholder là chữ thường: cùng màu chữ phụ (6.39:1 trên trắng),
// không dùng mặc định antd rgba(0,0,0,0.25) ≈ 1.84:1 (DC-1).
export const DS_PLACEHOLDER = DS_MUTED;
export const DS_BORDER = '#dde3e6';
export const DS_RADIUS = 6;
export const DS_CONTROL_HEIGHT = 32;
export const DS_CONTROL_HEIGHT_SM = 28;
export const DS_CONTROL_HEIGHT_LG = 36;
// Thang chữ chốt (DC-6): chú thích 11, phụ 12, chính 13, nhấn 14,
// tiêu đề 16. Không còn 12.5/15 chen thang.
export const DS_FONT_XS = 11;
export const DS_FONT_SM = 12;
export const DS_FONT = 13;
export const DS_FONT_MD = 14;
export const DS_FONT_LG = 16;

export const DS_ANTD_THEME = {
  token: {
    colorPrimary: DS_PRIMARY,
    colorPrimaryHover: DS_PRIMARY_HOVER,
    colorPrimaryActive: DS_PRIMARY_ACTIVE,
    colorLink: DS_PRIMARY,
    colorLinkHover: DS_PRIMARY_HOVER,
    colorError: DS_DANGER,
    colorText: DS_TEXT,
    colorTextSecondary: DS_MUTED,
    colorTextPlaceholder: DS_PLACEHOLDER,
    colorBorder: DS_BORDER,
    borderRadius: DS_RADIUS,
    controlHeight: DS_CONTROL_HEIGHT,
    controlHeightSM: DS_CONTROL_HEIGHT_SM,
    controlHeightLG: DS_CONTROL_HEIGHT_LG,
    fontSize: DS_FONT,
    fontSizeSM: DS_FONT_SM,
    fontSizeLG: DS_FONT_MD,
  },
  components: {
    Button: { fontWeight: 600 },
    Input: { activeBorderColor: DS_PRIMARY, hoverBorderColor: DS_PRIMARY },
    Select: { activeBorderColor: DS_PRIMARY, hoverBorderColor: DS_PRIMARY },
  },
} as const;
