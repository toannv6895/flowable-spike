import { t as tr } from '../../i18n';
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
import { Hint, IconBtn } from '../ui';
import { useSaveAllRegistration } from '../saveAll';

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

  const shared = { identity, refresh, setError, setNotice };

  return (
    <div data-region="event-registry.panel">
      <Row justify="space-between" align="middle" style={{ marginBottom: 8 }}>
        <h2 style={{ margin: 0 }}>
          <ThunderboltOutlined aria-hidden /> {tr('eventRegistry.eventAmpChannel')}
          <Hint text={tr('eventRegistry.eventDataStructureChannelTransportPipelineRequires')} />
        </h2>
        <Space>
          <IconBtn label={tr('common.refresh')}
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
            label: <span><ThunderboltOutlined aria-hidden /> {tr('eventRegistry.events')}</span>,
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
            label: <span><ApiOutlined aria-hidden /> {tr('eventRegistry.channels')}</span>,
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
            label: <span><BranchesOutlined aria-hidden /> {tr('eventRegistry.mapping')}</span>,
            children: (
              <MappingEditor {...shared} mappings={mappings}
                events={events} channels={channels} />
            ),
          },
          {
            key: 'runtime',
            label: <span><SendOutlined aria-hidden /> {tr('eventRegistry.runtime')}</span>,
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
  const { identity, events } = props;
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
    if (!props.focusKey) return;
    const found = events.find((e) => e.key === props.focusKey);
    if (found) {
      if (focusApplied.current !== `${props.focusKey}:found`) {
        focusApplied.current = `${props.focusKey}:found`;
        select(found);
      }
    } else if (focusApplied.current !== props.focusKey) {
      focusApplied.current = props.focusKey;
      setDraft({ ...newEvent(), key: props.focusKey, name: '' });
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
    props.setNotice(tr('eventRegistry.deployedEventV', [deployed.key, deployed.version, deployed.engineStatus]));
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
        props.setNotice(tr('common.valid'));
      }
    } catch (e) {
      props.setError(describeError(e));
    }
  };

  return (
    <Row gutter={16}>
      <Col span={8}>
        <Card title={<span><ThunderboltOutlined aria-hidden /> {tr('eventRegistry.events')}</span>}
          extra={(
            <IconBtn label={tr('eventRegistry.newEvent')}
              onClick={() => select(newEvent())}>
              <PlusOutlined />
            </IconBtn>
          )}>
          <Table size="small" pagination={{ pageSize: 20, showSizeChanger: false, hideOnSinglePage: true }} rowKey="key" dataSource={events}
            locale={{ emptyText: tr('eventRegistry.noEvents') }}
            onRow={(record) => ({ onClick: () => select(record) })}
            columns={[
              { title: tr('common.key'), dataIndex: 'key' },
              { title: 'v', dataIndex: 'version', width: 50 },
              {
                title: tr('common.engine'), dataIndex: 'engineStatus', width: 110,
                render: (value: string) => engineTag(value),
              },
            ]} />
        </Card>
      </Col>
      <Col span={16}>
        <Card title={draft.name || draft.key || tr('eventRegistry.newEvent')}>
          <Problems problems={problems} />
          <Row gutter={8}>
            <Col span={8}>
              <label>{tr('common.key')}</label>
              <Input value={draft.key} aria-label={tr('common.eventKey')}
                onChange={(e) => setDraft({ ...draft, key: e.target.value })} />
            </Col>
            <Col span={8}>
              <label>{tr('common.name60f6')}</label>
              <Input value={draft.name} aria-label={tr('eventRegistry.eventName')}
                onChange={(e) => setDraft({ ...draft, name: e.target.value })} />
            </Col>
            <Col span={8}>
              <label>{tr('common.description')}</label>
              <Input value={draft.description ?? ''}
                onChange={(e) => setDraft({ ...draft, description: e.target.value })} />
            </Col>
          </Row>
          <Table size="small" pagination={{ pageSize: 20, showSizeChanger: false, hideOnSinglePage: true }} rowKey={(_, index) => String(index)}
            style={{ marginTop: 12 }} locale={{ emptyText: tr('eventRegistry.noFields') }}
            dataSource={draft.fields}
            columns={[
              {
                title: tr('common.field'),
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
                title: tr('common.typec407'), width: 150,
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
                title: tr('eventRegistry.correlation'), width: 110,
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
                title: tr('common.header'), width: 80,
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
                title: tr('eventRegistry.meta'), width: 70,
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
                title: tr('eventRegistry.dictionary'), width: 150,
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
                  })} aria-label={tr('eventRegistry.deleteRow')}><DeleteOutlined /></Button>
                ),
              },
            ]} />
          <Space style={{ marginTop: 12 }} wrap>
            <Button icon={<PlusOutlined />} onClick={() => setDraft({
              ...draft,
              fields: [...draft.fields, { name: 'newField', type: 'string' }],
            })}>{tr('common.field')}</Button>
            <Button icon={<CheckCircleOutlined />} onClick={() => void validate()}>
              {tr('common.validate')}</Button>
            <Button type="primary" icon={<RocketOutlined />}
              onClick={() => void deploy()}>{tr('common.deploy')}</Button>
            <IconBtn label={tr('eventRegistry.eventJSON')} onClick={async () => {
              try {
                const json = await eventApi.eventEngineJson(identity, draft.key);
                setEngineJson(JSON.stringify(json, null, 2));
              } catch (e) {
                props.setError(describeError(e));
              }
            }}><CodeOutlined /></IconBtn>
            <IconBtn label={tr('eventRegistry.deleteEvent')} danger onClick={async () => {
              try {
                await eventApi.deleteEvent(identity, draft.key);
                props.setNotice(tr('eventRegistry.deletedEvent', [draft.key]));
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
  const { identity, channels, events } = props;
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
    if (!props.focusKey) return;
    const found = channels.find((c) => c.key === props.focusKey);
    if (found) {
      if (focusApplied.current !== `${props.focusKey}:found`) {
        focusApplied.current = `${props.focusKey}:found`;
        select(found);
      }
    } else if (focusApplied.current !== props.focusKey) {
      focusApplied.current = props.focusKey;
      setDraft({ ...newChannel(), key: props.focusKey, name: '' });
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
      props.setError(tr('eventRegistry.optionsPayloadMappingsAreNotValidJSON'));
      return null;
    }
  };

  const deployCore = async () => {
    const definition = currentDraft();
    if (!definition) {
      throw new Error(tr('eventRegistry.optionsPayloadMappingsAreNotValidJSON'));
    }
    const local = validateChannel(definition);
    setProblems(local);
    if (local.length > 0) {
      throw new Error(local.map((p) => p.description).join('; '));
    }
    const deployed = await eventApi.deployChannel(identity, definition);
    props.setNotice(tr('eventRegistry.deployedChannelV', [deployed.key, deployed.version, deployed.engineStatus]));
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
        {optionField('Group ID', 'groupId', tr('eventRegistry.blankKeyTenant'))}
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
        {optionField(tr('eventRegistry.recordKeyField'), 'recordKeyField')}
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
          <label>{tr('common.component')}</label>
          <Select value={component} style={{ width: '100%' }}
            aria-label={tr('eventRegistry.camelComponent')}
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
        <Card title={<span><ApiOutlined aria-hidden /> {tr('eventRegistry.channels')}</span>}
          extra={(
            <IconBtn label={tr('eventRegistry.newChannel')}
              onClick={() => select(newChannel())}>
              <PlusOutlined />
            </IconBtn>
          )}>
          <Table size="small" pagination={{ pageSize: 20, showSizeChanger: false, hideOnSinglePage: true }} rowKey="key" dataSource={channels}
            locale={{ emptyText: tr('eventRegistry.noChannels') }}
            onRow={(record) => ({ onClick: () => select(record) })}
            columns={[
              { title: tr('common.key'), dataIndex: 'key' },
              { title: tr('common.type'), dataIndex: 'type', width: 90 },
              { title: tr('eventRegistry.direction'), dataIndex: 'direction', width: 90 },
              {
                title: tr('common.engine'), dataIndex: 'engineStatus', width: 110,
                render: (value: string) => engineTag(value),
              },
            ]} />
        </Card>
      </Col>
      <Col span={16}>
        <Card title={<span>{draft.name || draft.key || tr('eventRegistry.channels')}
          <Hint text={tr('eventRegistry.pipelineSerializerEventTenantDetectionSecretAuth')} /></span>}>
          <Problems problems={problems} />
          <Row gutter={8}>
            {textField(tr('common.key'), draft.key, (v) => setDraft({ ...draft, key: v }), 'Channel key')}
            {textField(tr('common.name60f6'), draft.name,
              (v) => setDraft({ ...draft, name: v }), 'Channel name')}
            <Col span={8}>
              <label>{tr('eventRegistry.direction')}</label>
              <Select value={draft.direction} style={{ width: '100%' }}
                options={['inbound', 'outbound'].map((v) => ({ value: v,
                  label: tr(v === 'inbound'
                    ? 'eventRegistry.dirInbound'
                    : 'eventRegistry.dirOutbound') }))}
                onChange={(direction) => setDraft({ ...draft, direction })} />
            </Col>
            <Col span={8}>
              <label>{tr('common.type')}</label>
              <Select value={draft.type} style={{ width: '100%' }}
                options={CHANNEL_TYPES.map((v) => ({ value: v,
                  label: v === 'internal'
                    ? tr('eventRegistry.typeInternal') : v }))}
                onChange={(type) => setDraft({ ...draft, type })} />
            </Col>
            <Col span={8}>
              <label>{tr('common.eventKey')}</label>
              <Select value={draft.eventKey} style={{ width: '100%' }} allowClear
                options={events.map((e) => ({ value: e.key, label: e.key }))}
                onChange={(eventKey) => setDraft({ ...draft, eventKey })} />
            </Col>
            {textField('Đích đến', draft.destination,
              (v) => setDraft({ ...draft, destination: v }), undefined,
              'topic/queue/ARN/folder/dir')}
            <Col span={8}>
              <label>{tr('eventRegistry.format')}</label>
              <Select value={draft.format ?? 'json'} style={{ width: '100%' }}
                options={['json', 'xml'].map((v) => ({ value: v, label: v }))}
                onChange={(format) => setDraft({ ...draft, format })} />
            </Col>
            <Col span={8}>
              <label>{tr('eventRegistry.eventDetection')}</label>
              <Select value={draft.eventKeyDetectionMode ?? 'fixed'}
                style={{ width: '100%' }}
                options={DETECTION_MODES.map((v) => ({ value: v,
                  label: v === 'fixed'
                    ? tr('eventRegistry.detectFixed') : v }))}
                onChange={(eventKeyDetectionMode) =>
                  setDraft({ ...draft, eventKeyDetectionMode })} />
            </Col>
            {textField(tr('eventRegistry.eventValue'),
              draft.eventKeyDetectionValue,
              (v) => setDraft({ ...draft, eventKeyDetectionValue: v }))}
            <Col span={8}>
              <label>{tr('eventRegistry.tenantDetection')}</label>
              <Select value={draft.tenantDetectionMode ?? 'fixed'}
                style={{ width: '100%' }}
                options={DETECTION_MODES.map((v) => ({ value: v,
                  label: v === 'fixed'
                    ? tr('eventRegistry.detectFixed') : v }))}
                onChange={(tenantDetectionMode) =>
                  setDraft({ ...draft, tenantDetectionMode })} />
            </Col>
            {textField(tr('eventRegistry.tenantValue'),
              draft.tenantDetectionValue,
              (v) => setDraft({ ...draft, tenantDetectionValue: v }))}
            <Col span={8}>
              <label>{tr('common.auth')}</label>
              <Select value={draft.authMode ?? 'none'} style={{ width: '100%' }}
                options={['none', 'apiKey', 'hmac'].map((v) => ({ value: v,
                  label: v === 'none'
                    ? tr('eventRegistry.authNone') : v }))}
                onChange={(authMode) => setDraft({ ...draft, authMode })} />
            </Col>
            {textField(tr('common.secretRef'), draft.authSecretRef,
              (v) => setDraft({ ...draft, authSecretRef: v }), undefined, 'secret://…')}
            {textField('Header xác thực', draft.authHeader,
              (v) => setDraft({ ...draft, authHeader: v }))}
          </Row>
          {brokerFields() && (
            <Row gutter={8} style={{ marginTop: 8 }}>{brokerFields()}</Row>
          )}
          <Row gutter={8} style={{ marginTop: 8 }}>
            <Col span={12}>
              <label>{tr('eventRegistry.optionsJSON')}<Hint text="url, custom.*…" /></label>
              <Input.TextArea rows={4} value={optionsText} aria-label={tr('eventRegistry.channelOptions')}
                onChange={(e) => setOptionsText(e.target.value)} />
            </Col>
            <Col span={12}>
              <label>{tr('eventRegistry.payloadMappingJSON')}</label>
              <Input.TextArea rows={4} value={mappingsText}
                aria-label={tr('eventRegistry.payloadMappings')}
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
                  props.setNotice(tr('common.valid'));
                }
              } catch (e) {
                props.setError(describeError(e));
              }
            }}>{tr('common.validate')}</Button>
            <Button type="primary" icon={<RocketOutlined />}
              onClick={() => void deploy()}>{tr('common.deploy')}</Button>
            <IconBtn label={tr('eventRegistry.testConnection')} onClick={async () => {
              try {
                const result = await eventApi.testConnection(identity, draft.key);
                setDetail(`${tr('eventRegistry.testConnectionc9d0')}: `
                  + `${String(result.status ?? '')} — ${String(result.detail ?? '')}\n`
                  + JSON.stringify(result, null, 2));
              } catch (e) {
                props.setError(describeError(e));
              }
            }}><ApiOutlined /></IconBtn>
            <IconBtn label={tr('eventRegistry.channelJSON')} onClick={async () => {
              try {
                const json = await eventApi.channelEngineJson(identity, draft.key);
                setDetail(JSON.stringify(json, null, 2));
              } catch (e) {
                props.setError(describeError(e));
              }
            }}><CodeOutlined /></IconBtn>
            <IconBtn label={tr('eventRegistry.deleteChannel')} danger onClick={async () => {
              try {
                await eventApi.deleteChannel(identity, draft.key);
                props.setNotice(tr('eventRegistry.deletedChannel', [draft.key]));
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
  const { identity, mappings, events, channels } = props;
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
        <Card title={<span><BranchesOutlined aria-hidden /> {tr('eventRegistry.mappings')}
          <Hint text={tr('eventRegistry.standaloneMappingPanelNotYetEmbeddedIn')} /></span>}
          extra={(
            <IconBtn label={tr('eventRegistry.newMapping')}
              onClick={() => select(newMapping())}>
              <PlusOutlined />
            </IconBtn>
          )}>
          <Table size="small" pagination={{ pageSize: 20, showSizeChanger: false, hideOnSinglePage: true }} rowKey="key" dataSource={mappings}
            locale={{ emptyText: tr('eventRegistry.noMappings') }}
            onRow={(record) => ({ onClick: () => select(record) })}
            columns={[
              { title: tr('common.key'), dataIndex: 'key' },
              { title: tr('common.scope'), dataIndex: 'scope', width: 110 },
              { title: tr('common.event'), dataIndex: 'eventKey', width: 110 },
            ]} />
        </Card>
      </Col>
      <Col span={16}>
        <Card title={draft.name || draft.key || tr('eventRegistry.mapping')}>
          <Problems problems={problems} />
          <Row gutter={8}>
            <Col span={6}>
              <label>{tr('common.key')}</label>
              <Input value={draft.key} aria-label={tr('eventRegistry.mappingKey')}
                onChange={(e) => setDraft({ ...draft, key: e.target.value })} />
            </Col>
            <Col span={6}>
              <label>{tr('common.name60f6')}</label>
              <Input value={draft.name}
                onChange={(e) => setDraft({ ...draft, name: e.target.value })} />
            </Col>
            <Col span={6}>
              <label>{tr('common.scope')}</label>
              <Select value={draft.scope} style={{ width: '100%' }}
                options={MAPPING_SCOPES.map((v) => ({ value: v, label: v }))}
                onChange={(scope) => setDraft({ ...draft, scope })} />
            </Col>
            <Col span={6}>
              <label>{tr('common.event')}</label>
              <Select value={draft.eventKey} style={{ width: '100%' }}
                options={events.map((e) => ({ value: e.key, label: e.key }))}
                onChange={(eventKey) => setDraft({ ...draft, eventKey })} />
            </Col>
            <Col span={6} style={{ marginTop: 8 }}>
              <label>{tr('common.channel')}</label>
              <Select value={draft.channelKey} style={{ width: '100%' }} allowClear
                options={channels.map((c) => ({ value: c.key, label: c.key }))}
                onChange={(channelKey) => setDraft({ ...draft, channelKey })} />
            </Col>
          </Row>
          <Table size="small" pagination={{ pageSize: 20, showSizeChanger: false, hideOnSinglePage: true }} rowKey={(_, index) => String(index)}
            style={{ marginTop: 12 }} locale={{ emptyText: tr('eventRegistry.noRows') }}
            dataSource={draft.mappings}
            columns={[
              {
                title: tr('common.field'),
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
                title: tr('common.variable'), width: 160,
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
                title: tr('eventRegistry.direction'), width: 140,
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
                title: tr('common.expression'), width: 200,
                render: (_, entry, index) => (
                  <Input value={entry.expression ?? ''} placeholder={tr('eventRegistry.loanId')}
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
                  })} aria-label={tr('eventRegistry.deleteRow')}><DeleteOutlined /></Button>
                ),
              },
            ]} />
          <Space style={{ marginTop: 12 }} wrap>
            <Button icon={<BranchesOutlined />} onClick={() => {
              const event = events.find((e) => e.key === draft.eventKey);
              setDraft({ ...draft, mappings: defaultMappings(event, draft.scope) });
            }}>{tr('eventRegistry.fromEvent')}</Button>
            <Button icon={<PlusOutlined />} onClick={() => setDraft({
              ...draft,
              mappings: [...draft.mappings,
                { payloadField: '', variable: '', direction: 'in', type: 'string' }],
            })}>{tr('common.row')}</Button>
            <Button type="primary" icon={<RocketOutlined />} onClick={async () => {
              const local = validateMapping(draft);
              setProblems(local);
              if (local.length > 0) return;
              try {
                const deployed = await eventApi.deployMapping(identity, draft);
                props.setNotice(tr('eventRegistry.deployedMappingV', [deployed.key, deployed.version]));
                props.setError(null);
                await props.refresh();
              } catch (e) {
                props.setError(describeError(e));
              }
            }}>{tr('common.deploy')}</Button>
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
  const { identity, events, channels, auditRows } = props;
  const [mode, setMode] = useState<'publish' | 'send'>('publish');
  const [channelKey, setChannelKey] = useState<string>('loanInternalInbound');
  const [eventKey, setEventKey] = useState<string>('loanApproved');
  const [payloadText, setPayloadText] = useState<string>('');
  const [dedupKey, setDedupKey] = useState<string>('');
  const [result, setResult] = useState<PublishResult | null>(null);
  const [busy, setBusy] = useState<boolean>(false);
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
    // Double-click must not publish twice when no dedup key is set
    // (W2-GEN-4 / W3-CHAN-1, ERR-009 busy-guard).
    if (busy) return;
    let payload: Record<string, unknown>;
    try {
      payload = JSON.parse(payloadText || '{}') as Record<string, unknown>;
    } catch {
      props.setError(tr('eventRegistry.payloadIsNotValidJSON'));
      return;
    }
    setBusy(true);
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
    } finally {
      setBusy(false);
    }
  };

  return (
    <Row gutter={16}>
      <Col span={10}>
        <Card title={<span><SendOutlined aria-hidden /> {tr('eventRegistry.publishSend')}</span>}>
          <Row gutter={8}>
            <Col span={12}>
              <label>{tr('common.mode')}</label>
              <Select value={mode} style={{ width: '100%' }}
                options={[
                  { value: 'publish', label: tr('eventRegistry.publishInbound') },
                  { value: 'send', label: tr('eventRegistry.sendOutbound') },
                ]}
                onChange={(value) => {
                  setMode(value);
                  setChannelKey(value === 'publish'
                    ? 'loanInternalInbound' : 'loanInternalOutbound');
                }} />
            </Col>
            <Col span={12}>
              <label>{tr('common.channel')}</label>
              <Select value={channelKey} style={{ width: '100%' }}
                options={channelOptions}
                onChange={(value) => setChannelKey(value)} />
            </Col>
            <Col span={12} style={{ marginTop: 8 }}>
              <label>{tr('common.event')}</label>
              <Select value={eventKey} style={{ width: '100%' }}
                options={events.map((e) => ({ value: e.key, label: e.key }))}
                onChange={(value) => setEventKey(value)} />
            </Col>
            <Col span={12} style={{ marginTop: 8 }}>
              <label>{tr('eventRegistry.dedupKey')}<Hint text={tr('eventRegistry.hintIdempotency')} /></label>
              <Input value={dedupKey} onChange={(e) => setDedupKey(e.target.value)} />
            </Col>
          </Row>
          <label style={{ display: 'block', marginTop: 8 }}>{tr('eventRegistry.payloadJSON')}</label>
          <Input.TextArea rows={6} value={payloadText} aria-label={tr('eventRegistry.publishPayload')}
            onChange={(e) => setPayloadText(e.target.value)} />
          <Space style={{ marginTop: 12 }}>
            <Button type="primary" icon={<SendOutlined />} loading={busy} disabled={busy}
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
            }}>{tr('common.engine')}</Button>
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
        <Card title={tr('common.audit')}>
          <Table size="small" pagination={{ pageSize: 10 }} rowKey="id"
            locale={{ emptyText: tr('eventRegistry.noAuditRows') }}
            dataSource={auditRows}
            columns={[
              { title: '#', dataIndex: 'id', width: 50 },
              { title: tr('common.event'), dataIndex: 'eventKey', width: 120 },
              { title: tr('common.channel'), dataIndex: 'channelKey', width: 150 },
              { title: tr('eventRegistry.direction'), dataIndex: 'direction', width: 90 },
              {
                title: tr('common.status'), dataIndex: 'status', width: 110,
                render: (value: string) => (
                  <span><span className={`status-dot ${value === 'FAILED' || value === 'REJECTED' ? 'new'
                    : value === 'DUPLICATE' ? 'dirty' : 'clean'}`}
                    role="img" aria-label={value} title={value} /> {value}</span>
                ),
              },
              {
                title: tr('eventRegistry.correlation'), dataIndex: 'correlationValuesJson',
                ellipsis: true,
              },
              { title: tr('common.source'), dataIndex: 'source', width: 80 },
              { title: tr('common.error'), dataIndex: 'error', ellipsis: true },
            ]} />
        </Card>
      </Col>
    </Row>
  );
}
