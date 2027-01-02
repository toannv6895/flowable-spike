// Kiểu dùng chung của primitive src/ui (F2). Màn hình chỉ import qua
// src/ui/index.ts; file này là nội bộ thư mục ui.

/** Thang chiều cao control đóng băng: sm 28 / md 32 / lg 36 (mobile ≥40
 *  trong ui.css, một chỗ duy nhất). */
export type BtnSize = 'sm' | 'md' | 'lg';

/**
 * Hành động canonical cho icon (design.md §5.1). IconBtn/Btn gắn
 * data-icon theo tên này để linter kiểm ngữ nghĩa/nhất quán icon mà
 * không phụ thuộc svg[data-icon] của antd. Icon miền (model type, node
 * BPMN/CMMN, component type) dùng tiền tố `domain:<kind>`, không ép vào
 * bảng hành động.
 */
export type CanonicalAction =
  | 'refresh' | 'filter' | 'search' | 'plus' | 'download' | 'upload'
  | 'trash' | 'edit' | 'eye' | 'eyeOff' | 'gear' | 'bell' | 'check'
  | 'x' | 'close' | 'save' | 'send' | 'play' | 'pause' | 'undo' | 'redo'
  | 'more' | 'star' | 'pin' | 'lock' | 'unlock' | 'copy' | 'link'
  | 'drag' | 'expand' | 'compress' | 'warning' | 'info' | 'question'
  | 'print' | 'calendar' | 'user' | 'team' | 'home' | 'logout'
  | 'chevronLeft' | 'chevronRight' | 'chevronDown' | 'chevronUp'
  | 'external' | 'import' | 'export' | 'share' | 'publish';

export type IconName = CanonicalAction | `domain:${string}`;
