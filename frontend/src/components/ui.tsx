import { subscribeLocale, t as tr } from '../i18n';
import { useCallback, useEffect, useRef, useState, type ReactNode } from 'react';
import { App as AntdApp, Button, message, notification, Spin, Tooltip } from 'antd';
import type { MessageInstance } from 'antd/es/message/interface';
import type { NotificationInstance } from 'antd/es/notification/interface';
import type { Locale } from '../formspike/schema';
import {
  CloseOutlined, CodeOutlined, DragOutlined, EllipsisOutlined,
  LeftOutlined, MenuFoldOutlined,
  MenuUnfoldOutlined, QuestionCircleOutlined, ReloadOutlined, RightOutlined,
  DownOutlined, WarningOutlined,
} from '@ant-design/icons';
import { pageCount } from './pagination';
import { errorDetail, friendlyError, friendlyErrorText } from './errorText';

/** Icon button gọn: tooltip + aria-label thay chữ dài trên toolbar. */
export function IconBtn({ label, active, danger, disabled, onClick, children, className }: {
  label: string;
  active?: boolean;
  danger?: boolean;
  disabled?: boolean;
  onClick?: () => void;
  children: ReactNode;
  className?: string;
}) {
  return (
    <Tooltip title={label}>
      <button type="button" aria-label={label} disabled={disabled}
        aria-pressed={active === undefined ? undefined : active}
        className={`icon-btn${active ? ' active' : ''}${danger ? ' danger' : ''}${className ? ` ${className}` : ''}`}
        onClick={onClick}>
        {children}
      </button>
    </Tooltip>
  );
}

/** Refresh icon-only: icon phổ quát, tooltip + aria-label, không chữ. */
export function RefreshBtn({ label, loading, disabled, onClick, className }: {
  label?: string;
  loading?: boolean;
  disabled?: boolean;
  onClick?: () => void;
  className?: string;
}) {
  return (
    <IconBtn label={label ?? tr('common.refresh')} disabled={disabled}
      onClick={onClick} className={`refresh-btn${className ? ` ${className}` : ''}`}>
      <ReloadOutlined spin={loading} aria-hidden />
    </IconBtn>
  );
}

/**
 * Nút tràn tab (ant-tabs-nav-more) của antd chỉ chứa icon: locale
 * dropdownAriaLabel gắn cho menu, không gắn cho nút, nên nút không
 * có tên truy cập (wave1b adv-3). Icon kèm text ẩn cho nút một
 * accessible name rõ, vẫn gọn mắt.
 */
export function tabsMoreProps(label: string) {
  return {
    icon: (
      <>
        <EllipsisOutlined aria-hidden />
        <span className="sr-only">{label}</span>
      </>
    ),
  };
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
export function ScrollCue({ className = '', total, children, label,
  chip = true }: {
  className?: string;
  total?: number;
  label?: string;
  /** false khi đã có pager/tải thêm riêng (tránh hai control trùng). */
  chip?: boolean;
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
    // Layout/fonts settle after mount: re-check next frame so the
    // chip never lingers when everything already fits (ui-2).
    const raf = requestAnimationFrame(check);
    const el = ref.current;
    if (!el || typeof ResizeObserver === 'undefined') return undefined;
    const observer = new ResizeObserver(check);
    observer.observe(el);
    if (el.firstElementChild) observer.observe(el.firstElementChild);
    return () => {
      cancelAnimationFrame(raf);
      observer.disconnect();
    };
  }, [check, children]);
  return (
    <div className={`scroll-cue-wrap${more && chip ? ' has-more' : ''}`}>
      <div ref={ref} className={`scroll-cue ${className}`}
        role={label ? 'region' : undefined} aria-label={label}
        tabIndex={0} onScroll={check}>
        {children}
      </div>
      {chip && more && (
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

/**
 * Hàng tab/chip cuộn ngang có cue CÓ ĐIỀU KIỆN (UI-army 2026-12-22,
 * nối host round3): bóng mép chỉ hiện phía còn nội dung ẩn theo
 * scroll thật, tab active bị ẩn ngang thì scrollIntoView. Thay
 * mask/shadow vô điều kiện (Work chip, tab Hồ sơ, Inspect,
 * gov-modal). CSS: .tab-scroll-cue trong styles.css.
 *
 * Hai kiểu host: mặc định chính hàng này cuộn (chip Work, tab
 * Inspect — className là class hàng cũ, role="tablist" nếu là tab);
 * `targetSelector` cho host tự có vùng cuộn con (antd Tabs:
 * .ant-tabs-nav-wrap qua renderTabBar/cueTabBar) — cue bám scroll
 * của vùng con đó, lớp trong không cuộn thêm.
 */
export function TabScrollCue({ className = '', label, role,
  targetSelector, children }: {
  className?: string; label?: string; role?: string;
  targetSelector?: string; children: ReactNode;
}) {
  const ref = useRef<HTMLDivElement>(null);
  const activeRef = useRef<Element | null>(null);
  const [edges, setEdges] = useState({ left: false, right: false });
  const scroller = useCallback((): HTMLElement | null => {
    const root = ref.current;
    if (!root) return null;
    return targetSelector
      ? root.querySelector<HTMLElement>(targetSelector) ?? root
      : root;
  }, [targetSelector]);
  const check = useCallback(() => {
    const el = scroller();
    if (!el) return;
    const left = el.scrollLeft > 8;
    const right = el.scrollWidth - el.scrollLeft - el.clientWidth > 8;
    setEdges((prev) => (prev.left === left && prev.right === right
      ? prev : { left, right }));
  }, [scroller]);
  useEffect(() => {
    check();
    const raf = requestAnimationFrame(() => {
      check();
      const root = ref.current;
      const el = scroller();
      const active = root?.querySelector('[aria-selected="true"]')
        ?? root?.querySelector('.ant-tabs-tab-active')
        ?? root?.querySelector('.active');
      // Chỉ kéo khi active THẬT SỰ đổi và đang ẩn ngang: host render
      // lại (gõ tìm kiếm, đếm comment) không giật hàng tab về active,
      // active đã thấy ngang thì không scrollIntoView (tránh nhảy
      // trang dọc khi panel nằm dưới fold, vd tab Inspect mobile).
      // Chỉ khi hàng thật sự cuộn ngang (sidebar Work desktop là cột
      // dọc: active đổi không được kéo trang).
      if (active && el && active !== activeRef.current
        && el.scrollWidth - el.clientWidth > 8) {
        activeRef.current = active;
        const a = active.getBoundingClientRect();
        const s = el.getBoundingClientRect();
        if (a.left < s.left - 1 || a.right > s.right + 1) {
          active.scrollIntoView({ block: 'nearest', inline: 'nearest' });
        }
      }
    });
    const el = scroller();
    el?.addEventListener('scroll', check, { passive: true });
    let observer: ResizeObserver | undefined;
    if (el && typeof ResizeObserver !== 'undefined') {
      observer = new ResizeObserver(check);
      observer.observe(el);
      if (el.firstElementChild) observer.observe(el.firstElementChild);
      if (ref.current && ref.current !== el) observer.observe(ref.current);
    }
    return () => {
      cancelAnimationFrame(raf);
      el?.removeEventListener('scroll', check);
      observer?.disconnect();
    };
  }, [check, children, scroller]);
  return (
    <div className={`tab-scroll-cue${edges.left ? ' has-left' : ''}`
      + `${edges.right ? ' has-right' : ''}`}>
      <div ref={ref} className={`tab-scroll-cue-inner ${className}`}
        role={role ?? (label ? 'region' : undefined)} aria-label={label}
        tabIndex={label && !role && !targetSelector ? 0 : undefined}
        style={targetSelector ? { overflowX: 'visible' } : undefined}
        onScroll={targetSelector ? undefined : check}>
        {children}
      </div>
    </div>
  );
}

/**
 * renderTabBar dùng chung cho antd Tabs (tab Hồ sơ/Quy trình Work,
 * modal Governance): bọc thanh tab trong TabScrollCue bám vùng cuộn
 * .ant-tabs-nav-wrap của antd — cue chỉ quanh hàng tab, không phủ
 * nội dung tabpane.
 */
export const cueTabBar: NonNullable<
  import('antd').TabsProps['renderTabBar']> = (props, DefaultTabBar) => (
  <TabScrollCue targetSelector=".ant-tabs-nav-wrap">
    <DefaultTabBar {...props} />
  </TabScrollCue>
);

/** Empty-state một pattern: icon + một dòng + tối đa một CTA chính. */
export function EmptyState({ icon, text, action }: {
  icon?: ReactNode; text: string; action?: ReactNode;
}) {
  return (
    <div className="empty-state" role="status">
      {icon}
      <p className="muted">{text}</p>
      {action}
    </div>
  );
}

/** Hint dài nằm trong tooltip icon ? thay đoạn text giải thích. */
export function Hint({ text }: { text: string }) {
  return (
    <Tooltip title={text}>
      <span className="hint-icon" role="img" aria-label={text}>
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


/** Toast top-center dưới topbar thay banner thường trực chiếm canvas.
 * Tự tắt, icon màu theo mức; maxCount tránh chồng toast khi thao tác nhanh.
 * Không override vị trí holder (antd 6 holder 100vh, override cắt mép). */
message.config({ top: 72, maxCount: 3 });
notification.config({ top: 72, maxCount: 3 });

// Toast qua App context (theme/locale đúng, hết warning static
// "can not consume context" — finding form-page-qa-ui-7): App shell
// bọc <AntdApp> + <ToastHost/> đăng ký instance vào đây; helper module
// dùng instance đã đăng ký, chưa có host (test) mới rơi về static.
let toastMessage: MessageInstance | null = null;
let toastNotification: NotificationInstance | null = null;
export function ToastHost() {
  const { message: hostMessage, notification: hostNotification } =
    AntdApp.useApp();
  useEffect(() => {
    toastMessage = hostMessage;
    toastNotification = hostNotification;
    return () => {
      if (toastMessage === hostMessage) toastMessage = null;
      if (toastNotification === hostNotification) toastNotification = null;
    };
  }, [hostMessage, hostNotification]);
  return null;
}
const msg = (): MessageInstance => toastMessage ?? message;
const notify = (): NotificationInstance => toastNotification ?? notification;

// Toast là UI thường: không lộ errorCode/HTTP status/UUID thô dù nơi gọi
// truyền describeError(e) nguyên văn. Bản gốc vào console để debug.
function toastText(text: string): string {
  const friendly = friendlyErrorText(text);
  if (friendly !== text) console.debug('[toast]', text);
  return friendly;
}

// Cùng một thông báo trong cửa sổ ngắn chỉ hiện một lần (deploy/start
// từng hiện toast trùng đôi khi effect chạy lại / hai đường cùng báo).
const recentToasts = new Map<string, number>();
function toastOnce(kind: string, text: string): string | null {
  const content = toastText(text);
  const key = `${kind}:${content}`;
  const now = Date.now();
  if (now - (recentToasts.get(key) ?? 0) < 2000) return null;
  recentToasts.set(key, now);
  return content;
}
// Toast/notification đang hiện viết theo locale cũ: đổi VI/EN thì tắt
// ngay thay vì để chữ ngôn ngữ cũ treo trên màn hình mới.
subscribeLocale(() => {
  recentToasts.clear();
  // Môi trường không DOM (vitest node/SSR): antd message.destroy()
  // chạm document và ném ReferenceError khi đổi locale — không có
  // toast nào đang hiện ở đó nên bỏ qua (REG-RAWCODE merged).
  if (typeof document === 'undefined') return;
  message.destroy();
  notification.destroy();
});
export function toastSuccess(text: string) {
  const content = toastOnce('success', text);
  if (content) void msg().success({ content, duration: 3.5 });
}
/** Success toast with one follow-up action (e.g. open the started
 *  case in Work instead of leaving the user to hunt for it). */
export function toastSuccessAction(
  text: string, actionLabel: string, onAction: () => void,
) {
  const key = `action:${text}`;
  notify().success({
    key, message: toastText(text), duration: 8,
    btn: (
      <Button type="link" size="small" onClick={() => {
        notify().destroy(key);
        onAction();
      }}>{actionLabel}</Button>
    ),
  });
}
export function toastInfo(text: string) {
  const content = toastOnce('info', text);
  if (content) void msg().info({ content, duration: 3.5 });
}
export function toastWarning(text: string, duration = 5) {
  const content = toastOnce('warning', text);
  if (content) void msg().warning({ content, duration });
}
export function toastError(text: string) {
  const content = toastOnce('error', text);
  if (content) void msg().error({ content, duration: 6 });
}

/** Toast lỗi từ exception: message thân thiện, chi tiết kỹ thuật ở console. */
export function toastApiError(error: unknown, fallback?: string) {
  console.error('[api-error]', errorDetail(error));
  toastError(friendlyError(error, fallback));
}

/**
 * Error state gọn trong panel thay banner thường trực: icon + message
 * tiếng người, retry/dismiss dạng icon. Chi tiết kỹ thuật (error
 * code/HTTP status) không hiện trên UI, chỉ vào console.
 */
export function InlineError({ error, onRetry, onDismiss }: {
  error: string;
  onRetry?: () => void;
  onDismiss?: () => void;
}) {
  const friendly = friendlyErrorText(error);
  // Rule Olivia: không error code/HTTP status trên UI, kể cả gập
  // trong <details> — bản gốc chỉ vào console để debug.
  if (friendly !== error) console.debug('[inline-error]', error);
  return (
    <div className="inline-error" role="alert">
      <WarningOutlined aria-hidden />
      <span className="inline-error-text">{friendly}</span>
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
export function EditorLoading({ label = tr('common.loading01fc'), centered = false }: {
  label?: string; centered?: boolean;
}) {
  return (
    <div className={`editor-loading${centered ? ' editor-loading-centered' : ''}`}
      role="status" aria-label={label}>
      <Spin size="small" /> <span>{label}</span>
    </div>
  );
}

/** Toast lỗi có hành động (vd lock/conflict: tải bản mới nhất). */
export function toastActionError(
  text: string, actionLabel: string, onAction: () => void,
) {
  const key = `toast-action-${Date.now()}`;
  notify().error({
    key,
    message: toastText(text),
    duration: 8,
    btn: (
      <Button size="small" type="primary" onClick={() => {
        notify().destroy(key);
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
