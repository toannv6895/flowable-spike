import { useCallback, useEffect, useMemo, useState } from 'react';
import { useLocale } from '../../i18n';
import {
  localizedLabel,
  recordReportsApi,
  type ReportDefinition,
  type ReportRunResult,
} from '../../api/recordReports';
import type { Identity } from '../../api/types';
import { Btn, IconBtn, SelectField } from '../../ui';
import { CanonicalIcon } from '../../icons';
import { useRecordReportStrings } from './strings';
import {
  Notice,
  PanelTitle,
  StateBox,
  cardStyle,
  panelStyle,
  tableStyle,
  tableWrapStyle,
  tdStyle,
  thStyle,
  toolbarStyle,
} from './shared';
import { barRatios, displayValue, numericCell } from './reportLogic';

/**
 * Chạy báo cáo bằng quyền người xem: bảng + biểu đồ cột/đường SVG
 * tự vẽ (không thư viện biểu đồ mới), xuất file kết quả đã qua
 * cổng. Số khác nhau theo phạm vi là đúng — ghi rõ trên màn hình.
 */
export function ReportRunPanel({ identity, initialKey }: {
  identity: Identity;
  initialKey?: string;
}) {
  const s = useRecordReportStrings();
  const locale = useLocale();
  const [reports, setReports] = useState<ReportDefinition[]>([]);
  const [key, setKey] = useState(initialKey ?? '');
  const [result, setResult] = useState<ReportRunResult | null>(null);
  const [loading, setLoading] = useState(true);
  const [running, setRunning] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const list = await recordReportsApi.reports(identity);
      const published = list.filter(
        (report) => report.status === 'PUBLISHED');
      setReports(published);
      setKey((current) => current
        || published[0]?.reportKey || '');
    } catch (e) {
      setError(e instanceof Error ? e.message : s('loadFailed'));
    } finally {
      setLoading(false);
    }
  }, [identity, s]);

  useEffect(() => { void load(); }, [load]);

  const definition = reports.find((report) => report.reportKey === key);

  const run = async () => {
    if (!key) return;
    setRunning(true);
    setError(null);
    try {
      setResult(await recordReportsApi.runReport(identity, key, locale));
    } catch (e) {
      setError(e instanceof Error ? e.message : s('loadFailed'));
      setResult(null);
    } finally {
      setRunning(false);
    }
  };

  const exportFile = async () => {
    if (!key) return;
    setError(null);
    try {
      const blob = await recordReportsApi.exportReport(
        identity, key, locale);
      const url = URL.createObjectURL(blob);
      const link = document.createElement('a');
      link.href = url;
      link.download = `${key}-report.csv`;
      link.click();
      URL.revokeObjectURL(url);
    } catch (e) {
      setError(e instanceof Error ? e.message : s('loadFailed'));
    }
  };

  const measureColumns = useMemo(
    () => result?.columns.filter((column) => column.kind !== 'group')
      ?? [],
    [result]);
  const chartColumn = measureColumns.find((c) => !c.masked);
  const ratios = result && chartColumn
    ? barRatios(result.rows.map(
      (row) => numericCell(row[chartColumn.key])))
    : [];

  if (loading) return <div style={panelStyle}><StateBox kind="loading" /></div>;

  return (
    <div style={panelStyle}>
      <PanelTitle actions={(
        <IconBtn label={s('refresh')} dataIcon="refresh"
          icon={<CanonicalIcon action="refresh" />}
          onClick={() => void load()} />
      )}>{s('reports')}</PanelTitle>

      <div style={toolbarStyle}>
        <div style={{ minWidth: 220, flex: '1 1 220px' }}>
          <SelectField label={s('reports')} value={key}
            placeholder={s('choose')}
            options={reports.map((report) => ({
              value: report.reportKey,
              label: localizedLabel(report.labels, locale,
                report.reportKey),
            }))}
            onChange={(e) => { setKey(e.target.value); setResult(null); }} />
        </div>
        <Btn variant="primary" loading={running} disabled={!key}
          dataIcon="play"
          icon={<CanonicalIcon action="play" context="primary" />}
          onClick={() => void run()}>{s('run')}</Btn>
        <Btn variant="secondary" disabled={!key}
          onClick={() => void exportFile()}>{s('exportFile')}</Btn>
      </div>

      <Notice kind="info">{s('viewerScopeNote')}</Notice>
      {error && <Notice kind="error">{error}</Notice>}
      {result?.truncated && (
        <Notice kind="error">{s('truncatedNote')}</Notice>
      )}

      {reports.length === 0 && <StateBox kind="empty" />}
      {result && result.rows.length === 0 && (
        <StateBox kind="empty" message={s('noResults')} />
      )}

      {result && result.rows.length > 0 && (
        <>
          {definition?.chartType !== 'table' && chartColumn && (
            <div style={cardStyle} role="img"
              aria-label={localizedLabel(chartColumn.labels, locale,
                chartColumn.key)}>
              <svg viewBox={`0 0 640 ${definition?.chartType === 'line'
                ? 180 : 200}`} width="100%" height="200"
                preserveAspectRatio="none"
                style={{ display: 'block' }}>
                {definition?.chartType === 'line' ? (
                  <polyline fill="none" stroke="var(--ds-primary, #0e7490)"
                    strokeWidth="2.5"
                    points={ratios.map((ratio, index) => {
                      const x = ratios.length <= 1 ? 320
                        : 24 + index * (592 / (ratios.length - 1));
                      const y = 164 - ratio * 140;
                      return `${x},${y}`;
                    }).join(' ')} />
                ) : ratios.map((ratio, index) => {
                  const slot = 592 / Math.max(1, ratios.length);
                  const width = Math.max(6, slot * 0.62);
                  const x = 24 + index * slot + (slot - width) / 2;
                  const height = Math.max(2, ratio * 140);
                  return (
                    <rect key={index} x={x} y={164 - height}
                      width={width} height={height} rx="3"
                      fill="var(--ds-primary, #0e7490)" />
                  );
                })}
                <line x1="24" y1="164" x2="616" y2="164"
                  stroke="var(--ds-frame, #8496a1)" strokeWidth="1" />
              </svg>
              <div style={{ display: 'flex', justifyContent: 'space-between',
                fontSize: 12, color: 'var(--ds-text-muted, #52616c)' }}>
                <span>{displayValue(
                  result.rows[0]?.[result.groupByField], locale)}</span>
                <span>{localizedLabel(chartColumn.labels, locale,
                  chartColumn.key)}</span>
                <span>{displayValue(
                  result.rows[result.rows.length - 1]
                    ?.[result.groupByField], locale)}</span>
              </div>
            </div>
          )}

          <div style={tableWrapStyle}>
            <table style={tableStyle}>
              <thead><tr>
                {result.columns.map((column) => (
                  <th key={column.key} style={{
                    ...thStyle,
                    textAlign: column.kind === 'group'
                      ? 'left' : 'right',
                  }}>{localizedLabel(column.labels, locale,
                    column.key)}</th>
                ))}
              </tr></thead>
              <tbody>
                {result.rows.map((row, index) => (
                  <tr key={index}>
                    {result.columns.map((column) => (
                      <td key={column.key} style={{
                        ...tdStyle,
                        textAlign: column.kind === 'group'
                          ? 'left' : 'right',
                        fontVariantNumeric: 'tabular-nums',
                      }}>{column.masked ? '•••'
                        : displayValue(row[column.key], locale)}</td>
                    ))}
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          <span style={{ fontSize: 12,
            color: 'var(--ds-text-muted, #52616c)' }}>
            {s('total')}: {result.rows.length.toLocaleString()}
          </span>
        </>
      )}
    </div>
  );
}
