import { useCallback, useEffect, useMemo, useState } from 'react';
import { useLocale } from '../../i18n';
import {
  localizedLabel,
  recordReportsApi,
  type RecordTypeDef,
  type ReportDefinition,
} from '../../api/recordReports';
import type { Identity } from '../../api/types';
import { Btn, CheckboxField, IconBtn, SelectField, TextField } from '../../ui';
import { CanonicalIcon } from '../../icons';
import { useRecordReportStrings } from './strings';
import {
  Notice,
  PanelTitle,
  StateBox,
  StatusChip,
  cardStyle,
  panelStyle,
  tableStyle,
  tableWrapStyle,
  tdStyle,
  thStyle,
  toolbarStyle,
} from './shared';
import { slugKey, sortedFields } from './reportLogic';

const FUNCTIONS = ['count', 'sum', 'avg', 'min', 'max'];
const BUCKETS = ['day', 'week', 'month', 'quarter', 'year'];

function emptyDraft(): ReportDefinition {
  return {
    tenantId: null, reportKey: '', version: 0, status: 'DRAFT',
    labels: { vi: '', en: '' }, sourceTypeKey: null,
    groupByField: null,
    measures: [{ function: 'count', field: null, labels: {} }],
    filter: null, timeField: null, timeBucket: null,
    chartType: 'bar', contentHash: null,
  };
}

/**
 * Soạn báo cáo bằng chọn trường + phép (không gõ biểu thức/JSON):
 * loại nguồn, chiều nhóm hoặc kỳ thời gian, chỉ tiêu. Lưu nháp →
 * kiểm tra → publish; lỗi validator hiện tại chỗ.
 */
export function ReportBuilderPanel({ identity }: {
  identity: Identity;
}) {
  const s = useRecordReportStrings();
  const locale = useLocale();
  const [types, setTypes] = useState<RecordTypeDef[]>([]);
  const [reports, setReports] = useState<ReportDefinition[]>([]);
  const [draft, setDraft] = useState<ReportDefinition | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [issues, setIssues] = useState<string[]>([]);
  const [busy, setBusy] = useState(false);

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const [typeList, reportList] = await Promise.all([
        recordReportsApi.definitions(identity),
        recordReportsApi.reports(identity),
      ]);
      setTypes(typeList.filter((type) => type.status === 'PUBLISHED'));
      setReports(reportList);
    } catch (e) {
      setError(e instanceof Error ? e.message : s('loadFailed'));
    } finally {
      setLoading(false);
    }
  }, [identity, s]);

  useEffect(() => { void load(); }, [load]);

  const source = useMemo(
    () => types.find((type) => type.typeKey === draft?.sourceTypeKey),
    [types, draft?.sourceTypeKey]);

  const groupFields = source ? sortedFields(source).filter(
    (field) => !field.sensitive
      && field.kind !== 'CHILD_COLLECTION' && field.kind !== 'RELATION'
      && (field.indexed || field.aggregatable || field.unique)) : [];
  // Chỉ tiêu trên trường nhạy cảm (tổng pipeline) soạn được;
    // người xem thiếu quyền thấy cột bị che ở server.
  const numericFields = source ? sortedFields(source).filter(
    (field) => field.aggregatable
      && ['decimal', 'integer', 'long', 'double', 'float', 'number',
        'money', 'quantity'].includes(
        (field.typeRef ?? '').toLowerCase())) : [];
  const dateFields = source ? sortedFields(source).filter(
    (field) => !field.sensitive
      && ['date', 'datetime', 'timestamp'].includes(
        (field.typeRef ?? '').toLowerCase())
      && (field.indexed || field.aggregatable)) : [];

  const patch = (partial: Partial<ReportDefinition>) =>
    setDraft((current) => current ? { ...current, ...partial } : current);

  const act = async (fn: () => Promise<void>) => {
    setBusy(true);
    setError(null);
    setNotice(null);
    try {
      await fn();
    } catch (e) {
      setError(e instanceof Error ? e.message : s('loadFailed'));
    } finally {
      setBusy(false);
    }
  };

  const save = () => act(async () => {
    if (!draft) return;
    const saved = await recordReportsApi.saveReport(
      identity, draft);
    setDraft(saved);
    setNotice(s('saved'));
    await load();
  });

  const validate = () => act(async () => {
    if (!draft) return;
    await recordReportsApi.saveReport(identity, draft);
    const result = await recordReportsApi.validateReport(
      identity, draft.reportKey);
    setIssues(result.issues);
    if (result.publishable) setNotice(s('validOk'));
    await load();
  });

  const publish = () => act(async () => {
    if (!draft) return;
    await recordReportsApi.saveReport(identity, draft);
    const published = await recordReportsApi.publishReport(
      identity, draft.reportKey);
    setDraft(published);
    setIssues([]);
    setNotice(s('publishedDone'));
    await load();
  });

  if (loading) return <div style={panelStyle}><StateBox kind="loading" /></div>;

  return (
    <div style={panelStyle}>
      <PanelTitle actions={(
        <span style={toolbarStyle}>
          <IconBtn label={s('refresh')} dataIcon="refresh"
            icon={<CanonicalIcon action="refresh" />}
            onClick={() => void load()} />
          <Btn variant="primary" dataIcon="plus"
            icon={<CanonicalIcon action="plus" context="primary" />}
            onClick={() => { setDraft(emptyDraft()); setIssues([]); }}>
            {s('newReport')}
          </Btn>
        </span>
      )}>{s('reports')}</PanelTitle>

      {error && <Notice kind="error">{error}</Notice>}
      {notice && <Notice kind="ok">{notice}</Notice>}
      {issues.map((issue) => (
        <Notice key={issue} kind="error">{issue}</Notice>
      ))}

      {reports.length === 0 && !draft
        ? <StateBox kind="empty" />
        : (
          <div style={tableWrapStyle}>
            <table style={tableStyle}>
              <thead><tr>
                <th style={thStyle}>{s('name')}</th>
                <th style={thStyle}>{s('sourceType')}</th>
                <th style={thStyle}>{s('status')}</th>
                <th style={thStyle} aria-label={s('actions')} />
              </tr></thead>
              <tbody>
                {reports.map((report) => (
                  <tr key={report.reportKey}>
                    <td style={tdStyle}>{localizedLabel(
                      report.labels, locale, report.reportKey)}</td>
                    <td style={tdStyle}>{localizedLabel(
                      types.find((type) =>
                        type.typeKey === report.sourceTypeKey)?.labels,
                      locale, report.sourceTypeKey ?? '—')}</td>
                    <td style={tdStyle}>
                      <StatusChip status={report.status} /></td>
                    <td style={{ ...tdStyle, textAlign: 'right' }}>
                      <Btn variant="ghost"
                        onClick={() => setDraft(report)}>
                        {s('edit')}
                      </Btn>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}

      {draft && (
        <div style={{ ...cardStyle, display: 'flex',
          flexDirection: 'column', gap: 12 }}>
          <div style={{ display: 'grid', gap: 12,
            gridTemplateColumns: 'repeat(auto-fit, minmax(200px, 1fr))' }}>
            <TextField label={s('name')} value={draft.labels.vi ?? ''}
              onChange={(e) => patch({
                labels: { ...draft.labels, vi: e.target.value },
                reportKey: draft.version > 0 ? draft.reportKey
                  : slugKey(e.target.value),
              })} />
            <TextField label={s('code')} value={draft.reportKey}
              disabled={draft.version > 0}
              onChange={(e) => patch({ reportKey: e.target.value })} />
            <SelectField label={s('sourceType')}
              value={draft.sourceTypeKey ?? ''}
              placeholder={s('choose')}
              options={types.map((type) => ({
                value: type.typeKey,
                label: localizedLabel(type.labels, locale, type.typeKey),
              }))}
              onChange={(e) => patch({
                sourceTypeKey: e.target.value || null,
                groupByField: null, timeField: null,
              })} />
            <SelectField label={s('chart')} value={draft.chartType}
              options={[
                { value: 'bar', label: s('bar') },
                { value: 'line', label: s('line') },
                { value: 'table', label: s('tableOnly') },
              ]}
              onChange={(e) => patch({ chartType: e.target.value })} />
          </div>

          <CheckboxField label={s('timeBucket')}
            checked={draft.timeField != null}
            onChange={(e) => patch(e.target.checked
              ? { timeField: dateFields[0]?.name ?? '',
                  timeBucket: 'month', groupByField: null }
              : { timeField: null, timeBucket: null })} />
          {draft.timeField != null ? (
            <div style={{ display: 'grid', gap: 12,
              gridTemplateColumns: 'repeat(auto-fit, minmax(200px, 1fr))' }}>
              <SelectField label={s('timeField')} value={draft.timeField}
                options={dateFields.map((field) => ({
                  value: field.name,
                  label: localizedLabel(field.labels, locale, field.name),
                }))}
                onChange={(e) => patch({ timeField: e.target.value })} />
              <SelectField label={s('timeBucket')}
                value={draft.timeBucket ?? 'month'}
                options={BUCKETS.map((bucket) => ({
                  value: bucket,
                  label: s(bucket as 'day'),
                }))}
                onChange={(e) => patch({ timeBucket: e.target.value })} />
            </div>
          ) : (
            <SelectField label={s('groupBy')}
              value={draft.groupByField ?? ''}
              placeholder={s('choose')}
              options={[
                { value: 'status', label: s('status') },
                ...groupFields.map((field) => ({
                  value: field.name,
                  label: localizedLabel(field.labels, locale, field.name),
                })),
              ]}
              onChange={(e) => patch({
                groupByField: e.target.value || null,
              })} />
          )}

          <div style={{ display: 'flex', flexDirection: 'column',
            gap: 8 }}>
            <strong style={{ fontSize: 13 }}>{s('measure')}</strong>
            {draft.measures.map((measure, index) => (
              <div key={index} style={{ display: 'grid', gap: 8,
                gridTemplateColumns: '1fr 1fr auto',
                alignItems: 'end' }}>
                <SelectField label={s('function')}
                  value={measure.function}
                  options={FUNCTIONS.map((fn) => ({
                    value: fn, label: s(fn as 'count'),
                  }))}
                  onChange={(e) => {
                    const measures = [...draft.measures];
                    measures[index] = {
                      ...measure, function: e.target.value,
                      field: e.target.value === 'count'
                        ? measure.field
                        : measure.field ?? numericFields[0]?.name ?? null,
                    };
                    patch({ measures });
                  }} />
                <SelectField label={s('field')}
                  value={measure.field ?? ''}
                  placeholder={measure.function === 'count'
                    ? s('all') : s('choose')}
                  options={numericFields.map((field) => ({
                    value: field.name,
                    label: localizedLabel(field.labels, locale,
                      field.name),
                  }))}
                  onChange={(e) => {
                    const measures = [...draft.measures];
                    measures[index] = {
                      ...measure, field: e.target.value || null,
                    };
                    patch({ measures });
                  }} />
                <IconBtn label={s('delete')} dataIcon="trash" danger
                  icon={<CanonicalIcon action="trash" />}
                  disabled={draft.measures.length <= 1}
                  onClick={() => patch({
                    measures: draft.measures.filter(
                      (_, i) => i !== index),
                  })} />
              </div>
            ))}
            <span>
              <Btn variant="secondary"
                onClick={() => patch({
                  measures: [...draft.measures,
                    { function: 'sum',
                      field: numericFields[0]?.name ?? null,
                      labels: {} }],
                })}>{s('addMeasure')}</Btn>
            </span>
          </div>

          <div style={toolbarStyle}>
            <Btn variant="primary" loading={busy}
              disabled={!draft.reportKey || !draft.sourceTypeKey}
              onClick={() => void publish()}>
              {s('publish')}
            </Btn>
            <Btn variant="secondary" loading={busy}
              disabled={!draft.reportKey}
              onClick={() => void validate()}>{s('validate')}</Btn>
            <Btn variant="secondary" loading={busy}
              disabled={!draft.reportKey}
              onClick={() => void save()}>{s('saveDraft')}</Btn>
            <Btn variant="ghost" onClick={() => setDraft(null)}>
              {s('back')}
            </Btn>
            <StatusChip status={draft.status} />
          </div>
        </div>
      )}
    </div>
  );
}
