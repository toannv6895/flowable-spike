import { DatePicker, Input, InputNumber, Select, TreeSelect } from 'antd';
import dayjs from 'dayjs';
import { FormComponent, Locale, resolveLabel } from '../../formspike/schema';
import {
  applyMask, buildTreeFromRows, currencyDecimals, extractMaskRaw,
  isValidMask, maskPlaceholder, maskedDisplayValue, maskedStoredValue,
  normalizeDateRange, normalizeDecimal, normalizeTags, staticTreeNodes,
} from '../../formspike/p0Elements';
import { t as tr } from '../../i18n';
import type { Identity } from '../../api/types';
import DataGraphTreeField from './DataGraphTreeField';

// Adapter antd cho element P0 lát A — lazy-load từ AntdFormView
// (React.lazy) để TreeSelect/RangePicker không vào bundle chính khi
// form không dùng element này. Schema riêng là nguồn sự thật; file
// này chỉ chuyển schema + giá trị <-> control antd (MIT, đã pin).

export interface P0DatasourceOption {
  label: string;
  value: string;
  raw?: Record<string, unknown>;
}

export interface P0ElementFieldProps {
  component: FormComponent;
  locale: Locale;
  disabled?: boolean;
  placeholder?: string;
  value?: unknown;
  onChange?: (value: unknown) => void;
  /** Option datasource đã nạp/tìm phía server (lookup/tagbox/tree). */
  options: P0DatasourceOption[];
  loaded: boolean;
  onSearch: (query: string) => void;
  /** Giá trị biến anh em (mã tiền / hai đầu khoảng ngày). */
  siblingValues: Record<string, unknown>;
  /** Identity cho element bind API thật (treeSelect dataGraph). */
  identity?: Identity;
  onSiblingChange: (values: Record<string, unknown>) => void;
}

export default function P0ElementField(props: P0ElementFieldProps) {
  const { component: c, locale } = props;
  const common = {
    disabled: props.disabled,
    placeholder: props.placeholder,
    tabIndex: c.tabIndex,
    style: { width: '100%' } as React.CSSProperties,
    'aria-label': resolveLabel(c.label, locale),
  };
  switch (c.type) {
    case 'lookup': {
      const minChars = c.lookup?.minChars ?? 0;
      return (
        <Select
          {...common}
          showSearch
          allowClear={c.lookup?.allowClear !== false}
          filterOption={false}
          loading={!props.loaded}
          options={props.options}
          value={(props.value as string | undefined) || undefined}
          onSearch={(query) => {
            if (query.trim().length >= minChars) props.onSearch(query);
          }}
          onChange={(value) => props.onChange?.(value ?? undefined)}
          data-testid="p0-lookup"
        />
      );
    }
    case 'tagbox': {
      const allowCustom = c.tagbox?.allowCustom === true;
      return (
        <Select
          {...common}
          mode={allowCustom ? 'tags' : 'multiple'}
          showSearch
          allowClear
          filterOption={false}
          loading={!props.loaded}
          options={props.options}
          maxCount={c.tagbox?.maxTags}
          value={normalizeTags(props.value, c.tagbox)}
          onSearch={props.onSearch}
          onChange={(value) => props.onChange?.(
            normalizeTags(value, c.tagbox))}
          tokenSeparators={[',', ';']}
          data-testid="p0-tagbox"
        />
      );
    }
    case 'treeSelect': {
      const config = c.treeSelect;
      if (config?.dataGraph?.graphKey
        && config.dataGraph.rootNodeKey) {
        return (
          <DataGraphTreeField
            identity={props.identity}
            config={config.dataGraph}
            multiple={config.multiple === true
              || config.checkable === true}
            checkable={config.checkable === true}
            onlyLeaf={config.onlyLeaf}
            disabled={props.disabled}
            placeholder={props.placeholder}
            ariaLabel={common['aria-label']}
            value={props.value}
            onChange={props.onChange}
          />
        );
      }
      const treeData = config?.treeOptions?.length
        ? staticTreeNodes(config.treeOptions, locale)
        : buildTreeFromRows(props.options, config);
      const multiple = config?.multiple === true || config?.checkable === true;
      return (
        <TreeSelect
          {...common}
          treeData={treeData}
          treeCheckable={config?.checkable === true}
          multiple={multiple}
          showSearch
          allowClear
          treeDefaultExpandAll
          treeNodeFilterProp="title"
          loading={!props.loaded && !config?.treeOptions?.length}
          value={multiple
            ? (Array.isArray(props.value) ? props.value as string[] : [])
            : (props.value as string | undefined) || undefined}
          onChange={(value) => props.onChange?.(value ?? undefined)}
          data-testid="p0-tree-select"
        />
      );
    }
    case 'masked': {
      const config = c.masked;
      const mask = config?.mask ?? '';
      return (
        <Input
          {...common}
          placeholder={props.placeholder
            ?? (isValidMask(mask)
              ? maskPlaceholder(mask, config?.placeholderChar) : undefined)}
          value={maskedDisplayValue(props.value, config)}
          onChange={(event) => {
            if (!isValidMask(mask)) {
              props.onChange?.(event.target.value);
              return;
            }
            const raw = extractMaskRaw(event.target.value, mask);
            props.onChange?.(maskedStoredValue(applyMask(raw, mask), config));
          }}
          data-testid="p0-masked"
        />
      );
    }
    case 'currency': {
      const config = c.currency;
      const decimals = currencyDecimals(config);
      const codes = (config?.codes?.length
        ? config.codes : [config?.code ?? 'VND'])
        .map((code) => code.toUpperCase());
      const siblingCode = config?.currencyVariable
        ? String(props.siblingValues[config.currencyVariable] ?? '')
        : '';
      const code = codes.includes(siblingCode.toUpperCase())
        ? siblingCode.toUpperCase() : codes[0];
      const amount = typeof props.value === 'string' && props.value
        ? props.value : undefined;
      return (
        <InputNumber<string>
          {...common}
          stringMode
          controls={false}
          min={config?.min}
          max={config?.max}
          precision={decimals}
          value={amount}
          formatter={(value) => {
            if (value === undefined || value === null || value === '') {
              return '';
            }
            const [intPart, fracPart] = String(value).split('.');
            const grouped = intPart.replace(
              /\B(?=(\d{3})+(?!\d))/g, locale === 'vi' ? '.' : ',');
            return fracPart !== undefined
              ? `${grouped}${locale === 'vi' ? ',' : '.'}${fracPart}`
              : grouped;
          }}
          parser={(display) => {
            const text = (display ?? '').replace(/[^\d.,-]/g, '');
            const normalized = locale === 'vi'
              ? text.replace(/\./g, '').replace(',', '.')
              : text.replace(/,/g, '');
            return normalized as never;
          }}
          onChange={(value) => {
            props.onChange?.(value === null || value === undefined
              || value === ''
              ? undefined
              : normalizeDecimal(String(value), decimals) ?? String(value));
          }}
          addonAfter={codes.length > 1 && config?.currencyVariable ? (
            <Select
              value={code}
              disabled={props.disabled}
              options={codes.map((item) => ({ label: item, value: item }))}
              onChange={(next) => props.onSiblingChange({
                [config.currencyVariable!]: next,
              })}
              aria-label={tr('form.currencyCode')}
              data-testid="p0-currency-code"
            />
          ) : code}
          data-testid="p0-currency"
        />
      );
    }
    case 'dateRange': {
      const config = c.dateRange;
      const showTime = config?.showTime === true;
      const format = showTime ? 'YYYY-MM-DD HH:mm' : 'YYYY-MM-DD';
      const range = normalizeDateRange(props.value);
      const from = range?.from
        || (config?.fromVariable
          ? String(props.siblingValues[config.fromVariable] ?? '') : '');
      const to = range?.to
        || (config?.toVariable
          ? String(props.siblingValues[config.toVariable] ?? '') : '');
      const toDayjs = (text: string) => {
        if (!text) return null;
        const parsed = dayjs(text.replace('T', ' '));
        return parsed.isValid() ? parsed : null;
      };
      return (
        <DatePicker.RangePicker
          disabled={props.disabled}
          tabIndex={c.tabIndex}
          style={{ width: '100%' }}
          aria-label={resolveLabel(c.label, locale)}
          placeholder={props.placeholder
            ? [props.placeholder, props.placeholder] : undefined}
          format={format}
          showTime={showTime ? { format: 'HH:mm' } : false}
          allowEmpty={[false, config?.allowEmptyEnd === true]}
          value={[toDayjs(from), toDayjs(to)] as never}
          onChange={(dates) => {
            const fmt = (date: dayjs.Dayjs | null | undefined) => (date
              ? date.format(showTime ? 'YYYY-MM-DDTHH:mm' : 'YYYY-MM-DD')
              : '');
            const next = { from: fmt(dates?.[0]), to: fmt(dates?.[1]) };
            props.onChange?.(next.from || next.to ? next : undefined);
            const siblings: Record<string, unknown> = {};
            if (config?.fromVariable) siblings[config.fromVariable] = next.from;
            if (config?.toVariable) siblings[config.toVariable] = next.to;
            if (Object.keys(siblings).length > 0) {
              props.onSiblingChange(siblings);
            }
          }}
          data-testid="p0-date-range"
        />
      );
    }
    default:
      return <Input {...common} value={String(props.value ?? '')} />;
  }
}
