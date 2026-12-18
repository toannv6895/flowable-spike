import { useCallback, useEffect, useMemo, useState } from 'react';
import {
  ApartmentOutlined, AppstoreOutlined, ArrowLeftOutlined,
  FormOutlined, RocketOutlined, SearchOutlined,
} from '@ant-design/icons';
import { Input, Modal, Segmented } from 'antd';
import { Identity } from '../api/types';
import { describeError, workApi } from '../formspike/api';
import { startSubmitUrl } from '../formspike/constants';
import { FormHandlers, SubmitResult } from '../formspike/env';
import {
  FormProblem, isRecord, normalizeRuntimeForm,
} from '../formspike/normalize';
import { FormSchema, Locale } from '../formspike/schema';
import { AntdFormView } from './AntdFormView';
import {
  buildCreateItems, CreateFilter, CreateItem, filterCreateItems,
  normalizeDefinitions,
} from './createNewLogic';
import { FormProblems } from './FormProblems';
import { EditorLoading, IconBtn, InlineError, toastError, toastSuccess } from './ui';
import type { WorkspaceAppSummary } from './workspaceapp/api';

// Create New theo definition thật: case/process đã deploy (GET
// /api/work/definitions) + Workspace App page mở được. Process có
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

export function CreateNewModal({ identity, locale, open, apps, handlers,
  onClose, onOpenApp, onStarted }: {
  identity: Identity;
  locale: Locale;
  open: boolean;
  apps: WorkspaceAppSummary[];
  handlers: FormHandlers;
  onClose: () => void;
  onOpenApp: (appUrl: string, pageUrl: string) => void;
  onStarted: (kind: 'case' | 'process', instanceId: string,
    definitionKey: string, name: string) => void;
}) {
  const [definitions, setDefinitions] = useState<CreateItem[]>([]);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [query, setQuery] = useState('');
  const [filter, setFilter] = useState<CreateFilter>('all');
  const [busyId, setBusyId] = useState<string | null>(null);
  const [startForm, setStartForm] = useState<StartFormState | null>(null);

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
    setBusyId(null);
    void load();
  }, [open, load]);

  const items = useMemo(
    () => filterCreateItems(
      buildCreateItems(definitions, apps, locale), query, filter),
    [definitions, apps, locale, query, filter]);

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
          toastError(locale === 'en'
            ? 'Start form is empty' : 'Start form trống');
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
      title={startForm ? startForm.item.name : 'Create New'}>
      {startForm ? (
        <div>
          <div className="row" style={{ marginBottom: 8 }}>
            <IconBtn label={locale === 'en' ? 'Back' : 'Quay lại'}
              onClick={() => setStartForm(null)}>
              <ArrowLeftOutlined />
            </IconBtn>
            <span className="badge">
              <FormOutlined aria-hidden /> Start form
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
      ) : (
        <div>
          <Input allowClear autoFocus prefix={<SearchOutlined aria-hidden />}
            placeholder="Search" value={query} aria-label="Search"
            onChange={(e) => setQuery(e.target.value)} />
          <Segmented size="small" value={filter} className="work-create-filter"
            aria-label="Filter"
            options={[
              { label: 'All', value: 'all' },
              { label: 'Case', value: 'case' },
              { label: 'Process', value: 'process' },
              { label: 'App', value: 'app' },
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
                  {locale === 'en' ? 'Nothing to create yet'
                    : 'Chưa có mục nào để tạo'}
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
                      {item.hasStartForm && (
                        <span className="badge">
                          <FormOutlined aria-hidden /> Form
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
