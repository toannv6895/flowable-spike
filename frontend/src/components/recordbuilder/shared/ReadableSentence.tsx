import { useLocale } from '../../../i18n';
import type { RecordFieldDef } from '../../../api/recordBuilder';
import {
  predicateToConditions, type Condition,
} from '../builderLogic';
import { builderLabel, localizedLabel } from '../labels';

/**
 * Câu đọc được cho điều kiện/predicate/biểu thức sinh từ form
 * (hợp đồng GĐ6 §4): người thiết kế kiểm chứng bằng lời, không
 * sửa tay biểu thức phía sau.
 */
export function conditionSentence(
  condition: Condition,
  fields: Pick<RecordFieldDef, 'name' | 'labels'>[],
  locale: 'vi' | 'en',
): string {
  const field = fields.find((f) => f.name === condition.field);
  const fieldName = field
    ? localizedLabel(field.labels, locale, field.name)
    : condition.field;
  const operator = builderLabel(locale, condition.operator);
  if (condition.operator === 'isNull' || condition.operator === 'isNotNull') {
    return `${fieldName} ${operator}`;
  }
  const value = condition.valueSource === 'subjectAttr'
    ? `${builderLabel(locale, 'subjectAttr')}: ${condition.value}`
    : condition.value;
  return `${fieldName} ${operator} ${value}`;
}

export interface ReadableSentenceProps {
  condition?: Condition | null;
  predicateJson?: string | null;
  fields: Pick<RecordFieldDef, 'name' | 'labels'>[];
}

export function ReadableSentence({
  condition, predicateJson, fields,
}: ReadableSentenceProps) {
  const locale = useLocale();
  if (condition?.field) {
    return (
      <p className="rb-sentence">
        {conditionSentence(condition, fields, locale)}
      </p>
    );
  }
  if (predicateJson) {
    const { rows, joiner } = predicateToConditions(predicateJson);
    if (rows.length === 0) {
      return <p className="rb-sentence">{builderLabel(locale, 'allRows')}</p>;
    }
    const joinerLabel = builderLabel(locale, joiner);
    return (
      <p className="rb-sentence">
        {rows.map((row, index) => (
          <span key={index}>
            {index > 0 ? ` ${joinerLabel} ` : ''}
            {row.negate ? `${builderLabel(locale, 'not')} (` : ''}
            {conditionSentence(row.condition, fields, locale)}
            {row.negate ? ')' : ''}
          </span>
        ))}
      </p>
    );
  }
  return null;
}
