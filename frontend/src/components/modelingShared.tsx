import { t as tr } from '../i18n';
import {
  ReactNode, useCallback, useEffect, useMemo, useRef, useState,
} from 'react';
import { Tooltip } from 'antd';
import {
  AppstoreOutlined, CheckOutlined, CodeOutlined, DownOutlined,
  EllipsisOutlined, LockOutlined, RightOutlined, SearchOutlined,
  UnlockOutlined,
} from '@ant-design/icons';

import {
  ModelingLock, ModelingProblem, ModelingType, modelingApi,
} from '../api/modeling';
import { Identity } from '../api/types';
import { describeError, FormApiError } from '../formspike/api';
import { modelingProblemText } from './errorText';
import { Hint, IconBtn, toastError, toastSuccess } from './ui';

/** Tải XML xuống máy (export) không cần backend. */
export function downloadText(filename: string, text: string): void {
  const url = URL.createObjectURL(
    new Blob([text], { type: 'application/xml;charset=utf-8' }),
  );
  const link = document.createElement('a');
  link.href = url;
  link.download = filename;
  link.click();
  URL.revokeObjectURL(url);
}

export function readFileText(file: File): Promise<string> {
  return file.text();
}

/**
 * Danh sách problems từ validate backend + kiểm tra nhanh phía client.
 * Chỉ hiện tiếng người theo locale: không raw problem code, message
 * backend nguyên văn, UUID/HTTP hay badge severity thô (sổ tay §2/§13,
 * REG-RAWCODE). Editor có graph dùng problemText riêng để nêu tên
 * phần tử; tầng chung này là hàng rào cho mọi caller còn lại.
 */
export function ProblemsList({ problems, local }: {
  problems: ModelingProblem[];
  local: string[];
}) {
  if (problems.length === 0 && local.length === 0) return null;
  return (
    <ul className="modeling-problems" aria-label={tr('common.problems')}>
      {local.map((message) => (
        <li key={`local-${message}`} className="warning">
          <span className="badge">{tr('common.warning')}</span> {message}
        </li>
      ))}
      {problems.map((problem, index) => {
        const isError = problem.severity?.toLowerCase() === 'error';
        return (
          <li key={`${problem.id}-${index}`}
            className={isError ? 'error' : 'warning'}>
            <span className="badge">
              {isError ? tr('common.error') : tr('common.warning')}
            </span>{' '}
            {modelingProblemText(problem)}
          </li>
        );
      })}
    </ul>
  );
}

export { describeError };

/**
 * Lock model qua modeling lock API (bpmn/cmmn/dmn): giữ khi mở editor,
 * heartbeat 60s, nhả khi unmount. Xung đột (409) -> toast ngắn kèm
 * owner; sửa local vẫn được nhưng Save bị backend chặn.
 */
export function useModelingLock(
  identity: Identity, type: ModelingType, key: string,
) {
  const [lock, setLock] = useState<ModelingLock | null>(null);
  const [lockError, setLockError] = useState<string | null>(null);
  const identityRef = useRef(identity);
  identityRef.current = identity;
  const lockRef = useRef<ModelingLock | null>(null);
  lockRef.current = lock;
  const me = identity.user || 'anonymous';

  useEffect(() => {
    let cancelled = false;
    modelingApi.acquireLock(identityRef.current, type, key)
      .then((acquired) => {
        if (!cancelled) { setLock(acquired); setLockError(null); }
      })
      .catch((e: unknown) => {
        if (cancelled) return;
        const conflict = e instanceof FormApiError && e.status === 409;
        modelingApi.getLock(identityRef.current, type, key)
          .then((current) => {
            if (cancelled) return;
            setLock(current);
            const text = conflict
              ? tr('modeling.lockedBy', [current.owner ?? tr('modeling.someoneElse')])
              : tr('common.couldNotAcquireLock', [describeError(e)]);
            setLockError(text);
            toastError(text);
          })
          .catch(() => {
            if (cancelled) return;
            const text = conflict
              ? tr('modeling.modelIsLocked')
              : tr('common.couldNotAcquireLock', [describeError(e)]);
            setLockError(text);
            toastError(text);
          });
      });
    return () => {
      cancelled = true;
      const held = lockRef.current;
      if (held?.locked
        && held.owner === (identityRef.current.user || 'anonymous')) {
        void modelingApi.releaseLock(identityRef.current, type, key)
          .catch(() => undefined);
      }
    };
  }, [type, key, identity.tenant]);

  useEffect(() => {
    if (!lock?.locked || lock.owner !== me) return undefined;
    const timer = window.setInterval(() => {
      modelingApi.acquireLock(identityRef.current, type, key)
        .then(setLock)
        .catch((e: unknown) => {
          const text = tr('common.lockLost', [describeError(e)]);
          setLockError(text);
          toastError(text);
        });
    }, 60000);
    return () => window.clearInterval(timer);
  }, [lock?.locked, lock?.owner, me, type, key]);

  const toggle = useCallback(async () => {
    const current = lockRef.current;
    try {
      if (current?.locked
        && current.owner === (identityRef.current.user || 'anonymous')) {
        setLock(await modelingApi.releaseLock(identityRef.current, type, key));
        toastSuccess(tr('common.lockReleased'));
      } else {
        setLock(await modelingApi.acquireLock(identityRef.current, type, key));
        setLockError(null);
        toastSuccess(tr('modeling.lockHeld'));
      }
    } catch (e) {
      const text = e instanceof FormApiError && e.status === 409
        ? tr('modeling.lockedBySomeoneElse')
        : describeError(e);
      setLockError(text);
      toastError(text);
      modelingApi.getLock(identityRef.current, type, key)
        .then(setLock).catch(() => undefined);
    }
  }, [type, key]);

  /** Làm mới trạng thái lock (sau xung đột 409 khi Save). */
  const refresh = useCallback(() => {
    modelingApi.getLock(identityRef.current, type, key)
      .then(setLock).catch(() => undefined);
  }, [type, key]);

  return {
    lock, lockError, toggle, refresh,
    heldByMe: Boolean(lock?.locked && lock.owner === me),
    heldByOther: Boolean(lock?.locked && lock.owner !== me),
  };
}

/** Nút lock icon dùng chung mọi modeling editor — tooltip ít chữ. */
export function ModelingLockButton({ lock, me, disabled, onToggle, className }: {
  lock: ModelingLock | null;
  me: string;
  disabled?: boolean;
  onToggle: () => void;
  className?: string;
}) {
  const heldByMe = Boolean(lock?.locked && lock.owner === me);
  // Icon + short tooltip only: owner/expiry detail is not toolbar
  // text (wave1b ui-8).
  const label = lock?.locked
    ? heldByMe ? tr('modeling.lockedByMe')
      : tr('modeling.lockedBy', [lock.owner ?? '—'])
    : tr('modeling.holdLock');
  return (
    <IconBtn label={label} active={heldByMe} className={className}
      danger={Boolean(lock?.locked && !heldByMe)}
      disabled={disabled} onClick={onToggle}>
      {lock?.locked ? <LockOutlined /> : <UnlockOutlined />}
    </IconBtn>
  );
}

/** Parse variables JSON cho evaluate/start; ném lỗi dễ đọc nếu sai. */
export function parseVariables(text: string): Record<string, unknown> {
  const trimmed = text.trim();
  if (!trimmed) return {};
  const parsed: unknown = JSON.parse(trimmed);
  if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
    throw new Error(tr('modeling.variablesMustBeAJSONObjectE'));
  }
  return parsed as Record<string, unknown>;
}

export interface PaletteItem {
  type: string;
  label: string;
  /** Icon node (antd) — không dùng glyph Unicode/emoji rời rạc. */
  glyph: ReactNode;
  /** Extra search terms (other locale / standard synonym), not shown. */
  aliases?: string[];
}

export interface PaletteGroup {
  name: string;
  items: PaletteItem[];
}

/** Lọc palette theo từ khoá (label + type); nhóm rỗng bị loại. */
export function filterPaletteGroups(
  groups: PaletteGroup[], query: string,
): PaletteGroup[] {
  const plain = (value: string) => value.toLowerCase()
    .normalize('NFD').replace(/[\u0300-\u036f]/g, '');
  const needle = plain(query.trim());
  if (!needle) return groups;
  return groups
    .map((group) => ({
      ...group,
      items: group.items.filter((item) => plain(item.label)
        .includes(needle)
        || (item.aliases ?? []).some((alias) => plain(alias)
          .includes(needle))
        // Type alias with spaces: "case file" matches caseFileItem,
        // "human task" matches humanTask, in either locale's label.
        || plain(item.type.replace(/([a-z])([A-Z])/g, '$1 $2'))
          .includes(needle)
        || plain(item.type).includes(needle.replace(/\s+/g, ''))),
    }))
    .filter((group) => group.items.length > 0);
}

/**
 * Palette trái dùng chung BPMN/CMMN: cao khớp canvas, scroll độc lập
 * (CSS .bpmn-palette), nhóm collapsible (mặc định mở nhóm đầu + Tasks),
 * search lọc item; khi đang search mọi nhóm có kết quả đều mở.
 * Tile label ellipsis một dòng, title giữ tên đầy đủ.
 */
export function ModelingPalette({ ariaLabel, region, groups, dragMime, hint,
  onAdd, searchHints, defaultOpen = [0, 1] }: {
  ariaLabel: string;
  /** Hook đo lường data-region (integrator F4, một chỗ cho BPMN/CMMN):
   * nơi gọi khai 'bpmn.palette' / 'cmmn.palette'. DMN không có palette
   * dùng chung này nên không có hook tương ứng. */
  region: string;
  groups: PaletteGroup[];
  dragMime: string;
  hint?: string;
  onAdd: (type: string) => void;
  /** Concepts that are not palette items (e.g. sentry = a connection):
   * searching the term explains where it lives instead of empty. */
  searchHints?: { terms: string[]; text: string }[];
  /** Nhóm mở sẵn theo chỉ số (mặc định 2 nhóm đầu); BPMN chỉ mở
   * Công việc để mọi tiêu đề nhóm vừa palette desktop. */
  defaultOpen?: number[];
}) {
  const [query, setQuery] = useState('');
  // First two groups open (Events+Tasks / Containers+Tasks); group
  // names are localized, so do not match on the English name.
  // Keyed by group index, not the localized name: switching VI/EN
  // must keep the same groups open instead of collapsing all.
  const [open, setOpen] = useState<Set<number>>(() => new Set(defaultOpen));
  const visible = useMemo(
    () => filterPaletteGroups(groups, query), [groups, query],
  );
  const searching = query.trim().length > 0;
  const toggle = (index: number) => setOpen((current) => {
    const next = new Set(current);
    if (next.has(index)) next.delete(index); else next.add(index);
    return next;
  });
  return (
    <div className="bpmn-palette" aria-label={ariaLabel}
      data-region={region}>
      <div className="bpmn-palette-search">
        <SearchOutlined aria-hidden />
        <input type="search" aria-label={tr('modeling.searchInPalette')}
          placeholder={tr('modeling.searchPalettePlaceholder')} value={query}
          onChange={(e) => setQuery(e.target.value)} />
        {hint && <Hint text={hint} />}
      </div>
      {visible.map((group) => {
        const groupIndex = groups.indexOf(group);
        const expanded = searching || open.has(groupIndex);
        return (
          <div key={group.name} className="bpmn-palette-group">
            <button type="button" className="bpmn-palette-title"
              style={{ minHeight: 28 }}
              aria-expanded={expanded} onClick={() => toggle(groupIndex)}>
              {expanded
                ? <DownOutlined aria-hidden /> : <RightOutlined aria-hidden />}
              <span className="bpmn-palette-group-name">{group.name}</span>
              <span className="bpmn-palette-count">{group.items.length}</span>
            </button>
            {expanded && group.items.map((item) => (
              <button key={item.type} type="button" draggable data-align-item
                className="bpmn-palette-item"
                title={tr('modeling.dragIntoTheCanvasOrClick', [item.label])}
                aria-label={tr('common.add7904', [item.label])}
                onDragStart={(e) => {
                  e.dataTransfer.setData(dragMime, item.type);
                  e.dataTransfer.effectAllowed = 'copy';
                }}
                onClick={() => onAdd(item.type)}>
                <span aria-hidden className="bpmn-palette-glyph">
                  {item.glyph}
                </span>
                <span className="bpmn-palette-label">{item.label}</span>
              </button>
            ))}
          </div>
        );
      })}
      {visible.length === 0 && (
        <div className="bpmn-palette-empty" role="status">
          <p className="muted">{(searchHints ?? []).find((hintItem) =>
            hintItem.terms.some((term) => term.toLowerCase()
              .normalize('NFD').replace(/[\u0300-\u036f]/g, '')
              .includes(query.trim().toLowerCase()
                .normalize('NFD').replace(/[\u0300-\u036f]/g, ''))
              && query.trim().length >= 3))?.text
            ?? tr('work.noResultsFor', [query.trim()])}</p>
          <button type="button" className="btn builder-mini"
            onClick={() => setQuery('')}>
            {tr('work.clearSearch')}
          </button>
        </div>
      )}
      {hint && <div className="bpmn-palette-hint"><Hint text={hint} /></div>}
    </div>
  );
}

/** Vạch ngăn cụm toolbar editor (không phải control). */
export function ToolbarSeparator() {
  return <span className="toolbar-separator" aria-hidden />;
}

export interface ToolbarMenuItem {
  key: string;
  label: string;
  icon?: ReactNode;
  active?: boolean;
  danger?: boolean;
  disabled?: boolean;
  /** Class phụ, vd mục chỉ hiện trong menu tràn ở mobile. */
  className?: string;
  onClick: () => void;
}

/**
 * Menu tràn toolbar editor dùng chung (UI-army round3): gom hành động
 * phụ vào một nút ⋯ có nhãn chữ trong menu, giữ toolbar ≤14 control
 * thấy được. Đóng khi chọn, bấm ngoài hoặc Escape; mục đang bật có
 * dấu ✓ + aria-checked. `trigger` cho phép dùng lại làm menu Căn chỉnh
 * (icon + chữ) thay vì ⋯.
 */
export function ToolbarOverflowMenu({
  label, items, trigger, align = 'right', className,
}: {
  label: string;
  items: ToolbarMenuItem[];
  trigger?: ReactNode;
  align?: 'left' | 'right';
  className?: string;
}) {
  const [open, setOpen] = useState(false);
  const wrapRef = useRef<HTMLSpanElement>(null);
  useEffect(() => {
    if (!open) return undefined;
    const onDown = (e: MouseEvent) => {
      if (!wrapRef.current?.contains(e.target as Node)) setOpen(false);
    };
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') setOpen(false);
    };
    document.addEventListener('mousedown', onDown);
    document.addEventListener('keydown', onKey);
    return () => {
      document.removeEventListener('mousedown', onDown);
      document.removeEventListener('keydown', onKey);
    };
  }, [open ]);
  return (
    <span ref={wrapRef}
      className={`toolbar-overflow-wrap${className ? ` ${className}` : ''}`}>
      {trigger ? (
        <button type="button" className="btn secondary builder-mini"
          aria-haspopup="menu" aria-expanded={open} aria-label={label}
          onClick={() => setOpen((v) => !v)}>
          {trigger}
        </button>
      ) : (
        <IconBtn label={label} active={open}
          onClick={() => setOpen((v) => !v)}>
          <EllipsisOutlined />
        </IconBtn>
      )}
      {open && (
        <span className={`toolbar-overflow-menu align-${align}`}
          role="menu" aria-label={label}>
          {items.map((item) => (
            <button key={item.key} type="button" role="menuitemcheckbox"
              aria-checked={Boolean(item.active)}
              disabled={item.disabled}
              className={[item.danger ? 'danger' : '', item.className ?? '']
                .filter(Boolean).join(' ') || undefined}
              onClick={() => { setOpen(false); item.onClick(); }}>
              <span className="toolbar-overflow-check" aria-hidden>
                {item.active ? <CheckOutlined /> : null}
              </span>
              {item.icon}
              <span>{item.label}</span>
            </button>
          ))}
        </span>
      )}
    </span>
  );
}

export type ModelingEditMode = 'canvas' | 'xml';

/** Toggle segmented icon Canvas | XML trên toolbar editor. */
export function CanvasXmlToggle({ mode, onMode, canvasLabel = 'Canvas' }: {
  mode: ModelingEditMode;
  onMode: (mode: ModelingEditMode) => void;
  canvasLabel?: string;
}) {
  return (
    <span className="builder-mode-toggle" role="group" aria-label={tr('common.editMode')}>
      <Tooltip title={canvasLabel}>
        <button type="button" aria-label={canvasLabel}
          aria-pressed={mode === 'canvas'}
          className={mode === 'canvas' ? 'active' : ''}
          onClick={() => onMode('canvas')}>
          <AppstoreOutlined aria-hidden />
        </button>
      </Tooltip>
      <Tooltip title="XML">
        <button type="button" aria-label="XML" aria-pressed={mode === 'xml'}
          className={mode === 'xml' ? 'active' : ''}
          onClick={() => onMode('xml')}>
          <CodeOutlined aria-hidden />
        </button>
      </Tooltip>
    </span>
  );
}

function escapeHtml(text: string): string {
  return text.replace(/&/g, '&amp;').replace(/</g, '&lt;')
    .replace(/>/g, '&gt;');
}

/** Highlight XML nhẹ: comment, tag, attribute, chuỗi. */
export function highlightXml(xml: string): string {
  return escapeHtml(xml).replace(
    /(&lt;!--[\s\S]*?--&gt;)|(&lt;\/?)([\w:.-]+)|([\w:.-]+)(=)("(?:[^"]*)")/g,
    (match, comment, bracket, tag, attr, eq, value) => {
      if (comment) return `<span class="xml-comment">${comment}</span>`;
      if (tag) return `${bracket}<span class="xml-tag">${tag}</span>`;
      if (attr) {
        return `<span class="xml-attr">${attr}</span>${eq}`
          + `<span class="xml-value">${value}</span>`;
      }
      return match;
    },
  );
}

/** Editor XML: số dòng, highlight nhẹ, Tab chèn 2 khoảng trắng. */
export function XmlCodeEditor({ value, onChange, ariaLabel }: {
  value: string;
  onChange: (value: string) => void;
  ariaLabel: string;
}) {
  const gutterRef = useRef<HTMLPreElement>(null);
  const highlightRef = useRef<HTMLPreElement>(null);
  const lineCount = useMemo(() => value.split('\n').length, [value]);
  const highlighted = useMemo(() => highlightXml(value), [value]);
  const syncScroll = (target: HTMLTextAreaElement) => {
    if (gutterRef.current) gutterRef.current.scrollTop = target.scrollTop;
    if (highlightRef.current) {
      highlightRef.current.scrollTop = target.scrollTop;
      highlightRef.current.scrollLeft = target.scrollLeft;
    }
  };
  return (
    <div className="xml-code-editor">
      <pre ref={gutterRef} className="xml-code-gutter" aria-hidden>
        {Array.from({ length: lineCount }, (_, i) => i + 1).join('\n')}
      </pre>
      <div className="xml-code-main">
        <pre ref={highlightRef} className="xml-code-highlight" aria-hidden
          dangerouslySetInnerHTML={{ __html: `${highlighted}\n` }} />
        <textarea className="xml-code-input" value={value} spellCheck={false}
          aria-label={ariaLabel} wrap="off"
          onChange={(e) => onChange(e.target.value)}
          onScroll={(e) => syncScroll(e.currentTarget)}
          onKeyDown={(e) => {
            if (e.key !== 'Tab') return;
            e.preventDefault();
            const target = e.currentTarget;
            const start = target.selectionStart;
            const next = `${value.slice(0, start)}  ${value.slice(target.selectionEnd)}`;
            onChange(next);
            requestAnimationFrame(() => {
              target.selectionStart = start + 2;
              target.selectionEnd = start + 2;
            });
          }} />
      </div>
    </div>
  );
}
