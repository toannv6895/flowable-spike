import React, { useEffect, useMemo, useRef, useState } from 'react';
import { Button, Card, ConfigProvider, Space, Typography, message } from 'antd';
import viVN from 'antd/locale/vi_VN';
import enUS from 'antd/locale/en_US';
import { BetaSchemaForm, ProTable } from '@ant-design/pro-components';
import type { ProColumns } from '@ant-design/pro-components';
import type { FormInstance } from 'antd';
import { FormSchema, Locale, loanForm, resolveLabel, slaDefinitionsPage } from '../formspike/schema';
import { normalizeFormDefinition } from '../formspike/normalize';
import { requestJson } from '../formspike/api';
import type { Identity } from '../api/types';
import { normalizeSubmitValues, schemaToColumns } from './adapter';

const identity: Identity = { tenant: 'default', user: 'olivia', groups: 'access-forms,approvers' };

// Wizard demo: tách loan components thành 2 bước StepsForm của SchemaForm
// (layoutType StepsForm, columns là mảng theo bước, validate từng bước).
function wizardColumns(schema: FormSchema, locale: Locale) {
  const ctx = { identity, locale };
  const fields = schema.components.filter((c) => c.variable && c.type !== 'hidden');
  const half = Math.ceil(fields.length / 2);
  const { schemaToColumns: toCols } = { schemaToColumns };
  return [
    toCols({ ...schema, components: fields.slice(0, half) }, ctx),
    toCols({ ...schema, components: fields.slice(half) }, ctx),
  ];
}

export default function AntdSpikePanel() {
  const [locale, setLocale] = useState<Locale>('vi');
  const [schema, setSchema] = useState<FormSchema>(loanForm);
  const [source, setSource] = useState('fallback loanForm');
  const [log, setLog] = useState<string[]>([]);
  const formRef = useRef<FormInstance | undefined>(undefined);
  const ctx = useMemo(() => ({ identity, locale }), [locale]);
  const columns = useMemo(() => schemaToColumns(schema, ctx), [schema, ctx]);

  useEffect(() => {
    requestJson<unknown>(identity, '/api/forms/loanApplication')
      .then((payload) => {
        const normalized = normalizeFormDefinition(payload, 'loanApplication');
        if (normalized) {
          setSchema(normalized);
          setSource('backend /api/forms/loanApplication');
        }
      })
      .catch(() => setSource('fallback loanForm (backend không tới được)'));
  }, []);

  const submit = async (outcome: string, ignoreValidation: boolean) => {
    const form = formRef.current;
    if (!form) return;
    let values: Record<string, unknown>;
    if (ignoreValidation) {
      values = form.getFieldsValue(true);
    } else {
      try {
        values = await form.validateFields();
      } catch {
        setLog((l) => [`${outcome}: validation FAIL phía client`, ...l]);
        return;
      }
    }
    const variables = normalizeSubmitValues(schema, values);
    try {
      const result = await requestJson<Record<string, unknown>>(
        identity, `/api/forms/${schema.key}/submit`,
        { method: 'POST', body: JSON.stringify({ outcome, variables }) },
      );
      setLog((l) => [`${outcome}: OK submissionId=${String(result.submissionId)} variables=${JSON.stringify(result.variables)}`, ...l]);
      void message.success(`${outcome} OK`);
    } catch (error) {
      setLog((l) => [`${outcome}: ${error instanceof Error ? error.message : String(error)}`, ...l]);
    }
  };

  const pageColumns: ProColumns<Record<string, unknown>>[] = slaDefinitionsPage.columns.map((col) => ({
    title: resolveLabel(col.label, locale),
    dataIndex: col.name,
    sorter: col.sortable ? true : false,
    search: col.name === 'key' ? { transform: (v: string) => ({ keyword: v }) } : false,
  }));

  return (
    <ConfigProvider locale={locale === 'vi' ? viVN : enUS}>
      <div style={{ maxWidth: 1100, margin: '24px auto', padding: 16, fontFamily: 'sans-serif' }}>
        <Space>
          <Typography.Title level={3} style={{ margin: 0 }}>
            Spike Ant Design + ProComponents SchemaForm
          </Typography.Title>
          <Button data-testid="locale-vi" onClick={() => setLocale('vi')}>VI</Button>
          <Button data-testid="locale-en" onClick={() => setLocale('en')}>EN</Button>
        </Space>
        <Typography.Paragraph type="secondary">
          Schema nguồn: {source}. Renderer: BetaSchemaForm (pro-components beta) + antd 6 + React 19.
        </Typography.Paragraph>

        <Card title={`${resolveLabel(schema.name, locale)} (${schema.key})`} style={{ marginBottom: 16 }}>
          <BetaSchemaForm
            key={`${schema.key}-${locale}`}
            formRef={formRef}
            columns={columns}
            grid
            rowProps={{ gutter: 16 }}
            submitter={false}
            layout="vertical"
          />
          <Space>
            {schema.outcomes.map((outcome) => (
              <Button
                key={outcome.value}
                type={outcome.primary ? 'primary' : 'default'}
                data-testid={`outcome-${outcome.value}`}
                onClick={() => void submit(outcome.value, Boolean(outcome.ignoreValidation))}
              >
                {resolveLabel(outcome.label, locale)}
              </Button>
            ))}
          </Space>
        </Card>

        <Card title="Wizard (StepsForm, validate từng bước)" style={{ marginBottom: 16 }}>
          <BetaSchemaForm
            key={`wizard-${locale}`}
            layoutType="StepsForm"
            columns={wizardColumns(schema, locale)}
            steps={[{ title: locale === 'vi' ? 'Thông tin vay' : 'Loan info' },
              { title: locale === 'vi' ? 'Bổ sung' : 'Additional' }]}
            grid
            rowProps={{ gutter: 16 }}
            layout="vertical"
            onFinish={async (values: Record<string, unknown>) => {
              setLog((l) => [`wizard finish: ${JSON.stringify(normalizeSubmitValues(schema, values))}`, ...l]);
              return true;
            }}
          />
        </Card>

        <Card title={`ProTable — ${resolveLabel(slaDefinitionsPage.name, locale)}`} style={{ marginBottom: 16 }}>
          <ProTable<Record<string, unknown>>
            columns={pageColumns}
            rowKey={(row) => String(row.key ?? row.id ?? JSON.stringify(row))}
            search={{ labelWidth: 'auto' }}
            pagination={{ pageSize: 5 }}
            request={async (params, sort) => {
              const query = new URLSearchParams({
                page: String(params.current ?? 1),
                perPage: String(params.pageSize ?? 5),
              });
              if (params.keyword) query.set('keyword', String(params.keyword));
              const sortField = Object.keys(sort ?? {})[0];
              if (sortField) {
                query.set('orderBy', sortField);
                query.set('orderDir', sort[sortField] === 'descend' ? 'desc' : 'asc');
              }
              const body = await requestJson<{ items: Record<string, unknown>[]; total: number }>(
                identity, `/api/pages/slaDefinitionsPage/data?${query.toString()}`,
              );
              return { data: body.items, total: body.total, success: true };
            }}
          />
        </Card>

        <Card title="Log">
          <pre data-testid="spike-log" style={{ whiteSpace: 'pre-wrap' }}>{log.join('\n') || '(chưa submit)'}</pre>
        </Card>
      </div>
    </ConfigProvider>
  );
}
