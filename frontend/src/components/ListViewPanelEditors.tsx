import { DeleteOutlined, PlusOutlined } from '@ant-design/icons';
import { useEffect, useState } from 'react';
import { t as tr } from '../i18n';
import {
  Btn, CheckboxField, IconBtn as DsIconBtn, SelectField,
  TextAreaField, TextField,
} from '../ui';
import {
  canonicalBadgeColor, canonicalPollingSeconds, canonicalQuery,
  canonicalSorts, clampColumnWidth, coerceQueryFilterValue,
  formatBadgeColors, formatPageSizeOptions, formatQueryFilterValue,
  formatStaticItems, formatValueLabels, MAX_QUERY_FILTERS, MAX_SORTS,
  parseBadgeColorsInput, parsePageSizeOptionsInput, parsePollingInput,
  parseStaticItemsInput, parseValueLabelsInput, patchRuleBadgeColor,
  POLLING_MAX_SECONDS, POLLING_MIN_SECONDS, QUERY_OPERATORS,
} from '../formspike/listViewPanel';
import type {
  ConditionalRule, FormComponent, FormQuery, PageColumn, PageSort,
} from '../formspike/schema';

// Panel ListView/DataGrid (T3, wiring T3b sau khi merge robert2
// vòng2): FormBuilder gắn 5 editor này vào PageDatasourceEditor /
// DatatableOptionsEditor / ColumnsEditor. Mọi editor chỉ patch
// schema canonical qua listViewPanel, nhãn key i18n riêng listView*.

type Patch = (patch: Partial<FormComponent>) => void;

/** Datasource static: sửa items dạng JSON mảng object. JSON sai thì
 *  giữ text + báo lỗi, không patch đè items cũ. */
export function StaticItemsEditor({ items, resetKey, onChange }: {
  items: Record<string, unknown>[] | undefined;
  resetKey: string;
  onChange: (items: Record<string, unknown>[]) => void;
}) {
  const [text, setText] = useState(() => formatStaticItems(items));
  const [error, setError] = useState<string | null>(null);
  useEffect(() => {
    setText(formatStaticItems(items));
    setError(null);
    // Chỉ reset khi đổi component, không reset theo từng keystroke.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [resetKey]);
  return (
    <div className="field">
      <label>{tr('formBuilder.listViewStaticItems')}</label>
      <TextAreaField aria-label={tr('formBuilder.listViewStaticItems')}
        rows={5} value={text}
        placeholder={'[{"name":"A","status":"open"}]'}
        onChange={(event) => {
          setText(event.target.value);
          const parsed = parseStaticItemsInput(event.target.value);
          if (parsed.ok) {
            setError(null);
            onChange(parsed.items);
          } else {
            setError(parsed.error);
          }
        }} />
      {error
        ? <p className="muted" role="alert">{tr(
            error === 'json'
              ? 'formBuilder.listViewStaticInvalidJson'
              : error === 'notArray'
                ? 'formBuilder.listViewStaticNotArray'
                : 'formBuilder.listViewStaticNotObjectRows')}</p>
        : <p className="muted">{tr(
            'formBuilder.listViewStaticItemCount',
            [(items ?? []).length])}</p>}
    </div>
  );
}

/** Datasource query: source + definitionKey + filters (field/operator/
 *  value), operator whitelist của FormQueryTableService. */
export function QueryDatasourceEditor({ query, onChange }: {
  query: FormQuery | undefined;
  onChange: (query: FormQuery) => void;
}) {
  const current: FormQuery = query
    ?? { source: 'dataObject', definitionKey: '', filters: [] };
  const patch = (next: FormQuery) => onChange(canonicalQuery(next));
  const setFilters = (filters: FormQuery['filters']) =>
    patch({ ...current, filters });
  return (
    <div>
      <div className="grid-2">
        <div className="field">
          <label>{tr('formBuilder.listViewQuerySource')}</label>
          <SelectField aria-label={tr('formBuilder.listViewQuerySource')}
            value={current.source}
            onChange={(event) => patch({
              ...current,
              source: event.target.value as FormQuery['source'],
            })}>
            <option value="dataObject">
              {tr('formBuilder.listViewQueryDataObject')}
            </option>
            <option value="processVariables">
              {tr('formBuilder.listViewQueryProcessVariables')}
            </option>
          </SelectField>
        </div>
        <div className="field">
          <label>{tr('formBuilder.listViewQueryDefinitionKey')}</label>
          <TextField
            aria-label={tr('formBuilder.listViewQueryDefinitionKey')}
            value={current.definitionKey ?? ''}
            onChange={(event) => patch({
              ...current, definitionKey: event.target.value,
            })} />
        </div>
      </div>
      <div className="field">
        <label>{tr('formBuilder.listViewQueryFilters')}</label>
        {current.filters.map((filter, index) => (
          <div key={index} className="builder-option"
            style={{ marginTop: 6 }}>
            <TextField
              aria-label={tr('formBuilder.listViewQueryFilterField')}
              placeholder="field" value={filter.field}
              onChange={(event) => setFilters(current.filters.map(
                (f, i) => i === index
                  ? { ...f, field: event.target.value } : f))} />
            <SelectField
              aria-label={tr('formBuilder.listViewQueryFilterOperator')}
              value={filter.operator}
              onChange={(event) => setFilters(current.filters.map(
                (f, i) => i === index
                  ? { ...f, operator: event.target.value,
                      value: coerceQueryFilterValue(
                        formatQueryFilterValue(f.value),
                        event.target.value) }
                  : f))}>
              {QUERY_OPERATORS.map((op) => (
                <option key={op} value={op}>{op}</option>
              ))}
            </SelectField>
            <TextField
              aria-label={tr('formBuilder.listViewQueryFilterValue')}
              placeholder="value"
              value={formatQueryFilterValue(filter.value)}
              onChange={(event) => setFilters(current.filters.map(
                (f, i) => i === index
                  ? { ...f, value: coerceQueryFilterValue(
                      event.target.value, f.operator) }
                  : f))} />
            <DsIconBtn
              label={tr('formBuilder.listViewQueryDeleteFilter')} danger
              onClick={() => setFilters(
                current.filters.filter((_, i) => i !== index))}
              icon={<DeleteOutlined />} dataIcon="trash" />
          </div>
        ))}
        {current.filters.length < MAX_QUERY_FILTERS && (
          <DsIconBtn label={tr('formBuilder.listViewQueryAddFilter')}
            onClick={() => setFilters([...current.filters,
              { field: '', operator: 'eq', value: '' }])}
            icon={<PlusOutlined />} dataIcon="plus" />
        )}
      </div>
    </div>
  );
}

/** 4 field cột panel cũ thiếu (13/17 -> 17/17): minWidth, maxWidth,
 *  valueLabels, editable. Dùng trong ColumnsEditor cho từng cột. */
export function ColumnExtraFieldsEditor({ column, onChange }: {
  column: PageColumn;
  onChange: (column: PageColumn) => void;
}) {
  const [labelsText, setLabelsText] = useState(
    () => formatValueLabels(column.valueLabels));
  useEffect(() => {
    setLabelsText(formatValueLabels(column.valueLabels));
    // Reset khi đổi cột, không theo từng keystroke.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [column.name]);
  const num = (
    label: string, value: number | undefined,
    apply: (next: number | undefined) => void,
  ) => (
    <TextField aria-label={label} type="number" min={24} max={2000}
      placeholder={label} value={value ?? ''}
      onChange={(event) => apply(event.target.value
        ? clampColumnWidth(Number(event.target.value)) : undefined)} />
  );
  return (
    <>
      {num(tr('formBuilder.listViewColumnMinWidth'), column.minWidth,
        (minWidth) => onChange({ ...column, minWidth }))}
      {num(tr('formBuilder.listViewColumnMaxWidth'), column.maxWidth,
        (maxWidth) => onChange({ ...column, maxWidth }))}
      <TextField aria-label={tr('formBuilder.listViewColumnValueLabels')}
        placeholder="open=Mở|Open,closed=Đóng|Closed"
        value={labelsText}
        onChange={(event) => {
          setLabelsText(event.target.value);
          onChange({
            ...column,
            valueLabels: parseValueLabelsInput(event.target.value),
          });
        }} />
      <CheckboxField className="builder-check"
        label={tr('formBuilder.listViewColumnReadOnly')}
        checked={column.editable === false}
        onChange={(event) => onChange({
          ...column,
          // Mặc định sửa được: chỉ ghi false tường minh (cột chỉ đọc),
          // bỏ tick thì xoá key về mặc định.
          editable: event.target.checked ? false : undefined,
        })} />
    </>
  );
}

/** badgeColor cho conditional rule (panel cũ chỉ color/background). */
export function RuleBadgeColorField({ rule, onChange }: {
  rule: ConditionalRule;
  onChange: (rule: ConditionalRule) => void;
}) {
  return (
    <TextField aria-label={tr('formBuilder.listViewRuleBadgeColor')}
      placeholder="green" value={rule.badgeColor ?? ''}
      onChange={(event) => onChange(
        patchRuleBadgeColor(rule, event.target.value))} />
  );
}

export { canonicalBadgeColor, formatBadgeColors, parseBadgeColorsInput };

/** Phần datatable panel cũ vắng: filterField, sorts, pageSizeOptions
 *  và pollingSeconds thống nhất sàn 5/trần 3600 (nhập 1-4 -> 5). */
export function DatatableExtrasEditor({ component, onPatch }: {
  component: FormComponent;
  onPatch: Patch;
}) {
  const [sorts, setSortRows] = useState<PageSort[]>(
    () => component.sorts ?? []);
  useEffect(() => {
    setSortRows(component.sorts ?? []);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [component.id]);
  const setSorts = (next: PageSort[]) => {
    setSortRows(next.slice(0, MAX_SORTS));
    onPatch({ sorts: canonicalSorts(next) });
  };
  const [optionsText, setOptionsText] = useState(
    () => formatPageSizeOptions(component.pageSizeOptions));
  useEffect(() => {
    setOptionsText(formatPageSizeOptions(component.pageSizeOptions));
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [component.id]);
  const [pollingText, setPollingText] = useState(
    () => String(component.pollingSeconds ?? ''));
  useEffect(() => {
    setPollingText(String(
      canonicalPollingSeconds(component.pollingSeconds) ?? ''));
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [component.id]);
  return (
    <div>
      <div className="grid-2">
        <div className="field">
          <label>{tr('formBuilder.listViewFilterField')}</label>
          <TextField aria-label={tr('formBuilder.listViewFilterField')}
            placeholder="keyword" value={component.filterField ?? ''}
            onChange={(event) => onPatch({
              filterField: event.target.value.trim() || undefined,
            })} />
        </div>
        <div className="field">
          <label>{tr('formBuilder.listViewPageSizeOptions')}</label>
          <TextField
            aria-label={tr('formBuilder.listViewPageSizeOptions')}
            placeholder="5, 10, 20, 50" value={optionsText}
            onChange={(event) => {
              setOptionsText(event.target.value);
              onPatch({
                pageSizeOptions: parsePageSizeOptionsInput(
                  event.target.value),
              });
            }} />
        </div>
        <div className="field">
          <label>{tr('formBuilder.listViewPollingSeconds')}</label>
          <TextField
            aria-label={tr('formBuilder.listViewPollingSeconds')}
            type="number" min={0} max={POLLING_MAX_SECONDS}
            step={POLLING_MIN_SECONDS} value={pollingText}
            onChange={(event) => {
              setPollingText(event.target.value);
              onPatch({
                pollingSeconds: parsePollingInput(event.target.value),
              });
            }}
            onBlur={() => setPollingText(String(
              canonicalPollingSeconds(component.pollingSeconds) ?? ''))} />
        </div>
      </div>
      <div className="field">
        <label>{tr('formBuilder.listViewSorts')}</label>
        {sorts.map((sort, index) => (
          <div key={index} className="builder-option"
            style={{ marginTop: 6 }}>
            <TextField aria-label={tr('formBuilder.listViewSortField')}
              placeholder="field" value={sort.field}
              onChange={(event) => setSorts(sorts.map((s, i) =>
                i === index ? { ...s, field: event.target.value } : s))} />
            <SelectField
              aria-label={tr('formBuilder.listViewSortDirection')}
              value={sort.direction}
              onChange={(event) => setSorts(sorts.map((s, i) =>
                i === index
                  ? { ...s, direction: event.target.value as 'asc' | 'desc' }
                  : s))}>
              <option value="asc">asc</option>
              <option value="desc">desc</option>
            </SelectField>
            <DsIconBtn label={tr('formBuilder.listViewDeleteSort')} danger
              onClick={() => setSorts(
                sorts.filter((_, i) => i !== index))}
              icon={<DeleteOutlined />} dataIcon="trash" />
          </div>
        ))}
        {sorts.length < MAX_SORTS && (
          <Btn variant="secondary" size="sm" className="builder-mini"
            onClick={() => setSorts([...sorts,
              { field: '', direction: 'asc' }])}>
            {tr('formBuilder.listViewAddSort')}
          </Btn>
        )}
      </div>
    </div>
  );
}
