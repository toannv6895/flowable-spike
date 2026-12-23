import { t as tr } from '../i18n';
import { useCallback, useEffect, useRef, useState } from 'react';
import { Identity } from '../api/types';
import { describeError, FormApiError, workApi } from '../formspike/api';
import {
  caseInstanceSubmitUrl, processInstanceSubmitUrl, taskSubmitUrl,
} from '../formspike/constants';
import { FormHandlers, SubmitResult } from '../formspike/env';
import {
  extractFileRefs, FormProblem, normalizeFormDefinition,
  normalizeRuntimeForm, normalizeScopeForm,
} from '../formspike/normalize';
import { FormSchema, Locale } from '../formspike/schema';
import { AntdFormView } from './AntdFormView';
import { FormProblems } from './FormProblems';
import { EditorLoading, InlineError } from './ui';
import {
  isKnownNoFormTask, rememberNoFormTask,
} from './workFormNoFormCache';

// Form thật trong detail: task form hoặc scope form của case/process,
// render bằng form engine hiện có, submit theo endpoint hiện tại.
// Chưa gắn form là empty state trung tính, lỗi tải là InlineError
// + retry (không banner, không errorCode/HTTP lộ mặc định).

export type WorkFormTarget =
  | { kind: 'task'; taskId: string; formKey?: string | null }
  | { kind: 'case' | 'process'; instanceId: string };

const NO_FORM_CODES = new Set([
  'FORM_TASK_HAS_NO_FORM',
  // Completed task: runtime task gone, form unavailable = neutral.
  'FORM_TASK_NOT_FOUND',
  'FORM_PROCESS_HAS_NO_FORM',
  'FORM_CASE_HAS_NO_FORM',
]);

export function WorkFormPane({ identity, locale, target, handlers,
  readOnly = false, onValuesChange, onFormPresence, summary,
  noFormHint }: {
  identity: Identity;
  locale: Locale;
  target: WorkFormTarget;
  handlers: FormHandlers;
  /** Unassigned/completed task: form read-only until claim. */
  readOnly?: boolean;
  /** Live form values for Save draft (T3). */
  onValuesChange?: (values: Record<string, unknown>) => void;
  /** Reports whether a form exists (Save hides when it does not). */
  onFormPresence?: (hasForm: boolean) => void;
  /** Useful facts shown instead of a blank no-form panel. */
  summary?: { label: string; value: string }[];
  /** Next step for the no-form state, by task state (claim/complete
      live in the header; the hint points there, no duplicate CTA). */
  noFormHint?: string;
}) {
  const [schema, setSchema] = useState<FormSchema | null>(null);
  const [variables, setVariables] = useState<Record<string, unknown>>({});
  const [loading, setLoading] = useState(true);
  const [noForm, setNoForm] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [problems, setProblems] = useState<FormProblem[]>([]);
  const loadSeq = useRef(0);
  // formKey === null là đã biết chắc không có form (detail/list trả
  // về): hiện Chưa gắn form ngay, không gọi endpoint form để nhận
  // 404 lặp lại (wave1 runtime-2). formKey undefined = chưa biết.
  const knownNoForm = target.kind === 'task'
    && (target.formKey === null
      || isKnownNoFormTask(identity.tenant, target.taskId));
  const targetKey = target.kind === 'task'
    ? `task:${target.taskId}:${knownNoForm ? 'noform' : 'form'}`
    : `${target.kind}:${target.instanceId}`;

  const load = useCallback(async () => {
    const seq = ++loadSeq.current;
    if (knownNoForm) {
      setSchema(null);
      setNoForm(true);
      setError(null);
      setProblems([]);
      setLoading(false);
      onFormPresence?.(false);
      return;
    }
    setLoading(true);
    setError(null);
    setNoForm(false);
    setProblems([]);
    try {
      let nextSchema: FormSchema | null = null;
      let nextVariables: Record<string, unknown> = {};
      if (target.kind === 'task') {
        const payload = await workApi.getTaskForm(identity, target.taskId);
        const runtime = normalizeRuntimeForm(
          payload, target.formKey ?? undefined);
        nextSchema = runtime.schema;
        nextVariables = runtime.variables;
        const formKey = runtime.formKey ?? target.formKey ?? undefined;
        if (!nextSchema && formKey) {
          const definition = await workApi.getFormDefinition(identity, formKey);
          nextSchema = normalizeFormDefinition(definition, formKey);
        }
      } else {
        const payload = target.kind === 'process'
          ? await workApi.getProcessInstanceForm(identity, target.instanceId)
          : await workApi.getCaseInstanceForm(identity, target.instanceId);
        const scope = normalizeScopeForm(payload);
        nextSchema = scope.schema;
        nextVariables = scope.variables;
        if (!nextSchema && scope.formKey) {
          const definition = await workApi.getFormDefinition(
            identity, scope.formKey);
          nextSchema = normalizeFormDefinition(definition, scope.formKey);
        }
      }
      if (seq !== loadSeq.current) return;
      if (!nextSchema) {
        if (target.kind === 'task') {
          rememberNoFormTask(identity.tenant, target.taskId);
        }
        setSchema(null);
        setNoForm(true);
        onFormPresence?.(false);
        return;
      }
      onFormPresence?.(true);
      setSchema(nextSchema);
      setVariables(nextVariables);
      const files = extractFileRefs(nextVariables);
      files.forEach((file) => handlers.onUpload?.(file));
    } catch (loadError) {
      if (seq !== loadSeq.current) return;
      if (loadError instanceof FormApiError
          && NO_FORM_CODES.has(loadError.errorCode)) {
        if (target.kind === 'task') {
          rememberNoFormTask(identity.tenant, target.taskId);
        }
        setSchema(null);
        setNoForm(true);
        onFormPresence?.(false);
        return;
      }
      setError(describeError(loadError));
    } finally {
      if (seq === loadSeq.current) setLoading(false);
    }
    // handlers identity changes per render in the parent; loading is
    // keyed by target + identity only.
    // eslint-disable-next-line react-hooks/exhaustive-deps
    // identity object có thể được tạo lại mỗi render ở cha; khoá
    // theo tenant/user/groups để không fetch lại form (404) lặp.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [identity.tenant, identity.user, identity.groups, targetKey]);

  useEffect(() => {
    setSchema(null);
    void load();
  }, [load]);

  const paneHandlers: FormHandlers = {
    ...handlers,
    onSubmit: (result: SubmitResult) => {
      setProblems(result.ok ? [] : result.problems);
      handlers.onSubmit?.(result);
    },
  };

  if (loading && !schema) return <EditorLoading />;
  if (error) {
    return <InlineError error={error} onRetry={() => void load()}
      onDismiss={() => setError(null)} />;
  }
  if (noForm || !schema) {
    return (
      <div className="work-empty-state work-no-form" role="status"
        data-region="work.form">
        <p><strong>{tr('work.noFormAttached')}</strong></p>
        <p className="muted">{noFormHint ?? tr('work.noFormHint')}</p>
        {summary && summary.length > 0 && (
          <dl className="work-no-form-summary">
            {summary.map((row) => (
              <div key={row.label}>
                <dt>{row.label}</dt><dd>{row.value}</dd>
              </div>
            ))}
          </dl>
        )}
      </div>
    );
  }
  return (
    <div className="work-form-pane" data-region="work.form">
      <fieldset disabled={readOnly} className="work-form-fieldset">
      <AntdFormView
        key={`${targetKey}-${locale}-${identity.tenant}-${identity.user}-${identity.groups}`}
        identity={identity}
        schema={schema}
        locale={locale}
        submitUrl={target.kind === 'task'
          ? taskSubmitUrl(target.taskId)
          : target.kind === 'process'
            ? processInstanceSubmitUrl(target.instanceId)
            : caseInstanceSubmitUrl(target.instanceId)}
        initialData={variables}
        handlers={paneHandlers}
        onDataChange={onValuesChange}
      />
      </fieldset>
      {problems.length > 0 && (
        <div className="work-form-problems" role="alert">
          <FormProblems problems={problems} />
        </div>
      )}
    </div>
  );
}
