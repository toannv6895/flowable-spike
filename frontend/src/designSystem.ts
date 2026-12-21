// §13 design system chung (wave1b): một hệ token cho mọi bề mặt
// CMMN/Work/Hub/Inspect/shell. CSS .btn/.ui-btn/.icon-btn/chip/input
// trong styles.css đọc cùng giá trị qua biến --ds-*; antd nhận cùng
// token qua DS_ANTD_THEME để Button/Input/Select/Tabs không lệch hệ.
export const DS_PRIMARY = '#0e7490';
export const DS_PRIMARY_HOVER = '#155e75';
export const DS_PRIMARY_ACTIVE = '#164e63';
export const DS_DANGER = '#b42318';
export const DS_TEXT = '#24313a';
export const DS_MUTED = '#52616c';
export const DS_BORDER = '#dde3e6';
export const DS_RADIUS = 6;
export const DS_CONTROL_HEIGHT = 32;
export const DS_CONTROL_HEIGHT_SM = 28;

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
    colorBorder: DS_BORDER,
    borderRadius: DS_RADIUS,
    controlHeight: DS_CONTROL_HEIGHT,
    controlHeightSM: DS_CONTROL_HEIGHT_SM,
    fontSize: 14,
  },
  components: {
    Button: { fontWeight: 600 },
    Input: { activeBorderColor: DS_PRIMARY, hoverBorderColor: DS_PRIMARY },
    Select: { activeBorderColor: DS_PRIMARY, hoverBorderColor: DS_PRIMARY },
  },
} as const;
