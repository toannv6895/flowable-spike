import type { CSSProperties, ReactNode } from 'react';
import { Btn } from '../../ui';
import { CanonicalIcon, type CanonicalAction } from '../../icons';
import { useRecordReportStrings } from './strings';

/** Khung dùng chung cụm báo cáo/in + bản ghi: ít chữ, token sẵn có. */

export const panelStyle: CSSProperties = {
  display: 'flex', flexDirection: 'column', gap: 12,
  padding: 16, boxSizing: 'border-box', minWidth: 0,
};

export const toolbarStyle: CSSProperties = {
  display: 'flex', flexWrap: 'wrap', gap: 8, alignItems: 'center',
};

export const cardStyle: CSSProperties = {
  background: 'var(--ds-surface, #fff)',
  border: '1px solid var(--ds-frame, #8496a1)',
  borderRadius: 10, padding: 12, boxSizing: 'border-box',
  minWidth: 0,
};

export const tableWrapStyle: CSSProperties = {
  overflowX: 'auto', border: '1px solid var(--ds-frame, #8496a1)',
  borderRadius: 10, background: 'var(--ds-surface, #fff)',
};

export const tableStyle: CSSProperties = {
  borderCollapse: 'collapse', width: '100%', fontSize: 13,
};

export const thStyle: CSSProperties = {
  textAlign: 'left', padding: '8px 10px', whiteSpace: 'nowrap',
  borderBottom: '1px solid var(--ds-frame, #8496a1)',
  color: 'var(--ds-text-muted, #52616c)', fontWeight: 600,
};

export const tdStyle: CSSProperties = {
  padding: '8px 10px', borderBottom: '1px solid var(--ds-border-subtle, #dde3e6)',
  verticalAlign: 'top',
};

export function PanelTitle({ children, actions }: {
  children: ReactNode;
  actions?: ReactNode;
}) {
  return (
    <div style={{
      display: 'flex', flexWrap: 'wrap', gap: 8,
      alignItems: 'center', justifyContent: 'space-between',
    }}>
      <h2 style={{ margin: 0, fontSize: 16 }}>{children}</h2>
      {actions}
    </div>
  );
}

export function StateBox({ kind, message, onRetry }: {
  kind: 'loading' | 'empty' | 'error';
  message?: string;
  onRetry?: () => void;
}) {
  const s = useRecordReportStrings();
  return (
    <div role={kind === 'error' ? 'alert' : 'status'} style={{
      ...cardStyle, textAlign: 'center', padding: 28,
      color: 'var(--ds-text-muted, #52616c)',
      display: 'flex', flexDirection: 'column', gap: 8,
      alignItems: 'center',
    }}>
      <span aria-hidden style={{ fontSize: 22 }}>
        <CanonicalIcon action={kind === 'error' ? 'warning'
          : kind === 'loading' ? 'refresh' : 'search'} />
      </span>
      <span>{message ?? (kind === 'loading' ? s('loading')
        : kind === 'error' ? s('loadFailed') : s('empty'))}</span>
      {kind === 'empty' && !message && <span style={{ fontSize: 12 }}>
        {s('emptyHint')}</span>}
      {kind === 'error' && onRetry && (
        <Btn variant="secondary" onClick={onRetry}>{s('retry')}</Btn>
      )}
    </div>
  );
}

export function Notice({ kind, children }: {
  kind: 'ok' | 'error' | 'info';
  children: ReactNode;
}) {
  const colors = {
    ok: 'var(--ds-success, #157347)',
    error: 'var(--ds-danger, #b42318)',
    info: 'var(--ds-text-muted, #52616c)',
  };
  return (
    <div role={kind === 'error' ? 'alert' : 'status'} style={{
      color: colors[kind], fontSize: 13,
      display: 'flex', gap: 6, alignItems: 'center',
    }}>
      <CanonicalIcon action={kind === 'ok' ? 'check'
        : kind === 'error' ? 'warning' : 'info'} />
      <span>{children}</span>
    </div>
  );
}

export interface BadgeStyle {
  background?: string; color?: string; icon?: string;
}

/** Mặc định badge enum/status (designer ghi đè bằng badgeStyles):
 *  checked/paid/approved xanh + tick, pending vàng + sync quay,
 *  rejected/cancelled/refunded đỏ + x. */
export function defaultBadgeStyle(status: string): BadgeStyle {
  const key = status.trim().toUpperCase();
  if (['PAID', 'APPROVED', 'CHECKED', 'PUBLISHED', 'ACTIVE',
    'COMPLETED', 'DONE', 'SUCCESS'].includes(key)) {
    return { background: '#e6f4ea', color: '#137333', icon: 'check' };
  }
  if (['PENDING', 'WAITING', 'IN_PROGRESS', 'PROCESSING']
    .includes(key)) {
    return { background: '#fef3c7', color: '#92400e', icon: 'sync' };
  }
  if (['REJECTED', 'CANCELLED', 'CANCELED', 'REFUNDED', 'FAILED',
    'ERROR'].includes(key)) {
    return { background: '#fce8e6', color: '#b3261e', icon: 'x' };
  }
  return {};
}

export function StatusChip({ status, badgeStyle }: {
  status: string | null;
  badgeStyle?: BadgeStyle;
}) {
  const s = useRecordReportStrings();
  if (!status) return null;
  const label = status === 'DRAFT' ? s('draft')
    : status === 'PUBLISHED' ? s('published')
      : status === 'RETIRED' ? s('retired') : status;
  const style = { ...defaultBadgeStyle(status), ...badgeStyle };
  return (
    <span data-status-badge={status} style={{
      display: 'inline-flex', gap: 4, alignItems: 'center',
      padding: '1px 8px', borderRadius: 999,
      fontSize: 12, border: '1px solid var(--ds-frame, #8496a1)',
      color: style.color ?? 'inherit',
      background: style.background ?? 'transparent',
      whiteSpace: 'nowrap', fontWeight: 600,
    }}>
      {style.icon && (
        <CanonicalIcon action={style.icon as CanonicalAction}
          context="status" spin={style.icon === 'sync'} />
      )}
      {label}
    </span>
  );
}

/** Pager dính đáy vùng danh sách: tổng + trang trước/sau. */
export function StickyPager({ total, page, pageSize, onPage,
  showTotal = true, compact = false }: {
  total: number;
  page: number;
  pageSize: number;
  onPage: (page: number) => void;
  showTotal?: boolean;
  compact?: boolean;
}) {
  const s = useRecordReportStrings();
  const pages = Math.max(1, Math.ceil(total / pageSize));
  return (
    <div style={{
      position: 'sticky', bottom: 0, zIndex: 2,
      display: 'flex', gap: 8, alignItems: 'center',
      justifyContent: 'space-between', flexWrap: 'wrap',
      background: 'var(--ds-surface, #fff)',
      border: compact ? 'none' : '1px solid var(--ds-frame, #8496a1)',
      borderTop: compact
        ? '1px solid var(--ds-border-subtle, #dde3e6)' : undefined,
      borderRadius: compact ? 0 : 10,
      padding: compact ? '4px 8px' : '6px 10px', fontSize: 13,
    }}>
      {showTotal
        ? <span>{s('total')}: {total.toLocaleString()}</span>
        : <span />}
      <span style={{ display: 'flex', gap: 6, alignItems: 'center' }}>
        <Btn variant="ghost" disabled={page <= 1}
          aria-label={s('previousPage')}
          onClick={() => onPage(page - 1)}>
          <CanonicalIcon action="chevronLeft" />
        </Btn>
        <span>{s('page')} {page}/{pages}</span>
        <Btn variant="ghost" disabled={page >= pages}
          aria-label={s('nextPage')}
          onClick={() => onPage(page + 1)}>
          <CanonicalIcon action="chevronRight" />
        </Btn>
      </span>
    </div>
  );
}
