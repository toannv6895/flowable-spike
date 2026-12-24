import { useCallback, useEffect, useState } from 'react';
import { formatDateTime, useLocale } from '../../i18n';
import {
  localizedLabel,
  recordReportsApi,
  type PrintRenderView,
  type PrintTemplateDefinition,
} from '../../api/recordReports';
import type { Identity } from '../../api/types';
import { Btn, SelectField } from '../../ui';
import { CanonicalIcon } from '../../icons';
import { useRecordReportStrings } from './strings';
import {
  Notice,
  StateBox,
  panelStyle,
  tableStyle,
  tableWrapStyle,
  tdStyle,
  thStyle,
  toolbarStyle,
} from './shared';
import { displayValue } from './reportLogic';

const PRINT_CSS = `
@media print {
  body * { visibility: hidden; }
  .record-print-sheet, .record-print-sheet * { visibility: visible; }
  .record-print-sheet {
    position: absolute; inset: 0; padding: 24px;
    color: #000; background: #fff;
  }
  .record-print-actions { display: none !important; }
}
`;

/**
 * Trang in một bản ghi: dữ liệu render đã qua cổng READ theo
 * hàng (trường ẩn vắng cả nhãn), in/lưu PDF bằng trình duyệt —
 * PDF phía server không thuộc v1 (gd6-design D6-1).
 */
export function PrintRecordView({ identity, typeKey, recordId,
  templateKey: initialTemplateKey, onBack }: {
  identity: Identity;
  typeKey: string;
  recordId: string;
  templateKey?: string;
  onBack?: () => void;
}) {
  const s = useRecordReportStrings();
  const locale = useLocale();
  const [templates, setTemplates] = useState<PrintTemplateDefinition[]>(
    []);
  const [templateKey, setTemplateKey] = useState(
    initialTemplateKey ?? '');
  const [view, setView] = useState<PrintRenderView | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const loadTemplates = useCallback(async () => {
    try {
      const list = await recordReportsApi.printTemplates(identity);
      const matching = list.filter(
        (template) => template.status === 'PUBLISHED'
          && template.typeKey === typeKey);
      setTemplates(matching);
      setTemplateKey((current) => current
        || matching[0]?.templateKey || '');
    } catch (e) {
      setError(e instanceof Error ? e.message : s('loadFailed'));
    } finally {
      setLoading(false);
    }
  }, [identity, typeKey, s]);

  useEffect(() => { void loadTemplates(); }, [loadTemplates]);

  useEffect(() => {
    if (!templateKey) {
      setView(null);
      return;
    }
    let cancelled = false;
    setLoading(true);
    setError(null);
    recordReportsApi.renderPrint(identity, templateKey, typeKey,
      recordId)
      .then((rendered) => { if (!cancelled) setView(rendered); })
      .catch((e: unknown) => {
        if (!cancelled) {
          setError(e instanceof Error ? e.message : s('loadFailed'));
          setView(null);
        }
      })
      .finally(() => { if (!cancelled) setLoading(false); });
    return () => { cancelled = true; };
  }, [identity, templateKey, typeKey, recordId, s]);

  const childColumns = view?.childRows[0] ?? [];

  return (
    <div style={panelStyle}>
      <style>{PRINT_CSS}</style>
      <div className="record-print-actions" style={toolbarStyle}>
        {onBack && (
          <Btn variant="ghost" onClick={onBack}>{s('back')}</Btn>
        )}
        <div style={{ minWidth: 200, flex: '1 1 200px' }}>
          <SelectField label={s('choosePrintTemplate')}
            value={templateKey} placeholder={s('choose')}
            options={templates.map((template) => ({
              value: template.templateKey,
              label: localizedLabel(template.labels, locale,
                template.templateKey),
            }))}
            onChange={(e) => setTemplateKey(e.target.value)} />
        </div>
        <Btn variant="primary" disabled={!view} dataIcon="print"
          icon={<CanonicalIcon action="print" context="primary" />}
          onClick={() => window.print()}>{s('printNow')}</Btn>
      </div>

      {error && <Notice kind="error">{error}</Notice>}
      {loading && <StateBox kind="loading" />}
      {!loading && templates.length === 0 && (
        <StateBox kind="empty" message={s('noPrintTemplate')} />
      )}

      {view && (
        <article className="record-print-sheet" style={{
          background: 'var(--ds-surface, #fff)',
          border: '1px solid var(--ds-frame, #8496a1)',
          borderRadius: 10, padding: 24,
          display: 'flex', flexDirection: 'column', gap: 16,
        }}>
          <header style={{ textAlign: 'center' }}>
            <h2 style={{ margin: 0, fontSize: 20 }}>{view.title}</h2>
            {view.businessKey && (
              <div style={{ marginTop: 4, fontSize: 13,
                color: 'var(--ds-text-muted, #52616c)' }}>
                {s('businessKey')}: {view.businessKey}
                {view.status ? ` · ${view.status}` : ''}
              </div>
            )}
          </header>

          <dl style={{ display: 'grid', gap: '8px 24px', margin: 0,
            gridTemplateColumns:
              'repeat(auto-fit, minmax(220px, 1fr))' }}>
            {view.fields.map((field) => (
              <div key={field.name} style={{ display: 'flex',
                justifyContent: 'space-between', gap: 12,
                borderBottom:
                  '1px dotted var(--ds-border-subtle, #dde3e6)',
                paddingBottom: 4 }}>
                <dt style={{ color: 'var(--ds-text-muted, #52616c)' }}>
                  {localizedLabel(field.labels, locale, field.name)}
                </dt>
                <dd style={{ margin: 0, fontWeight: 600,
                  textAlign: 'right' }}>
                  {displayValue(field.value, locale)}
                </dd>
              </div>
            ))}
          </dl>

          {view.childRows.length > 0 && (
            <div style={tableWrapStyle}>
              <table style={tableStyle}>
                <thead><tr>
                  {childColumns.map((column) => (
                    <th key={column.name} style={thStyle}>
                      {localizedLabel(column.labels, locale,
                        column.name)}
                    </th>
                  ))}
                </tr></thead>
                <tbody>
                  {view.childRows.map((row, index) => (
                    <tr key={index}>
                      {row.map((cell) => (
                        <td key={cell.name} style={tdStyle}>
                          {displayValue(cell.value, locale)}
                        </td>
                      ))}
                    </tr>
                  ))}
                  {view.totals.length > 0 && (
                    <tr>
                      {childColumns.map((column, index) => {
                        const total = view.totals.find(
                          (item) => item.name === column.name);
                        return (
                          <td key={column.name} style={{
                            ...tdStyle, fontWeight: 700,
                          }}>
                            {total
                              ? displayValue(total.value, locale)
                              : index === 0 ? s('total') : ''}
                          </td>
                        );
                      })}
                    </tr>
                  )}
                </tbody>
              </table>
            </div>
          )}

          <footer style={{ fontSize: 12, textAlign: 'right',
            color: 'var(--ds-text-muted, #52616c)' }}>
            {s('printedAt')}: {formatDateTime(view.printedAt)}
          </footer>
        </article>
      )}
    </div>
  );
}
