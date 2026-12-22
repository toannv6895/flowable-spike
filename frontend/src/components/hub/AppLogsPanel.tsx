import { formatDateTime, t as tr } from '../../i18n';
import { useCallback, useEffect, useState } from 'react';
import {
  LeftOutlined, ReloadOutlined, RightOutlined, SearchOutlined,
} from '@ant-design/icons';
import { Input, Select, Tag } from 'antd';
import type { Identity } from '../../api/types';
import { describeError } from '../../formspike/api';
import { hubApi, HubAppLog } from './api';
import { IconBtn, InlineError } from '../ui';

// Hub app logs: filter level/logger/text, danh sách gọn, chấm trạng
// thái capture. Không tên công nghệ, không UUID thô.

const PAGE_SIZE = 20;
const LEVELS = ['', 'INFO', 'WARN', 'ERROR', 'DEBUG'];

function levelColor(level?: string | null): string {
  switch (level) {
    case 'ERROR': return 'red';
    case 'WARN': return 'gold';
    case 'DEBUG': return 'default';
    default: return '#0e7490'; // DC-4 teal, không blue
  }
}

function shortLogger(logger?: string | null): string {
  if (!logger) return '—';
  const parts = logger.split('.');
  return parts.slice(-2).join('.');
}

export function AppLogsPanel({ identity }: { identity: Identity }) {
  const [items, setItems] = useState<HubAppLog[]>([]);
  const [level, setLevel] = useState('');
  const [logger, setLogger] = useState('');
  const [q, setQ] = useState('');
  const [page, setPage] = useState(0);
  const [hasMore, setHasMore] = useState(false);
  const [captureActive, setCaptureActive] = useState<boolean | null>(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const load = useCallback(async () => {
    setLoading(true);
    try {
      const body = await hubApi.appLogs(identity, {
        level: level || undefined,
        logger: logger.trim() || undefined,
        q: q.trim() || undefined,
        limit: PAGE_SIZE,
        offset: page * PAGE_SIZE,
      });
      setItems(body.items ?? []);
      setHasMore(Boolean(body.hasMore));
      setCaptureActive(body.capture?.captureActive ?? null);
      setError(null);
    } catch (e) {
      setError(describeError(e));
    } finally {
      setLoading(false);
    }
  }, [identity, level, logger, q, page]);

  useEffect(() => { void load(); }, [load]);

  return (
    <div className="hub-panel">
      <div className="hub-filters hub-logs-toolbar">
        <strong className="hub-logs-title">{tr('appLogs.title')}</strong>
        <span className={`status-dot${captureActive ? ' ok' : ''}`}
          title={captureActive ? tr('appLogs.captureOn')
            : tr('appLogs.captureOff')} />
        {captureActive !== false && (<>
        <Select value={level} style={{ width: 110 }}
          aria-label={tr('appLogs.level')}
          onChange={(v) => { setLevel(v); setPage(0); }}
          options={LEVELS.map((v) => ({
            value: v, label: v || tr('appLogs.allLevels'),
          }))} />
        <Input value={logger} style={{ width: 180 }}
          placeholder={tr('appLogs.logger')}
          aria-label={tr('appLogs.logger')}
          onChange={(e) => setLogger(e.target.value)}
          onPressEnter={() => { setPage(0); void load(); }} />
        <Input value={q} style={{ width: 220 }}
          placeholder={tr('appLogs.search')}
          aria-label={tr('appLogs.search')}
          prefix={<SearchOutlined aria-hidden />}
          onChange={(e) => setQ(e.target.value)}
          onPressEnter={() => { setPage(0); void load(); }} />
        </>)}
        <button type="button" className="btn secondary hub-refresh" onClick={() => void load()}>
          <ReloadOutlined aria-hidden /> {tr('hub.reload')}
        </button>
      </div>
      {error && <InlineError error={error} onRetry={() => void load()} />}
      {!loading && items.length === 0 && !error && (
        captureActive === false ? (
          <div className="hub-empty-state" role="status">
            <p className="muted">{tr('appLogs.captureOff')}</p>
            <p className="muted">{tr('appLogs.captureOffHint')}</p>
          </div>
        ) : <p className="muted">{tr('appLogs.empty')}</p>
      )}
      <ul className="hub-log-list">
        {items.map((item, index) => (
          <li key={`${item.timestamp ?? ''}-${index}`}
            className="hub-log-row">
            <span className="muted">
              {item.timestamp ? formatDateTime(item.timestamp) : '—'}
            </span>
            <Tag color={levelColor(item.level)}>{item.level ?? '—'}</Tag>
            <span className="muted" title={item.logger ?? undefined}>
              {shortLogger(item.logger)}
            </span>
            <span className="hub-log-message">{item.message ?? ''}</span>
          </li>
        ))}
      </ul>
      {(page > 0 || hasMore) && (
        <div className="pager">
          <IconBtn label={tr('common.previousPage')}
            disabled={page <= 0 || loading}
            onClick={() => setPage(page - 1)}>
            <LeftOutlined aria-hidden />
          </IconBtn>
          <span>{page + 1}</span>
          <IconBtn label={tr('common.nextPage')}
            disabled={!hasMore || loading}
            onClick={() => setPage(page + 1)}>
            <RightOutlined aria-hidden />
          </IconBtn>
        </div>
      )}
    </div>
  );
}
