import { useCallback, useEffect, useState } from 'react';
import { api } from '../api/client';
import { ApiError, ExecutionLog, Identity, Metrics } from '../api/types';
import { ReloadOutlined } from '@ant-design/icons';
import { IconBtn, InlineError } from './ui';

export function LogsPanel({ identity }: { identity: Identity }) {
  const [logs, setLogs] = useState<ExecutionLog[]>([]);
  const [metrics, setMetrics] = useState<Metrics | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [loading, setLoading] = useState(false);

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const [nextLogs, nextMetrics] = await Promise.all([api.logs(identity), api.metrics(identity)]);
      setLogs(nextLogs);
      setMetrics(nextMetrics);
    } catch (e) {
      setError(e instanceof ApiError ? `${e.errorCode}: ${e.message}` : String(e));
    } finally {
      setLoading(false);
    }
  }, [identity]);

  useEffect(() => { void load(); }, [load]);

  return (
    <section className="card">
      <div className="row" style={{ justifyContent: 'space-between' }}>
        <h2>Logs</h2>
        <IconBtn label="Tải lại" onClick={load} disabled={loading}>
          <ReloadOutlined spin={loading} />
        </IconBtn>
      </div>
      {error && (
          <InlineError error={error} onRetry={() => void load()}
            onDismiss={() => setError(null)} />
        )}
      {metrics && (
        <div className="metrics">
          <div className="metric"><div className="value" style={{ color: 'var(--success)' }}>{metrics.success}</div><div className="label">OK</div></div>
          <div className="metric"><div className="value" style={{ color: 'var(--danger)' }}>{metrics.error}</div><div className="label">Lỗi</div></div>
          <div className="metric">
            <div className="value">
              {metrics.success + metrics.error === 0
                ? '—'
                : `${Math.round((metrics.success / (metrics.success + metrics.error)) * 100)}%`}
            </div>
            <div className="label">% OK</div>
          </div>
        </div>
      )}
      {logs.length === 0 ? (
        <p className="muted">Chưa có log.</p>
      ) : (
        <table>
          <thead>
            <tr><th>Lúc</th><th>Service</th><th>Op</th><th>v</th><th>Trạng thái</th><th>ms</th><th>Chi tiết</th></tr>
          </thead>
          <tbody>
            {logs.map((log) => (
              <tr key={log.id}>
                <td>{new Date(log.createdAt).toLocaleString('vi-VN')}</td>
                <td><code>{log.serviceKey}</code></td>
                <td><code>{log.operationKey}</code></td>
                <td>v{log.definitionVersion}</td>
                <td><span className={`status-dot ${/success|ok/i.test(log.status) ? 'clean' : /error|fail/i.test(log.status) ? 'new' : 'dirty'}`}
                    role="img" aria-label={log.status} title={log.status} /> {log.status}</td>
                <td>{log.durationMs}</td>
                <td>{log.errorCode ?? log.summary ?? '—'}</td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
    </section>
  );
}
