import { t as tr } from '../i18n';
import { useCallback, useEffect, useRef, useState, type ReactNode } from 'react';
import { Button, message, notification, Spin, Tooltip } from 'antd';
import type { Locale } from '../formspike/schema';
import {
  CloseOutlined, CodeOutlined, DragOutlined, LeftOutlined, MenuFoldOutlined,
  MenuUnfoldOutlined, QuestionCircleOutlined, ReloadOutlined, RightOutlined,
  DownOutlined, WarningOutlined,
} from '@ant-design/icons';
import { pageCount } from './pagination';
import { errorDetail, friendlyError, friendlyErrorText } from './errorText';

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

/** Pager gọn dùng chung: ‹ trang/tổng · số mục ›, ẩn khi một trang. */
export function Pager({ page, perPage, total, onPage }: {
  page: number; perPage: number; total: number;
  onPage: (page: number) => void;
}) {
  const pages = pageCount(total, perPage);
  if (total <= perPage) return null;
  return (
    <div className="pager">
      <IconBtn label={tr('common.previousPage')} disabled={page <= 0}
        onClick={() => onPage(page - 1)}>
        <LeftOutlined aria-hidden />
      </IconBtn>
      <span>{page + 1}/{pages} · {total}</span>
      <IconBtn label={tr('common.trangSau')} disabled={page + 1 >= pages}
        onClick={() => onPage(page + 1)}>
        <RightOutlined aria-hidden />
      </IconBtn>
    </div>
  );
}


/**
 * Vùng cuộn có dấu hiệu rõ: fade + chip "Xem thêm · tổng N" ở đáy khi
 * còn nội dung phía dưới (bấm cuộn tiếp một trang), ẩn khi tới đáy.
 * Scrollbar CSS đi kèm ở styles.css (.scroll-cue).
 */
export function ScrollCue({ className = '', total, children, label }: {
  className?: string;
  total?: number;
  label?: string;
  children: ReactNode;
}) {
  const ref = useRef<HTMLDivElement>(null);
  const [more, setMore] = useState(false);
  const check = useCallback(() => {
    const el = ref.current;
    if (!el) return;
    setMore(el.scrollHeight - el.scrollTop - el.clientHeight > 8);
  }, []);
  useEffect(() => {
    check();
    const el = ref.current;
    if (!el || typeof ResizeObserver === 'undefined') return undefined;
    const observer = new ResizeObserver(check);
    observer.observe(el);
    if (el.firstElementChild) observer.observe(el.firstElementChild);
    return () => observer.disconnect();
  }, [check, children]);
  return (
    <div className="scroll-cue-wrap">
      <div ref={ref} className={`scroll-cue ${className}`}
        role={label ? 'region' : undefined} aria-label={label}
        tabIndex={0} onScroll={check}>
        {children}
      </div>
      {more && (
        <button type="button" className="scroll-cue-chip"
          aria-label={tr('work.moreBelow')}
          onClick={() => ref.current?.scrollBy({
            top: ref.current.clientHeight * 0.85, behavior: 'smooth',
          })}>
          <DownOutlined aria-hidden /> {tr('work.moreBelow')}
          {total != null && <span>· {total}</span>}
        </button>
      )}
    </div>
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
      <IconBtn label={leftCollapsed ? tr('common.openLeftPanel') : tr('common.collapseLeftPanel')}
        active={leftCollapsed} onClick={onToggleLeft}>
        {leftCollapsed ? <MenuUnfoldOutlined /> : <MenuFoldOutlined />}
      </IconBtn>
      <IconBtn label={rightCollapsed ? tr('common.openRightPanel') : tr('common.collapseRightPanel')}
        active={rightCollapsed} onClick={onToggleRight}>
        {rightCollapsed ? <MenuFoldOutlined /> : <MenuUnfoldOutlined />}
      </IconBtn>
      <label className="builder-zoom-label">
        <select aria-label={tr('common.zoomCanvas')} title={tr('common.zoomCanvas')} value={String(zoom)}
          onChange={(event) => onZoom(event.target.value === 'fit'
            ? 'fit' : Number(event.target.value) as CanvasZoom)}>
          <option value="fit">{tr('common.fit')}</option>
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
    <span className="builder-mode-toggle" role="group" aria-label={tr('common.editMode')}>
      <Tooltip title={tr('common.dragAndDrop')}>
        <button type="button" aria-label={tr('common.dragAndDrop')} aria-pressed={mode === 'drag'}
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
export function LocaleSelect({ value, onChange, label = tr('common.language') }: {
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
    ? tr('common.unsavedChanges', [deployedVersion != null ? tr('common.deployedV', [deployedVersion]) : tr('common.notDeployed')])
    : deployedVersion != null ? tr('common.savedDeployedV', [deployedVersion]) : tr('common.neverDeployed');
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

// Toast là UI thường: không lộ errorCode/HTTP status/UUID thô dù nơi gọi
// truyền describeError(e) nguyên văn. Bản gốc vào console để debug.
function toastText(text: string): string {
  const friendly = friendlyErrorText(text);
  if (friendly !== text) console.debug('[toast]', text);
  return friendly;
}

export function toastSuccess(text: string) {
  void message.success({ content: toastText(text), duration: 3.5 });
}
export function toastInfo(text: string) {
  void message.info({ content: toastText(text), duration: 3.5 });
}
export function toastWarning(text: string) {
  void message.warning({ content: toastText(text), duration: 5 });
}
export function toastError(text: string) {
  void message.error({ content: toastText(text), duration: 6 });
}

/** Toast lỗi từ exception: message thân thiện, chi tiết kỹ thuật ở console. */
export function toastApiError(error: unknown, fallback?: string) {
  console.error('[api-error]', errorDetail(error));
  toastError(friendlyError(error, fallback));
}

/**
 * Error state gọn trong panel thay banner thường trực: icon + message
 * thân thiện, retry/dismiss dạng icon, chi tiết kỹ thuật gập trong
 * <details> (chỉ hiện khi khác message đã làm sạch).
 */
export function InlineError({ error, onRetry, onDismiss }: {
  error: string;
  onRetry?: () => void;
  onDismiss?: () => void;
}) {
  const friendly = friendlyErrorText(error);
  return (
    <div className="inline-error" role="alert">
      <WarningOutlined aria-hidden />
      <span className="inline-error-text">
        {friendly}
        {friendly !== error && (
          <details className="inline-error-details">
            <summary>{tr('formBuilder.detail')}</summary>
            <code>{error}</code>
          </details>
        )}
      </span>
      {onRetry && (
        <IconBtn label={tr('common.retry')} onClick={onRetry}><ReloadOutlined /></IconBtn>
      )}
      {onDismiss && (
        <IconBtn label={tr('common.close')} onClick={onDismiss}><CloseOutlined /></IconBtn>
      )}
    </div>
  );
}

/** Loading gọn một pattern cho editor/panel (thay text trần mỗi nơi một kiểu). */
export function EditorLoading({ label = tr('common.loading01fc') }: { label?: string }) {
  return (
    <div className="editor-loading" role="status" aria-label={label}>
      <Spin size="small" /> <span>{label}</span>
    </div>
  );
}

/** Toast lỗi có hành động (vd lock/conflict: tải bản mới nhất). */
export function toastActionError(
  text: string, actionLabel: string, onAction: () => void,
) {
  const key = `toast-action-${Date.now()}`;
  notification.error({
    key,
    message: toastText(text),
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
