import { useEffect, useRef, type ReactNode } from 'react';
import { Button, message, notification, Tooltip } from 'antd';
import type { Locale } from '../formspike/schema';
import {
  CodeOutlined, DragOutlined, MenuFoldOutlined, MenuUnfoldOutlined,
  QuestionCircleOutlined,
} from '@ant-design/icons';

/** Icon button gọn: tooltip + aria-label thay chữ dài trên toolbar. */
export function IconBtn({ label, active, danger, disabled, onClick, children }: {
  label: string;
  active?: boolean;
  danger?: boolean;
  disabled?: boolean;
  onClick?: () => void;
  children: ReactNode;
}) {
  return (
    <Tooltip title={label}>
      <button type="button" aria-label={label} title={label} disabled={disabled}
        aria-pressed={active === undefined ? undefined : active}
        className={`icon-btn${active ? ' active' : ''}${danger ? ' danger' : ''}`}
        onClick={onClick}>
        {children}
      </button>
    </Tooltip>
  );
}

/** Hint dài nằm trong tooltip icon ? thay đoạn text giải thích. */
export function Hint({ text }: { text: string }) {
  return (
    <Tooltip title={text}>
      <span className="hint-icon" role="img" aria-label={text} title={text}>
        <QuestionCircleOutlined />
      </span>
    </Tooltip>
  );
}

export type CanvasZoom = 'fit' | 0.5 | 0.75 | 1 | 1.25;

/** Điều khiển canvas dùng chung form/page builder: thu gọn panel + zoom. */
export function BuilderCanvasControls({ leftCollapsed, rightCollapsed,
  onToggleLeft, onToggleRight, zoom, onZoom }: {
  leftCollapsed: boolean;
  rightCollapsed: boolean;
  onToggleLeft: () => void;
  onToggleRight: () => void;
  zoom: CanvasZoom;
  onZoom: (zoom: CanvasZoom) => void;
}) {
  return (
    <span className="builder-canvas-controls">
      <IconBtn label={leftCollapsed ? 'Mở panel trái' : 'Thu gọn panel trái'}
        active={leftCollapsed} onClick={onToggleLeft}>
        {leftCollapsed ? <MenuUnfoldOutlined /> : <MenuFoldOutlined />}
      </IconBtn>
      <IconBtn label={rightCollapsed ? 'Mở panel phải' : 'Thu gọn panel phải'}
        active={rightCollapsed} onClick={onToggleRight}>
        {rightCollapsed ? <MenuFoldOutlined /> : <MenuUnfoldOutlined />}
      </IconBtn>
      <label className="builder-zoom-label">
        <select aria-label="Zoom canvas" title="Zoom canvas" value={String(zoom)}
          onChange={(event) => onZoom(event.target.value === 'fit'
            ? 'fit' : Number(event.target.value) as CanvasZoom)}>
          <option value="fit">Fit</option>
          <option value="0.5">50%</option>
          <option value="0.75">75%</option>
          <option value="1">100%</option>
          <option value="1.25">125%</option>
        </select>
      </label>
    </span>
  );
}

/** Rail hẹp khi panel thu gọn: một icon để mở lại, canvas giãn ra. */
export function BuilderPanelRail({ label, onExpand }: {
  label: string;
  onExpand: () => void;
}) {
  return (
    <div className="builder-panel-rail">
      <IconBtn label={label} onClick={onExpand}><MenuUnfoldOutlined /></IconBtn>
    </div>
  );
}

/** Toggle Kéo-thả | JSON: icon segmented, tooltip thay text.
 * Mode sửa cùng model, không phải chuyển type form/page. */
export function BuilderModeToggle({ mode, onMode }: {
  mode: 'drag' | 'json';
  onMode: (mode: 'drag' | 'json') => void;
}) {
  return (
    <span className="builder-mode-toggle" role="group" aria-label="Chế độ sửa">
      <Tooltip title="Kéo-thả">
        <button type="button" aria-label="Kéo-thả" aria-pressed={mode === 'drag'}
          className={mode === 'drag' ? 'active' : ''}
          onClick={() => onMode('drag')}>
          <DragOutlined aria-hidden />
        </button>
      </Tooltip>
      <Tooltip title="JSON">
        <button type="button" aria-label="JSON" aria-pressed={mode === 'json'}
          className={mode === 'json' ? 'active' : ''}
          onClick={() => onMode('json')}>
          <CodeOutlined aria-hidden />
        </button>
      </Tooltip>
    </span>
  );
}

/** Locale VI/EN dạng combobox chọn 1 thay 2 button (Work; builder tạm bỏ). */
export function LocaleSelect({ value, onChange, label = 'Ngôn ngữ' }: {
  value: Locale; onChange: (locale: Locale) => void; label?: string;
}) {
  return (
    <select aria-label={label} title={label} className="locale-select"
      value={value} onChange={(e) => onChange(e.target.value as Locale)}>
      <option value="vi">VI</option>
      <option value="en">EN</option>
    </select>
  );
}

/** Status chấm tròn: xanh đã deploy sạch, vàng chưa lưu, đỏ chưa deploy.
 * Màu không đứng một mình: tooltip + aria-label ghi rõ trạng thái. */
export function StatusDot({ dirty, deployedVersion }: {
  dirty: boolean; deployedVersion: unknown;
}) {
  const state = dirty ? 'dirty' : deployedVersion != null ? 'clean' : 'new';
  const label = dirty
    ? `Chưa lưu thay đổi${deployedVersion != null ? ` (đã deploy v${deployedVersion})` : ' · chưa deploy'}`
    : deployedVersion != null ? `Đã lưu · đã deploy v${deployedVersion}` : 'Chưa deploy lần nào';
  return (
    <Tooltip title={label}>
      <span className={`status-dot ${state}`} role="img" aria-label={label} title={label} />
    </Tooltip>
  );
}


/** Toast góc trên phải thay banner thường trực chiếm canvas.
 * Tự tắt, icon màu theo mức; maxCount tránh chồng toast khi thao tác nhanh. */
message.config({ top: 72, maxCount: 3 });
notification.config({ top: 72, maxCount: 3 });

export function toastSuccess(text: string) {
  void message.success({ content: text, duration: 3.5 });
}
export function toastInfo(text: string) {
  void message.info({ content: text, duration: 3.5 });
}
export function toastWarning(text: string) {
  void message.warning({ content: text, duration: 5 });
}
export function toastError(text: string) {
  void message.error({ content: text, duration: 6 });
}

/** Toast lỗi có hành động (vd lock/conflict: tải bản mới nhất). */
export function toastActionError(
  text: string, actionLabel: string, onAction: () => void,
) {
  const key = `toast-action-${Date.now()}`;
  notification.error({
    key,
    message: text,
    duration: 8,
    btn: (
      <Button size="small" type="primary" onClick={() => {
        notification.destroy(key);
        onAction();
      }}>
        {actionLabel}
      </Button>
    ),
  });
}

/**
 * Chuyển state notice/warning/error cũ thành toast đúng một lần mỗi giá
 * trị mới, để editor bỏ banner mà không phải sửa mọi chỗ
 * setNotice/setWarning/setError. Warning cho trạng thái cần chú ý nhưng
 * vẫn thao tác được (vd chưa có definition trên server — Save để tạo mới),
 * không hiện như toast success. StrictMode chạy effect hai lần ở dev:
 * ref chặn toast trùng.
 */
export function useToastNotice(
  notice: string | null, error: string | null,
  noticeKind: 'success' | 'info' = 'success',
  warning?: string | null,
) {
  const shown = useRef<{
    notice: string | null; error: string | null; warning: string | null;
  }>({
    notice: null, error: null, warning: null,
  });
  useEffect(() => {
    if (notice && shown.current.notice !== notice) {
      shown.current.notice = notice;
      if (noticeKind === 'info') toastInfo(notice);
      else toastSuccess(notice);
    }
    if (!notice) shown.current.notice = null;
  }, [notice, noticeKind]);
  useEffect(() => {
    if (warning && shown.current.warning !== warning) {
      shown.current.warning = warning;
      toastWarning(warning);
    }
    if (!warning) shown.current.warning = null;
  }, [warning]);
  useEffect(() => {
    if (error && shown.current.error !== error) {
      shown.current.error = error;
      toastError(error);
    }
    if (!error) shown.current.error = null;
  }, [error]);
}
