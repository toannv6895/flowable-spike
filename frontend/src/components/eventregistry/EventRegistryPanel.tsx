import { useCallback, useEffect, useMemo, useState } from 'react';
import {
  Alert, Button, Card, Checkbox, Col, Input, Row, Select, Space, Table, Tabs, Tag,
} from 'antd';
import { Identity } from '../../api/types';
import { eventApi, EventApiError } from './api';
import {
  CHANNEL_TYPES, defaultMappings, DETECTION_MODES, MAPPING_SCOPES, newChannel,
  newEvent, newMapping, PAYLOAD_TYPES, samplePayload, validateChannel,
  validateEvent, validateMapping,
} from './logic';
import {
  AuditRow, ChannelDefinition, EventDefinition, MappingDefinition,
  PublishResult, ValidationProblem,
} from './types';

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
  const color = status === 'DEPLOYED' ? 'green'
    : status === 'CONFIG_ONLY' ? 'orange'
      : status === 'FAILED' ? 'red' : 'blue';
  return <Tag color={color}>{status ?? '—'}</Tag>;
}

/**
 * Tab Event & Channel tự chứa (dễ merge với Design shell): editor event
 * fields, editor channel pipeline, mapping BPMN/CMMN độc lập, test publish
 * nội bộ + audit. Cần quyền access-events/access-channels trong identity.
 */
export function EventRegistryPanel({ identity }: { identity: Identity }) {
  const [locale, setLocale] = useState<Locale>('vi');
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
          {t(locale, 'Event & Channel', 'Event & Channel')}
        </h2>
        <Space>
          <Button size="small" type={locale === 'vi' ? 'primary' : 'default'}
            onClick={() => setLocale('vi')}>VI</Button>
          <Button size="small" type={locale === 'en' ? 'primary' : 'default'}
            onClick={() => setLocale('en')}>EN</Button>
          <Button size="small" onClick={() => void refresh()}>
            {t(locale, 'Tải lại', 'Refresh')}
          </Button>
        </Space>
      </Row>
      <p className="muted">
        {t(locale,
          'Event = cấu trúc dữ liệu, Channel = đường ống vận chuyển. Cần quyền access-events và access-channels trong identity bar.',
          'Event = data structure, Channel = transport pipeline. Requires access-events and access-channels in the identity bar.')}
      </p>
      {error && <Alert type="error" showIcon message={error} style={{ marginBottom: 12 }} />}
      {notice && <Alert type="success" showIcon message={notice} style={{ marginBottom: 12 }} />}
      <Tabs
        items={[
          {
            key: 'events',
            label: t(locale, 'Events', 'Events'),
            children: <EventEditor {...shared} events={events} />,
          },
          {
            key: 'channels',
            label: t(locale, 'Channels', 'Channels'),
            children: <ChannelEditor {...shared} channels={channels} events={events} />,
          },
          {
            key: 'mapping',
            label: t(locale, 'Mapping BPMN/CMMN', 'BPMN/CMMN mapping'),
            children: (
              <MappingEditor {...shared} mappings={mappings}
                events={events} channels={channels} />
            ),
          },
          {
            key: 'runtime',
            label: t(locale, 'Test publish & Audit', 'Test publish & Audit'),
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

function EventEditor(props: SharedProps & { events: EventDefinition[] }) {
  const { identity, locale, events } = props;
  const [draft, setDraft] = useState<EventDefinition>(newEvent());
  const [problems, setProblems] = useState<ValidationProblem[]>([]);
  const [engineJson, setEngineJson] = useState<string>('');

  const select = (event: EventDefinition) => {
    setDraft(JSON.parse(JSON.stringify(event)) as EventDefinition);
    setProblems([]);
    setEngineJson('');
  };

  const deploy = async () => {
    const local = validateEvent(draft);
    setProblems(local);
    if (local.length > 0) return;
    try {
      const deployed = await eventApi.deployEvent(identity, draft);
      props.setNotice(t(locale,
        `Đã deploy event ${deployed.key} version ${deployed.version} (${deployed.engineStatus}).`,
        `Deployed event ${deployed.key} version ${deployed.version} (${deployed.engineStatus}).`));
      props.setError(null);
      setDraft(deployed);
      await props.refresh();
    } catch (e) {
      props.setError(describeError(e));
    }
  };

  const validate = async () => {
    try {
      const result = await eventApi.validateEvent(identity, draft);
      setProblems(result.validations);
      if (result.valid) {
        props.setNotice(t(locale, 'Event hợp lệ.', 'Event is valid.'));
      }
    } catch (e) {
      props.setError(describeError(e));
    }
  };

  return (
    <Row gutter={16}>
      <Col span={8}>
        <Card title={t(locale, 'Danh sách event', 'Events')}
          extra={<Button size="small" onClick={() => select(newEvent())}>
            {t(locale, 'Tạo mới', 'New')}</Button>}>
          <Table size="small" pagination={false} rowKey="key" dataSource={events}
            onRow={(record) => ({ onClick: () => select(record) })}
            columns={[
              { title: 'Key', dataIndex: 'key' },
              { title: 'Version', dataIndex: 'version', width: 70 },
              {
                title: 'Engine', dataIndex: 'engineStatus', width: 110,
                render: (value: string) => engineTag(value),
              },
            ]} />
        </Card>
      </Col>
      <Col span={16}>
        <Card title={t(locale, 'Editor event', 'Event editor')}>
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
            style={{ marginTop: 12 }}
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
                title: 'DataDictionary', width: 150,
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
                  })}>×</Button>
                ),
              },
            ]} />
          <Space style={{ marginTop: 12 }} wrap>
            <Button onClick={() => setDraft({
              ...draft,
              fields: [...draft.fields, { name: 'newField', type: 'string' }],
            })}>{t(locale, 'Thêm field', 'Add field')}</Button>
            <Button onClick={() => void validate()}>
              {t(locale, 'Validate', 'Validate')}</Button>
            <Button type="primary" onClick={() => void deploy()}>
              {t(locale, 'Deploy version mới', 'Deploy new version')}</Button>
            <Button onClick={async () => {
              try {
                const json = await eventApi.eventEngineJson(identity, draft.key);
                setEngineJson(JSON.stringify(json, null, 2));
              } catch (e) {
                props.setError(describeError(e));
              }
            }}>{t(locale, 'Xem .event JSON', 'View .event JSON')}</Button>
            <Button danger onClick={async () => {
              try {
                await eventApi.deleteEvent(identity, draft.key);
                props.setNotice(t(locale, `Đã xóa event ${draft.key}.`,
                  `Deleted event ${draft.key}.`));
                await props.refresh();
              } catch (e) {
                props.setError(describeError(e));
              }
            }}>{t(locale, 'Xóa', 'Delete')}</Button>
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
}) {
  const { identity, locale, channels, events } = props;
  const [draft, setDraft] = useState<ChannelDefinition>(newChannel());
  const [problems, setProblems] = useState<ValidationProblem[]>([]);
  const [detail, setDetail] = useState<string>('');
  const [optionsText, setOptionsText] = useState<string>('{}');
  const [mappingsText, setMappingsText] = useState<string>('[]');

  const select = (channel: ChannelDefinition) => {
    const copy = JSON.parse(JSON.stringify(channel)) as ChannelDefinition;
    setDraft(copy);
    setOptionsText(JSON.stringify(copy.options ?? {}, null, 2));
    setMappingsText(JSON.stringify(copy.payloadMappings ?? [], null, 2));
    setProblems([]);
    setDetail('');
  };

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

  const deploy = async () => {
    const definition = currentDraft();
    if (!definition) return;
    const local = validateChannel(definition);
    setProblems(local);
    if (local.length > 0) return;
    try {
      const deployed = await eventApi.deployChannel(identity, definition);
      props.setNotice(t(locale,
        `Đã deploy channel ${deployed.key} version ${deployed.version} (${deployed.engineStatus}).`,
        `Deployed channel ${deployed.key} version ${deployed.version} (${deployed.engineStatus}).`));
      props.setError(null);
      select(deployed);
      await props.refresh();
    } catch (e) {
      props.setError(describeError(e));
    }
  };

  const textField = (label: string, value: string | undefined,
    onChange: (value: string) => void, ariaLabel?: string) => (
    <Col span={8}>
      <label>{label}</label>
      <Input value={value ?? ''} aria-label={ariaLabel ?? label}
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
  const optionField = (label: string, name: string) => textField(label,
    parsedOptions()[name] ?? '', (value) => {
      const next = { ...parsedOptions() };
      if (value.trim()) {
        next[name] = value;
      } else {
        delete next[name];
      }
      setOptionsText(JSON.stringify(next, null, 2));
    }, `Option ${name}`);

  const brokerFields = () => {
    if (draft.type === 'kafka' && draft.direction === 'inbound') {
      return (<>
        {optionField(t(locale, 'Group ID (trống = key-tenant)', 'Group ID (blank = key-tenant)'), 'groupId')}
        {optionField('Topic pattern', 'topicPattern')}
        {optionField('Client ID prefix', 'clientIdPrefix')}
        {optionField('Concurrency', 'concurrency')}
        {optionField('Partition output field', 'partitionOutputName')}
        {optionField('Offset output field', 'offsetOutputName')}
        {optionField(t(locale, 'Retry attempts (non-blocking)', 'Retry attempts (non-blocking)'), 'retryAttempts')}
        {optionField('Retry topic suffix', 'retryTopicSuffix')}
        {optionField('Dead-letter topic suffix', 'deadLetterTopicSuffix')}
        {optionField('Retry backoff delay (ms)', 'retryBackoffDelay')}
        {optionField('Auto-create retry topics (true/false)', 'autoCreateTopics')}
      </>);
    }
    if (draft.type === 'kafka') {
      return (<>
        {optionField(t(locale, 'Record key field', 'Record key field'), 'recordKeyField')}
        {optionField('Record key fixed', 'recordKeyFixed')}
        {optionField('Partition field', 'partitionField')}
        {optionField('Partition round-robin (true/false)', 'partitionRoundRobin')}
      </>);
    }
    if (draft.type === 'rabbitmq' && draft.direction === 'inbound') {
      return (<>
        {optionField('Concurrency', 'concurrency')}
        {optionField('Exclusive (true/false)', 'exclusive')}
        {optionField('Priority', 'priority')}
        {optionField('Ack mode (AUTO/MANUAL/NONE)', 'ackMode')}
        {optionField('Durable queue (true/false)', 'durable')}
      </>);
    }
    if (draft.type === 'rabbitmq') {
      return (<>
        {optionField('Exchange', 'exchange')}
        {optionField('Exchange type (direct/topic/fanout)', 'exchangeType')}
        {optionField('Routing key', 'routingKey')}
        {optionField(t(locale, 'Declare + bind queue', 'Declare + bind queue'), 'declareQueue')}
      </>);
    }
    if (draft.type === 'jms' && draft.direction === 'inbound') {
      return (<>
        {optionField('Concurrency', 'concurrency')}
        {optionField('Message selector', 'selector')}
        {optionField(t(locale, 'Durable subscription name', 'Durable subscription name'), 'subscription')}
      </>);
    }
    return null;
  };

  return (
    <Row gutter={16}>
      <Col span={8}>
        <Card title={t(locale, 'Danh sách channel', 'Channels')}
          extra={<Button size="small" onClick={() => select(newChannel())}>
            {t(locale, 'Tạo mới', 'New')}</Button>}>
          <Table size="small" pagination={false} rowKey="key" dataSource={channels}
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
        <Card title={t(locale, 'Editor channel (pipeline)', 'Channel editor (pipeline)')}>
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
              <label>{t(locale, 'Loại channel', 'Channel type')}</label>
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
            {textField(t(locale, 'Destination (topic/queue)', 'Destination (topic/queue)'),
              draft.destination, (v) => setDraft({ ...draft, destination: v }))}
            <Col span={8}>
              <label>{t(locale, 'Serializer/Deserializer', 'Serializer/Deserializer')}</label>
              <Select value={draft.format ?? 'json'} style={{ width: '100%' }}
                options={['json', 'xml'].map((v) => ({ value: v, label: v }))}
                onChange={(format) => setDraft({ ...draft, format })} />
            </Col>
            <Col span={8}>
              <label>{t(locale, 'Nhận diện event key', 'Event key detection')}</label>
              <Select value={draft.eventKeyDetectionMode ?? 'fixed'}
                style={{ width: '100%' }}
                options={DETECTION_MODES.map((v) => ({ value: v, label: v }))}
                onChange={(eventKeyDetectionMode) =>
                  setDraft({ ...draft, eventKeyDetectionMode })} />
            </Col>
            {textField(t(locale, 'Giá trị nhận diện event', 'Event detection value'),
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
            {textField(t(locale, 'Giá trị nhận diện tenant', 'Tenant detection value'),
              draft.tenantDetectionValue,
              (v) => setDraft({ ...draft, tenantDetectionValue: v }))}
            <Col span={8}>
              <label>Auth</label>
              <Select value={draft.authMode ?? 'none'} style={{ width: '100%' }}
                options={['none', 'apiKey', 'hmac'].map((v) => ({ value: v, label: v }))}
                onChange={(authMode) => setDraft({ ...draft, authMode })} />
            </Col>
            {textField('Secret reference (secret://…)', draft.authSecretRef,
              (v) => setDraft({ ...draft, authSecretRef: v }))}
            {textField('Auth header', draft.authHeader,
              (v) => setDraft({ ...draft, authHeader: v }))}
          </Row>
          {brokerFields() && (
            <Row gutter={8} style={{ marginTop: 8 }}>{brokerFields()}</Row>
          )}
          <Row gutter={8} style={{ marginTop: 8 }}>
            <Col span={12}>
              <label>Options (JSON: url, custom.*…)</label>
              <Input.TextArea rows={4} value={optionsText} aria-label="Channel options"
                onChange={(e) => setOptionsText(e.target.value)} />
            </Col>
            <Col span={12}>
              <label>{t(locale, 'Payload extraction mapping (JSON)',
                'Payload extraction mapping (JSON)')}</label>
              <Input.TextArea rows={4} value={mappingsText}
                aria-label="Payload mappings"
                onChange={(e) => setMappingsText(e.target.value)} />
            </Col>
          </Row>
          <Space style={{ marginTop: 12 }} wrap>
            <Button onClick={async () => {
              const definition = currentDraft();
              if (!definition) return;
              try {
                const result = await eventApi.validateChannel(identity, definition);
                setProblems(result.validations);
                if (result.valid) {
                  props.setNotice(t(locale, 'Channel hợp lệ.', 'Channel is valid.'));
                }
              } catch (e) {
                props.setError(describeError(e));
              }
            }}>{t(locale, 'Validate', 'Validate')}</Button>
            <Button type="primary" onClick={() => void deploy()}>
              {t(locale, 'Deploy version mới', 'Deploy new version')}</Button>
            <Button onClick={async () => {
              try {
                const result = await eventApi.testConnection(identity, draft.key);
                setDetail(`${t(locale, 'Test connection', 'Test connection')}: `
                  + `${String(result.status ?? '')} — ${String(result.detail ?? '')}\n`
                  + JSON.stringify(result, null, 2));
              } catch (e) {
                props.setError(describeError(e));
              }
            }}>{t(locale, 'Test connection', 'Test connection')}</Button>
            <Button onClick={async () => {
              try {
                const json = await eventApi.channelEngineJson(identity, draft.key);
                setDetail(JSON.stringify(json, null, 2));
              } catch (e) {
                props.setError(describeError(e));
              }
            }}>{t(locale, 'Xem .channel JSON', 'View .channel JSON')}</Button>
            <Button danger onClick={async () => {
              try {
                await eventApi.deleteChannel(identity, draft.key);
                props.setNotice(t(locale, `Đã xóa channel ${draft.key}.`,
                  `Deleted channel ${draft.key}.`));
                await props.refresh();
              } catch (e) {
                props.setError(describeError(e));
              }
            }}>{t(locale, 'Xóa', 'Delete')}</Button>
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
        <Card title={t(locale, 'Danh sách mapping', 'Mappings')}
          extra={<Button size="small" onClick={() => select(newMapping())}>
            {t(locale, 'Tạo mới', 'New')}</Button>}>
          <Table size="small" pagination={false} rowKey="key" dataSource={mappings}
            onRow={(record) => ({ onClick: () => select(record) })}
            columns={[
              { title: 'Key', dataIndex: 'key' },
              { title: 'Scope', dataIndex: 'scope', width: 110 },
              { title: 'Event', dataIndex: 'eventKey', width: 110 },
            ]} />
          <p className="muted" style={{ marginTop: 8 }}>
            {t(locale,
              'Panel mapping độc lập: chưa gắn vào BPMN/CMMN editor (editor đầy đủ chưa có). XML snippet sinh ra dùng được trong model.',
              'Standalone mapping panel: not yet embedded in the BPMN/CMMN editors. The generated XML snippet is usable in models.')}
          </p>
        </Card>
      </Col>
      <Col span={16}>
        <Card title={t(locale, 'Editor mapping', 'Mapping editor')}>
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
            style={{ marginTop: 12 }} dataSource={draft.mappings}
            columns={[
              {
                title: 'Payload field',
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
                title: 'Expression (correlation)', width: 200,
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
                  })}>×</Button>
                ),
              },
            ]} />
          <Space style={{ marginTop: 12 }} wrap>
            <Button onClick={() => {
              const event = events.find((e) => e.key === draft.eventKey);
              setDraft({ ...draft, mappings: defaultMappings(event, draft.scope) });
            }}>{t(locale, 'Sinh mapping từ event', 'Generate from event')}</Button>
            <Button onClick={() => setDraft({
              ...draft,
              mappings: [...draft.mappings,
                { payloadField: '', variable: '', direction: 'in', type: 'string' }],
            })}>{t(locale, 'Thêm dòng', 'Add row')}</Button>
            <Button type="primary" onClick={async () => {
              const local = validateMapping(draft);
              setProblems(local);
              if (local.length > 0) return;
              try {
                const deployed = await eventApi.deployMapping(identity, draft);
                props.setNotice(t(locale,
                  `Đã deploy mapping ${deployed.key} version ${deployed.version}.`,
                  `Deployed mapping ${deployed.key} version ${deployed.version}.`));
                props.setError(null);
                await props.refresh();
              } catch (e) {
                props.setError(describeError(e));
              }
            }}>{t(locale, 'Deploy mapping', 'Deploy mapping')}</Button>
            <Button onClick={async () => {
              try {
                setSnippet(await eventApi.mappingXmlSnippet(identity, draft.key));
              } catch (e) {
                props.setError(describeError(e));
              }
            }}>{t(locale, 'Xem XML snippet', 'View XML snippet')}</Button>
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
        <Card title={t(locale, 'Test publish/send', 'Test publish/send')}>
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
              <label>Dedup key (idempotency)</label>
              <Input value={dedupKey} onChange={(e) => setDedupKey(e.target.value)} />
            </Col>
          </Row>
          <label style={{ display: 'block', marginTop: 8 }}>Payload (JSON)</label>
          <Input.TextArea rows={6} value={payloadText} aria-label="Publish payload"
            onChange={(e) => setPayloadText(e.target.value)} />
          <Space style={{ marginTop: 12 }}>
            <Button type="primary" onClick={() => void run()}>
              {mode === 'publish'
                ? t(locale, 'Publish event', 'Publish event')
                : t(locale, 'Send event', 'Send event')}
            </Button>
            <Button onClick={async () => {
              try {
                setDeployed(JSON.stringify(
                  await eventApi.deployed(identity), null, 2));
              } catch (e) {
                props.setError(describeError(e));
              }
            }}>{t(locale, 'Definitions đã deploy (engine)',
              'Deployed definitions (engine)')}</Button>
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
        <Card title={t(locale, 'Audit event instance', 'Event instance audit')}>
          <Table size="small" pagination={{ pageSize: 10 }} rowKey="id"
            dataSource={auditRows}
            columns={[
              { title: '#', dataIndex: 'id', width: 50 },
              { title: 'Event', dataIndex: 'eventKey', width: 120 },
              { title: 'Channel', dataIndex: 'channelKey', width: 150 },
              { title: t(locale, 'Chiều', 'Direction'), dataIndex: 'direction', width: 90 },
              {
                title: t(locale, 'Trạng thái', 'Status'), dataIndex: 'status', width: 110,
                render: (value: string) => (
                  <Tag color={value === 'FAILED' || value === 'REJECTED' ? 'red'
                    : value === 'DUPLICATE' ? 'orange' : 'green'}>{value}</Tag>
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
