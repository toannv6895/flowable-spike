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
  const [total, setTotal] = useState(0);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const requestSeq = useRef(0);

  useEffect(() => {
    if (!open) return undefined;
    const seq = ++requestSeq.current;
    setLoading(true);
    const timer = setTimeout(() => {
      searchReportsApi.searchWork(identity, {
        q: q.trim() || undefined,
        type: type === 'all' ? undefined : type,
        page: 0, perPage: 30,
      }).then((page) => {
        if (seq !== requestSeq.current) return;
        setItems(page.items ?? []);
        setTotal(page.total ?? 0);
        setError(null);
      }).catch((loadError) => {
        if (seq !== requestSeq.current) return;
        setError(describeError(loadError));
        setItems([]);
        setTotal(0);
      }).finally(() => {
        if (seq === requestSeq.current) setLoading(false);
      });
    }, 300);
    return () => clearTimeout(timer);
  }, [identity, open, q, type]);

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
          onPressEnter={() => { if (items[0]) pick(items[0]); }} />
        <Segmented size="small" value={type}
          options={[{ value: 'all', get label() { return tr('common.all'); } },
            { value: 'case', label: tr('common.case') },
            { value: 'process', label: tr('common.process') },
            { value: 'task', label: tr('common.task') }]}
          onChange={(value) => setType(String(value))} />
      </div>
      {error && <div className="alert error" style={{ marginTop: 10 }}>{error}</div>}
      <div className="gsearch-results" role="listbox" aria-label={tr('common.result')}>
        {items.map((item) => (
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
        {!loading && !error && items.length === 0 && (
          <div className="empty-state" role="status"><p className="muted">
            {q.trim() ? tr('work.noResultsFor', [q.trim()])
              : tr('common.noData')}</p></div>
        )}
      </div>
      <div className="gsearch-foot muted">
        {loading ? `${tr('common.loading')}…`
          : `${total} ${tr('common.result').toLowerCase()} · ${type === 'all' ? `${typeLabel('case')} · ${typeLabel('process')} · ${typeLabel('task')}` : typeLabel(type as SearchItem['type'])}`}
      </div>
    </Modal>
  );
}
