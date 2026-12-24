import { formatDate as formatDateIntl, t as tr } from '../../i18n';
import { useEffect, useRef, useState } from 'react';
import { Input, Modal, Segmented } from 'antd';
import {
  CheckSquareOutlined, InboxOutlined, RocketOutlined, SearchOutlined,
} from '@ant-design/icons';
import { Identity } from '../../api/types';
import { describeError } from '../../formspike/api';
import { SearchItem, searchReportsApi } from './api';
import { itemSubtitle, itemTitle, statusLabel, typeLabel } from './logic';
import { Btn } from '../../ui';
import {
  usePermissions, visibleWorkSearchTypes,
} from '../../api/rbacPermissions';
// Global Work search: modal Ctrl+K trong Work, gọi /api/search/work,
// kết quả theo type, chọn mở detail task/case/process hiện có.

const TYPE_ICONS = {
  case: <InboxOutlined aria-hidden />,
  process: <RocketOutlined aria-hidden />,
  task: <CheckSquareOutlined aria-hidden />,
};

function formatDate(value?: string | null): string {
  if (!value) return '';
  const date = new Date(value);
  return Number.isNaN(date.getTime()) ? ''
    : formatDateIntl(date);
}

export function GlobalSearch({ identity, open, onClose, onOpenItem }: {
  identity: Identity;
  open: boolean;
  onClose: () => void;
  onOpenItem: (item: SearchItem) => void;
}) {
  const [q, setQ] = useState('');
  const [type, setType] = useState('all');
  const [items, setItems] = useState<SearchItem[]>([]);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const requestSeq = useRef(0);
  const { permissions } = usePermissions(identity);
  const allowedTypes = visibleWorkSearchTypes(permissions);
  // Loại kết quả không có quyền Xem: ẩn chip lọc và lọc kết quả
  // kể cả khi API trả thừa (backend vẫn enforce).
  const visibleItems = items.filter(
    (item) => allowedTypes.includes(item.type));
  const effectiveType = type === 'all'
    || allowedTypes.includes(type as never) ? type : 'all';

  useEffect(() => {
    if (!open) return undefined;
    const seq = ++requestSeq.current;
    setLoading(true);
    const timer = setTimeout(() => {
      searchReportsApi.searchWork(identity, {
        q: q.trim() || undefined,
        type: effectiveType === 'all' ? undefined : effectiveType,
        page: 0, perPage: 30,
      }).then((page) => {
        if (seq !== requestSeq.current) return;
        setItems(page.items ?? []);
        setError(null);
      }).catch((loadError) => {
        if (seq !== requestSeq.current) return;
        setError(describeError(loadError));
        setItems([]);
      }).finally(() => {
        if (seq === requestSeq.current) setLoading(false);
      });
    }, 300);
    return () => clearTimeout(timer);
  }, [identity, open, q, effectiveType]);

  const pick = (item: SearchItem) => {
    onClose();
    onOpenItem(item);
  };

  return (
    <Modal open={open} onCancel={onClose} footer={null} width={640}
      title={<><SearchOutlined aria-hidden /> {tr('form.search')}</>}
      destroyOnHidden>
      <div className="gsearch-controls">
        <Input autoFocus allowClear prefix={<SearchOutlined aria-hidden />}
          placeholder={tr('form.search')} aria-label={tr('form.search')}
          value={q} onChange={(e) => setQ(e.target.value)}
          onPressEnter={() => {
            if (visibleItems[0]) pick(visibleItems[0]);
          }} />
        <Segmented size="small" value={effectiveType}
          options={[{ value: 'all', get label() { return tr('common.all'); } },
            { value: 'case', label: tr('common.case') },
            { value: 'process', label: tr('common.process') },
            { value: 'task', label: tr('common.task') }]
            .filter((option) => option.value === 'all'
              || allowedTypes.includes(option.value as never))}
          onChange={(value) => setType(String(value))} />
      </div>
      {error && <div className="alert error" style={{ marginTop: 10 }}>{error}</div>}
      <div className="gsearch-results" role="listbox" aria-label={tr('common.result')}>
        {visibleItems.map((item) => (
          <Btn variant="ghost" key={`${item.type}-${item.id}`} type="button" role="option"
            aria-selected={false} className="reports-item"
            onClick={() => pick(item)}>
            <span className="gsearch-icon">{TYPE_ICONS[item.type]}</span>
            <span className="reports-item-main">
              <strong title={itemTitle(item)}>{itemTitle(item)}</strong>
              <span className="muted" title={itemSubtitle(item)}>
                {itemSubtitle(item)}</span>
            </span>
            <span className="reports-item-meta muted">
              {statusLabel(item.status)}
              {formatDate(item.startTime) && ` · ${formatDate(item.startTime)}`}
            </span>
          </Btn>
        ))}
        {!loading && !error && visibleItems.length === 0 && (
          <div className="empty-state" role="status"><p className="muted">
            {q.trim() ? tr('work.noResultsFor', [q.trim()])
              : tr('common.noData')}</p></div>
        )}
      </div>
      <div className="gsearch-foot muted">
        {loading ? `${tr('common.loading')}…`
          : `${visibleItems.length} ${tr('common.result').toLowerCase()} · ${effectiveType === 'all' ? allowedTypes.map((t) => typeLabel(t)).join(' · ') : typeLabel(effectiveType as SearchItem['type'])}`}
      </div>
    </Modal>
  );
}
