import { formatDateTime, t as tr } from '../../i18n';
import { useCallback, useEffect, useState } from 'react';
import { ReloadOutlined } from '@ant-design/icons';
import { ApiError, Identity } from '../../api/types';
import { IconBtn, InlineError, toastError, toastSuccess } from '../ui';
import { Btn } from '../../ui/Btn';
import { CheckboxField } from '../../ui/CheckboxField';
import { SelectField } from '../../ui/SelectField';
import { TextField } from '../../ui/TextField';
import {
  CloseRun, DimensionReport, LedgerBook, LedgerDimension, LedgerPeriod,
  TrialBalance, ledgerApi,
} from './api';

/**
 * Đóng kỳ kế toán: sách/kỳ, lập lịch + chạy đóng kỳ theo luật kết
 * chuyển của gói TT133/TT99, báo cáo dimension đối chiếu tổng cân
 * đối phát sinh. Mọi số từ API sổ cái, không tính lại ở client.
 */

const PACK_KEY = 'tt133-tt99';

function money(value: string | null | undefined): string {
  if (value == null) return '—';
  const n = Number(value);
  return Number.isFinite(n)
    ? n.toLocaleString('vi-VN', { maximumFractionDigits: 2 }) : value;
}

function periodStatusLabel(status: LedgerPeriod['status']): string {
  return {
    OPEN: tr('ledger.periodOpen'),
    CLOSED: tr('ledger.periodClosed'),
    LOCKED: tr('ledger.periodLocked'),
  }[status];
}

function runStatusLabel(status: CloseRun['status']): string {
  return {
    SCHEDULED: tr('ledger.runScheduled'),
    COMPLETED: tr('ledger.runCompleted'),
    FAILED: tr('ledger.runFailed'),
    CANCELLED: tr('ledger.runCancelled'),
  }[status];
}

export function LedgerClosePanel({ identity }: { identity: Identity }) {
  const [books, setBooks] = useState<LedgerBook[]>([]);
  const [bookKey, setBookKey] = useState('');
  const [periods, setPeriods] = useState<LedgerPeriod[]>([]);
  const [runs, setRuns] = useState<CloseRun[]>([]);
  const [dimensions, setDimensions] = useState<LedgerDimension[]>([]);
  const [dimensionKey, setDimensionKey] = useState('');
  const [report, setReport] = useState<DimensionReport | null>(null);
  const [trial, setTrial] = useState<TrialBalance | null>(null);
  const [closePeriodKey, setClosePeriodKey] = useState('');
  const [lockAfterClose, setLockAfterClose] = useState(true);
  const [newBookKey, setNewBookKey] = useState('gl');
  const [error, setError] = useState<string | null>(null);
  const [loading, setLoading] = useState(false);
  const [busy, setBusy] = useState(false);

  const loadBook = useCallback(async (key: string) => {
    const [nextPeriods, nextRuns, nextDims, nextTrial] = await Promise.all([
      ledgerApi.periods(identity, key),
      ledgerApi.closeRuns(identity, key),
      ledgerApi.dimensions(identity, key),
      ledgerApi.trialBalance(identity, key),
    ]);
    setPeriods(nextPeriods);
    setRuns(nextRuns);
    setDimensions(nextDims);
    setTrial(nextTrial);
    const open = nextPeriods.find((p) => p.status === 'OPEN');
    setClosePeriodKey((prev) =>
      nextPeriods.some((p) => p.periodKey === prev && p.status === 'OPEN')
        ? prev : (open?.periodKey ?? ''));
    setDimensionKey((prev) =>
      nextDims.some((d) => d.dimensionKey === prev)
        ? prev : (nextDims[0]?.dimensionKey ?? ''));
  }, [identity]);

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const nextBooks = await ledgerApi.books(identity);
      setBooks(nextBooks);
      const key = nextBooks.some((b) => b.bookKey === bookKey)
        ? bookKey : (nextBooks[0]?.bookKey ?? '');
      setBookKey(key);
      if (key) await loadBook(key);
    } catch (e) {
      setError(e instanceof ApiError ? e.message : String(e));
    } finally {
      setLoading(false);
    }
  }, [identity, bookKey, loadBook]);

  useEffect(() => { void load(); }, []); // eslint-disable-line react-hooks/exhaustive-deps

  useEffect(() => {
    if (!bookKey || !dimensionKey) { setReport(null); return; }
    let cancelled = false;
    ledgerApi.dimensionReport(identity, bookKey, dimensionKey)
      .then((next) => { if (!cancelled) setReport(next); })
      .catch(() => { if (!cancelled) setReport(null); });
    return () => { cancelled = true; };
  }, [identity, bookKey, dimensionKey, runs]);

  const act = async (work: () => Promise<string>) => {
    setBusy(true);
    try {
      toastSuccess(await work());
      await load();
    } catch (e) {
      toastError(e instanceof ApiError ? e.message : String(e));
    } finally {
      setBusy(false);
    }
  };

  const applyPack = (key: string) => act(async () => {
    const result = await ledgerApi.applyPack(identity, PACK_KEY, key);
    return tr('ledger.packApplied', [result.accountsCreated,
      result.accountsSkipped]);
  });

  const scheduleAndRun = () => act(async () => {
    // Luật kết chuyển lấy từ gói template (áp lại idempotent).
    const pack = await ledgerApi.applyPack(identity, PACK_KEY, bookKey);
    const runKey = `close-${closePeriodKey}`;
    await ledgerApi.scheduleClose(identity, bookKey, {
      runKey, periodKey: closePeriodKey, scheduledFor: null,
      lockAfterClose, rules: pack.closingRules,
    });
    const run = await ledgerApi.executeClose(identity, bookKey, runKey);
    return run.status === 'COMPLETED'
      ? tr('ledger.closeDone', [closePeriodKey])
      : tr('ledger.closeFailed', [run.findings.join('; ')]);
  });


  return (
    <section data-region="ledger.closePanel" className="card">
      <div className="row" style={{ justifyContent: 'space-between' }}>
        <h2>{tr('ledger.title')}</h2>
        <IconBtn label={tr('common.refresh')} onClick={() => void load()}
          disabled={loading}>
          <ReloadOutlined spin={loading} />
        </IconBtn>
      </div>
      {error && (
        <InlineError error={error} onRetry={() => void load()}
          onDismiss={() => setError(null)} />
      )}
      {books.length === 0 && !loading ? (
        <div className="row" style={{ gap: 12, alignItems: 'end' }}>
          <TextField label={tr('ledger.bookKey')} value={newBookKey}
            onChange={(e) => setNewBookKey(e.target.value)} />
          <Btn variant="primary" loading={busy}
            disabled={!newBookKey.trim()}
            onClick={() => void applyPack(newBookKey.trim())}>
            {tr('ledger.applyPack')}
          </Btn>
        </div>
      ) : (
        <>
          <div className="row" style={{ gap: 12, alignItems: 'end' }}>
            <SelectField label={tr('ledger.book')} value={bookKey}
              options={books.map((b) => ({
                value: b.bookKey,
                label: `${b.name} (${b.functionalCurrency})`,
              }))}
              onChange={(e) => {
                setBookKey(e.target.value);
                void loadBook(e.target.value).catch((err) =>
                  setError(err instanceof ApiError
                    ? err.message : String(err)));
              }} />
            <Btn loading={busy} onClick={() => void applyPack(bookKey)}>
              {tr('ledger.applyPack')}
            </Btn>
            {trial && (
              <span className="muted">
                {tr('ledger.trialBalance')}: {money(trial.functionalDebitTotal)}
                {' = '}{money(trial.functionalCreditTotal)}{' '}
                {trial.functionalCurrency}
                {' · '}{trial.balanced
                  ? tr('ledger.balanced') : tr('ledger.unbalanced')}
              </span>
            )}
          </div>

          <h3>{tr('ledger.periods')}</h3>
          {periods.length === 0 ? (
            <p className="muted">{tr('ledger.noPeriods')}</p>
          ) : (
            <table>
              <thead><tr>
                <th>{tr('ledger.period')}</th><th>{tr('ledger.from')}</th>
                <th>{tr('ledger.to')}</th><th>{tr('common.status')}</th>
              </tr></thead>
              <tbody>
                {periods.map((p) => (
                  <tr key={p.periodKey}>
                    <td>{p.periodKey}</td><td>{p.startsOn}</td>
                    <td>{p.endsOn}</td>
                    <td>{periodStatusLabel(p.status)}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}

          <div className="row" style={{ gap: 12, alignItems: 'end' }}>
            <SelectField label={tr('ledger.closePeriod')}
              value={closePeriodKey}
              options={periods.filter((p) => p.status === 'OPEN')
                .map((p) => ({ value: p.periodKey, label: p.periodKey }))}
              onChange={(e) => setClosePeriodKey(e.target.value)} />
            <CheckboxField label={tr('ledger.lockAfterClose')}
              checked={lockAfterClose}
              onChange={(e) => setLockAfterClose(e.target.checked)} />
            <Btn variant="primary" loading={busy}
              disabled={!closePeriodKey}
              onClick={() => void scheduleAndRun()}>
              {tr('ledger.runClose')}
            </Btn>
            <Btn loading={busy} onClick={() => void act(async () => {
              const due = await ledgerApi.executeDue(identity, bookKey);
              return tr('ledger.dueDone', [due.length]);
            })}>
              {tr('ledger.runDue')}
            </Btn>
          </div>

          <h3>{tr('ledger.closeRuns')}</h3>
          {runs.length === 0 ? (
            <p className="muted">{tr('ledger.noRuns')}</p>
          ) : (
            <table>
              <thead><tr>
                <th>{tr('ledger.run')}</th><th>{tr('ledger.period')}</th>
                <th>{tr('ledger.scheduledFor')}</th>
                <th>{tr('common.status')}</th>
                <th>{tr('ledger.findings')}</th><th />
              </tr></thead>
              <tbody>
                {runs.map((run) => (
                  <tr key={run.runKey}>
                    <td>{run.runKey}</td><td>{run.periodKey}</td>
                    <td>{run.scheduledFor
                      ? formatDateTime(run.scheduledFor) : '—'}</td>
                    <td>{runStatusLabel(run.status)}</td>
                    <td>{run.findings.join('; ') || '—'}</td>
                    <td>
                      {(run.status === 'SCHEDULED'
                        || run.status === 'FAILED') && (
                        <Btn size="sm" loading={busy}
                          onClick={() => void act(async () => {
                            const next = await ledgerApi.executeClose(
                              identity, bookKey, run.runKey);
                            return next.status === 'COMPLETED'
                              ? tr('ledger.closeDone', [next.periodKey])
                              : tr('ledger.closeFailed',
                                  [next.findings.join('; ')]);
                          })}>
                          {tr('ledger.execute')}
                        </Btn>
                      )}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}

          <h3>{tr('ledger.dimensionReport')}</h3>
          <div style={{ maxWidth: 320 }}>
          <SelectField label={tr('ledger.dimension')} value={dimensionKey}
            options={dimensions.map((d) => ({
              value: d.dimensionKey, label: d.name,
            }))}
            onChange={(e) => setDimensionKey(e.target.value)} />
          </div>
          {report && (
            <table>
              <thead><tr>
                <th>{tr('ledger.dimensionValue')}</th>
                <th>{tr('ledger.debit')}</th><th>{tr('ledger.credit')}</th>
                <th>{tr('ledger.balance')}</th>
              </tr></thead>
              <tbody>
                {report.rows.map((row) => (
                  <tr key={row.valueKey ?? '__none'}>
                    <td>{row.valueName ?? row.valueKey
                      ?? tr('ledger.unassigned')}</td>
                    <td>{money(row.debitTotal)}</td>
                    <td>{money(row.creditTotal)}</td>
                    <td>{money(row.balance)}</td>
                  </tr>
                ))}
                <tr>
                  <td><strong>{tr('ledger.total')}</strong></td>
                  <td><strong>{money(report.totalDebit)}</strong></td>
                  <td><strong>{money(report.totalCredit)}</strong></td>
                  <td>{report.reconciled
                    ? tr('ledger.reconciled')
                    : tr('ledger.notReconciled')}</td>
                </tr>
              </tbody>
            </table>
          )}
        </>
      )}
    </section>
  );
}
