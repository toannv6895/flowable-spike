import { t as tr } from '../i18n';
import { useCallback, useEffect, useMemo, useState } from 'react';
import {
  ApartmentOutlined, AppstoreOutlined, ArrowLeftOutlined,
  FormOutlined, RocketOutlined, SearchOutlined,
} from '@ant-design/icons';
import { Button, Input, Modal, Segmented } from 'antd';
import { Identity } from '../api/types';
import { describeError, workApi } from '../formspike/api';
import { startSubmitUrl } from '../formspike/constants';
import { FormHandlers, SubmitResult } from '../formspike/env';
import {
  FormProblem, isRecord, normalizeRuntimeForm,
} from '../formspike/normalize';
import { FormSchema, Locale } from '../formspike/schema';
import type { WorkTask } from '../formspike/normalize';
import { AntdFormView } from './AntdFormView';
import {
  buildCreateItems, createKindLabel, CreateFilter, CreateItem,
  filterCreateItems, normalizeDefinitions,
} from './createNewLogic';
import { FormProblems } from './FormProblems';
import { EditorLoading, IconBtn, InlineError, toastError, toastSuccess } from './ui';
import type { WorkspaceAppSummary } from './workspaceapp/api';

// Create New theo definition thật: chỉ thứ tạo được — case/process
// đã deploy (GET /api/work/definitions) + việc độc lập; trang ứng
// dụng là lối MỞ (sidebar), không trộn vào modal tạo (wave1b ui-4).
// Process có
// start form thì mở form ngay trong modal, submit là tạo instance;
// còn lại chọn là start instance thật. Không creation hardcode.

interface StartFormState {
  item: CreateItem;
  schema: FormSchema;
  variables: Record<string, unknown>;
  problems: FormProblem[];
}

function kindIcon(item: CreateItem) {
  if (item.kind === 'case') return <ApartmentOutlined aria-hidden />;
  if (item.kind === 'app') return <AppstoreOutlined aria-hidden />;
  return <RocketOutlined aria-hidden />;
}

export function CreateNewModal({ identity, locale, open, handlers,
  onClose, onOpenApp, onStarted, onCreatedTask }: {
  identity: Identity;
  locale: Locale;
  open: boolean;
  apps: WorkspaceAppSummary[];
  handlers: FormHandlers;
  onClose: () => void;
  onOpenApp: (appUrl: string, pageUrl: string) => void;
  onStarted: (kind: 'case' | 'process', instanceId: string,
    definitionKey: string, name: string) => void;
  /** T8 ad-hoc task created. */
  onCreatedTask?: (task: WorkTask) => void;
}) {
  const [definitions, setDefinitions] = useState<CreateItem[]>([]);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [query, setQuery] = useState('');
  const [filter, setFilter] = useState<CreateFilter>('all');
  const [busyId, setBusyId] = useState<string | null>(null);
  const [startForm, setStartForm] = useState<StartFormState | null>(null);
  const [adHocOpen, setAdHocOpen] = useState(false);
  const [adHoc, setAdHoc] = useState({
    name: '', assignee: '', dueDate: '', description: '',
  });

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const payload = await workApi.listDefinitions(identity);
      setDefinitions(normalizeDefinitions(payload));
    } catch (loadError) {
      setError(describeError(loadError));
    } finally {
      setLoading(false);
    }
  }, [identity]);

  useEffect(() => {
    if (!open) return;
    setQuery('');
    setFilter('all');
    setStartForm(null);
    setAdHocOpen(false);
    setAdHoc({ name: '', assignee: '', dueDate: '', description: '' });
    setBusyId(null);
    void load();
  }, [open, load]);

  const items = useMemo(
    () => filterCreateItems(
      buildCreateItems(definitions, [], locale), query, filter),
    [definitions, locale, query, filter]);

  const select = async (item: CreateItem) => {
    if (busyId) return;
    if (item.kind === 'app') {
      if (item.appUrl && item.pageUrl) onOpenApp(item.appUrl, item.pageUrl);
      onClose();
      return;
    }
    if (!item.key) return;
    setBusyId(item.id);
    try {
      if (item.kind === 'process' && item.hasStartForm) {
        const payload = await workApi.getStartForm(identity, item.key);
        const { schema, variables } = normalizeRuntimeForm(payload, item.key);
        if (!schema) {
          toastError(tr('design.startFormIsEmpty'));
          return;
        }
        setStartForm({ item, schema, variables, problems: [] });
        return;
      }
      const body = await workApi.startDefinition(identity, item.kind, item.key);
      const instanceId = typeof body.instanceId === 'string'
        ? body.instanceId : '';
      toastSuccess(`✓ ${item.name}`);
      onClose();
      if (instanceId) onStarted(item.kind, instanceId, item.key, item.name);
    } catch (startError) {
      toastError(describeError(startError));
    } finally {
      setBusyId(null);
    }
  };

  const startHandlers: FormHandlers = {
    ...handlers,
    onSubmit: (result: SubmitResult) => {
      if (!startForm?.item.key) return;
      if (result.ok) {
        const body = isRecord(result.body) ? result.body : {};
        const instanceId = typeof body.processInstanceId === 'string'
          ? body.processInstanceId
          : typeof body.id === 'string' ? body.id : '';
        toastSuccess(`✓ ${startForm.item.name}`);
        onClose();
        if (instanceId) {
          onStarted('process', instanceId,
            startForm.item.key, startForm.item.name);
        }
      } else {
        setStartForm({ ...startForm, problems: result.problems });
      }
    },
    onOpenWorkItem: (item) => {
      onClose();
      handlers.onOpenWorkItem?.(item);
    },
  };

  return (
    <Modal open={open} onCancel={onClose} footer={null} width={640}
      destroyOnHidden className="work-create-modal"
      title={startForm ? startForm.item.name : tr('work.createNew')}>
      {startForm ? (
        <div>
          <div className="row" style={{ marginBottom: 8 }}>
            <IconBtn label={tr('common.back')}
              onClick={() => setStartForm(null)}>
              <ArrowLeftOutlined />
            </IconBtn>
            <span className="badge">
              <FormOutlined aria-hidden /> {tr('design.startForm')}
            </span>
          </div>
          <AntdFormView
            key={`create-${startForm.item.key}-${locale}-${identity.tenant}-${identity.user}`}
            identity={identity}
            schema={startForm.schema}
            locale={locale}
            submitUrl={startSubmitUrl(startForm.item.key ?? '')}
            initialData={startForm.variables}
            handlers={startHandlers}
          />
          {startForm.problems.length > 0 && (
            <div className="work-form-problems" role="alert">
              <FormProblems problems={startForm.problems} />
            </div>
          )}
        </div>
      ) : adHocOpen ? (
        <div className="doc-model-fields">
          <Input autoFocus value={adHoc.name} placeholder={tr('common.name60f6')}
            aria-label={tr('design.taskName')}
            onChange={(e) => setAdHoc({ ...adHoc, name: e.target.value })} />
          <Input value={adHoc.assignee} placeholder={tr('common.assignee')}
            aria-label={tr('design.taskAssignee')}
            onChange={(e) => setAdHoc({ ...adHoc, assignee: e.target.value })} />
          <Input type="datetime-local" value={adHoc.dueDate}
            aria-label={tr('design.taskDueDate')}
            onChange={(e) => setAdHoc({ ...adHoc, dueDate: e.target.value })} />
          <Input.TextArea value={adHoc.description}
            placeholder={tr('common.description')} aria-label={tr('design.taskDescription')}
            onChange={(e) => setAdHoc({
              ...adHoc, description: e.target.value,
            })} />
          <div className="row">
            <Button onClick={() => setAdHocOpen(false)}>
              {tr('common.back')}
            </Button>
            <Button type="primary" disabled={!adHoc.name.trim()}
              loading={busyId === 'adhoc'}
              onClick={() => {
                setBusyId('adhoc');
                workApi.createAdHocTask(identity, {
                  name: adHoc.name.trim(),
                  ...(adHoc.assignee.trim()
                    ? { assignee: adHoc.assignee.trim() } : {}),
                  ...(adHoc.dueDate
                    ? { dueDate: new Date(adHoc.dueDate).toISOString() }
                    : {}),
                  ...(adHoc.description
                    ? { description: adHoc.description } : {}),
                }).then((body) => {
                  toastSuccess(`✓ ${adHoc.name.trim()}`);
                  onClose();
                  onCreatedTask?.({
                    ...(body as unknown as WorkTask),
                    candidateUsers: [], candidateGroups: [],
                  });
                }).catch((e) => toastError(describeError(e)))
                  .finally(() => setBusyId(null));
              }}>
              {tr('design.createTask')}
            </Button>
          </div>
        </div>
      ) : (
        <div>
          <button type="button" className="work-create-item"
            style={{ marginBottom: 10 }}
            onClick={() => setAdHocOpen(true)}>
            <span className="work-create-icon">
              <FormOutlined aria-hidden />
            </span>
            <span className="work-create-text">
              <strong>{tr('design.standaloneTask')}</strong>
            </span>
          </button>
          <Input allowClear autoFocus prefix={<SearchOutlined aria-hidden />}
            placeholder={tr('form.search')} value={query} aria-label={tr('form.search')}
            onChange={(e) => setQuery(e.target.value)} />
          <Segmented size="small" value={filter} className="work-create-filter"
            aria-label={tr('common.filter')}
            options={[
              { label: tr('common.all'), value: 'all' },
              { label: tr('work.kindCase'), value: 'case' },
              { label: tr('work.kindProcess'), value: 'process' },
            ]}
            onChange={(value) => setFilter(value as CreateFilter)} />
          {error && (
            <InlineError error={error} onRetry={() => void load()}
              onDismiss={() => setError(null)} />
          )}
          {loading && items.length === 0
            ? <EditorLoading />
            : items.length === 0
              ? <p className="muted work-empty">
                  {tr('design.nothingToCreateYet')}
                </p>
              : (
                <div className="work-create-list" role="list">
                  {items.map((item) => (
                    <button key={item.id} type="button" role="listitem"
                      className="work-create-item"
                      disabled={busyId !== null}
                      onClick={() => void select(item)}>
                      <span className="work-create-icon">{kindIcon(item)}</span>
                      <span className="work-create-text">
                        <strong>{item.name}</strong>
                        <span className="muted">{item.subtitle}</span>
                      </span>
                      <span className="badge">
                        {createKindLabel(item.kind)}
                      </span>
                      {item.hasStartForm && (
                        <span className="badge">
                          <FormOutlined aria-hidden /> {tr('common.form')}
                        </span>
                      )}
                      {busyId === item.id && (
                        <span className="muted">…</span>
                      )}
                    </button>
                  ))}
                </div>
              )}
        </div>
      )}
    </Modal>
  );
}
