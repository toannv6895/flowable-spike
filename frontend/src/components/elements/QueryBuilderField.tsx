import { useMemo } from 'react';
import { Alert, Typography } from 'antd';
import { QueryBuilder } from 'react-querybuilder';
import type { Field, RuleGroupType } from 'react-querybuilder';
import { antdControlElements } from '@react-querybuilder/antd';
import 'react-querybuilder/dist/query-builder.css';
import { t as tr } from '../../i18n';
import {
  FormComponent, Locale, QueryGroup, QueryOperator, resolveLabel,
} from '../../formspike/schema';
import {
  emptyQuery, operatorLabel, operatorsForField, resolveQueryConfig,
  summarizeQuery, validateQuery,
} from '../../formspike/p0eElements';

// Adapter React Query Builder (MIT + gói antd MIT) lazy-load. AST phát ra
// là schema canonical của mình (bỏ id nội bộ của thư viện); server kiểm
// lại allowlist trường/operator/độ sâu trước khi lưu, không nhận SQL thô.

function canonicalize(node: unknown): QueryGroup {
  const group = (node ?? {}) as Record<string, unknown>;
  const rules = Array.isArray(group.rules) ? group.rules : [];
  return {
    combinator: group.combinator === 'or' ? 'or' : 'and',
    ...(group.not ? { not: true } : {}),
    rules: rules.map((child) => {
      const item = (child ?? {}) as Record<string, unknown>;
      if (Array.isArray(item.rules)) return canonicalize(item);
      return {
        field: String(item.field ?? ''),
        operator: item.operator as QueryOperator,
        ...(item.value !== undefined ? { value: item.value } : {}),
      } as QueryGroup['rules'][number];
    }),
  };
}

export default function QueryBuilderField(props: {
  component: FormComponent;
  value?: unknown;
  onChange?: (value: QueryGroup) => void;
  disabled?: boolean;
  locale: Locale;
  id?: string;
}) {
  const cfg = resolveQueryConfig(props.component);
  const fields: Field[] = useMemo(() => cfg.fields.map((field) => ({
    name: field.name,
    label: resolveLabel(field.label, props.locale) || field.name,
    inputType: field.type === 'number' ? 'number'
      : field.type === 'date' ? 'date' : 'text',
    ...(field.type === 'select' || field.type === 'boolean'
      ? {
          valueEditorType: 'select' as const,
          values: field.type === 'boolean'
            ? [{ name: 'true', label: props.locale === 'vi' ? 'Đúng' : 'True' },
               { name: 'false', label: props.locale === 'vi' ? 'Sai' : 'False' }]
            : (field.options ?? []).map((option) => ({
                name: String(option.value),
                label: resolveLabel(option.label, props.locale)
                  || String(option.value),
              })),
        }
      : {}),
    operators: operatorsForField(field).map((op) => ({
      name: op, label: operatorLabel(op, props.locale),
    })),
  })), [cfg.fields, props.locale]);

  const query = (props.value && typeof props.value === 'object'
    && Array.isArray((props.value as QueryGroup).rules)
    ? props.value as QueryGroup : emptyQuery());
  const problems = validateQuery(props.component, query)
    .filter((p) => p !== 'empty');
  const summary = summarizeQuery(props.component, query, props.locale);

  return (
    <div className="p0e-query" id={props.id} data-testid="antd-query-builder">
      <QueryBuilder
        fields={fields}
        query={query as RuleGroupType}
        onQueryChange={(next) => props.onChange?.(canonicalize(next))}
        controlElements={cfg.allowGroups ? antdControlElements : {
          ...antdControlElements,
          addGroupAction: () => null,
        }}
        combinators={[
          { name: 'and', label: tr('element.queryAnd') },
          { name: 'or', label: tr('element.queryOr') },
        ]}
        showNotToggle
        listsAsArrays
        disabled={props.disabled}
        translations={{
          addRule: { label: tr('element.queryAddRule') },
          addGroup: { label: tr('element.queryAddGroup') },
          removeRule: { label: '×', title: tr('element.queryRemoveRule') },
          removeGroup: { label: '×', title: tr('element.queryRemoveGroup') },
          cloneRule: { label: tr('element.queryCloneRule') },
          cloneRuleGroup: { label: tr('element.queryCloneGroup') },
          lockRule: { label: tr('element.queryLockRule') },
          lockGroup: { label: tr('element.queryLockGroup') },
          muteRule: { label: tr('element.queryMuteRule') },
          muteGroup: { label: tr('element.queryMuteGroup') },
          ungroupRuleGroup: { label: tr('element.queryUngroup') },
          notToggle: { label: tr('element.queryNot') },
        }}
      />
      {problems.length > 0 ? (
        <Alert type="warning" showIcon className="p0e-query-alert"
          message={tr('element.queryInvalid', [
            resolveLabel(props.component.label, props.locale)])} />
      ) : summary ? (
        <Typography.Text type="secondary" className="p0e-query-summary">
          {tr('element.querySummary')}: {summary}
        </Typography.Text>
      ) : null}
    </div>
  );
}
