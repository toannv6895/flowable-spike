import { t as tr, type MessageKey } from '../../i18n';
import { useEffect, useMemo, useState } from 'react';
import { Alert, Empty, Input, Select, Space, Table, Tag } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import {
  listDataSources, queryDataSource,
  type DataSourceDescriptor, type DataSourceKind,
} from '../../api/dataSources';
import type { Identity } from '../../api/types';
import { formatCell } from '../AntdDisplay';

export interface DataSourceSelection {
  sourceId: string;
  fields: string[];
}

const KIND_KEYS: Record<DataSourceKind, MessageKey> = {
  SYSTEM_CASE: 'dataSource.kindCase',
  SYSTEM_TASK: 'dataSource.kindTask',
  SYSTEM_PROCESS: 'dataSource.kindProcess',
  SYSTEM_USER: 'dataSource.kindUser',
  SYSTEM_ORG: 'dataSource.kindOrg',
  SYSTEM_DOCUMENT: 'dataSource.kindDocument',
  SYSTEM_AUDIT: 'dataSource.kindAudit',
  RECORD_TYPE: 'dataSource.kindRecord',
  DATA_OBJECT: 'dataSource.kindDataObject',
  DICTIONARY: 'dataSource.kindDictionary',
  MASTER_DATA: 'dataSource.kindMasterData',
  API: 'dataSource.kindApi',
  FILE: 'dataSource.kindFile',
};

const PAGE_SIZE = 5;

/**
 * Chọn nguồn + trường từ catalog máy chủ và xem trước một trang thật.
 * Nguồn không có quyền vắng trong catalog; giá trị nhạy cảm đã che
 * ở máy chủ, picker chỉ gắn nhãn "Đã che".
 */
export function DataSourcePicker({ identity, value, onChange }: {
  identity: Identity;
  value: DataSourceSelection;
  onChange: (next: DataSourceSelection) => void;
}) {
  const [catalog, setCatalog] = useState<DataSourceDescriptor[]>([]);
  const [catalogError, setCatalogError] = useState(false);
  const [rows, setRows] = useState<Record<string, unknown>[]>([]);
  const [masked, setMasked] = useState<string[]>([]);
  const [total, setTotal] = useState(0);
  const [page, setPage] = useState(1);
  const [search, setSearch] = useState('');
  const [loading, setLoading] = useState(false);
  const [previewError, setPreviewError] = useState(false);

  useEffect(() => {
    let alive = true;
    listDataSources(identity)
      .then((items) => { if (alive) setCatalog(items); })
      .catch(() => { if (alive) setCatalogError(true); });
    return () => { alive = false; };
  }, [identity]);

  const descriptor = useMemo(
    () => catalog.find((item) => item.id === value.sourceId),
    [catalog, value.sourceId]);
  const shownFields = value.fields.length
    ? value.fields
    : (descriptor?.fields.map((field) => field.key) ?? []);

  useEffect(() => { setPage(1); }, [value.sourceId, search]);

  useEffect(() => {
    if (!value.sourceId) {
      setRows([]); setTotal(0); setMasked([]);
      return;
    }
    let alive = true;
    setLoading(true);
    queryDataSource(identity, value.sourceId, {
      fields: value.fields.length ? value.fields : undefined,
      search: search || undefined,
      page: { offset: (page - 1) * PAGE_SIZE, limit: PAGE_SIZE },
    }).then((result) => {
      if (!alive) return;
      setRows(result.rows);
      setTotal(result.total);
      setMasked(result.maskedFields);
      setPreviewError(false);
    }).catch(() => {
      if (!alive) return;
      setRows([]); setTotal(0); setPreviewError(true);
    }).finally(() => { if (alive) setLoading(false); });
    return () => { alive = false; };
    // fields đổi -> xem trước lại; JSON key giữ deps ổn định.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [identity, value.sourceId, JSON.stringify(value.fields), page, search]);

  const sourceOptions = useMemo(() => {
    const groups = new Map<string, { label: string; value: string }[]>();
    for (const item of catalog) {
      const group = tr(KIND_KEYS[item.kind]);
      groups.set(group, [...(groups.get(group) ?? []),
        { label: item.label, value: item.id }]);
    }
    return [...groups.entries()].map(([label, options]) => ({ label, options }));
  }, [catalog]);

  const columns: ColumnsType<Record<string, unknown>> = shownFields.map((key) => {
    const field = descriptor?.fields.find((item) => item.key === key);
    return {
      title: (
        <Space size={4}>
          <span>{field?.label ?? key}</span>
          {masked.includes(key) ? <Tag>{tr('dataSource.masked')}</Tag> : null}
        </Space>
      ),
      dataIndex: key,
      key,
      ellipsis: true,
      render: (cell: unknown) => formatCell(cell),
    };
  });

  if (catalogError) {
    return <Alert type="warning" showIcon message={tr('dataSource.loadFailed')} />;
  }
  return (
    <Space orientation="vertical" style={{ width: '100%' }} size={8}>
      <div className="field">
        <label htmlFor="prop-ds-source">{tr('dataSource.source')}</label>
        <Select
          id="prop-ds-source"
          showSearch
          allowClear
          style={{ width: '100%' }}
          placeholder={tr('dataSource.selectSource')}
          value={value.sourceId || undefined}
          options={sourceOptions}
          optionFilterProp="label"
          notFoundContent={<Empty image={Empty.PRESENTED_IMAGE_SIMPLE}
            description={tr('dataSource.noSources')} />}
          onChange={(sourceId?: string) => onChange({
            sourceId: sourceId ?? '', fields: [],
          })}
        />
      </div>
      {descriptor ? (
        <div className="field">
          <label htmlFor="prop-ds-fields">{tr('dataSource.fields')}</label>
          <Select
            id="prop-ds-fields"
            mode="multiple"
            allowClear
            style={{ width: '100%' }}
            placeholder={tr('dataSource.allFields')}
            value={value.fields}
            options={descriptor.fields.map((field) => ({
              label: field.masking !== 'NONE'
                ? `${field.label} · ${tr('dataSource.masked')}` : field.label,
              value: field.key,
            }))}
            onChange={(fields: string[]) => onChange({ ...value, fields })}
          />
        </div>
      ) : null}
      {value.sourceId ? (
        <>
          <Input.Search
            allowClear
            placeholder={tr('form.search')}
            aria-label={tr('form.search')}
            onSearch={setSearch}
            onChange={(event) => {
              if (!event.target.value) setSearch('');
            }}
          />
          {previewError ? (
            <Alert type="warning" showIcon
              message={tr('dataSource.loadFailed')} />
          ) : (
            <Table<Record<string, unknown>>
              size="small"
              rowKey={(_, index) => String(index)}
              columns={columns}
              dataSource={rows}
              loading={loading}
              scroll={{ x: 'max-content' }}
              locale={{ emptyText: tr('form.noData') }}
              pagination={{
                current: page,
                pageSize: PAGE_SIZE,
                total,
                showTotal: (count) => tr('form.total', [count]),
                onChange: setPage,
              }}
            />
          )}
        </>
      ) : null}
    </Space>
  );
}
