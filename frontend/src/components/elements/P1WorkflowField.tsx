import { useMemo, useState } from 'react';
import {
  Badge, Button, Card, Checkbox, Empty, Input, List, Progress, Select,
  Space, Table, Tag, Timeline, Typography, Upload,
} from 'antd';
import {
  BellOutlined, CheckOutlined, FilterOutlined, SaveOutlined,
  UploadOutlined,
} from '@ant-design/icons';
import {
  FormComponent, Locale, resolveLabel, SavedViewFilter,
  SavedViewOperator,
} from '../../formspike/schema';
import {
  approvalProgress, auditQualityScore, defaultImportMapping,
  normalizeSavedViewValue, previewImport, SAVED_VIEW_OPERATORS,
  savedViewFilterLabel, unreadCount, visibleAuditEntries,
  visibleNotifications,
} from '../../formspike/p1Workflow';
import { t as tr } from '../../i18n';

// Adapter antd element P1 cụm A workflow/data — lazy-load từ
// AntdFormView. Schema riêng là nguồn sự thật; display type không
// ghi payload, input type ghi giá trị typed qua onChange.

export interface P1WorkflowFieldProps {
  component: FormComponent;
  locale: Locale;
  disabled?: boolean;
  value?: unknown;
  onChange?: (value: unknown) => void;
}

const OPERATOR_KEYS = {
  eq: 'form.p1OpEq', ne: 'form.p1OpNe', contains: 'form.p1OpContains',
  gt: 'form.p1OpGt', gte: 'form.p1OpGte', lt: 'form.p1OpLt',
  lte: 'form.p1OpLte', empty: 'form.p1OpEmpty',
  notEmpty: 'form.p1OpNotEmpty',
} as const;

const LEVEL_COLORS = {
  info: 'blue', success: 'green', warning: 'orange', danger: 'red',
} as const;

function EmptyState({ text }: { text: string }) {
  return (
    <div style={{
      display: 'flex', alignItems: 'center', justifyContent: 'center',
      minHeight: 96, width: '100%',
    }}>
      <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description={text} />
    </div>
  );
}

function SavedViewField(props: P1WorkflowFieldProps) {
  const { component: c, locale } = props;
  const config = c.savedView;
  const current = normalizeSavedViewValue(props.value, config)
    ?? { filters: [] as SavedViewFilter[] };
  const [savedViews, setSavedViews] = useState(config?.views ?? []);
  const [field, setField] = useState(config?.fields?.[0]?.name ?? '');
  const [operator, setOperator] = useState<SavedViewOperator>('eq');
  const allowedOperators = config?.fields?.find(
    (item) => item.name === field)?.operators;
  const operatorOptions = allowedOperators?.length
    ? SAVED_VIEW_OPERATORS.filter((item) => allowedOperators.includes(item))
    : SAVED_VIEW_OPERATORS;
  const maxFilters = Math.min(config?.maxFilters ?? 20, 50);
  const needsValue = operator !== 'empty' && operator !== 'notEmpty';
  const [filterValue, setFilterValue] = useState('');
  const [viewName, setViewName] = useState('');
  const emit = (filters: SavedViewFilter[], viewId?: string) => {
    props.onChange?.({ ...(viewId ? { viewId } : {}), filters });
  };
  return (
    <Card size="small" data-testid="p1-saved-view"
      aria-label={resolveLabel(c.label, locale)}>
      <Space wrap style={{ marginBottom: 8 }}>
        {savedViews.map((view) => (
          <Button key={view.id} size="small"
            type={current.viewId === view.id ? 'primary' : 'default'}
            disabled={props.disabled}
            onClick={() => emit(view.filters, view.id)}>
            {resolveLabel(view.label, locale)}
          </Button>
        ))}
        {current.filters.length > 0 && (
          <Button size="small" type="text" disabled={props.disabled}
            onClick={() => emit([])}>{tr('form.p1ClearFilters')}</Button>
        )}
      </Space>
      {current.filters.length === 0
        ? <EmptyState text={tr('form.p1NoFilters')} />
        : (
          <Space wrap style={{ marginBottom: 8 }}>
            {current.filters.map((filter, index) => (
              <Tag key={index} closable={!props.disabled}
                style={{ maxWidth: '100%', whiteSpace: 'normal',
                  overflowWrap: 'anywhere' }}
                onClose={() => emit(current.filters.filter(
                  (_item, itemIndex) => itemIndex !== index))}>
                {savedViewFilterLabel(filter, config, locale)}
              </Tag>
            ))}
          </Space>
        )}
      <Space wrap>
        <Select aria-label={tr('form.p1Field')} value={field || undefined}
          disabled={props.disabled} style={{ width: 180 }}
          options={(config?.fields ?? []).map((item) => ({
            value: item.name, label: resolveLabel(item.label, locale),
          }))}
          onChange={(next) => {
            setField(next);
            const allowed = config?.fields?.find(
              (item) => item.name === next)?.operators;
            if (allowed?.length && !allowed.includes(operator)) {
              setOperator(allowed[0]);
            }
          }} />
        <Select aria-label={tr('form.p1Operator')} value={operator}
          disabled={props.disabled} style={{ width: 170 }}
          options={operatorOptions.map((item) => ({
            value: item, label: tr(OPERATOR_KEYS[item]),
          }))}
          onChange={setOperator} />
        {operator !== 'empty' && operator !== 'notEmpty' && (
          <Input aria-label={tr('form.p1FilterValue')} value={filterValue}
            disabled={props.disabled} style={{ width: 180 }}
            onChange={(event) => setFilterValue(event.target.value)} />
        )}
        <Button icon={<FilterOutlined />}
          disabled={props.disabled || !field
            || (needsValue && !filterValue.trim())
            || current.filters.length >= maxFilters}
          onClick={() => {
            emit([...current.filters, {
              field, operator,
              ...(filterValue.trim() ? { value: filterValue.trim() } : {}),
            }]);
            setFilterValue('');
          }}>
          {tr('form.p1AddFilter')}
        </Button>
      </Space>
      {config?.allowSave && (
        <Space wrap style={{ marginTop: 8 }}>
          <Input aria-label={tr('form.p1ViewName')} value={viewName}
            disabled={props.disabled} style={{ width: 220 }}
            placeholder={tr('form.p1ViewName')}
            onChange={(event) => setViewName(event.target.value)} />
          <Button icon={<SaveOutlined />}
            disabled={props.disabled || !viewName.trim()
              || current.filters.length === 0}
            onClick={() => {
              const id = `view-${savedViews.length + 1}`;
              setSavedViews([...savedViews, {
                id, label: viewName.trim(), filters: current.filters,
              }]);
              emit(current.filters, id);
              setViewName('');
            }}>
            {tr('form.p1SaveView')}
          </Button>
        </Space>
      )}
    </Card>
  );
}

function ActivityTimelineField(props: P1WorkflowFieldProps) {
  const { component: c, locale } = props;
  const config = c.activityTimeline;
  const events = (config?.events ?? [])
    .slice(0, Math.min(config?.maxItems ?? 20, 100));
  return (
    <Card size="small" data-testid="p1-activity-timeline"
      aria-label={resolveLabel(c.label, locale)}>
      {events.length === 0
        ? <EmptyState text={tr('form.p1NoActivity')} />
        : (
          <Timeline items={events.map((event) => ({
            color: LEVEL_COLORS[event.kind ?? 'info'],
            content: (
              <div>
                <Typography.Text strong>
                  {resolveLabel(event.title, locale)}
                </Typography.Text>
                {event.description && (
                  <div><Typography.Text type="secondary">
                    {resolveLabel(event.description, locale)}
                  </Typography.Text></div>
                )}
                <div><Typography.Text type="secondary">
                  {[config?.showActor === false ? '' : event.actor, event.at]
                    .filter(Boolean).join(' · ')}
                </Typography.Text></div>
              </div>
            ),
          }))} />
        )}
    </Card>
  );
}

function ApprovalChecklistField(props: P1WorkflowFieldProps) {
  const { component: c, locale } = props;
  const config = c.approvalChecklist;
  const steps = config?.steps ?? [];
  const items = Array.isArray(props.value)
    ? props.value as { stepId: string; checked: boolean; note?: string }[]
    : [];
  const progress = approvalProgress(props.value, config);
  const update = (stepId: string, patch: { checked?: boolean; note?: string }) => {
    const next = steps.map((step) => {
      const existing = items.find((item) => item.stepId === step.id);
      return step.id === stepId
        ? { stepId, checked: existing?.checked ?? false,
          ...(existing?.note ? { note: existing.note } : {}), ...patch }
        : { stepId: step.id, checked: existing?.checked ?? false,
          ...(existing?.note ? { note: existing.note } : {}) };
    });
    props.onChange?.(next);
  };
  return (
    <Card size="small" data-testid="p1-approval-checklist"
      aria-label={resolveLabel(c.label, locale)}>
      <div style={{ display: 'flex', gap: 12, alignItems: 'center',
        width: '100%', marginBottom: 8 }}>
        <div style={{ flex: 1 }}>
          <Progress percent={progress.percent} />
        </div>
        <Typography.Text type="secondary">
          {tr('form.p1ApprovalDone', [progress.done, progress.total])}
        </Typography.Text>
      </div>
      {steps.length === 0
        ? <EmptyState text={tr('form.p1NoSteps')} />
        : steps.map((step) => {
          const item = items.find((entry) => entry.stepId === step.id);
          return (
            <div key={step.id} style={{
              display: 'flex', gap: 12, alignItems: 'flex-start',
              padding: '8px 0', borderTop: '1px solid var(--ds-border, #e5e7eb)',
            }}>
              <Checkbox checked={item?.checked === true}
                disabled={props.disabled}
                aria-label={resolveLabel(step.label, locale)}
                onChange={(event) => update(step.id,
                  { checked: event.target.checked })} />
              <div style={{ flex: 1 }}>
                <Typography.Text strong={step.required}>
                  {resolveLabel(step.label, locale)}
                  {step.required ? ' *' : ''}
                </Typography.Text>
                {step.description && (
                  <div><Typography.Text type="secondary">
                    {resolveLabel(step.description, locale)}
                  </Typography.Text></div>
                )}
                {step.assignee && (
                  <div><Typography.Text type="secondary">
                    {step.assignee}
                  </Typography.Text></div>
                )}
              </div>
              <Input aria-label={tr('form.p1Note')} value={item?.note ?? ''}
                disabled={props.disabled} style={{ width: 240 }}
                placeholder={tr('form.p1Note')}
                onChange={(event) => update(step.id,
                  { note: event.target.value || undefined })} />
            </div>
          );
        })}
    </Card>
  );
}

interface ImportJob {
  name: string;
  status: string;
  rows: string;
}

function ImportWizardField(props: P1WorkflowFieldProps) {
  const { component: c, locale } = props;
  const config = c.importWizard;
  const [csvText, setCsvText] = useState('');
  const [fileName, setFileName] = useState<string | undefined>();
  const [mapping, setMapping] = useState<Record<string, string>>({});
  const [jobs, setJobs] = useState<ImportJob[]>([]);
  const preview = useMemo(() => (csvText.trim()
    ? previewImport(csvText, config,
      Object.keys(mapping).length ? mapping
        : defaultImportMapping(
          previewImport(csvText, config, {}).headers, config), fileName)
    : null), [csvText, config, mapping, fileName]);
  const apply = (text: string, name?: string, fromFile = false) => {
    setCsvText(text);
    setFileName(name);
    const first = previewImport(text, config, {}, name);
    const nextMapping = defaultImportMapping(first.headers, config);
    setMapping(nextMapping);
    const result = previewImport(text, config, nextMapping, name).result;
    props.onChange?.(result);
    if (!fromFile) return;
    setJobs((prev) => [{
      name: name ?? tr('form.p1ImportPreview'),
      status: result.status,
      rows: tr('form.p1ImportRows', [result.validRows, result.totalRows]),
    }, ...prev].slice(0, 5));
  };
  const statusTag = preview && (
    <Tag color={preview.result.status === 'ready' ? 'green'
      : preview.result.status === 'partial' ? 'orange' : 'red'}>
      {tr(preview.result.status === 'ready' ? 'form.p1ImportReady'
        : preview.result.status === 'partial' ? 'form.p1ImportPartial'
          : 'form.p1ImportInvalid')}
      {' · '}
      {tr('form.p1ImportRows',
        [preview.result.validRows, preview.result.totalRows])}
    </Tag>
  );
  return (
    <Card size="small" data-testid="p1-import-wizard"
      aria-label={resolveLabel(c.label, locale)}>
      <Space orientation="vertical" style={{ width: '100%' }}>
        <Upload accept=".csv,text/csv" showUploadList={false}
          disabled={props.disabled}
          beforeUpload={(file) => {
            void file.text().then((text) => apply(text, file.name, true));
            return false;
          }}>
          <Button icon={<UploadOutlined />} disabled={props.disabled}>
            {tr('form.p1ImportChooseFile')}
          </Button>
        </Upload>
        <Input.TextArea rows={4} value={csvText} disabled={props.disabled}
          aria-label={tr('form.p1ImportPaste')}
          placeholder={tr('form.p1ImportPaste')}
          onChange={(event) => apply(event.target.value)} />
        {!preview
          ? <EmptyState text={tr('form.p1NoImportData')} />
          : (<>
            <Space wrap>
              {statusTag}
              {(config?.fields ?? []).map((field) => (
                <Space key={field.name}>
                  <Typography.Text>
                    {resolveLabel(field.label, locale)}
                    {field.required ? ' *' : ''}
                  </Typography.Text>
                  <Select aria-label={resolveLabel(field.label, locale)}
                    value={preview.mapping[field.name] || undefined}
                    disabled={props.disabled} style={{ width: 160 }}
                    allowClear
                    options={preview.headers.map((header) => ({
                      value: header, label: header,
                    }))}
                    onChange={(column) => {
                      const next = { ...preview.mapping };
                      if (column) next[field.name] = column;
                      else delete next[field.name];
                      setMapping(next);
                      props.onChange?.(previewImport(
                        csvText, config, next, fileName).result);
                    }} />
                </Space>
              ))}
            </Space>
            <Table size="small" pagination={false}
              dataSource={preview.rows.slice(0, 5).map((row, index) => ({
                key: index, row,
              }))}
              columns={preview.headers.map((header, index) => ({
                title: header, key: header,
                render: (_value: unknown, record: { row: string[] }) =>
                  record.row[index] ?? '',
              }))} />
            {preview.errors.length > 0 && (
              <List size="small" header={tr('form.p1ImportErrors')}
                dataSource={preview.errors.slice(0, 10)}
                renderItem={(error) => (
                  <List.Item>
                    {tr('form.p1ImportRowError', [error.row,
                      resolveLabel(config?.fields?.find(
                        (field) => field.name === error.field)?.label
                        ?? error.field, locale)])}
                  </List.Item>
                )} />
            )}
          </>)}
        {config?.showJobCenter && jobs.length > 0 && (
          <List size="small" header={tr('form.p1ImportJobs')}
            dataSource={jobs}
            renderItem={(job) => (
              <List.Item>
                <Space>
                  <Typography.Text>{job.name}</Typography.Text>
                  <Tag>{tr(job.status === 'ready' ? 'form.p1ImportReady' : job.status === 'partial' ? 'form.p1ImportPartial' : 'form.p1ImportInvalid')}</Tag>
                  <Typography.Text type="secondary">{job.rows}</Typography.Text>
                </Space>
              </List.Item>
            )} />
        )}
      </Space>
    </Card>
  );
}

const AUDIT_MODE_KEYS = {
  'audit-diff': 'form.p1AuditModeAuditDiff',
  'version-compare': 'form.p1AuditModeVersionCompare',
  'permission-preview': 'form.p1AuditModePermissionPreview',
  'data-quality': 'form.p1AuditModeDataQuality',
  duplicate: 'form.p1AuditModeDuplicate',
} as const;

function AuditDiffField(props: P1WorkflowFieldProps) {
  const { component: c, locale } = props;
  const config = c.auditDiff;
  const mode = config?.mode ?? 'audit-diff';
  const entries = visibleAuditEntries(config);
  const score = auditQualityScore(config);
  return (
    <Card size="small" data-testid="p1-audit-diff"
      aria-label={resolveLabel(c.label, locale)}
      extra={<Space>
        {score !== null && (
          <Tag color={score >= 80 ? 'green' : score >= 50 ? 'orange' : 'red'}>
            {tr('form.p1QualityScore', [score])}
          </Tag>
        )}
        <Tag>{tr(AUDIT_MODE_KEYS[mode])}</Tag>
      </Space>}>
      {entries.length === 0
        ? <EmptyState text={tr('form.p1NoChanges')} />
        : (
          <Table size="small" pagination={false} rowKey="id"
            tableLayout="fixed" style={{ width: '100%' }}
            dataSource={entries}
            columns={[
              { title: tr('form.p1Field'), key: 'label', width: '28%',
                render: (_value: unknown, entry) => (
                  <Space>
                    {entry.level && <Badge status={
                      entry.level === 'danger' ? 'error'
                        : entry.level === 'warning' ? 'warning'
                          : entry.level === 'success' ? 'success'
                            : 'processing'} />}
                    <span style={{ overflowWrap: 'anywhere' }}>
                      {resolveLabel(entry.label, locale)}
                    </span>
                  </Space>
                ) },
              { title: tr('form.p1Before'), dataIndex: 'before',
                key: 'before', width: '24%',
                render: (value?: string) => (
                  <span style={{ overflowWrap: 'anywhere' }}>
                    {value ?? '—'}
                  </span>
                ) },
              { title: tr('form.p1After'), dataIndex: 'after',
                key: 'after', width: '24%',
                render: (value: string | undefined, entry) => (
                  <Typography.Text strong={entry.before !== entry.after}
                    style={{ overflowWrap: 'anywhere' }}>
                    {value ?? (entry.score !== undefined
                      ? String(entry.score) : '—')}
                  </Typography.Text>
                ) },
              { title: tr('form.p1Note'), key: 'detail', width: '24%',
                render: (_value: unknown, entry) => (
                  <span style={{ overflowWrap: 'anywhere' }}>
                    {entry.detail
                      ? resolveLabel(entry.detail, locale) : '—'}
                  </span>
                ) },
            ]} />
        )}
    </Card>
  );
}

function NotificationCenterField(props: P1WorkflowFieldProps) {
  const { component: c, locale } = props;
  const config = c.notificationCenter;
  const items = visibleNotifications(config);
  const [readIds, setReadIds] = useState<ReadonlySet<string>>(new Set());
  const unread = unreadCount(items, readIds);
  return (
    <Card size="small" data-testid="p1-notification-center"
      aria-label={resolveLabel(c.label, locale)}
      extra={<Space>
        <Badge count={unread}>
          <BellOutlined aria-label={tr('form.p1Unread', [unread])} />
        </Badge>
        {config?.allowMarkAll && unread > 0 && (
          <Button size="small" type="text" icon={<CheckOutlined />}
            onClick={() => setReadIds(new Set(items.map((item) => item.id)))}>
            {tr('form.p1MarkAllRead')}
          </Button>
        )}
      </Space>}>
      {items.length === 0
        ? <EmptyState text={tr('form.p1NoNotifications')} />
        : (
          <List dataSource={items} renderItem={(item) => {
            const read = item.read || readIds.has(item.id);
            return (
              <List.Item actions={read ? [<Tag key="read">{tr('form.p1Read')}</Tag>] : [
                <Button key="mark" size="small" type="text"
                  icon={<CheckOutlined />}
                  onClick={() => setReadIds(new Set([...readIds, item.id]))}>
                  {tr('form.p1MarkRead')}
                </Button>,
              ]}>
                <List.Item.Meta
                  avatar={<Badge status={
                    item.level === 'danger' ? 'error'
                      : item.level === 'warning' ? 'warning'
                        : item.level === 'success' ? 'success'
                          : 'processing'} />}
                  title={(
                    <Typography.Text strong={!read}>
                      {resolveLabel(item.title, locale)}
                    </Typography.Text>
                  )}
                  description={(
                    <Space orientation="vertical" size={0}>
                      {item.body && (
                        <Typography.Text type="secondary">
                          {resolveLabel(item.body, locale)}
                        </Typography.Text>
                      )}
                      {item.at && (
                        <Typography.Text type="secondary">
                          {item.at}
                        </Typography.Text>
                      )}
                    </Space>
                  )} />
              </List.Item>
            );
          }} />
        )}
    </Card>
  );
}

export default function P1WorkflowField(props: P1WorkflowFieldProps) {
  switch (props.component.type) {
    case 'savedView': return <SavedViewField {...props} />;
    case 'activityTimeline': return <ActivityTimelineField {...props} />;
    case 'approvalChecklist': return <ApprovalChecklistField {...props} />;
    case 'importWizard': return <ImportWizardField {...props} />;
    case 'auditDiff': return <AuditDiffField {...props} />;
    case 'notificationCenter': return <NotificationCenterField {...props} />;
    default:
      return <EmptyState text={tr('form.p1NoActivity')} />;
  }
}
