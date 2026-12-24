import { t as tr } from '../../i18n';
import { useCallback, useEffect, useRef, useState } from 'react';
import { Modal, Segmented } from 'antd';
import {
  BugOutlined, DownloadOutlined, PlayCircleOutlined,
  UploadOutlined, VideoCameraOutlined,
} from '@ant-design/icons';
import { Identity } from '../../api/types';
import { friendlyError } from '../errorText';
import { isUnavailable, parseMockVariables }
  from '../hub/parityLogic';
import { Btn, CheckboxField, SelectField, TextAreaField, TextField }
  from '../../ui';
import {
  InspectDefinition, InspectDetail, InspectTestModel,
} from './api';
import {
  EventSubscription, FormDebugResult, InspectRecording,
  inspectParityApi, recordingIdOf,
} from './parityApi';

// Inspect parity 2026-12-24 §2 + form debugger UI. API chưa hợp
// nhất -> empty trung tính, không fake, không raw error/UUID.

function noticeOf(e: unknown): string {
  return isUnavailable(e)
    ? tr('common.unavailable') : friendlyError(e);
}

export function RecordingPanel({ identity, definitions, onOpen }: {
  identity: Identity;
  definitions: InspectDefinition[];
  onOpen: (type: 'case' | 'process', id: string) => void;
}) {
  const [items, setItems] = useState<InspectRecording[]>([]);
  const [unavailable, setUnavailable] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);
  const [definitionKey, setDefinitionKey] = useState('');
  const [selected, setSelected] = useState<InspectRecording | null>(
    null);
  const [finishName, setFinishName] = useState('');
  const [finishKey, setFinishKey] = useState('');
  const reload = useCallback(() => {
    inspectParityApi.listRecordings(identity)
      .then((page) => {
        setItems(page.items ?? []); setUnavailable(false);
      })
      .catch((e) => {
        setItems([]); setUnavailable(isUnavailable(e));
        if (!isUnavailable(e)) setNotice(friendlyError(e));
      });
  }, [identity]);
  useEffect(reload, [reload]);
  const definition = definitions.find(
    (d) => `${d.type}:${d.key}` === definitionKey) ?? definitions[0];
  const start = async () => {
    if (!definition) return;
    try {
      const created = await inspectParityApi.startRecording(
        identity, definition.type, definition.key);
      setNotice(tr('inspect.recordingStarted'));
      reload();
      if (created.instanceId) {
        onOpen(created.type, created.instanceId);
      }
    } catch (e) { setNotice(noticeOf(e)); }
  };
  const open = async (item: InspectRecording) => {
    try {
      setSelected(await inspectParityApi.recordingDetail(
        identity, recordingIdOf(item)));
    } catch (e) { setNotice(noticeOf(e)); }
  };
  const finish = async () => {
    if (!selected || !finishName.trim()) return;
    try {
      await inspectParityApi.finishRecording(
        identity, recordingIdOf(selected),
        finishName.trim(), finishKey.trim() || undefined);
      setNotice(tr('inspect.recordingFinished'));
      setSelected(null); setFinishName(''); setFinishKey('');
      reload();
    } catch (e) { setNotice(noticeOf(e)); }
  };
  const cancel = (item: InspectRecording) => {
    Modal.confirm({
      title: tr('inspect.recordingCancel'),
      okButtonProps: { danger: true },
      onOk: async () => {
        await inspectParityApi.deleteRecording(
          identity, recordingIdOf(item));
        setSelected(null);
        reload();
      },
    });
  };
  return (
    <div>
      <div className="inspect-side-head">
        <strong>
          <VideoCameraOutlined aria-hidden />{' '}
          {tr('inspect.recording')}
        </strong>
      </div>
      {notice && <p className="muted" role="status">{notice}</p>}
      {definitions.length > 0 && (
        <div className="inspect-list inspect-list-sub">
          <SelectField value={definitionKey}
            aria-label={tr('inspect.recordingSelectDefinition')}
            onChange={(e) => setDefinitionKey(e.target.value)}
            options={definitions.map((d) => ({
              value: `${d.type}:${d.key}`, label: d.name,
            }))} />
          <Btn variant="secondary" onClick={start}>
            <PlayCircleOutlined aria-hidden />{' '}
            {tr('inspect.recordingStart')}
          </Btn>
        </div>
      )}
      {items.length === 0 && (
        <p className="muted">
          {unavailable ? tr('common.unavailable')
            : tr('inspect.recordingEmpty')}
        </p>
      )}
      <div className="inspect-list inspect-list-sub">
        {items.map((item) => (
          <div key={recordingIdOf(item)}
            className="inspect-row static">
            <button type="button" className="hub-row-main"
              onClick={() => void open(item)}>
              <strong>
                {item.name ?? item.definitionKey
                  ?? tr('inspect.recording')}
              </strong>
              <span className="muted">
                {item.status === 'RUNNING'
                  ? tr('inspect.recordingRunning')
                  : item.status === 'FINISHED'
                    ? tr('inspect.recordingDone')
                    : item.status === 'CANCELLED'
                      ? tr('inspect.recordingCancelled')
                      : tr('inspect.recording')}
              </span>
            </button>
            {item.instanceId && (
              <Btn variant="ghost" size="sm"
                onClick={() => onOpen(item.type, item.instanceId)}>
                {tr('inspect.detailTab')}
              </Btn>
            )}
          </div>
        ))}
      </div>
      {selected && (
        <div className="inspect-card" style={{ marginTop: 8 }}>
          <strong>{tr('inspect.recordingSteps')}</strong>
          {(selected.steps ?? []).length === 0
            ? <p className="muted">{tr('inspect.recordingNoSteps')}</p>
            : (
              <ol className="inspect-timeline">
                {(selected.steps ?? []).map((step) => (
                  <li key={step.seq}>
                    <span>{step.seq}. {step.action}</span>
                    {step.at && (
                      <span className="muted">
                        {new Date(step.at).toLocaleString()}
                      </span>
                    )}
                  </li>
                ))}
              </ol>
            )}
          <TextField value={finishName}
            placeholder={tr('inspect.recordingName')}
            aria-label={tr('inspect.recordingName')}
            onChange={(e) => setFinishName(e.target.value)} />
          <TextField value={finishKey}
            placeholder={tr('inspect.recordingKey')}
            aria-label={tr('inspect.recordingKey')}
            onChange={(e) => setFinishKey(e.target.value)} />
          <div className="inspect-actions" style={{ marginTop: 8 }}>
            <Btn variant="primary" disabled={!finishName.trim()}
              onClick={finish}>
              {tr('inspect.recordingFinish')}
            </Btn>
            <Btn variant="danger" onClick={() => cancel(selected)}>
              {tr('inspect.recordingCancel')}
            </Btn>
          </div>
        </div>
      )}
    </div>
  );
}

export function TestModelTools({ identity, testModels }: {
  identity: Identity;
  testModels: InspectTestModel[];
}) {
  const [notice, setNotice] = useState<string | null>(null);
  const [overwrite, setOverwrite] = useState(false);
  const fileRef = useRef<HTMLInputElement>(null);
  if (testModels.length === 0) return null;
  const bulk = async () => {
    try {
      const result = await inspectParityApi.bulkRun(
        identity, testModels.slice(0, 20).map((m) => m.key));
      setNotice(tr('inspect.bulkDone', [result.items.length]));
    } catch (e) { setNotice(noticeOf(e)); }
  };
  const exportOne = async (model: InspectTestModel) => {
    try {
      const doc = await inspectParityApi.exportTestModel(
        identity, model.key);
      const blob = new Blob([JSON.stringify(doc, null, 2)],
        { type: 'application/json' });
      const url = URL.createObjectURL(blob);
      const a = document.createElement('a');
      a.href = url;
      a.download = `${model.key}.json`;
      a.click();
      URL.revokeObjectURL(url);
    } catch (e) { setNotice(noticeOf(e)); }
  };
  const importFile = async (file: File) => {
    try {
      if (file.size > 256 * 1024) {
        setNotice(tr('common.unavailable'));
        return;
      }
      const doc = JSON.parse(await file.text()) as
        Record<string, unknown>;
      await inspectParityApi.importTestModel(
        identity, doc, overwrite);
      setNotice(tr('inspect.importDone'));
    } catch (e) { setNotice(noticeOf(e)); }
  };
  return (
    <div>
      {notice && <p className="muted" role="status">{notice}</p>}
      <div className="inspect-actions">
        <Btn variant="secondary" size="sm" onClick={bulk}>
          {tr('inspect.bulkRun')}
        </Btn>
        <Btn variant="secondary" size="sm"
          onClick={() => fileRef.current?.click()}>
          <UploadOutlined aria-hidden /> {tr('inspect.importTest')}
        </Btn>
        <input ref={fileRef} type="file" accept="application/json"
          hidden aria-label={tr('inspect.importTest')}
          onChange={(e) => {
            const file = e.target.files?.[0];
            if (file) void importFile(file);
            e.target.value = '';
          }} />
        <CheckboxField label={tr('inspect.importOverwrite')}
          checked={overwrite}
          onChange={(e) => setOverwrite(e.target.checked)} />
      </div>
      <div className="inspect-list inspect-list-sub">
        {testModels.map((model) => (
          <div key={model.key} className="inspect-row static">
            <span className="inspect-row-name">{model.name}</span>
            <Btn variant="ghost" size="sm"
              aria-label={`${tr('inspect.exportTest')}: ${model.name}`}
              onClick={() => void exportOne(model)}>
              <DownloadOutlined aria-hidden />{' '}
              {tr('inspect.exportTest')}
            </Btn>
          </div>
        ))}
      </div>
    </div>
  );
}

type ToolTab = 'skip' | 'local' | 'events' | 'form';

export function InstanceToolsPanel({ identity, detail, onRefresh }: {
  identity: Identity;
  detail: InspectDetail;
  onRefresh: () => void;
}) {
  const [tab, setTab] = useState<ToolTab>('skip');
  const [notice, setNotice] = useState<string | null>(null);
  const [activityId, setActivityId] = useState(
    detail.currentActivities[0] ?? '');
  const [reason, setReason] = useState('');
  const [mock, setMock] = useState('');
  const [executionId, setExecutionId] = useState('');
  const [localVars, setLocalVars] = useState<
    { name: string; value: unknown }[] | null>(null);
  const [events, setEvents] = useState<EventSubscription[] | null>(
    null);
  const [form, setForm] = useState<FormDebugResult | null>(null);
  const [formPayload, setFormPayload] = useState('{}');
  const currentNames = new Map(
    detail.diagram.map((e) => [e.id, e.name]));
  const executions = detail.executionTree
    .map((n) => (typeof n.id === 'string' ? n.id : ''))
    .filter(Boolean);

  useEffect(() => {
    setActivityId(detail.currentActivities[0] ?? '');
    setLocalVars(null); setEvents(null); setForm(null);
    // Payload khởi tạo từ biến phiên hiện tại; loại biến hệ thống
    // và biến nhạy cảm để không ghi đè giá trị đã ẩn khi áp dụng.
    const seed = Object.fromEntries(detail.variables
      .filter((v) => !v.name.startsWith('_')
        && !/password|token|secret|api[-_]?key/i.test(v.name))
      .map((v) => [v.name, v.value]));
    setFormPayload(JSON.stringify(seed, null, 2));
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [detail.id, detail.currentActivities]);

  const fastForward = async () => {
    try {
      const result = await inspectParityApi.fastForward(
        identity, detail.type, detail.id);
      const reasonText = result.stoppedReason === 'breakpoint'
        ? tr('inspect.fastForwardBreakpoint')
        : result.stoppedReason === 'completed'
          ? tr('inspect.fastForwardCompleted')
          : result.stoppedReason === 'cap'
            ? tr('inspect.fastForwardCap')
            : tr('inspect.fastForwardNoJob');
      setNotice(
        `${tr('inspect.fastForwardDone', [result.executed])} · ${reasonText}`);
      onRefresh();
    } catch (e) { setNotice(noticeOf(e)); }
  };
  const skip = () => {
    const mockVariables = parseMockVariables(mock);
    if (mockVariables === null) {
      setNotice(tr('inspect.mockInvalid'));
      return;
    }
    Modal.confirm({
      title: tr('inspect.skipActivity'),
      onOk: async () => {
        try {
          await inspectParityApi.skipActivity(
            identity, detail.type, detail.id,
            activityId, reason.trim(), mockVariables);
          setNotice(tr('inspect.skipDone'));
          onRefresh();
        } catch (e) { setNotice(noticeOf(e)); }
      },
    });
  };
  const loadLocal = async () => {
    if (!executionId) return;
    try {
      const page = await inspectParityApi.localVariables(
        identity, detail.type, detail.id, executionId);
      setLocalVars(page.items ?? []);
    } catch (e) { setNotice(noticeOf(e)); setLocalVars([]); }
  };
  const loadEvents = async () => {
    try {
      const page = await inspectParityApi.eventSubscriptions(
        identity, detail.type, detail.id);
      setEvents(page.items ?? []);
    } catch (e) { setNotice(noticeOf(e)); setEvents([]); }
  };
  const runForm = async (apply: boolean) => {
    const payload = parseMockVariables(formPayload);
    if (payload === null) {
      setNotice(tr('inspect.mockInvalid'));
      return;
    }
    try {
      const result = await inspectParityApi.formDebug(
        identity, detail.type, detail.id, payload, apply);
      setForm(result);
      if (result.applied) {
        setNotice(tr('inspect.formApplied'));
        onRefresh();
      }
    } catch (e) { setNotice(noticeOf(e)); }
  };
  const applyForm = () => {
    Modal.confirm({
      title: tr('inspect.formApply'),
      onOk: () => runForm(true),
    });
  };

  return (
    <section className="inspect-card inspect-tools-card"
      aria-label={tr('inspect.debugTools')}>
      <details className="inspect-tools-details">
        <summary>{tr('inspect.debugTools')}</summary>
      <div className="inspect-actions" style={{ marginBottom: 8 }}>
        <Btn variant="secondary" size="sm" onClick={fastForward}>
          {tr('inspect.fastForward')}
        </Btn>
      </div>
      <div style={{ overflowX: 'auto', marginBottom: 10 }}>
        <Segmented value={tab} aria-label={tr('inspect.context')}
          onChange={(v) => setTab(v as ToolTab)}
          options={[
            { value: 'skip', label: tr('inspect.skipActivity') },
            { value: 'local', label: tr('inspect.localVariables') },
            { value: 'events', label: tr('inspect.eventSubscriptions') },
            {
              value: 'form',
              label: (
                <span>
                  <BugOutlined aria-hidden />{' '}
                  {tr('inspect.formDebugger')}
                </span>
              ),
            },
          ]} />
      </div>
      {notice && <p className="muted" role="status">{notice}</p>}

      {tab === 'skip' && (
        detail.currentActivities.length === 0
          ? <p className="muted">{tr('inspect.noVariables')}</p>
          : (
            <div className="inspect-skip-form">
              <SelectField value={activityId}
                aria-label={tr('inspect.skipActivity')}
                onChange={(e) => setActivityId(e.target.value)}
                options={detail.currentActivities.map((id) => ({
                  value: id,
                  label: currentNames.get(id) ?? tr('inspect.step'),
                }))} />
              <TextField value={reason}
                placeholder={tr('inspect.skipReason')}
                aria-label={tr('inspect.skipReason')}
                onChange={(e) => setReason(e.target.value)} />
              <TextAreaField value={mock} rows={2}
                placeholder={tr('inspect.mockVariables')}
                aria-label={tr('inspect.mockVariables')}
                onChange={(e) => setMock(e.target.value)} />
              <Btn variant="secondary"
                disabled={!activityId || !reason.trim()}
                onClick={skip}>
                {tr('inspect.skipConfirm')}
              </Btn>
            </div>
          )
      )}

      {tab === 'local' && (
        <div className="inspect-list inspect-list-sub">
          <SelectField value={executionId}
            aria-label={tr('inspect.execution')}
            onChange={(e) => setExecutionId(e.target.value)}
            options={[
              { value: '', label: tr('inspect.execution') },
              ...executions.map((id, i) => ({
                value: id, label: `${tr('inspect.execution')} ${i + 1}`,
              })),
            ]} />
          <Btn variant="secondary" disabled={!executionId}
            onClick={loadLocal}>
            {tr('common.refresh')}
          </Btn>
          {localVars !== null && localVars.length === 0 && (
            <p className="muted">{tr('inspect.localEmpty')}</p>
          )}
          {(localVars ?? []).map((v) => (
            <div key={v.name} className="hub-mini-row">
              <span><code>{v.name}</code></span>
              <span className="muted">
                {typeof v.value === 'object'
                  ? JSON.stringify(v.value) : String(v.value ?? '—')}
              </span>
            </div>
          ))}
        </div>
      )}

      {tab === 'events' && (
        <div>
          <Btn variant="secondary" onClick={loadEvents}>
            {tr('common.refresh')}
          </Btn>
          {events !== null && events.length === 0 && (
            <p className="muted">{tr('inspect.eventSubsEmpty')}</p>
          )}
          {(events ?? []).map((event, i) => (
            <div key={`${event.kind}-${event.name}-${i}`}
              className="hub-mini-row">
              <span>{event.name ?? event.kind}</span>
              <span className="inspect-chip">{event.kind}</span>
            </div>
          ))}
        </div>
      )}

      {tab === 'form' && (
        <div>
          <TextAreaField value={formPayload} rows={6}
            aria-label={tr('inspect.formDebugger')}
            onChange={(e) => setFormPayload(e.target.value)} />
          <div className="inspect-actions" style={{ marginTop: 8 }}>
            <Btn variant="primary" onClick={() => void runForm(false)}>
              {tr('inspect.formValidate')}
            </Btn>
            <Btn variant="secondary" onClick={applyForm}>
              {tr('inspect.formApply')}
            </Btn>
          </div>
          {form && !form.validationAvailable && (
            <p className="muted">
              {tr('inspect.formValidationUnavailable')}
            </p>
          )}
          {form && form.diff.length === 0 && (
            <p className="muted">{tr('inspect.formDebuggerEmpty')}</p>
          )}
          {form && form.diff.length > 0 && (
            <table className="inspect-table">
              <thead>
                <tr>
                  <th>{tr('inspect.formField')}</th>
                  <th>{tr('inspect.formCurrent')}</th>
                  <th>{tr('inspect.formEdited')}</th>
                  <th aria-label={tr('inspect.formChanged')} />
                </tr>
              </thead>
              <tbody>
                {form.diff.map((row) => (
                  <tr key={row.name}>
                    <td><code>{row.name}</code></td>
                    <td>{row.masked ? '•••'
                      : typeof row.current === 'object'
                        ? JSON.stringify(row.current)
                        : String(row.current ?? '—')}</td>
                    <td>{row.masked ? '•••'
                      : typeof row.edited === 'object'
                        ? JSON.stringify(row.edited)
                        : String(row.edited ?? '—')}</td>
                    <td>
                      <span className="inspect-chip">
                        {row.changed
                          ? tr('inspect.formChanged')
                          : tr('inspect.formUnchanged')}
                      </span>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </div>
      )}
      </details>
    </section>
  );
}
