import { useCallback, useEffect, useState } from 'react';
import { useLocale } from '../../../i18n';
import {
  localizedLabel,
  recordReportsApi,
  type RecordFieldDef,
  type RecordTypeDef,
  type RecordView,
} from '../../../api/recordReports';
import type { Identity } from '../../../api/types';
import {
  Btn, CheckboxField, SelectField, TextAreaField, TextField,
} from '../../../ui';
import { useRecordReportStrings } from '../strings';
import { Notice, PanelTitle, cardStyle, panelStyle, toolbarStyle }
  from '../shared';
import { formFields, recordLabel } from '../reportLogic';

function inputType(field: RecordFieldDef): string {
  const ref = (field.typeRef ?? '').toLowerCase();
  if (ref === 'date') return 'date';
  if (['datetime', 'timestamp', 'instant', 'date-time'].includes(ref)) {
    return 'datetime-local';
  }
  if (['decimal', 'integer', 'long', 'double', 'float', 'number',
    'money', 'quantity'].includes(ref)) {
    return 'number';
  }
  return 'text';
}

function initialValue(field: RecordFieldDef,
  record: RecordView | null): string {
  const value = record?.data[field.name];
  if (value == null) return '';
  if (typeof value === 'boolean') return value ? 'true' : 'false';
  return String(value);
}

/**
 * Form tạo/sửa sinh từ schema loại: trường hệ thống duy trì và
 * trường ẩn theo hàng không hiện; tham chiếu chọn từ danh sách
 * đích đọc được (không gõ mã); số gửi dạng chuỗi thập phân.
 */
export function RecordFormPanel({ identity, definition, record,
  onSaved, onCancel, configuredFields }: {
  identity: Identity;
  definition: RecordTypeDef;
  record: RecordView | null;
  onSaved: (saved: RecordView) => void;
  onCancel: () => void;
  /** Trường khai ở element chi tiết: thứ tự + readOnly từng trường. */
  configuredFields?: { name: string; readOnly?: boolean }[];
}) {
  const s = useRecordReportStrings();
  const locale = useLocale();
  const allFields = formFields(definition, record);
  const fields = configuredFields?.length
    ? configuredFields.flatMap((configured) => {
      const field = allFields.find((item) => item.name === configured.name);
      return field ? [field] : [];
    })
    : allFields;
  const readOnlyOf = (name: string) => Boolean(
    configuredFields?.find((item) => item.name === name)?.readOnly);
  const [values, setValues] = useState<Record<string, string>>(() =>
    Object.fromEntries(fields.map(
      (field) => [field.name, initialValue(field, record)])));
  const [businessKey, setBusinessKey] = useState(
    record?.businessKey ?? '');
  const [referenceOptions, setReferenceOptions] = useState<
    Record<string, { value: string; label: string }[]>>({});
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const loadReferences = useCallback(async () => {
    const entries: Record<string,
      { value: string; label: string }[]> = {};
    await Promise.all(fields
      .filter((field) => field.kind === 'REFERENCE'
        && field.reference?.targetTypeKey)
      .map(async (field) => {
        try {
          const page = await recordReportsApi.query(identity,
            field.reference!.targetTypeKey, { limit: 100, offset: 0 });
          entries[field.name] = page.items.map((item) => ({
            value: item.id, label: recordLabel(item),
          }));
        } catch {
          entries[field.name] = [];
        }
      }));
    setReferenceOptions(entries);
    // fields ổn định theo definition/record của lần mount form.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [identity, definition.typeKey, record?.id]);

  useEffect(() => { void loadReferences(); }, [loadReferences]);

  const submit = async () => {
    const from = values.fromDate ?? '';
    const to = values.toDate ?? '';
    if (from && to && from > to) {
      setError(s('dateRangeInvalid'));
      return;
    }
    if ((values.days ?? '') !== ''
      && !(Number(values.days) > 0)) {
      setError(s('positiveNumber'));
      return;
    }
    setBusy(true);
    setError(null);
    try {
      const data: Record<string, unknown> = {};
      for (const field of fields) {
        if (readOnlyOf(field.name)) continue;
        const raw = values[field.name] ?? '';
        if (raw === '') continue;
        const ref = (field.typeRef ?? '').toLowerCase();
        data[field.name] = ref === 'boolean' || ref === 'bool'
          ? raw === 'true'
          : raw;
      }
      const saved = record
        ? await recordReportsApi.update(identity, definition.typeKey,
          record.id, record.rowVersion, data)
        : await recordReportsApi.create(identity, definition.typeKey,
          data, businessKey.trim() || undefined);
      onSaved(saved);
    } catch (e) {
      setError(e instanceof Error ? e.message : s('loadFailed'));
    } finally {
      setBusy(false);
    }
  };

  return (
    <div style={panelStyle}>
      <PanelTitle>
        {record ? s('edit') : s('newRecord')}
        {' · '}
        {localizedLabel(definition.labels, locale, definition.typeKey)}
      </PanelTitle>
      {error && <Notice kind="error">{error}</Notice>}
      <form style={{ ...cardStyle, display: 'flex',
        flexDirection: 'column', gap: 12 }}
        onSubmit={(e) => { e.preventDefault(); void submit(); }}>
        {!record && (
          <TextField label={s('businessKey')} value={businessKey}
            onChange={(e) => setBusinessKey(e.target.value)} />
        )}
        <div style={{ display: 'grid', gap: 12,
          gridTemplateColumns: 'repeat(auto-fit, minmax(220px, 1fr))' }}>
          {fields.map((field) => {
            const label = localizedLabel(field.labels, locale,
              field.name)
              + (readOnlyOf(field.name) ? ` (${s('readOnly')})` : '');
            const value = values[field.name] ?? '';
            const set = (next: string) => setValues(
              (current) => ({ ...current, [field.name]: next }));
            if (field.kind === 'REFERENCE') {
              return (
                <SelectField key={field.name} label={label}
                  disabled={readOnlyOf(field.name)}
                  value={value} placeholder={s('choose')}
                  required={field.required}
                  options={referenceOptions[field.name] ?? []}
                  onChange={(e) => set(e.target.value)} />
              );
            }
            const ref = (field.typeRef ?? '').toLowerCase();
            if (ref === 'boolean' || ref === 'bool') {
              return (
                <CheckboxField key={field.name} label={label}
                  disabled={readOnlyOf(field.name)}
                  checked={value === 'true'}
                  onChange={(e) => set(
                    e.target.checked ? 'true' : 'false')} />
              );
            }
            if (ref === 'text' || ['reason','note','description'].includes(field.name)) {
              return (
                <TextAreaField key={field.name} label={label}
                  disabled={readOnlyOf(field.name)}
                  value={value} required={field.required}
                  onChange={(e) => set(e.target.value)} />
              );
            }
            return (
              <TextField key={field.name} label={label} value={value}
                disabled={readOnlyOf(field.name)}
                type={inputType(field) as 'text'}
                inputMode={inputType(field) === 'number'
                  ? 'decimal' : undefined}
                required={field.required}
                onChange={(e) => set(e.target.value)} />
            );
          })}
        </div>
        <span style={{ fontSize: 12,
          color: 'var(--ds-text-muted, #52616c)' }}>{s('formHint')}</span>
        <div style={toolbarStyle}>
          <Btn variant="primary" type="submit" loading={busy}>
            {s('save')}
          </Btn>
          <Btn variant="ghost" onClick={onCancel}>{s('back')}</Btn>
        </div>
      </form>
    </div>
  );
}
