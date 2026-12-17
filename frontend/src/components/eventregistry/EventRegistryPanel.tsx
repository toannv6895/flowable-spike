import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  Alert, Button, Card, Checkbox, Col, Input, Row, Select, Space, Table, Tabs,
} from 'antd';
import { Identity } from '../../api/types';
import { eventApi, EventApiError } from './api';
import {
  CAMEL_COMPONENTS, CHANNEL_TYPES, defaultMappings, DETECTION_MODES, MAPPING_SCOPES,
  newChannel,
  newEvent, newMapping, PAYLOAD_TYPES, samplePayload, validateChannel,
  validateEvent, validateMapping,
} from './logic';
import {
  AuditRow, ChannelDefinition, EventDefinition, MappingDefinition,
  PublishResult, ValidationProblem,
} from './types';
import {
  ApiOutlined, BranchesOutlined, CheckCircleOutlined, CodeOutlined,
  DeleteOutlined, PlusOutlined, ReloadOutlined, RocketOutlined,
  SendOutlined, ThunderboltOutlined,
} from '@ant-design/icons';
import { Hint, IconBtn, LocaleSelect } from '../ui';
import { useSaveAllRegistration } from '../saveAll';

type Locale = 'vi' | 'en';
const t = (locale: Locale, vi: string, en: string) => (locale === 'vi' ? vi : en);

function describeError(error: unknown): string {
  if (error instanceof EventApiError) {
    const problems = error.problems
      .map((p) => `${p.problemId} (${p.field}): ${p.description}`).join('; ');
    return problems ? `${error.errorCode}: ${error.message} — ${problems}`
      : `${error.errorCode}: ${error.message}`;
  }
  return String(error);
}

function Problems({ problems }: { problems: ValidationProblem[] }) {
  if (problems.length === 0) return null;
  return (
    <Alert type="error" showIcon style={{ marginBottom: 12 }}
      message={problems.map((p) => `${p.problemId} (${p.field}): ${p.description}`).join('; ')} />
  );
}

function engineTag(status?: string) {
  const dot = status === 'DEPLOYED' ? 'clean'
    : status === 'FAILED' ? 'new' : 'dirty';
  return (
    <span><span className={`status-dot ${dot}`} role="img"
      aria-label={status ?? '—'} title={status ?? '—'} /> {status ?? '—'}</span>
  );
}

/**
 * Editor Event/Channel nhúng trong Design shell (model type event/channel):
 * mở đúng tab + definition theo refKey của model, vẫn giữ mapping
 * BPMN/CMMN độc lập và test publish + audit. Cần quyền
 * access-events/access-channels trong identity.
 */
export function EventRegistryPanel({ identity, initialTab = 'events',
  focusKey, onDirtyChange, saveTabId, saveLabel }: {
  identity: Identity;
  initialTab?: 'events' | 'channels';
  focusKey?: string;
  onDirtyChange?: (dirty: boolean) => void;
  saveTabId?: string;
  saveLabel?: string;
}) {
  const [locale, setLocale] = useState<Locale>('vi');
  const [activeTab, setActiveTab] = useState<string>(initialTab);
  const [events, setEvents] = useState<EventDefinition[]>([]);
  const [channels, setChannels] = useState<ChannelDefinition[]>([]);
  const [mappings, setMappings] = useState<MappingDefinition[]>([]);
  const [auditRows, setAuditRows] = useState<AuditRow[]>([]);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);

  const refresh = useCallback(async () => {
    setError(null);
    try {
      const [eventList, channelList, mappingList, auditList] = await Promise.all([
        eventApi.listEvents(identity),
        eventApi.listChannels(identity),
        eventApi.listMappings(identity),
        eventApi.audit(identity),
      ]);
      setEvents(eventList);
      setChannels(channelList);
      setMappings(mappingList);
      setAuditRows(auditList);
    } catch (e) {
      setError(describeError(e));
    }
  }, [identity]);

  useEffect(() => {
    const timer = setTimeout(() => void refresh(), 300);
    return () => clearTimeout(timer);
  }, [refresh]);

  const shared = { identity, locale, refresh, setError, setNotice };

  return (
    <div>
      <Row justify="space-between" align="middle" style={{ marginBottom: 8 }}>
        <h2 style={{ margin: 0 }}>
          <ThunderboltOutlined aria-hidden /> Event &amp; Channel
          <Hint text={t(locale,
            'Event = cấu trúc dữ liệu, Channel = đường ống vận chuyển. Cần quyền access-events và access-channels trong identity bar.',
            'Event = data structure, Channel = transport pipeline. Requires access-events and access-channels in the identity bar.')} />
        </h2>
        <Space>
          <LocaleSelect value={locale} onChange={setLocale} />
          <IconBtn label={t(locale, 'Tải lại', 'Refresh')}
            onClick={() => void refresh()}>
            <ReloadOutlined />
          </IconBtn>
        </Space>
      </Row>
      {error && <Alert type="error" showIcon message={error} style={{ marginBottom: 12 }} />}
      {notice && <Alert type="success" showIcon message={notice} style={{ marginBottom: 12 }} />}
      <Tabs activeKey={activeTab} onChange={setActiveTab}
        items={[
          {
            key: 'events',
            label: <span><ThunderboltOutlined aria-hidden /> Events</span>,
            children: (
              <EventEditor {...shared} events={events}
                focusKey={initialTab === 'events' ? focusKey : undefined}
                saveTabId={initialTab === 'events' ? saveTabId : undefined}
                saveLabel={saveLabel}
                onDirtyChange={initialTab === 'events' ? onDirtyChange : undefined} />
            ),
          },
          {
            key: 'channels',
            label: <span><ApiOutlined aria-hidden /> Channels</span>,
            children: (
              <ChannelEditor {...shared} channels={channels} events={events}
                focusKey={initialTab === 'channels' ? focusKey : undefined}
                saveTabId={initialTab === 'channels' ? saveTabId : undefined}
                saveLabel={saveLabel}
                onDirtyChange={initialTab === 'channels' ? onDirtyChange : undefined} />
            ),
          },
          {
            key: 'mapping',
            label: <span><BranchesOutlined aria-hidden /> Mapping</span>,
            children: (
              <MappingEditor {...shared} mappings={mappings}
                events={events} channels={channels} />
            ),
          },
          {
            key: 'runtime',
            label: <span><SendOutlined aria-hidden /> Runtime</span>,
            children: (
              <RuntimePanel {...shared} events={events} channels={channels}
                auditRows={auditRows} />
            ),
          },
        ]}
      />
    </div>
  );
}

interface SharedProps {
  identity: Identity;
  locale: Locale;
  refresh: () => Promise<void>;
  setError: (value: string | null) => void;
  setNotice: (value: string | null) => void;
}

function EventEditor(props: SharedProps & {
  events: EventDefinition[];
  focusKey?: string;
  onDirtyChange?: (dirty: boolean) => void;
  saveTabId?: string;
  saveLabel?: string;
}) {
  const { identity, locale, events } = props;
  const [draft, setDraft] = useState<EventDefinition>(newEvent());
  const [baseline, setBaseline] = useState<string>(() => JSON.stringify(newEvent()));
  const [problems, setProblems] = useState<ValidationProblem[]>([]);
  const [engineJson, setEngineJson] = useState<string>('');
  const focusApplied = useRef<string | undefined>(undefined);

  const select = useCallback((event: EventDefinition) => {
    const copy = JSON.parse(JSON.stringify(event)) as EventDefinition;
    setDraft(copy);
    setBaseline(JSON.stringify(copy));
    setProblems([]);
    setEngineJson('');
  }, []);

  // Mở từ Design model: chọn đúng definition theo refKey; chưa có thì
  // draft sẵn key đó để deploy (dirty = chưa deploy).
  useEffect(() => {
    if (!props.focusKey || focusApplied.current === props.focusKey) return;
    const found = events.find((e) => e.key === props.focusKey);
    if (found) {
      focusApplied.current = props.focusKey;
      select(found);
    } else if (events.length > 0) {
      focusApplied.current = props.focusKey;
      setDraft({ ...newEvent(), key: props.focusKey, name: props.focusKey });
      setBaseline('');
    }
  }, [events, props.focusKey, select]);

  const { onDirtyChange } = props;
  useEffect(() => {
    onDirtyChange?.(JSON.stringify(draft) !== baseline);
  }, [draft, baseline, onDirtyChange]);

  const draftRef = useRef(draft);
  draftRef.current = draft;
  const deployCore = async () => {
    const current = draftRef.current;
    const local = validateEvent(current);
    setProblems(local);
    if (local.length > 0) {
      throw new Error(local.map((p) => p.description).join('; '));
    }
    const deployed = await eventApi.deployEvent(identity, current);
    props.setNotice(t(locale,
      `Đã deploy event ${deployed.key} v${deployed.version} (${deployed.engineStatus}).`,
      `Deployed event ${deployed.key} v${deployed.version} (${deployed.engineStatus}).`));
    props.setError(null);
    select(deployed);
    await props.refresh();
  };
  useSaveAllRegistration(props.saveTabId, props.saveLabel ?? 'Event',
    JSON.stringify(draft) !== baseline, deployCore);
  const deploy = async () => {
    try {
      await deployCore();
    } catch (e) {
      if (validateEvent(draftRef.current).length === 0) {
        props.setError(describeError(e));
      }
    }
  };

  const validate = async () => {
    try {
      const result = await eventApi.validateEvent(identity, draft);
      setProblems(result.validations);
      if (result.valid) {
        props.setNotice(t(locale, 'Hợp lệ.', 'Valid.'));
      }
    } catch (e) {
      props.setError(describeError(e));
    }
  };

  return (
    <Row gutter={16}>
      <Col span={8}>
        <Card title={<span><ThunderboltOutlined aria-hidden /> Events</span>}
          extra={(
            <IconBtn label={t(locale, 'Tạo event mới', 'New event')}
              onClick={() => select(newEvent())}>
              <PlusOutlined />
            </IconBtn>
          )}>
          <Table size="small" pagination={false} rowKey="key" dataSource={events}
            locale={{ emptyText: t(locale, 'Chưa có event.', 'No events.') }}
            onRow={(record) => ({ onClick: () => select(record) })}
            columns={[
              { title: 'Key', dataIndex: 'key' },
              { title: 'v', dataIndex: 'version', width: 50 },
              {
                title: 'Engine', dataIndex: 'engineStatus', width: 110,
                render: (value: string) => engineTag(value),
              },
            ]} />
        </Card>
      </Col>
      <Col span={16}>
        <Card title={draft.key || 'Event'}>
          <Problems problems={problems} />
          <Row gutter={8}>
            <Col span={8}>
              <label>Key</label>
              <Input value={draft.key} aria-label="Event key"
                onChange={(e) => setDraft({ ...draft, key: e.target.value })} />
            </Col>
            <Col span={8}>
              <label>{t(locale, 'Tên', 'Name')}</label>
              <Input value={draft.name} aria-label="Event name"
                onChange={(e) => setDraft({ ...draft, name: e.target.value })} />
            </Col>
            <Col span={8}>
              <label>{t(locale, 'Mô tả', 'Description')}</label>
              <Input value={draft.description ?? ''}
                onChange={(e) => setDraft({ ...draft, description: e.target.value })} />
            </Col>
          </Row>
          <Table size="small" pagination={false} rowKey={(_, index) => String(index)}
            style={{ marginTop: 12 }} locale={{ emptyText: t(locale, 'Chưa có field.', 'No fields.') }}
            dataSource={draft.fields}
            columns={[
              {
                title: t(locale, 'Field', 'Field'),
                render: (_, field, index) => (
                  <Input value={field.name} aria-label={`Field name ${index}`}
                    onChange={(e) => {
                      const fields = [...draft.fields];
                      fields[index] = { ...field, name: e.target.value };
                      setDraft({ ...draft, fields });
                    }} />
                ),
              },
              {
                title: t(locale, 'Kiểu', 'Type'), width: 150,
                render: (_, field, index) => (
                  <Select value={field.type} style={{ width: '100%' }}
                    options={PAYLOAD_TYPES.map((type) => ({ value: type, label: type }))}
                    onChange={(type) => {
                      const fields = [...draft.fields];
                      fields[index] = { ...field, type };
                      setDraft({ ...draft, fields });
                    }} />
                ),
              },
              {
                title: 'Correlation', width: 110,
                render: (_, field, index) => (
                  <Checkbox checked={Boolean(field.correlation)}
                    aria-label={`Correlation ${index}`}
                    onChange={(e) => {
                      const fields = [...draft.fields];
                      fields[index] = { ...field, correlation: e.target.checked };
                      setDraft({ ...draft, fields });
                    }} />
                ),
              },
              {
                title: 'Header', width: 80,
                render: (_, field, index) => (
                  <Checkbox checked={Boolean(field.header)}
                    onChange={(e) => {
                      const fields = [...draft.fields];
                      fields[index] = { ...field, header: e.target.checked };
                      setDraft({ ...draft, fields });
                    }} />
                ),
              },
              {
                title: 'Meta', width: 70,
                render: (_, field, index) => (
                  <Checkbox checked={Boolean(field.meta)}
                    onChange={(e) => {
                      const fields = [...draft.fields];
                      fields[index] = { ...field, meta: e.target.checked };
                      setDraft({ ...draft, fields });
                    }} />
                ),
              },
              {
                title: 'Dictionary', width: 150,
                render: (_, field, index) => field.type === 'dataDictionary' ? (
                  <Input value={field.dataDictionaryKey ?? ''}
                    placeholder="dictionaryKey"
                    onChange={(e) => {
                      const fields = [...draft.fields];
                      fields[index] = { ...field, dataDictionaryKey: e.target.value };
                      setDraft({ ...draft, fields });
                    }} />
                ) : null,
              },
              {
                title: '', width: 60,
                render: (_, _field, index) => (
                  <Button size="small" danger onClick={() => setDraft({
                    ...draft,
                    fields: draft.fields.filter((_, i) => i !== index),
                  })} aria-label={t(locale, 'Xóa dòng', 'Delete row')}><DeleteOutlined /></Button>
                ),
              },
            ]} />
          <Space style={{ marginTop: 12 }} wrap>
            <Button icon={<PlusOutlined />} onClick={() => setDraft({
              ...draft,
              fields: [...draft.fields, { name: 'newField', type: 'string' }],
            })}>Field</Button>
            <Button icon={<CheckCircleOutlined />} onClick={() => void validate()}>
              Validate</Button>
            <Button type="primary" icon={<RocketOutlined />}
              onClick={() => void deploy()}>Deploy</Button>
            <IconBtn label=".event JSON" onClick={async () => {
              try {
                const json = await eventApi.eventEngineJson(identity, draft.key);
                setEngineJson(JSON.stringify(json, null, 2));
              } catch (e) {
                props.setError(describeError(e));
              }
            }}><CodeOutlined /></IconBtn>
            <IconBtn label={t(locale, 'Xóa event', 'Delete event')} danger onClick={async () => {
              try {
                await eventApi.deleteEvent(identity, draft.key);
                props.setNotice(t(locale, `Đã xóa event ${draft.key}.`,
                  `Deleted event ${draft.key}.`));
                await props.refresh();
              } catch (e) {
                props.setError(describeError(e));
              }
            }}><DeleteOutlined /></IconBtn>
          </Space>
          {engineJson && <pre style={{ marginTop: 12 }}>{engineJson}</pre>}
        </Card>
      </Col>
    </Row>
  );
}

function ChannelEditor(props: SharedProps & {
  channels: ChannelDefinition[];
  events: EventDefinition[];
  focusKey?: string;
  onDirtyChange?: (dirty: boolean) => void;
  saveTabId?: string;
  saveLabel?: string;
}) {
  const { identity, locale, channels, events } = props;
  const [draft, setDraft] = useState<ChannelDefinition>(newChannel());
  const [baseline, setBaseline] = useState<string>('');
  const [problems, setProblems] = useState<ValidationProblem[]>([]);
  const [detail, setDetail] = useState<string>('');
  const [optionsText, setOptionsText] = useState<string>('{}');
  const [mappingsText, setMappingsText] = useState<string>('[]');
  const focusApplied = useRef<string | undefined>(undefined);

  const snapshot = (channel: ChannelDefinition, options: string, mappings: string) =>
    JSON.stringify({ channel, options, mappings });

  const select = useCallback((channel: ChannelDefinition) => {
    const copy = JSON.parse(JSON.stringify(channel)) as ChannelDefinition;
    const options = JSON.stringify(copy.options ?? {}, null, 2);
    const mappings = JSON.stringify(copy.payloadMappings ?? [], null, 2);
    setDraft(copy);
    setOptionsText(options);
    setMappingsText(mappings);
    setBaseline(snapshot(copy, options, mappings));
    setProblems([]);
    setDetail('');
  }, []);

  // Mở từ Design model: chọn đúng definition theo refKey; chưa có thì
  // draft sẵn key đó để deploy (dirty = chưa deploy).
  useEffect(() => {
    if (!props.focusKey || focusApplied.current === props.focusKey) return;
    const found = channels.find((c) => c.key === props.focusKey);
    if (found) {
      focusApplied.current = props.focusKey;
      select(found);
    } else if (channels.length > 0) {
      focusApplied.current = props.focusKey;
      setDraft({ ...newChannel(), key: props.focusKey, name: props.focusKey });
      setOptionsText('{}');
      setMappingsText('[]');
      setBaseline('');
    }
  }, [channels, props.focusKey, select]);

  const { onDirtyChange } = props;
  useEffect(() => {
    if (!baseline) {
      onDirtyChange?.(Boolean(props.focusKey));
      return;
    }
    onDirtyChange?.(snapshot(draft, optionsText, mappingsText) !== baseline);
  }, [draft, optionsText, mappingsText, baseline, onDirtyChange, props.focusKey]);

  const currentDraft = (): ChannelDefinition | null => {
    try {
      return {
        ...draft,
        options: JSON.parse(optionsText || '{}') as Record<string, string>,
        payloadMappings: JSON.parse(mappingsText || '[]'),
      };
    } catch {
      props.setError(t(locale, 'Options/payload mappings không phải JSON hợp lệ.',
        'Options/payload mappings are not valid JSON.'));
      return null;
    }
  };

  const deployCore = async () => {
    const definition = currentDraft();
    if (!definition) {
      throw new Error(t(locale,
        'Options/payload mappings không phải JSON hợp lệ.',
        'Options/payload mappings are not valid JSON.'));
    }
    const local = validateChannel(definition);
    setProblems(local);
    if (local.length > 0) {
      throw new Error(local.map((p) => p.description).join('; '));
    }
    const deployed = await eventApi.deployChannel(identity, definition);
    props.setNotice(t(locale,
      `Đã deploy channel ${deployed.key} v${deployed.version} (${deployed.engineStatus}).`,
      `Deployed channel ${deployed.key} v${deployed.version} (${deployed.engineStatus}).`));
    props.setError(null);
    select(deployed);
    await props.refresh();
  };
  useSaveAllRegistration(props.saveTabId, props.saveLabel ?? 'Channel',
    !baseline ? Boolean(props.focusKey)
      : snapshot(draft, optionsText, mappingsText) !== baseline,
    deployCore);
  const deploy = async () => {
    try {
      await deployCore();
    } catch (e) {
      const definition = currentDraft();
      if (definition && validateChannel(definition).length === 0) {
        props.setError(describeError(e));
      }
    }
  };

  const textField = (label: string, value: string | undefined,
    onChange: (value: string) => void, ariaLabel?: string,
    placeholder?: string) => (
    <Col span={8}>
      <label>{label}</label>
      <Input value={value ?? ''} aria-label={ariaLabel ?? label}
        placeholder={placeholder}
        onChange={(e) => onChange(e.target.value)} />
    </Col>
  );

  // Structured broker option fields, kept in sync with the options JSON
  // textarea below (custom.* properties etc. stay editable as JSON).
  const parsedOptions = (): Record<string, string> => {
    try {
      return JSON.parse(optionsText || '{}') as Record<string, string>;
    } catch {
      return {};
    }
  };
  const optionField = (label: string, name: string, placeholder?: string) => textField(label,
    parsedOptions()[name] ?? '', (value) => {
      const next = { ...parsedOptions() };
      if (value.trim()) {
        next[name] = value;
      } else {
        delete next[name];
      }
      setOptionsText(JSON.stringify(next, null, 2));
    }, `Option ${name}`, placeholder);

  const brokerFields = () => {
    if (draft.type === 'kafka' && draft.direction === 'inbound') {
      return (<>
        {optionField('Group ID', 'groupId', t(locale, 'trống = key-tenant', 'blank = key-tenant'))}
        {optionField('Topic pattern', 'topicPattern')}
        {optionField('Client ID prefix', 'clientIdPrefix')}
        {optionField('Concurrency', 'concurrency')}
        {optionField('Partition field', 'partitionOutputName')}
        {optionField('Offset field', 'offsetOutputName')}
        {optionField('Retry attempts', 'retryAttempts', 'non-blocking')}
        {optionField('Retry topic suffix', 'retryTopicSuffix')}
        {optionField('Dead-letter topic suffix', 'deadLetterTopicSuffix')}
        {optionField('Retry backoff', 'retryBackoffDelay', 'ms')}
        {optionField('Auto-create topics', 'autoCreateTopics', 'true/false')}
      </>);
    }
    if (draft.type === 'kafka') {
      return (<>
        {optionField(t(locale, 'Record key field', 'Record key field'), 'recordKeyField')}
        {optionField('Record key fixed', 'recordKeyFixed')}
        {optionField('Partition field', 'partitionField')}
        {optionField('Partition round-robin', 'partitionRoundRobin', 'true/false')}
      </>);
    }
    if (draft.type === 'rabbitmq' && draft.direction === 'inbound') {
      return (<>
        {optionField('Concurrency', 'concurrency')}
        {optionField('Exclusive', 'exclusive', 'true/false')}
        {optionField('Priority', 'priority')}
        {optionField('Ack mode', 'ackMode', 'AUTO/MANUAL/NONE')}
        {optionField('Durable queue', 'durable', 'true/false')}
      </>);
    }
    if (draft.type === 'rabbitmq') {
      return (<>
        {optionField('Exchange', 'exchange')}
        {optionField('Exchange type', 'exchangeType', 'direct/topic/fanout')}
        {optionField('Routing key', 'routingKey')}
        {optionField('Declare queue', 'declareQueue', 'true/false')}
      </>);
    }
    if (draft.type === 'jms' && draft.direction === 'inbound') {
      return (<>
        {optionField('Concurrency', 'concurrency')}
        {optionField('Message selector', 'selector')}
        {optionField('Subscription', 'subscription')}
      </>);
    }
    if (draft.type === 'sqs') {
      return (<>
        {optionField('Region', 'region', 'eu-west-1')}
        {optionField('Endpoint', 'endpoint', 'LocalStack http://localhost:4566')}
        {optionField('Credentials', 'credentialsSecretRef', 'secret://…')}
        {draft.direction === 'inbound' && (<>
          {optionField('Max messages', 'maxMessages', '1–10')}
          {optionField('Wait (s)', 'waitTimeSeconds', '0–20')}
          {optionField('Visibility (s)', 'visibilityTimeoutSeconds')}
          {optionField('Deletion', 'deletionPolicy', 'onSuccess/always/never')}
        </>)}
        {optionField('FIFO group', 'messageGroupId')}
        {optionField('Poll (ms)', 'pollIntervalMs')}
      </>);
    }
    if (draft.type === 'sns') {
      return (<>
        {optionField('Region', 'region', 'eu-west-1')}
        {optionField('Endpoint', 'endpoint', 'LocalStack http://localhost:4566')}
        {optionField('Credentials', 'credentialsSecretRef', 'secret://…')}
        {optionField('Subject', 'subject')}
        {optionField('FIFO group', 'messageGroupId')}
      </>);
    }
    if (draft.type === 'email') {
      return (<>
        {optionField(draft.direction === 'inbound' ? 'IMAP host' : 'SMTP host', 'host')}
        {optionField('Port', 'port')}
        {optionField('Username', 'username')}
        {optionField('Password', 'passwordSecretRef', 'secret://…')}
        {optionField('SSL', 'ssl', 'true/false')}
        {draft.direction === 'outbound'
          ? (<>
            {optionField('From', 'from')}
            {optionField('Subject', 'subject')}
            {optionField('STARTTLS', 'startTls', 'true/false')}
          </>)
          : (<>
            {optionField('Max messages', 'maxMessages')}
            {optionField('Only unseen', 'onlyUnseen', 'true/false')}
            {optionField('Mark seen', 'markSeen', 'true/false')}
            {optionField('Poll (ms)', 'pollIntervalMs')}
          </>)}
      </>);
    }
    if (draft.type === 'camel') {
      const component = parsedOptions().component ?? 'file';
      return (<>
        <Col span={8}>
          <label>Component</label>
          <Select value={component} style={{ width: '100%' }}
            aria-label="Camel component"
            options={CAMEL_COMPONENTS.map((v) => ({ value: v, label: v }))}
            onChange={(value) => {
              const next = { ...parsedOptions(), component: value };
              setOptionsText(JSON.stringify(next, null, 2));
            }} />
        </Col>
        {component === 'file' && (<>
          {optionField('Poll (ms)', 'pollIntervalMs')}
          {optionField('Noop', 'noop', 'true/false')}
          {optionField('Include', 'includePattern', 'regex')}
          {optionField('File name', 'fileName', '{eventKey}-{timestamp}.json')}
        </>)}
        {component === 'sql' && (<>
          {optionField('JDBC URL', 'jdbcUrl', 'jdbc:…')}
          {optionField('JDBC user', 'jdbcUsername')}
          {optionField('JDBC password', 'jdbcPasswordSecretRef', 'secret://…')}
          {draft.direction === 'inbound'
            ? (<>
              {optionField('SQL query', 'sqlQuery', 'select …')}
              {optionField('On consume', 'onConsume', 'update …')}
              {optionField('Dedup column', 'dedupColumn')}
              {optionField('Poll (ms)', 'pollIntervalMs')}
            </>)
            : optionField('SQL statement', 'sqlStatement', 'insert … (:#payloadJson)')}
        </>)}
        {(component === 'ftp' || component === 'sftp') && (<>
          {optionField('Host', 'host')}
          {optionField('Username', 'username')}
          {optionField('Password', 'passwordSecretRef', 'secret://…')}
        </>)}
        {component === 'azureServiceBus' && (
          optionField('Connection', 'connectionStringSecretRef', 'secret://…')
        )}
      </>);
    }
    return null;
  };

  return (
    <Row gutter={16}>
      <Col span={8}>
        <Card title={<span><ApiOutlined aria-hidden /> Channels</span>}
          extra={(
            <IconBtn label={t(locale, 'Tạo channel mới', 'New channel')}
              onClick={() => select(newChannel())}>
              <PlusOutlined />
            </IconBtn>
          )}>
          <Table size="small" pagination={false} rowKey="key" dataSource={channels}
            locale={{ emptyText: t(locale, 'Chưa có channel.', 'No channels.') }}
            onRow={(record) => ({ onClick: () => select(record) })}
            columns={[
              { title: 'Key', dataIndex: 'key' },
              { title: t(locale, 'Loại', 'Type'), dataIndex: 'type', width: 90 },
              { title: t(locale, 'Chiều', 'Direction'), dataIndex: 'direction', width: 90 },
              {
                title: 'Engine', dataIndex: 'engineStatus', width: 110,
                render: (value: string) => engineTag(value),
              },
            ]} />
        </Card>
      </Col>
      <Col span={16}>
        <Card title={<span>{draft.key || 'Channel'}
          <Hint text={t(locale, 'Pipeline: serializer, nhận diện event/tenant, auth secret://, broker options.',
            'Pipeline: serializer, event/tenant detection, secret:// auth, broker options.')} /></span>}>
          <Problems problems={problems} />
          <Row gutter={8}>
            {textField('Key', draft.key, (v) => setDraft({ ...draft, key: v }), 'Channel key')}
            {textField(t(locale, 'Tên', 'Name'), draft.name,
              (v) => setDraft({ ...draft, name: v }), 'Channel name')}
            <Col span={8}>
              <label>{t(locale, 'Chiều', 'Direction')}</label>
              <Select value={draft.direction} style={{ width: '100%' }}
                options={['inbound', 'outbound'].map((v) => ({ value: v, label: v }))}
                onChange={(direction) => setDraft({ ...draft, direction })} />
            </Col>
            <Col span={8}>
              <label>{t(locale, 'Loại', 'Type')}</label>
              <Select value={draft.type} style={{ width: '100%' }}
                options={CHANNEL_TYPES.map((v) => ({ value: v, label: v }))}
                onChange={(type) => setDraft({ ...draft, type })} />
            </Col>
            <Col span={8}>
              <label>Event key</label>
              <Select value={draft.eventKey} style={{ width: '100%' }} allowClear
                options={events.map((e) => ({ value: e.key, label: e.key }))}
                onChange={(eventKey) => setDraft({ ...draft, eventKey })} />
            </Col>
            {textField('Destination', draft.destination,
              (v) => setDraft({ ...draft, destination: v }), undefined,
              'topic/queue/ARN/folder/dir')}
            <Col span={8}>
              <label>Format</label>
              <Select value={draft.format ?? 'json'} style={{ width: '100%' }}
                options={['json', 'xml'].map((v) => ({ value: v, label: v }))}
                onChange={(format) => setDraft({ ...draft, format })} />
            </Col>
            <Col span={8}>
              <label>{t(locale, 'Nhận diện event', 'Event detection')}</label>
              <Select value={draft.eventKeyDetectionMode ?? 'fixed'}
                style={{ width: '100%' }}
                options={DETECTION_MODES.map((v) => ({ value: v, label: v }))}
                onChange={(eventKeyDetectionMode) =>
                  setDraft({ ...draft, eventKeyDetectionMode })} />
            </Col>
            {textField(t(locale, 'Giá trị event', 'Event value'),
              draft.eventKeyDetectionValue,
              (v) => setDraft({ ...draft, eventKeyDetectionValue: v }))}
            <Col span={8}>
              <label>{t(locale, 'Nhận diện tenant', 'Tenant detection')}</label>
              <Select value={draft.tenantDetectionMode ?? 'fixed'}
                style={{ width: '100%' }}
                options={DETECTION_MODES.map((v) => ({ value: v, label: v }))}
                onChange={(tenantDetectionMode) =>
                  setDraft({ ...draft, tenantDetectionMode })} />
            </Col>
            {textField(t(locale, 'Giá trị tenant', 'Tenant value'),
              draft.tenantDetectionValue,
              (v) => setDraft({ ...draft, tenantDetectionValue: v }))}
            <Col span={8}>
              <label>Auth</label>
              <Select value={draft.authMode ?? 'none'} style={{ width: '100%' }}
                options={['none', 'apiKey', 'hmac'].map((v) => ({ value: v, label: v }))}
                onChange={(authMode) => setDraft({ ...draft, authMode })} />
            </Col>
            {textField('Secret ref', draft.authSecretRef,
              (v) => setDraft({ ...draft, authSecretRef: v }), undefined, 'secret://…')}
            {textField('Auth header', draft.authHeader,
              (v) => setDraft({ ...draft, authHeader: v }))}
          </Row>
          {brokerFields() && (
            <Row gutter={8} style={{ marginTop: 8 }}>{brokerFields()}</Row>
          )}
          <Row gutter={8} style={{ marginTop: 8 }}>
            <Col span={12}>
              <label>Options JSON<Hint text="url, custom.*…" /></label>
              <Input.TextArea rows={4} value={optionsText} aria-label="Channel options"
                onChange={(e) => setOptionsText(e.target.value)} />
            </Col>
            <Col span={12}>
              <label>Payload mapping JSON</label>
              <Input.TextArea rows={4} value={mappingsText}
                aria-label="Payload mappings"
                onChange={(e) => setMappingsText(e.target.value)} />
            </Col>
          </Row>
          <Space style={{ marginTop: 12 }} wrap>
            <Button icon={<CheckCircleOutlined />} onClick={async () => {
              const definition = currentDraft();
              if (!definition) return;
              try {
                const result = await eventApi.validateChannel(identity, definition);
                setProblems(result.validations);
                if (result.valid) {
                  props.setNotice(t(locale, 'Hợp lệ.', 'Valid.'));
                }
              } catch (e) {
                props.setError(describeError(e));
              }
            }}>Validate</Button>
            <Button type="primary" icon={<RocketOutlined />}
              onClick={() => void deploy()}>Deploy</Button>
            <IconBtn label="Test connection" onClick={async () => {
              try {
                const result = await eventApi.testConnection(identity, draft.key);
                setDetail(`${t(locale, 'Test connection', 'Test connection')}: `
                  + `${String(result.status ?? '')} — ${String(result.detail ?? '')}\n`
                  + JSON.stringify(result, null, 2));
              } catch (e) {
                props.setError(describeError(e));
              }
            }}><ApiOutlined /></IconBtn>
            <IconBtn label=".channel JSON" onClick={async () => {
              try {
                const json = await eventApi.channelEngineJson(identity, draft.key);
                setDetail(JSON.stringify(json, null, 2));
              } catch (e) {
                props.setError(describeError(e));
              }
            }}><CodeOutlined /></IconBtn>
            <IconBtn label={t(locale, 'Xóa channel', 'Delete channel')} danger onClick={async () => {
              try {
                await eventApi.deleteChannel(identity, draft.key);
                props.setNotice(t(locale, `Đã xóa channel ${draft.key}.`,
                  `Deleted channel ${draft.key}.`));
                await props.refresh();
              } catch (e) {
                props.setError(describeError(e));
              }
            }}><DeleteOutlined /></IconBtn>
          </Space>
          {detail && <pre style={{ marginTop: 12 }}>{detail}</pre>}
        </Card>
      </Col>
    </Row>
  );
}

function MappingEditor(props: SharedProps & {
  mappings: MappingDefinition[];
  events: EventDefinition[];
  channels: ChannelDefinition[];
}) {
  const { identity, locale, mappings, events, channels } = props;
  const [draft, setDraft] = useState<MappingDefinition>(newMapping());
  const [problems, setProblems] = useState<ValidationProblem[]>([]);
  const [snippet, setSnippet] = useState<string>('');

  const select = (mapping: MappingDefinition) => {
    setDraft(JSON.parse(JSON.stringify(mapping)) as MappingDefinition);
    setProblems([]);
    setSnippet('');
  };

  return (
    <Row gutter={16}>
      <Col span={8}>
        <Card title={<span><BranchesOutlined aria-hidden /> Mappings
          <Hint text={t(locale,
            'Panel mapping độc lập: chưa gắn vào BPMN/CMMN editor (editor đầy đủ chưa có). XML snippet sinh ra dùng được trong model.',
            'Standalone mapping panel: not yet embedded in the BPMN/CMMN editors. The generated XML snippet is usable in models.')} /></span>}
          extra={(
            <IconBtn label={t(locale, 'Tạo mapping mới', 'New mapping')}
              onClick={() => select(newMapping())}>
              <PlusOutlined />
            </IconBtn>
          )}>
          <Table size="small" pagination={false} rowKey="key" dataSource={mappings}
            locale={{ emptyText: t(locale, 'Chưa có mapping.', 'No mappings.') }}
            onRow={(record) => ({ onClick: () => select(record) })}
            columns={[
              { title: 'Key', dataIndex: 'key' },
              { title: 'Scope', dataIndex: 'scope', width: 110 },
              { title: 'Event', dataIndex: 'eventKey', width: 110 },
            ]} />
        </Card>
      </Col>
      <Col span={16}>
        <Card title={draft.key || 'Mapping'}>
          <Problems problems={problems} />
          <Row gutter={8}>
            <Col span={6}>
              <label>Key</label>
              <Input value={draft.key} aria-label="Mapping key"
                onChange={(e) => setDraft({ ...draft, key: e.target.value })} />
            </Col>
            <Col span={6}>
              <label>{t(locale, 'Tên', 'Name')}</label>
              <Input value={draft.name}
                onChange={(e) => setDraft({ ...draft, name: e.target.value })} />
            </Col>
            <Col span={6}>
              <label>Scope</label>
              <Select value={draft.scope} style={{ width: '100%' }}
                options={MAPPING_SCOPES.map((v) => ({ value: v, label: v }))}
                onChange={(scope) => setDraft({ ...draft, scope })} />
            </Col>
            <Col span={6}>
              <label>Event</label>
              <Select value={draft.eventKey} style={{ width: '100%' }}
                options={events.map((e) => ({ value: e.key, label: e.key }))}
                onChange={(eventKey) => setDraft({ ...draft, eventKey })} />
            </Col>
            <Col span={6} style={{ marginTop: 8 }}>
              <label>Channel</label>
              <Select value={draft.channelKey} style={{ width: '100%' }} allowClear
                options={channels.map((c) => ({ value: c.key, label: c.key }))}
                onChange={(channelKey) => setDraft({ ...draft, channelKey })} />
            </Col>
          </Row>
          <Table size="small" pagination={false} rowKey={(_, index) => String(index)}
            style={{ marginTop: 12 }} locale={{ emptyText: t(locale, 'Chưa có dòng.', 'No rows.') }}
            dataSource={draft.mappings}
            columns={[
              {
                title: 'Field',
                render: (_, entry, index) => (
                  <Input value={entry.payloadField}
                    onChange={(e) => {
                      const entries = [...draft.mappings];
                      entries[index] = { ...entry, payloadField: e.target.value };
                      setDraft({ ...draft, mappings: entries });
                    }} />
                ),
              },
              {
                title: 'Variable', width: 160,
                render: (_, entry, index) => (
                  <Input value={entry.variable ?? ''}
                    onChange={(e) => {
                      const entries = [...draft.mappings];
                      entries[index] = { ...entry, variable: e.target.value };
                      setDraft({ ...draft, mappings: entries });
                    }} />
                ),
              },
              {
                title: t(locale, 'Chiều', 'Direction'), width: 140,
                render: (_, entry, index) => (
                  <Select value={entry.direction} style={{ width: '100%' }}
                    options={['in', 'out', 'correlation']
                      .map((v) => ({ value: v, label: v }))}
                    onChange={(direction) => {
                      const entries = [...draft.mappings];
                      entries[index] = { ...entry, direction };
                      setDraft({ ...draft, mappings: entries });
                    }} />
                ),
              },
              {
                title: 'Expression', width: 200,
                render: (_, entry, index) => (
                  <Input value={entry.expression ?? ''} placeholder="${loanId}"
                    onChange={(e) => {
                      const entries = [...draft.mappings];
                      entries[index] = { ...entry, expression: e.target.value };
                      setDraft({ ...draft, mappings: entries });
                    }} />
                ),
              },
              {
                title: '', width: 60,
                render: (_, _entry, index) => (
                  <Button size="small" danger onClick={() => setDraft({
                    ...draft,
                    mappings: draft.mappings.filter((_, i) => i !== index),
                  })} aria-label={t(locale, 'Xóa dòng', 'Delete row')}><DeleteOutlined /></Button>
                ),
              },
            ]} />
          <Space style={{ marginTop: 12 }} wrap>
            <Button icon={<BranchesOutlined />} onClick={() => {
              const event = events.find((e) => e.key === draft.eventKey);
              setDraft({ ...draft, mappings: defaultMappings(event, draft.scope) });
            }}>{t(locale, 'Sinh từ event', 'From event')}</Button>
            <Button icon={<PlusOutlined />} onClick={() => setDraft({
              ...draft,
              mappings: [...draft.mappings,
                { payloadField: '', variable: '', direction: 'in', type: 'string' }],
            })}>{t(locale, 'Dòng', 'Row')}</Button>
            <Button type="primary" icon={<RocketOutlined />} onClick={async () => {
              const local = validateMapping(draft);
              setProblems(local);
              if (local.length > 0) return;
              try {
                const deployed = await eventApi.deployMapping(identity, draft);
                props.setNotice(t(locale,
                  `Đã deploy mapping ${deployed.key} v${deployed.version}.`,
                  `Deployed mapping ${deployed.key} v${deployed.version}.`));
                props.setError(null);
                await props.refresh();
              } catch (e) {
                props.setError(describeError(e));
              }
            }}>Deploy</Button>
            <Button icon={<CodeOutlined />} onClick={async () => {
              try {
                setSnippet(await eventApi.mappingXmlSnippet(identity, draft.key));
              } catch (e) {
                props.setError(describeError(e));
              }
            }}>XML</Button>
          </Space>
          {snippet && <pre style={{ marginTop: 12 }}>{snippet}</pre>}
        </Card>
      </Col>
    </Row>
  );
}

function RuntimePanel(props: SharedProps & {
  events: EventDefinition[];
  channels: ChannelDefinition[];
  auditRows: AuditRow[];
}) {
  const { identity, locale, events, channels, auditRows } = props;
  const [mode, setMode] = useState<'publish' | 'send'>('publish');
  const [channelKey, setChannelKey] = useState<string>('loanInternalInbound');
  const [eventKey, setEventKey] = useState<string>('loanApproved');
  const [payloadText, setPayloadText] = useState<string>('');
  const [dedupKey, setDedupKey] = useState<string>('');
  const [result, setResult] = useState<PublishResult | null>(null);
  const [deployed, setDeployed] = useState<string>('');

  const channelOptions = useMemo(
    () => channels
      .filter((c) => (mode === 'publish' ? c.direction === 'inbound'
        : c.direction === 'outbound'))
      .map((c) => ({ value: c.key, label: `${c.key} (${c.type})` })),
    [channels, mode]);

  useEffect(() => {
    const event = events.find((e) => e.key === eventKey);
    setPayloadText(JSON.stringify(samplePayload(event), null, 2));
  }, [eventKey, events]);

  const run = async () => {
    let payload: Record<string, unknown>;
    try {
      payload = JSON.parse(payloadText || '{}') as Record<string, unknown>;
    } catch {
      props.setError(t(locale, 'Payload không phải JSON hợp lệ.',
        'Payload is not valid JSON.'));
      return;
    }
    try {
      const publishResult = mode === 'publish'
        ? await eventApi.publish(identity, channelKey, eventKey, payload,
          dedupKey || undefined)
        : await eventApi.send(identity, channelKey, eventKey, payload,
          dedupKey || undefined);
      setResult(publishResult);
      props.setError(null);
      await props.refresh();
    } catch (e) {
      props.setError(describeError(e));
    }
  };

  return (
    <Row gutter={16}>
      <Col span={10}>
        <Card title={<span><SendOutlined aria-hidden /> Publish / Send</span>}>
          <Row gutter={8}>
            <Col span={12}>
              <label>{t(locale, 'Chế độ', 'Mode')}</label>
              <Select value={mode} style={{ width: '100%' }}
                options={[
                  { value: 'publish', label: t(locale, 'Publish (inbound)', 'Publish (inbound)') },
                  { value: 'send', label: t(locale, 'Send (outbound)', 'Send (outbound)') },
                ]}
                onChange={(value) => {
                  setMode(value);
                  setChannelKey(value === 'publish'
                    ? 'loanInternalInbound' : 'loanInternalOutbound');
                }} />
            </Col>
            <Col span={12}>
              <label>Channel</label>
              <Select value={channelKey} style={{ width: '100%' }}
                options={channelOptions}
                onChange={(value) => setChannelKey(value)} />
            </Col>
            <Col span={12} style={{ marginTop: 8 }}>
              <label>Event</label>
              <Select value={eventKey} style={{ width: '100%' }}
                options={events.map((e) => ({ value: e.key, label: e.key }))}
                onChange={(value) => setEventKey(value)} />
            </Col>
            <Col span={12} style={{ marginTop: 8 }}>
              <label>Dedup key<Hint text="Idempotency key." /></label>
              <Input value={dedupKey} onChange={(e) => setDedupKey(e.target.value)} />
            </Col>
          </Row>
          <label style={{ display: 'block', marginTop: 8 }}>Payload JSON</label>
          <Input.TextArea rows={6} value={payloadText} aria-label="Publish payload"
            onChange={(e) => setPayloadText(e.target.value)} />
          <Space style={{ marginTop: 12 }}>
            <Button type="primary" icon={<SendOutlined />}
              onClick={() => void run()}>
              {mode === 'publish' ? 'Publish' : 'Send'}
            </Button>
            <Button onClick={async () => {
              try {
                setDeployed(JSON.stringify(
                  await eventApi.deployed(identity), null, 2));
              } catch (e) {
                props.setError(describeError(e));
              }
            }}>{t(locale, 'Engine', 'Engine')}</Button>
          </Space>
          {result && (
            <Alert style={{ marginTop: 12 }}
              type={result.status === 'FAILED' ? 'error' : 'success'} showIcon
              message={`${result.status} — ${result.eventKey} via ${result.channelKey}`
                + ` (audit #${result.auditId})`
                + (result.error ? `: ${result.error}` : '')} />
          )}
          {deployed && <pre style={{ marginTop: 12 }}>{deployed}</pre>}
        </Card>
      </Col>
      <Col span={14}>
        <Card title="Audit">
          <Table size="small" pagination={{ pageSize: 10 }} rowKey="id"
            locale={{ emptyText: t(locale, 'Chưa có audit.', 'No audit rows.') }}
            dataSource={auditRows}
            columns={[
              { title: '#', dataIndex: 'id', width: 50 },
              { title: 'Event', dataIndex: 'eventKey', width: 120 },
              { title: 'Channel', dataIndex: 'channelKey', width: 150 },
              { title: t(locale, 'Chiều', 'Direction'), dataIndex: 'direction', width: 90 },
              {
                title: t(locale, 'Trạng thái', 'Status'), dataIndex: 'status', width: 110,
                render: (value: string) => (
                  <span><span className={`status-dot ${value === 'FAILED' || value === 'REJECTED' ? 'new'
                    : value === 'DUPLICATE' ? 'dirty' : 'clean'}`}
                    role="img" aria-label={value} title={value} /> {value}</span>
                ),
              },
              {
                title: 'Correlation', dataIndex: 'correlationValuesJson',
                ellipsis: true,
              },
              { title: t(locale, 'Nguồn', 'Source'), dataIndex: 'source', width: 80 },
              { title: t(locale, 'Lỗi', 'Error'), dataIndex: 'error', ellipsis: true },
            ]} />
        </Card>
      </Col>
    </Row>
  );
}
