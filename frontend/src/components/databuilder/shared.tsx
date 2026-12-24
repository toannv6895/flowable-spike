import { t as tr } from '../../i18n';
import { useCallback, useMemo, useRef, useState, type ReactNode } from 'react';
import { DeleteOutlined, PlusOutlined, ReloadOutlined, SearchOutlined } from '@ant-design/icons';
import { IconBtn } from '../ui';
import { Btn, TextAreaField, TextField } from '../../ui';
import { parseJsonDraft, sameDraft, toJsonText, type FieldIssue } from './model';
import './databuilder.css';

export type BuilderTab = 'form' | 'json';

/**
 * Draft hai chiều: biểu mẫu và JSON nâng cao soạn cùng một object.
 * Sửa biểu mẫu -> JSON cập nhật ngay. Sửa JSON hợp lệ -> biểu mẫu cập
 * nhật, giữ nguyên định dạng đang gõ. JSON hỏng -> giữ draft cũ, báo lỗi
 * và chặn triển khai cho tới khi sửa hoặc khôi phục từ biểu mẫu.
 */
export function useDraft<T>(initial: T) {
  const [draft, setDraft] = useState<T>(initial);
  const [baseline, setBaseline] = useState<T>(initial);
  const [jsonText, setJsonText] = useState(() => toJsonText(initial));
  const [jsonError, setJsonError] = useState<string | null>(null);
  const draftRef = useRef(draft);
  draftRef.current = draft;

  const reset = useCallback((next: T) => {
    setDraft(next);
    setBaseline(next);
    setJsonText(toJsonText(next));
    setJsonError(null);
  }, []);

  const setFromForm = useCallback((next: T | ((prev: T) => T)) => {
    const value = typeof next === 'function'
      ? (next as (prev: T) => T)(draftRef.current)
      : next;
    draftRef.current = value;
    setDraft(value);
    setJsonText(toJsonText(value));
    setJsonError(null);
  }, []);

  const setFromJson = useCallback((text: string) => {
    setJsonText(text);
    const parsed = parseJsonDraft<T>(text);
    if ('error' in parsed) {
      setJsonError(parsed.error);
      return;
    }
    setJsonError(null);
    draftRef.current = parsed.value;
    setDraft(parsed.value);
  }, []);

  const restoreJsonFromForm = useCallback(() => {
    setJsonText(toJsonText(draftRef.current));
    setJsonError(null);
  }, []);

  const dirty = jsonError != null || !sameDraft(draft, baseline);
  return {
    draft, draftRef, baseline, dirty, jsonText, jsonError,
    reset, setFromForm, setFromJson, restoreJsonFromForm,
    markSaved: useCallback((saved: T) => {
      setBaseline(saved);
      draftRef.current = saved;
      setDraft(saved);
      setJsonText(toJsonText(saved));
      setJsonError(null);
    }, []),
  };
}

export function BuilderTabs({ tab, onTab, jsonError }: {
  tab: BuilderTab;
  onTab: (tab: BuilderTab) => void;
  jsonError: string | null;
}) {
  return (
    <div className="db-tabs" role="tablist" aria-label={tr('dataBuilder.editorMode')}>
      <button type="button" role="tab" aria-selected={tab === 'form'}
        className={tab === 'form' ? 'db-tab selected' : 'db-tab'}
        onClick={() => onTab('form')}>
        {tr('common.form')}
      </button>
      <button type="button" role="tab" aria-selected={tab === 'json'}
        className={tab === 'json' ? 'db-tab selected' : 'db-tab'}
        onClick={() => onTab('json')}>
        {tr('dataBuilder.jsonAdvanced')}
        {jsonError && <span className="db-tab-dot" aria-label={tr('dataBuilder.jsonInvalid')} />}
      </button>
    </div>
  );
}

export function JsonAdvanced({ text, error, onChange, onRestore, label }: {
  text: string;
  error: string | null;
  onChange: (text: string) => void;
  onRestore: () => void;
  label: string;
}) {
  return (
    <div className="db-json">
      <TextAreaField mono rows={18} aria-label={label} value={text}
        onChange={(e) => onChange(e.target.value)} />
      {error ? (
        <div className="db-json-error" role="alert">
          <span>{tr('common.invalidJSON')}{error === 'dataBuilder.errJsonNotObject'
            ? tr('dataBuilder.errJsonNotObject') : error}</span>
          <Btn variant="secondary" size="sm" onClick={onRestore}>
            {tr('dataBuilder.restoreFromForm')}
          </Btn>
        </div>
      ) : (
        <p className="db-hint">{tr('dataBuilder.jsonSyncHint')}</p>
      )}
    </div>
  );
}

export function IssueSummary({ issues }: { issues: FieldIssue[] }) {
  if (issues.length === 0) return null;
  return (
    <div className="db-issues" role="alert">
      <strong>{tr('dataBuilder.issueCount', [issues.length])}</strong>
      <ul>
        {issues.slice(0, 6).map((issue) => (
          <li key={issue.path + issue.messageKey}>
            {tr(issue.messageKey as never, issue.params)}
          </li>
        ))}
        {issues.length > 6 && <li>{tr('dataBuilder.issueMore', [issues.length - 6])}</li>}
      </ul>
    </div>
  );
}

export interface ListItem {
  key: string;
  name?: string | null;
  version: number;
  meta: string;
}

/** Cột trái: tìm kiếm + đếm + tạo mới + trạng thái rỗng có CTA. */
export function DefinitionList({ title, items, selectedKey, loading, emptyText,
  createLabel, onSelect, onCreate, onRefresh }: {
  title: string;
  items: ListItem[];
  selectedKey: string | null;
  loading: boolean;
  emptyText: string;
  createLabel: string;
  onSelect: (key: string) => void;
  onCreate: () => void;
  onRefresh: () => void;
}) {
  const [query, setQuery] = useState('');
  const filtered = useMemo(() => {
    const q = query.trim().toLowerCase();
    if (!q) return items;
    return items.filter((i) =>
      i.key.toLowerCase().includes(q) || (i.name ?? '').toLowerCase().includes(q));
  }, [items, query]);
  return (
    <section className="card db-list-card">
      <div className="db-list-head">
        <h2 title={typeof title === 'string' ? title : undefined}>{title}</h2>
        <span className="db-count">{items.length}</span>
        <span className="db-spacer" />
        <IconBtn label={tr('common.refresh')} onClick={onRefresh} disabled={loading}>
          <ReloadOutlined spin={loading} />
        </IconBtn>
      </div>
      {items.length > 0 && (
        <Btn variant="secondary" size="sm" className="db-create-btn" onClick={onCreate}>
          <PlusOutlined aria-hidden /> {createLabel}
        </Btn>
      )}
      {items.length > 3 && (
        <div className="db-search">
          <SearchOutlined aria-hidden className="db-search-icon" />
          <TextField aria-label={`${tr('common.search')} ${title.toLowerCase()}`}
            placeholder={`${tr('common.search')} ${title.toLowerCase()}…`}
            style={{ paddingLeft: 30 }}
            value={query} onChange={(e) => setQuery(e.target.value)} />
        </div>
      )}
      <div className="db-list" role="listbox" aria-label={title}>
        {filtered.map((item) => (
          <button type="button" key={item.key} role="option"
            aria-selected={item.key === selectedKey}
            className={`db-list-item${item.key === selectedKey ? ' selected' : ''}`}
            title={item.name ? `${item.name} · ${item.key}` : item.key}
            onClick={() => onSelect(item.key)}>
            <span className="db-list-main">
              <span className="db-list-name">{item.name || item.key}</span>
              <span className="db-list-meta">
                <code>{item.key}</code> · {item.meta}
              </span>
            </span>
            <span className="badge">v{item.version}</span>
          </button>
        ))}
        {items.length === 0 && (
          <div className="db-empty">
            <p>{emptyText}</p>
            <Btn variant="secondary" size="sm" onClick={onCreate}>{createLabel}</Btn>
          </div>
        )}
        {items.length > 0 && filtered.length === 0 && (
          <p className="db-hint db-empty-search">{tr('dataBuilder.noMatch', [query])}</p>
        )}
      </div>
    </section>
  );
}

export function DeleteRowBtn({ label, onClick }: { label: string; onClick: () => void }) {
  return (
    <IconBtn label={label} danger onClick={onClick}>
      <DeleteOutlined />
    </IconBtn>
  );
}

export function AddRowBtn({ label, onClick }: { label: string; onClick: () => void }) {
  return (
    <Btn variant="secondary" size="sm" onClick={onClick}>
      <PlusOutlined aria-hidden /> {label}
    </Btn>
  );
}

export function FieldError({ issues, path }: { issues: FieldIssue[]; path: string }) {
  const issue = issues.find((i) => i.path === path);
  if (!issue) return null;
  return <span className="db-field-error">{tr(issue.messageKey as never, issue.params)}</span>;
}

export const hasIssue = (issues: FieldIssue[], path: string) =>
  issues.some((i) => i.path === path);

export function BuilderHeader({ title, version, dirty, tab, onTab, jsonError,
  actionLabel, actionDisabled, onAction, extra }: {
  title: ReactNode;
  version: number;
  dirty: boolean;
  tab: BuilderTab;
  onTab: (tab: BuilderTab) => void;
  jsonError: string | null;
  actionLabel: string;
  actionDisabled: boolean;
  onAction: () => void;
  extra?: ReactNode;
}) {
  return (
    <div className="db-head">
      <div className="db-head-title">
        <h2 title={typeof title === 'string' ? title : undefined}>{title}</h2>
        {version > 0 && <span className="badge">v{version}</span>}
        {dirty && <span className="db-dirty">{tr('dataBuilder.unsaved')}</span>}
      </div>
      <span className="db-spacer" />
      {extra}
      <BuilderTabs tab={tab} onTab={onTab} jsonError={jsonError} />
      <Btn variant="primary" onClick={onAction} disabled={actionDisabled}>
        {actionLabel}
      </Btn>
    </div>
  );
}
