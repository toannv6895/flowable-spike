import { useLocale } from '../../../i18n';
import { SelectField, TextField } from '../../../ui';
import type { RecordFieldDef } from '../../../api/recordBuilder';
import {
  SUBJECT_ATTRS, type Condition, type ConditionOperator,
} from '../builderLogic';
import { builderLabel, localizedLabel } from '../labels';
import { ReadableSentence } from './ReadableSentence';

/**
 * Component chọn trường + toán tử + giá trị dùng chung (hợp đồng
 * GĐ6 §4/§5.3). Props đóng băng cho đội B/C:
 * FieldOperatorValuePicker({fields, value, onChange, allowSubjectAttr}).
 * Không ô gõ biểu thức; giá trị là hằng hoặc thuộc tính chủ thể
 * trong allowlist GĐ5.
 */
export interface FieldOperatorValuePickerProps {
  fields: Pick<RecordFieldDef, 'name' | 'labels' | 'typeRef' | 'sensitive'>[];
  value: Condition;
  onChange: (value: Condition) => void;
  allowSubjectAttr?: boolean;
}

const OPERATORS: ConditionOperator[] = [
  'eq', 'ne', 'lt', 'le', 'gt', 'ge', 'in', 'isNull', 'isNotNull',
];

export function FieldOperatorValuePicker({
  fields, value, onChange, allowSubjectAttr = false,
}: FieldOperatorValuePickerProps) {
  const locale = useLocale();
  const t = (key: Parameters<typeof builderLabel>[1]) =>
    builderLabel(locale, key);
  const needsValue = value.operator !== 'isNull'
    && value.operator !== 'isNotNull';
  return (
    <div className="rb-card">
      <div className="rb-grid">
        <SelectField
          label={t('field')}
          value={value.field}
          placeholder={t('field')}
          options={fields.map((field) => ({
            value: field.name,
            label: localizedLabel(field.labels, locale, field.name),
          }))}
          onChange={(event) => onChange({ ...value, field: event.target.value })}
        />
        <SelectField
          label={t('operator')}
          value={value.operator}
          options={OPERATORS.map((operator) => ({
            value: operator, label: t(operator),
          }))}
          onChange={(event) => onChange({
            ...value,
            operator: event.target.value as ConditionOperator,
          })}
        />
        {needsValue && allowSubjectAttr && (
          <SelectField
            label={t('value')}
            value={value.valueSource}
            options={[
              { value: 'constant', label: t('constant') },
              { value: 'subjectAttr', label: t('subjectAttr') },
            ]}
            onChange={(event) => onChange({
              ...value,
              valueSource: event.target.value as Condition['valueSource'],
              value: '',
            })}
          />
        )}
        {needsValue && value.valueSource === 'subjectAttr' ? (
          <SelectField
            label={t('subjectAttr')}
            value={value.value}
            placeholder={t('subjectAttr')}
            options={SUBJECT_ATTRS.map((attr) => ({
              value: attr, label: attr,
            }))}
            onChange={(event) => onChange({ ...value, value: event.target.value })}
          />
        ) : needsValue ? (
          <TextField
            label={t('value')}
            value={value.value}
            onChange={(event) => onChange({ ...value, value: event.target.value })}
          />
        ) : null}
      </div>
      <ReadableSentence condition={value} fields={fields} />
    </div>
  );
}
