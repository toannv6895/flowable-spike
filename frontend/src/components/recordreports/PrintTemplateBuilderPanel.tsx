import { useCallback, useEffect, useMemo, useState } from 'react';
import { useLocale } from '../../i18n';
import {
  localizedLabel,
  recordReportsApi,
  type PrintTemplateDefinition,
  type RecordTypeDef,
} from '../../api/recordReports';
import type { Identity } from '../../api/types';
import {
  Btn, CheckboxField, IconBtn, SelectField, TextField,
} from '../../ui';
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

function emptyDraft(): PrintTemplateDefinition {
  return {
    tenantId: null, templateKey: '', version: 0, status: 'DRAFT',
    labels: { vi: '', en: '' }, typeKey: null, title: '',
    fields: [], childField: null, childFields: [], totalFields: [],
    contentHash: null,
  };
}

/**
 * Soạn mẫu in bằng chọn trường: tiêu đề, trường in, bảng dòng
 * con + tổng. Trường nhạy cảm vẫn chọn được ở mẫu nhưng render
 * theo cổng READ từng hàng — ẩn thì vắng cả nhãn.
 */
export function PrintTemplateBuilderPanel({ identity }: {
  identity: Identity;
}) {
  const s = useRecordReportStrings();
  const locale = useLocale();
  const [types, setTypes] = useState<RecordTypeDef[]>([]);
  const [templates, setTemplates] = useState<PrintTemplateDefinition[]>(
    []);
  const [draft, setDraft] = useState<PrintTemplateDefinition | null>(
    null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [issues, setIssues] = useState<string[]>([]);
  const [busy, setBusy] = useState(false);

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const [typeList, templateList] = await Promise.all([
        recordReportsApi.definitions(identity),
        recordReportsApi.printTemplates(identity),
      ]);
      setTypes(typeList.filter((type) => type.status === 'PUBLISHED'));
      setTemplates(templateList);
    } catch (e) {
      setError(e instanceof Error ? e.message : s('loadFailed'));
    } finally {
      setLoading(false);
    }
  }, [identity, s]);

  useEffect(() => { void load(); }, [load]);

  const source = useMemo(
    () => types.find((type) => type.typeKey === draft?.typeKey),
    [types, draft?.typeKey]);
  const childFieldDef = source?.fields.find(
    (field) => field.name === draft?.childField);
  const childType = types.find(
    (type) => type.typeKey === childFieldDef?.child?.childTypeKey);

  const patch = (partial: Partial<PrintTemplateDefinition>) =>
    setDraft((current) => current ? { ...current, ...partial }
      : current);

  const toggle = (key: 'fields' | 'childFields' | 'totalFields',
    name: string, checked: boolean) => {
    if (!draft) return;
    const current = draft[key];
    patch({
      [key]: checked ? [...current, name]
        : current.filter((item) => item !== name),
    } as Partial<PrintTemplateDefinition>);
  };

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
    setDraft(await recordReportsApi.savePrintTemplate(identity, draft));
    setNotice(s('saved'));
    await load();
  });

  const validate = () => act(async () => {
    if (!draft) return;
    await recordReportsApi.savePrintTemplate(identity, draft);
    const result = await recordReportsApi.validatePrintTemplate(
      identity, draft.templateKey);
    setIssues(result.issues);
    if (result.publishable) setNotice(s('validOk'));
    await load();
  });

  const publish = () => act(async () => {
    if (!draft) return;
    await recordReportsApi.savePrintTemplate(identity, draft);
    setDraft(await recordReportsApi.publishPrintTemplate(
      identity, draft.templateKey));
    setIssues([]);
    setNotice(s('publishedDone'));
    await load();
  });

  if (loading) return <div style={panelStyle}><StateBox kind="loading" /></div>;

  const printable = source ? sortedFields(source).filter(
    (field) => field.kind !== 'CHILD_COLLECTION'
      && field.kind !== 'RELATION') : [];
  const childCollections = source ? sortedFields(source).filter(
    (field) => field.kind === 'CHILD_COLLECTION') : [];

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
            {s('newPrintTemplate')}
          </Btn>
        </span>
      )}>{s('printTemplates')}</PanelTitle>

      {error && <Notice kind="error">{error}</Notice>}
      {notice && <Notice kind="ok">{notice}</Notice>}
      {issues.map((issue) => (
        <Notice key={issue} kind="error">{issue}</Notice>
      ))}

      {templates.length === 0 && !draft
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
                {templates.map((template) => (
                  <tr key={template.templateKey}>
                    <td style={tdStyle}>{localizedLabel(
                      template.labels, locale, template.templateKey)}</td>
                    <td style={tdStyle}>{localizedLabel(
                      types.find((type) =>
                        type.typeKey === template.typeKey)?.labels,
                      locale, template.typeKey ?? '—')}</td>
                    <td style={tdStyle}>
                      <StatusChip status={template.status} /></td>
                    <td style={{ ...tdStyle, textAlign: 'right' }}>
                      <Btn variant="ghost"
                        onClick={() => setDraft(template)}>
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
                templateKey: draft.version > 0 ? draft.templateKey
                  : slugKey(e.target.value),
              })} />
            <TextField label={s('code')} value={draft.templateKey}
              disabled={draft.version > 0}
              onChange={(e) => patch({ templateKey: e.target.value })} />
            <SelectField label={s('sourceType')}
              value={draft.typeKey ?? ''} placeholder={s('choose')}
              options={types.map((type) => ({
                value: type.typeKey,
                label: localizedLabel(type.labels, locale, type.typeKey),
              }))}
              onChange={(e) => patch({
                typeKey: e.target.value || null, fields: [],
                childField: null, childFields: [], totalFields: [],
              })} />
            <TextField label={s('title')} value={draft.title ?? ''}
              onChange={(e) => patch({ title: e.target.value })} />
          </div>

          {source && (
            <>
              <fieldset style={{ border: '1px solid var(--ds-border-subtle, #dde3e6)',
                borderRadius: 10, padding: 12, margin: 0 }}>
                <legend style={{ fontSize: 13, fontWeight: 600 }}>
                  {s('printFields')}</legend>
                <div style={{ display: 'grid', gap: 6,
                  gridTemplateColumns:
                    'repeat(auto-fill, minmax(180px, 1fr))' }}>
                  {printable.map((field) => (
                    <CheckboxField key={field.name}
                      label={localizedLabel(field.labels, locale,
                        field.name)}
                      checked={draft.fields.includes(field.name)}
                      onChange={(e) => toggle('fields', field.name,
                        e.target.checked)} />
                  ))}
                </div>
              </fieldset>

              <SelectField label={s('childTable')}
                value={draft.childField ?? ''}
                placeholder={s('noChildTable')}
                options={childCollections.map((field) => ({
                  value: field.name,
                  label: localizedLabel(field.labels, locale, field.name),
                }))}
                onChange={(e) => patch({
                  childField: e.target.value || null,
                  childFields: [], totalFields: [],
                })} />

              {childType && (
                <>
                  <fieldset style={{ border: '1px solid var(--ds-border-subtle, #dde3e6)',
                    borderRadius: 10, padding: 12, margin: 0 }}>
                    <legend style={{ fontSize: 13, fontWeight: 600 }}>
                      {s('childFields')}</legend>
                    <div style={{ display: 'grid', gap: 6,
                      gridTemplateColumns:
                        'repeat(auto-fill, minmax(180px, 1fr))' }}>
                      {sortedFields(childType)
                        .filter((field) =>
                          field.kind !== 'CHILD_COLLECTION'
                          && field.kind !== 'RELATION')
                        .map((field) => (
                          <CheckboxField key={field.name}
                            label={localizedLabel(field.labels, locale,
                              field.name)}
                            checked={draft.childFields.includes(
                              field.name)}
                            onChange={(e) => toggle('childFields',
                              field.name, e.target.checked)} />
                        ))}
                    </div>
                  </fieldset>
                  <fieldset style={{ border: '1px solid var(--ds-border-subtle, #dde3e6)',
                    borderRadius: 10, padding: 12, margin: 0 }}>
                    <legend style={{ fontSize: 13, fontWeight: 600 }}>
                      {s('totalFields')}</legend>
                    <div style={{ display: 'grid', gap: 6,
                      gridTemplateColumns:
                        'repeat(auto-fill, minmax(180px, 1fr))' }}>
                      {sortedFields(childType)
                        .filter((field) => !field.sensitive
                          && ['decimal', 'integer', 'long', 'double',
                            'float', 'number', 'money', 'quantity']
                            .includes((field.typeRef ?? '')
                              .toLowerCase()))
                        .map((field) => (
                          <CheckboxField key={field.name}
                            label={localizedLabel(field.labels, locale,
                              field.name)}
                            checked={draft.totalFields.includes(
                              field.name)}
                            onChange={(e) => toggle('totalFields',
                              field.name, e.target.checked)} />
                        ))}
                    </div>
                  </fieldset>
                </>
              )}
            </>
          )}

          <div style={toolbarStyle}>
            <Btn variant="primary" loading={busy}
              disabled={!draft.templateKey || !draft.typeKey}
              onClick={() => void publish()}>{s('publish')}</Btn>
            <Btn variant="secondary" loading={busy}
              disabled={!draft.templateKey}
              onClick={() => void validate()}>{s('validate')}</Btn>
            <Btn variant="secondary" loading={busy}
              disabled={!draft.templateKey}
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
