import { t as tr } from '../../i18n';
import { useEffect, useMemo, useState } from 'react';
import {
  Alert, Button, Card, Checkbox, DatePicker, Descriptions, Empty, Input,
  InputNumber, Popover, Select, Space, Splitter, Switch, Table, Tag,
  Typography, message,
} from 'antd';
import { CopyOutlined, SettingOutlined } from '@ant-design/icons';
import type { ColumnsType } from 'antd/es/table';
import dayjs from 'dayjs';
import { Identity } from '../../api/types';
import { requestJson } from '../../formspike/api';
import {
  effectiveDatasource, formatDisplayValue, isDatasourceComplete,
  neutralLoadError,
} from '../../formspike/antdAdapter';
import {
  DATA_OBJECT_DATASOURCE_URL, QUERY_TABLE_URL,
  SERVICE_REGISTRY_DATASOURCE_URL, masterDataDatasourceUrl,
} from '../../formspike/constants';
import {
  GridSort, GridViewState, Row, fillFromRow,
  gridQueryBody, gridViewStateKey, nextRowIndex, parseGridViewState,
  propertyFieldGroups, rowKeyOf, rowsToTsv,
  splitterLayout, visiblePropertyFields,
} from '../../formspike/p0Grid';
import {
  FormComponent, FormTab, Locale, PropertyField, resolveLabel,
} from '../../formspike/schema';
import { AntdLocale, formatCell } from '../AntdDisplay';
import { GridAnalysis } from './GridAnalysis';
import type { AnalysisServerContract } from '../../formspike/gridAnalysis';

/** Adapter antd lát B P0 desktop, lazy-load từ AntdFormView:
 *  gridData (truy vấn máy chủ), master-detail splitter,
 *  property grid MVP, splitter hai khung. Schema riêng là nguồn
 *  sự thật; đổi renderer không đổi model. */

export interface ComponentRef {
  definitionKey: string;
  modelType: 'form' | 'page';
  componentId: string;
}

function rowsFromPayload(payload: unknown): { rows: Row[]; total: number } {
  const record = payload && typeof payload === 'object'
    ? payload as Record<string, unknown> : {};
  const items = Array.isArray(payload) ? payload
    : Array.isArray(record.items) ? record.items
      : Array.isArray(record.data) ? record.data : [];
  const rows = items.filter(
    (item): item is Row => Boolean(item) && typeof item === 'object'
      && !Array.isArray(item));
  return {
    rows,
    total: typeof record.total === 'number' ? record.total : rows.length,
  };
}

interface ServerGridState {
  page: number;
  keyword: string;
  sortField?: string;
  sortDirection: 'asc' | 'desc';
  sort?: GridSort[];
  filters?: Record<string, string>;
}

/** GridViewState đã lưu theo tenant+user+definition+component
 *  (GRID-SPIKE 8.1); không có componentRef thì chỉ giữ trong phiên. */
function useGridViewState(
  identity: Identity, component: FormComponent, pageSize: number,
  componentRef?: ComponentRef,
) {
  const storageKey = componentRef
    ? gridViewStateKey(identity.tenant, identity.user,
      componentRef.definitionKey, componentRef.componentId)
    : '';
  const [view, setView] = useState<GridViewState>(() => parseGridViewState(
    storageKey ? localStorage.getItem(storageKey) : null, pageSize));
  const update = (patch: Partial<GridViewState>) => {
    setView((prev) => {
      const next = { ...prev, ...patch };
      if (storageKey) {
        try { localStorage.setItem(storageKey, JSON.stringify(next)); }
        catch { /* storage đầy/chặn: giữ state trong phiên */ }
      }
      return next;
    });
  };
  void component;
  return { view, update };
}

function ColumnChooser(props: {
  component: FormComponent; locale: Locale;
  hidden: string[]; onChange: (hidden: string[]) => void;
}) {
  const columns = (props.component.columns ?? [])
    .filter((column) => !column.hidden);
  if (columns.length < 2) return null;
  return (
    <Popover
      trigger="click" placement="bottomRight"
      content={(
        <Space orientation="vertical">
          {columns.map((column) => (
            <Checkbox
              key={column.name}
              checked={!props.hidden.includes(column.name)}
              onChange={(event) => props.onChange(event.target.checked
                ? props.hidden.filter((name) => name !== column.name)
                : [...props.hidden, column.name])}
            >
              {resolveLabel(column.label, props.locale)}
            </Checkbox>
          ))}
        </Space>
      )}
    >
      <Button size="small" icon={<SettingOutlined />}
        aria-label={tr('form.columns')}>
        {tr('form.columns')}
      </Button>
    </Popover>
  );
}

/** Nạp một trang dữ liệu: query = máy chủ tìm/sắp/phân trang;
 *  datasource tĩnh/động cũ = nạp rồi cắt trang tại client. */
function useGridRows(
  identity: Identity, component: FormComponent, locale: Locale,
  state: ServerGridState, perPage: number, reloadKey: number,
  componentRef?: ComponentRef,
  analysisContract?: AnalysisServerContract,
) {
  const [rows, setRows] = useState<Row[]>([]);
  const [total, setTotal] = useState(0);
  const [error, setError] = useState('');
  const [loading, setLoading] = useState(true);
  const queryKey = JSON.stringify(component.query ?? null);
  const datasourceKey = JSON.stringify(component.datasource ?? null);
  const refKey = JSON.stringify(componentRef ?? null);
  useEffect(() => {
    let alive = true;
    setLoading(true);
    const load = async (): Promise<{ rows: Row[]; total: number }> => {
      if (component.query) {
        const payload = await requestJson<unknown>(
          identity, QUERY_TABLE_URL, {
            method: 'POST',
            body: JSON.stringify({
              ...gridQueryBody(component, {
                page: state.page, perPage, keyword: state.keyword,
                sortField: state.sortField,
                sortDirection: state.sortDirection,
                sort: state.sort, filters: state.filters,
              }, componentRef),
              ...(component.gridData?.serverAnalysis && analysisContract
                ? analysisContract : {}),
            }),
          });
        return rowsFromPayload(payload);
      }
      const ds = effectiveDatasource(component);
      if (!ds || !isDatasourceComplete(ds)) return { rows: [], total: 0 };
      let all: Row[];
      if (ds.type === 'static') {
        all = ds.options.map((option) => ({
          label: resolveLabel(option.label, locale), value: option.value,
        }));
      } else {
        const url = ds.type === 'masterData'
          ? masterDataDatasourceUrl(ds.collectionKey)
          : ds.type === 'serviceRegistry'
            ? SERVICE_REGISTRY_DATASOURCE_URL
            : DATA_OBJECT_DATASOURCE_URL;
        const payload = await requestJson<unknown>(identity, url,
          ds.type === 'masterData'
            ? {} : { method: 'POST', body: JSON.stringify(ds) });
        all = rowsFromPayload(payload).rows;
      }
      const needle = state.keyword.trim().toLowerCase();
      const filtered = needle
        ? all.filter((row) => Object.values(row).some(
          (value) => formatCell(value).toLowerCase().includes(needle)))
        : all;
      const sorted = state.sortField
        ? [...filtered].sort((a, b) => {
          const left = formatCell(a[state.sortField as string]);
          const right = formatCell(b[state.sortField as string]);
          return (state.sortDirection === 'desc' ? -1 : 1)
            * left.localeCompare(right, locale === 'vi' ? 'vi' : 'en');
        }) : filtered;
      const from = (state.page - 1) * perPage;
      return {
        rows: sorted.slice(from, from + perPage), total: sorted.length,
      };
    };
    load()
      .then((result) => {
        if (!alive) return;
        setRows(result.rows); setTotal(result.total); setError('');
      })
      .catch(() => { if (alive) setError(neutralLoadError()); })
      .finally(() => { if (alive) setLoading(false); });
    return () => { alive = false; };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [identity, locale, queryKey, datasourceKey, refKey, state.page,
    state.keyword, state.sortField, state.sortDirection,
    JSON.stringify(state.sort ?? []), JSON.stringify(state.filters ?? {}),
    JSON.stringify(analysisContract ?? {}),
    perPage, reloadKey]);
  return { rows, total, error, loading };
}

function gridColumns(
  component: FormComponent, locale: Locale, hiddenColumns: string[] = [],
): ColumnsType<Row> {
  const columns = component.columns?.length ? component.columns : [
    { name: 'id', label: { vi: 'Mã', en: 'Code' } },
    { name: 'name', label: { vi: 'Tên', en: 'Name' } },
  ];
  return columns
    .filter((column) => !column.hidden
      && !hiddenColumns.includes(column.name))
    .map((column, index) => ({
    title: resolveLabel(column.label, locale),
    dataIndex: column.name,
    key: column.name,
    sorter: column.sortable ? { multiple: index + 1 } : undefined,
    width: column.width,
    align: column.align,
    render: (_value: unknown, row: Row) => {
      const value = column.name.split('.').reduce<unknown>(
        (current, part) => (current && typeof current === 'object'
          ? (current as Row)[part] : undefined), row);
      const label = column.valueLabels?.[String(value)];
      return label ? resolveLabel(label, locale) : formatCell(value);
    },
  }));
}

/** Keyboard row navigation + TSV copy, pattern học từ AG Grid /
 *  react-data-grid / Tabulator; renderer vẫn antd Table (xem báo cáo
 *  spike grid: không thêm engine ngoài ở lát B). */
function sortsFromSorter(sorter: unknown): GridSort[] {
  const list = Array.isArray(sorter) ? sorter : [sorter];
  return list
    .filter((item) => item && typeof item === 'object'
      && (item as { order?: unknown }).order)
    .map((item) => {
      const entry = item as { field?: unknown; order?: string };
      return {
        key: String(entry.field),
        direction: entry.order === 'descend' ? 'desc' as const : 'asc' as const,
      };
    });
}

function useGridKeyboard(rows: Row[], onPick: (row: Row) => void) {
  const [focusIndex, setFocusIndex] = useState(-1);
  const onKeyDown = (event: React.KeyboardEvent) => {
    if (event.key === 'Enter' && focusIndex >= 0 && rows[focusIndex]) {
      event.preventDefault();
      onPick(rows[focusIndex]);
      return;
    }
    const next = nextRowIndex(focusIndex, event.key, rows.length);
    if (next !== focusIndex && next >= 0) {
      event.preventDefault();
      setFocusIndex(next);
      if (rows[next]) onPick(rows[next]);
    }
  };
  return { focusIndex, setFocusIndex, onKeyDown };
}

function CopyRowsButton(props: {
  component: FormComponent; locale: Locale; rows: Row[];
}) {
  const columns = (props.component.columns ?? [])
    .filter((column) => !column.hidden);
  if (columns.length === 0 || props.rows.length === 0) return null;
  return (
    <Button
      size="small" icon={<CopyOutlined />}
      onClick={() => {
        const tsv = rowsToTsv(
          columns.map((column) => resolveLabel(column.label, props.locale)),
          columns.map((column) => column.name), props.rows);
        void navigator.clipboard?.writeText(tsv)
          .then(() => message.success(tr('form.copyRows')))
          .catch(() => undefined);
      }}
    >
      {tr('form.copyRows')}
    </Button>
  );
}

export function GridDataField(props: {
  identity: Identity;
  component: FormComponent;
  locale: Locale;
  disabled?: boolean;
  value?: unknown;
  onChange?: (value: unknown) => void;
  onFill?: (values: Record<string, unknown>) => void;
  reloadKey?: number;
  componentRef?: ComponentRef;
}) {
  const c = props.component;
  const perPage = Math.max(1, Math.min(200, c.pageSize ?? c.maxRows ?? 10));
  const [state, setState] = useState<ServerGridState>({
    page: 1, keyword: '', sortDirection: 'asc',
  });
  const notConfigured = Boolean(c.query)
    && c.query?.source === 'dataObject' && !c.query.definitionKey?.trim();
  const [analysisContract, setAnalysisContract] = useState<
    AnalysisServerContract>({});
  const { rows: pageRows, total, error, loading } = useGridRows(
    props.identity, c, props.locale, state, perPage,
    props.reloadKey ?? 0, props.componentRef,
    c.gridData?.serverAnalysis ? analysisContract : undefined);
  const infinite = Boolean(c.gridData?.infiniteScroll);
  const [accRows, setAccRows] = useState<Row[]>([]);
  useEffect(() => {
    if (!infinite) { setAccRows([]); return; }
    setAccRows((prev) => {
      if (state.page <= 1) return pageRows;
      const seen = new Set(prev.map(
        (row, index) => rowKeyOf(row, c.gridData?.rowKeyField, index)));
      return [...prev, ...pageRows.filter((row, index) => !seen.has(
        rowKeyOf(row, c.gridData?.rowKeyField, index)))];
    });
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [infinite, pageRows, state.page]);
  const rows = infinite ? accRows : pageRows;
  const selectableMode = c.selectable ?? c.gridData?.selectable ?? 'single';
  const multiple = selectableMode === 'multiple';
  const selectable = selectableMode !== 'none';
  const selectedKeys = useMemo(() => {
    if (Array.isArray(props.value)) return props.value.map(String);
    return props.value === undefined || props.value === null
      || props.value === '' ? [] : [String(props.value)];
  }, [props.value]);
  const rowKeyField = c.gridData?.rowKeyField;
  const pickRow = (row: Row) => {
    if (!selectable || props.disabled) return;
    const key = rowKeyOf(row, rowKeyField, rows.indexOf(row));
    if (multiple) {
      if (!selectedKeys.includes(key)) {
        props.onChange?.([...selectedKeys, key]);
      }
    } else {
      props.onChange?.(key);
    }
    const fill = fillFromRow(c, row);
    if (Object.keys(fill).length > 0) props.onFill?.(fill);
  };
  const keyboard = useGridKeyboard(rows, pickRow);
  const { view, update: updateView } = useGridViewState(
    props.identity, c, perPage, props.componentRef);
  return (
    <AntdLocale locale={props.locale}>
      <Card size="small" title={resolveLabel(c.label, props.locale)}
        data-testid="p0-grid-data">
        {notConfigured ? (
          <Alert type="warning" showIcon
            message={tr('form.gridDataNotConfigured')} />
        ) : error ? <Alert type="error" showIcon message={error} /> : (
          <Space orientation="vertical" style={{ width: '100%' }}>
            <Space wrap>
            {c.gridData?.showSearch !== false && (
              <Input.Search
                placeholder={tr('form.search')} allowClear
                style={{ maxWidth: 320 }}
                onSearch={(keyword) => setState(
                  (prev) => ({ ...prev, keyword, page: 1 }))}
                onChange={(event) => {
                  if (!event.target.value) {
                    setState((prev) => ({ ...prev, keyword: '', page: 1 }));
                  }
                }}
              />
            )}
            <CopyRowsButton component={c} locale={props.locale}
              rows={rows.filter((row) => selectedKeys.includes(
                rowKeyOf(row, rowKeyField, rows.indexOf(row)))).length > 0
                ? rows.filter((row) => selectedKeys.includes(
                  rowKeyOf(row, rowKeyField, rows.indexOf(row))))
                : rows} />
            </Space>
            <div tabIndex={0} onKeyDown={keyboard.onKeyDown}
              data-testid="p0-grid-keyboard"
              style={{ outline: 'none' }}>
            <GridAnalysis
              columns={(c.columns?.length ? c.columns : [
                { name: 'id', label: { vi: 'Mã', en: 'Code' } },
                { name: 'name', label: { vi: 'Tên', en: 'Name' } },
              ]).filter((column) => !column.hidden).map((column) => ({
                key: column.name,
                label: resolveLabel(column.label, props.locale),
                width: column.width, align: column.align,
                sortable: column.sortable,
                numeric: column.cellType === 'number'
                  || column.cellType === 'currency' ? true : undefined,
              }))}
              rows={rows} total={total} loading={loading}
              locale={props.locale}
              layout={{
                order: view.columnOrder, hidden: view.hiddenColumns,
                widths: view.columnWidths, pinned: view.pinnedColumns,
              }}
              onLayoutChange={(layout) => updateView({
                columnOrder: layout.order,
                hiddenColumns: layout.hidden,
                columnWidths: layout.widths,
                pinnedColumns: layout.pinned,
              })}
              storageKey={props.componentRef ? gridViewStateKey(
                props.identity.tenant, props.identity.user,
                props.componentRef.definitionKey,
                props.componentRef.componentId) : undefined}
              formatCell={(row, column) => {
                const value = column.key.split('.').reduce<unknown>(
                  (current, part) => (current && typeof current === 'object'
                    ? (current as Row)[part] : undefined), row);
                const label = c.columns?.find(
                  (item) => item.name === column.key)
                  ?.valueLabels?.[String(value)];
                return label ? resolveLabel(label, props.locale)
                  : formatCell(value);
              }}
              rowId={(row, index) => rowKeyOf(row, rowKeyField, index)}
              selectable={selectableMode}
              selectedKeys={selectedKeys}
              disabled={props.disabled}
              onSelectionChange={(keys) => {
                props.onChange?.(multiple ? keys : (keys[0] ?? undefined));
                const last = rows.find((row, index) => keys.includes(
                  rowKeyOf(row, rowKeyField, index)));
                const fill = fillFromRow(c, last ?? null);
                if (Object.keys(fill).length > 0) props.onFill?.(fill);
              }}
              onRowClick={(row) => pickRow(row)}
              pagination={infinite ? undefined : {
                page: state.page, pageSize: perPage,
                onPage: (page) => setState((prev) => ({ ...prev, page })),
              }}
              infinite={infinite ? {
                hasMore: rows.length < total,
                onLoadMore: () => setState((prev) => (
                  { ...prev, page: prev.page + 1 })),
              } : undefined}
              virtual={perPage > 30 || infinite}
              onSortChange={(sort) => {
                updateView({ sort });
                setState((prev) => ({ ...prev, page: 1, sort }));
              }}
              detailFields={(c.detailComponents ?? []).map((item) => ({
                key: item.variable ?? item.id,
                label: resolveLabel(item.label, props.locale),
              }))}
              onDetailSave={(row, edits) => {
                const fill = { ...fillFromRow(c, row), ...edits };
                if (Object.keys(fill).length > 0) props.onFill?.(fill);
              }}
              tree={c.gridData?.treeParentField ? {
                idField: rowKeyField ?? 'id',
                parentField: c.gridData.treeParentField,
                onLoadChildren: async (row) => {
                  if (!c.query) return [];
                  const payload = await requestJson<unknown>(
                    props.identity, QUERY_TABLE_URL, {
                      method: 'POST',
                      body: JSON.stringify({
                        ...gridQueryBody(c, {
                          page: 1, perPage: 200, sortDirection: 'asc',
                        }, props.componentRef),
                        filters: [...(c.query.filters ?? []), {
                          field: c.gridData?.treeParentField,
                          operator: 'eq',
                          value: rowKeyOf(row, rowKeyField),
                        }],
                      }),
                    });
                  return rowsFromPayload(payload).rows;
                },
              } : undefined}
              onAnalysisChange={(contract) => {
                if (JSON.stringify(contract)
                  !== JSON.stringify(analysisContract)) {
                  setAnalysisContract(contract);
                }
              }}
            />
            </div>
            {selectable && selectedKeys.length > 0 && (
              <Typography.Text type="secondary">
                {tr('form.selectedRows', [selectedKeys.length])}
              </Typography.Text>
            )}
          </Space>
        )}
      </Card>
    </AntdLocale>
  );
}

function PropertyControl(props: {
  field: PropertyField;
  locale: Locale;
  disabled?: boolean;
  value: unknown;
  onChange: (value: unknown) => void;
}) {
  const { field } = props;
  const disabled = props.disabled || field.readOnly;
  const placeholder = field.placeholder
    ? resolveLabel(field.placeholder, props.locale) : undefined;
  switch (field.type ?? 'text') {
    case 'number':
      return (
        <InputNumber
          style={{ width: '100%' }} disabled={disabled}
          min={field.min} max={field.max} placeholder={placeholder}
          value={typeof props.value === 'number' ? props.value : undefined}
          onChange={(value) => props.onChange(value ?? undefined)}
        />
      );
    case 'select':
      return (
        <Select
          style={{ width: '100%' }} disabled={disabled} allowClear
          placeholder={placeholder}
          value={props.value === undefined || props.value === null
            ? undefined : String(props.value)}
          options={(field.options ?? []).map((option) => ({
            label: resolveLabel(option.label, props.locale),
            value: option.value,
          }))}
          onChange={(value) => props.onChange(value)}
        />
      );
    case 'switch':
      return (
        <Switch disabled={disabled} checked={props.value === true}
          onChange={(checked) => props.onChange(checked)} />
      );
    case 'date':
      return (
        <DatePicker
          style={{ width: '100%' }} disabled={disabled}
          format="YYYY-MM-DD" placeholder={placeholder}
          value={typeof props.value === 'string' && props.value
            ? dayjs(props.value) : null}
          onChange={(date) => props.onChange(
            date ? date.format('YYYY-MM-DD') : undefined)}
        />
      );
    case 'textarea':
      return (
        <Input.TextArea
          rows={3} disabled={disabled} placeholder={placeholder}
          value={typeof props.value === 'string' ? props.value : ''}
          onChange={(event) => props.onChange(event.target.value)}
        />
      );
    case 'password':
      return (
        <Input.Password
          disabled={disabled} placeholder={placeholder}
          value={typeof props.value === 'string' ? props.value : ''}
          onChange={(event) => props.onChange(event.target.value)}
        />
      );
    default:
      return field.sensitive ? (
        <Input.Password
          disabled={disabled} placeholder={placeholder}
          value={typeof props.value === 'string' ? props.value : ''}
          onChange={(event) => props.onChange(event.target.value)}
        />
      ) : (
        <Input
          disabled={disabled} placeholder={placeholder}
          value={props.value === undefined || props.value === null
            ? '' : String(props.value)}
          onChange={(event) => props.onChange(event.target.value)}
        />
      );
  }
}

export function PropertyGridField(props: {
  component: FormComponent;
  locale: Locale;
  disabled?: boolean;
  value?: unknown;
  onChange?: (value: unknown) => void;
  userGroups?: string[];
}) {
  const c = props.component;
  const fields = visiblePropertyFields(c, props.userGroups ?? []);
  const record = props.value && typeof props.value === 'object'
    && !Array.isArray(props.value)
    ? props.value as Row : {};
  const columns = c.propertyGrid?.columns === 2 ? 2 : 1;
  return (
    <AntdLocale locale={props.locale}>
      <Card size="small" title={resolveLabel(c.label, props.locale)}
        data-testid="p0-property-grid">
        {fields.length === 0 ? (
          <Empty image={Empty.PRESENTED_IMAGE_SIMPLE}
            description={tr('form.propertyGridEmpty')} />
        ) : propertyFieldGroups(fields, props.locale).map((group) => (
          <div key={group.label || 'default'} style={{ marginBottom: 12 }}>
            {group.label && (
              <Typography.Text strong>{group.label}</Typography.Text>
            )}
            <Descriptions
              bordered size="small" column={columns}
              style={{ marginTop: group.label ? 8 : 0 }}
              items={group.fields.map((field) => ({
                key: field.name,
                label: (
                  <span>
                    {field.required && (
                      <span style={{ color: 'var(--ds-danger)', marginRight: 4 }}>*</span>
                    )}
                    {field.label
                      ? resolveLabel(field.label, props.locale) : field.name}
                  </span>
                ),
                children: (
                  <PropertyControl
                    field={field} locale={props.locale}
                    disabled={props.disabled} value={record[field.name]}
                    onChange={(value) => props.onChange?.({
                      ...record, [field.name]: value,
                    })}
                  />
                ),
              }))}
            />
          </div>
        ))}
      </Card>
    </AntdLocale>
  );
}

export function SplitterField(props: {
  component: FormComponent;
  locale: Locale;
  renderPane: (section: FormTab, index: number) => React.ReactNode;
}) {
  const c = props.component;
  const layout = splitterLayout(c.splitter);
  const [sizes, setSizes] = useState<[number, number]>(layout.sizes);
  const sections = (c.sections ?? []).slice(0, 2);
  while (sections.length < 2) {
    sections.push({ label: '', components: [] });
  }
  return (
    <AntdLocale locale={props.locale}>
      <Card size="small" data-testid="p0-splitter"
        title={resolveLabel(c.label, props.locale) || undefined}>
        <Splitter
          orientation={layout.orientation}
          style={{ height: layout.height }}
          onResize={(next) => {
            if (next.length >= 2) {
              const totalSize = next[0] + next[1] || 1;
              setSizes([
                Math.round((next[0] / totalSize) * 1000) / 10,
                Math.round((next[1] / totalSize) * 1000) / 10,
              ]);
            }
          }}
        >
          {sections.map((section, index) => (
            <Splitter.Panel
              key={index}
              size={`${sizes[index]}%`}
              min={`${layout.minSizes[index]}%`}
              collapsible={layout.collapsible[index]}
            >
              <div style={{
                padding: 12, height: '100%', overflow: 'auto',
                boxSizing: 'border-box',
              }}>
                {resolveLabel(section.label, props.locale) && (
                  <Typography.Text strong>
                    {resolveLabel(section.label, props.locale)}
                  </Typography.Text>
                )}
                {props.renderPane(section, index)}
              </div>
            </Splitter.Panel>
          ))}
        </Splitter>
      </Card>
    </AntdLocale>
  );
}

function DetailValue(props: {
  detail: FormComponent; row: Row; locale: Locale;
  renderDetailAction?: (
    detail: FormComponent, row: Row,
  ) => React.ReactNode;
}) {
  const { detail, row, locale } = props;
  const actionNode = props.renderDetailAction?.(detail, row);
  if (actionNode !== undefined) return <>{actionNode}</>;
  const value = detail.variable ? row[detail.variable] : undefined;
  if (detail.type === 'badge') {
    return <Tag>{detail.text !== undefined
      ? resolveLabel(detail.text, locale) : formatCell(value)}</Tag>;
  }
  if (detail.type === 'checkbox' || detail.type === 'switch') {
    return (
      <Checkbox disabled checked={value === true}>
        {resolveLabel(detail.label, locale)}
      </Checkbox>
    );
  }
  return (
    <Input disabled value={detail.text !== undefined
      ? resolveLabel(detail.text, locale)
      : formatDisplayValue(value)} />
  );
}

export function MasterDetailGridField(props: {
  identity: Identity;
  component: FormComponent;
  locale: Locale;
  disabled?: boolean;
  reloadKey?: number;
  componentRef?: ComponentRef;
  onSelectRow?: (row: Row | null) => void;
  renderDetailAction?: (
    detail: FormComponent, row: Row,
  ) => React.ReactNode;
}) {
  const c = props.component;
  const perPage = Math.max(1, Math.min(200,
    c.pageSize ?? c.masterDetail?.pageSize ?? c.maxRows ?? 10));
  const [state, setState] = useState<ServerGridState>({
    page: 1, keyword: '', sortDirection: 'asc',
  });
  const [selected, setSelected] = useState<Row | null>(null);
  const { rows, total, error, loading } = useGridRows(
    props.identity, c, props.locale, state, perPage,
    props.reloadKey ?? 0, props.componentRef);
  const layout = splitterLayout(c.masterDetail);
  const stacked = c.masterDetail?.layout === 'stacked';
  const rowKeyField = c.masterDetail?.rowKeyField;
  const keyboard = useGridKeyboard(rows, (row) => {
    setSelected(row);
    props.onSelectRow?.(row);
  });
  const { view, update: updateView } = useGridViewState(
    props.identity, c, perPage, props.componentRef);
  const master = (
    <Space orientation="vertical" style={{ width: '100%' }}>
      <Space wrap>
      <Input.Search
        placeholder={tr('form.search')} allowClear
        style={{ maxWidth: 320 }}
        onSearch={(keyword) => setState(
          (prev) => ({ ...prev, keyword, page: 1 }))}
        onChange={(event) => {
          if (!event.target.value) {
            setState((prev) => ({ ...prev, keyword: '', page: 1 }));
          }
        }}
      />
      <ColumnChooser component={c} locale={props.locale}
        hidden={view.hiddenColumns}
        onChange={(hiddenColumns) => updateView({ hiddenColumns })} />
      <CopyRowsButton component={c} locale={props.locale}
        rows={selected ? [selected] : rows} />
      </Space>
      <div tabIndex={0} onKeyDown={keyboard.onKeyDown}
        data-testid="p0-master-keyboard" style={{ outline: 'none' }}>
      <Table<Row>
        rowKey={(row) => rowKeyOf(row, rowKeyField, rows.indexOf(row))}
        columns={gridColumns(c, props.locale, view.hiddenColumns)}
        dataSource={rows} loading={loading} size="small"
        virtual={perPage > 30}
        scroll={perPage > 30
          ? { x: 'max-content', y: 400 } : { x: 'max-content' }}
        locale={{ emptyText: tr('form.noData') }}
        rowClassName={(_row, index) => (index === keyboard.focusIndex
          ? 'ant-table-row-selected' : '')}
        rowSelection={{
          type: 'radio',
          selectedRowKeys: selected
            ? [rowKeyOf(selected, rowKeyField)] : [],
          onChange: (_keys, selectedRows) => {
            const row = selectedRows[0] ?? null;
            setSelected(row);
            props.onSelectRow?.(row);
          },
          getCheckboxProps: () => ({ disabled: props.disabled }),
        }}
        onRow={(row, index) => ({
          onClick: () => {
            keyboard.setFocusIndex(index ?? -1);
            setSelected(row);
            props.onSelectRow?.(row);
          },
        })}
        pagination={{
          current: state.page, pageSize: perPage, total, responsive: true,
          showTotal: (count) => tr('form.total', [count]),
          onChange: (page) => setState((prev) => ({ ...prev, page })),
        }}
        onChange={(_pagination, _filters, sorter) => {
          const sort = sortsFromSorter(sorter);
          updateView({ sort });
          setState((prev) => ({ ...prev, page: 1, sort }));
        }}
      />
      </div>
    </Space>
  );
  const detail = selected ? (
    (c.detailComponents ?? []).length > 0 ? (
      <Descriptions
        bordered size="small" column={1}
        items={(c.detailComponents ?? []).map((item) => ({
          key: item.id,
          label: resolveLabel(item.label, props.locale),
          children: (
            <DetailValue
              detail={item} row={selected} locale={props.locale}
              renderDetailAction={props.renderDetailAction}
            />
          ),
        })).filter((item) => item.children !== null)}
      />
    ) : (
      <Descriptions
        bordered size="small" column={1}
        items={Object.entries(selected)
          .filter(([, value]) => value !== null && value !== undefined
            && typeof value !== 'object')
          .map(([key, value]) => ({
            key, label: key, children: formatCell(value),
          }))}
      />
    )
  ) : (
    <Empty image={Empty.PRESENTED_IMAGE_SIMPLE}
      description={tr('form.selectARowToSeeDetails')} />
  );
  return (
    <AntdLocale locale={props.locale}>
      <Card size="small" title={resolveLabel(c.label, props.locale)}
        data-testid="p0-master-detail">
        {error ? <Alert type="error" showIcon message={error} /> : stacked ? (
          <Space orientation="vertical" style={{ width: '100%' }}>
            {master}
            {detail}
          </Space>
        ) : (
          <Splitter
            orientation={layout.orientation}
            style={{ height: layout.height }}
          >
            <Splitter.Panel
              defaultSize={`${layout.sizes[0]}%`}
              min={`${layout.minSizes[0]}%`}
              collapsible={layout.collapsible[0]}
            >
              <div style={{
                padding: 12, height: '100%', overflow: 'auto',
                boxSizing: 'border-box',
              }}>{master}</div>
            </Splitter.Panel>
            <Splitter.Panel
              defaultSize={`${layout.sizes[1]}%`}
              min={`${layout.minSizes[1]}%`}
              collapsible={layout.collapsible[1]}
            >
              <div style={{
                padding: 12, height: '100%', overflow: 'auto',
                boxSizing: 'border-box',
              }}>{detail}</div>
            </Splitter.Panel>
          </Splitter>
        )}
      </Card>
    </AntdLocale>
  );
}
