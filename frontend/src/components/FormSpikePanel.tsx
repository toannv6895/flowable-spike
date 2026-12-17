import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { Identity } from '../api/types';
import { describeError, workApi } from '../formspike/api';
import { LOAN_FORM_KEY, SAMPLE_PAGE_KEY } from '../formspike/constants';
import { FormHandlers, SubmitResult } from '../formspike/env';
import {
  extractFileRefs,
  FileRef,
  FormProblem,
  normalizeFormDefinition,
  normalizeUnifiedPageDefinition,
} from '../formspike/normalize';
import {
  FormSchema,
  Locale,
  loanForm,
  UnifiedPageSchema,
} from '../formspike/schema';
import { legacyPageToUnified } from '../formspike/pageUnify';
import { slaDefinitionsPage } from '../formspike/schema';
import { AntdFormView } from './AntdFormView';
import { FormBuilder } from './FormBuilder';
import { FileDownloadLinks } from './FileDownloadLinks';
import { FormProblems } from './FormProblems';
import { registerSaveHandler } from './saveAll';

// Form Engine: schema của mình -> adapter -> antd render.
// Outcome gọi POST /api/forms/{key}/submit thật; file upload POST
// /api/forms/files; user/group picker /api/identity/users|groups;
// datasource masterData/serviceRegistry resolve qua /api/forms/datasources/*;
// page datatable tải definition GET /api/pages/slaDefinitionsPage và data
// GET .../data (lỗi thì fallback definition hardcode, ghi rõ nguồn);
// builder kéo-thả trên schema riêng (+ JSON nâng cao), validate/deploy /api/forms.

interface Submission {
  submissionId?: string;
  outcome?: string;
  variables?: Record<string, unknown>;
  definitionVersion?: number;
}

export function FormSpikePanel({ identity, initialMode = 'run', formKey = LOAN_FORM_KEY,
  pageKey = SAMPLE_PAGE_KEY, onDirtyChange, saveTabId }: {
  identity: Identity;
  initialMode?: 'run' | 'builder' | 'page';
  formKey?: string;
  pageKey?: string;
  onDirtyChange?: (dirty: boolean) => void;
  /** Tab id ở Design shell (type/modelKey) cho save-all. */
  saveTabId?: string;
}) {
  const [locale] = useState<Locale>('vi');
  const [mode] = useState<'run' | 'builder' | 'page'>(initialMode);
  const initialForm: FormSchema = formKey === LOAN_FORM_KEY ? loanForm
    : { ...loanForm, key: formKey, name: formKey };
  const initialPage: UnifiedPageSchema = pageKey === SAMPLE_PAGE_KEY
    ? legacyPageToUnified(slaDefinitionsPage)
    : {
        key: pageKey, name: pageKey, modelType: 'page', schemaVersion: 2,
        components: [{ id: 'title', type: 'heading', label: pageKey }],
        outcomes: [],
      };
  const [formSchema, setFormSchema] = useState<FormSchema>(initialForm);
  const [formSource, setFormSource] = useState('hardcoded fallback (chưa tải backend)');
  const [submission, setSubmission] = useState<Submission | null>(null);
  const [submitProblems, setSubmitProblems] = useState<FormProblem[]>([]);
  const [uploadedFiles, setUploadedFiles] = useState<FileRef[]>([]);
  const [apiError, setApiError] = useState<string | null>(null);

  // Schema builder giữ ở panel để chuyển tab không mất bản sửa dở;
  // definition tải từ backend chỉ ghi đè khi chưa sửa.
  const [builderSchema, setBuilderSchema] = useState<FormSchema>(initialForm);
  const builderDirty = useRef(false);

  const [pageSchema, setPageSchema] = useState<UnifiedPageSchema>(initialPage);
  const [pageSource, setPageSource] = useState('hardcoded fallback (chưa tải backend)');
  // Page builder giữ schema riêng ở panel như form builder.
  const [pageBuilderSchema, setPageBuilderSchema] = useState<UnifiedPageSchema>(initialPage);
  const pageBuilderDirty = useRef(false);


  // Form definition từ backend /api/forms nếu có; lỗi thì dùng bản hardcode.
  useEffect(() => {
    let cancelled = false;
    workApi.getFormDefinition(identity, formKey)
      .then((definition) => {
        const content = normalizeFormDefinition(definition, formKey);
        if (!cancelled && content) {
          const version = (definition as { version?: unknown })?.version;
          setFormSchema(content);
          setFormSource(`backend /api/forms/${formKey} v${version ?? '?'}`);
          if (!builderDirty.current) {
            setBuilderSchema(content);
          }
        } else if (!cancelled) {
          setFormSource('hardcoded fallback (backend trả definition không có components[])');
        }
      })
      .catch((error: unknown) => {
        if (!cancelled) {
          setFormSource(`hardcoded fallback (lỗi tải backend: ${describeError(error)})`);
        }
      });
    return () => { cancelled = true; };
  }, [identity, formKey]);

  // Page definition từ backend /api/pages/{key}; lỗi thì fallback hardcode
  // (data vẫn từ /api/pages/{key}/data) và ghi rõ nguồn.
  useEffect(() => {
    let cancelled = false;
    workApi.getPageDefinition(identity, pageKey)
      .then((definition) => {
        const page = normalizeUnifiedPageDefinition(definition, pageKey);
        if (!cancelled && page) {
          setPageSchema(page);
          if (!pageBuilderDirty.current) {
            setPageBuilderSchema(page);
          }
          setPageSource(`backend /api/pages/${pageKey}`);
        } else if (!cancelled) {
          setPageSchema(initialPage);
          setPageSource('hardcoded fallback (backend trả page definition không hợp lệ)');
        }
      })
      .catch((error: unknown) => {
        if (!cancelled) {
          setPageSchema(initialPage);
          setPageSource(`hardcoded fallback (lỗi tải backend: ${describeError(error)})`);
        }
      });
    return () => { cancelled = true; };
  }, [identity]);

  const handleSubmit = useCallback((result: SubmitResult) => {
    if (result.kind !== 'form') return;
    if (result.ok) {
      setSubmission(result.body as Submission);
      setSubmitProblems([]);
      setApiError(null);
      setUploadedFiles((current) => mergeFiles(current, extractFileRefs(result.body)));
    } else {
      setSubmission(null);
      setSubmitProblems(result.problems);
    }
  }, []);

  const handlers: FormHandlers = useMemo(() => ({
    onSubmit: handleSubmit,
    onUpload: (file) => setUploadedFiles((current) => mergeFiles(current, [file])),
    onApiError: (message) => setApiError(message),
  }), [handleSubmit]);

  const identityKey = `${identity.tenant}-${identity.user}-${identity.groups}`;

  // Save-all: form/page deploy definition đang sửa dở trong builder.
  const saveAllState = useRef({ builderSchema, pageBuilderSchema, identity, mode });
  saveAllState.current = { builderSchema, pageBuilderSchema, identity, mode };
  useEffect(() => {
    if (mode === 'run') return undefined;
    const tabId = saveTabId ?? (mode === 'page' ? `page/${pageKey}` : `form/${formKey}`);
    return registerSaveHandler(tabId, {
      label: mode === 'page' ? pageKey : formKey,
      isDirty: () => (mode === 'page'
        ? pageBuilderDirty.current : builderDirty.current),
      save: async () => {
        const state = saveAllState.current;
        if (state.mode === 'page') {
          await workApi.deployPageDefinition(
            state.identity, state.pageBuilderSchema);
          pageBuilderDirty.current = false;
          onDirtyChange?.(false);
        } else {
          await workApi.deployFormDefinition(
            state.identity, state.builderSchema);
          builderDirty.current = false;
          onDirtyChange?.(false);
        }
      },
    });
    // onDirtyChange ổn định theo tab ở DesignShell.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [mode, formKey, pageKey, saveTabId]);

  return (
    <div>
      <section className="card" style={{ marginBottom: 16 }}>
        {mode === 'page' ? (
          <>
            <FormBuilder
              identity={identity}
              locale={locale}
              modelType="page"
              schema={pageBuilderSchema}
              onSchemaChange={(next, options) => {
                pageBuilderDirty.current = options?.dirty ?? true;
                onDirtyChange?.(pageBuilderDirty.current);
                setPageBuilderSchema(next as UnifiedPageSchema);
              }}
              handlers={handlers}
              onDeployed={(deployed, version) => {
                setPageSchema(deployed as UnifiedPageSchema);
                setPageSource(`backend /api/pages/${deployed.key} v${version ?? '?'}`);
              }}
            />
          </>
        ) : mode === 'run' ? (
          <>
            <AntdFormView
              key={`run-${locale}-${formSource}-${identityKey}`}
              identity={identity}
              schema={formSchema}
              locale={locale}
              handlers={handlers}
            />
          </>
        ) : (
          <>
            <FormBuilder
              identity={identity}
              locale={locale}
              schema={builderSchema}
              onSchemaChange={(next, options) => {
                builderDirty.current = options?.dirty ?? true;
                onDirtyChange?.(builderDirty.current);
                setBuilderSchema(next);
              }}
              handlers={handlers}
              onDeployed={(deployed, version) => {
                setFormSchema(deployed);
                setFormSource(`backend /api/forms/${deployed.key} v${version ?? '?'}`);
              }}
            />
          </>
        )}

        {apiError && (
          <div className="alert error" style={{ marginTop: 12 }}>{apiError}</div>
        )}
        <FileDownloadLinks identity={identity} files={uploadedFiles} />
        {submission && (
          <div className="alert success" style={{ marginTop: 12 }}>
            Đã submit: submissionId <code>{submission.submissionId ?? '?'}</code>,
            outcome <code>{submission.outcome ?? '?'}</code>,
            definitionVersion {submission.definitionVersion ?? '?'}.
            <pre style={{ marginTop: 8 }}>
              {JSON.stringify(submission.variables ?? {}, null, 2)}
            </pre>
          </div>
        )}
        {submitProblems.length > 0 && (
          <div className="alert error" style={{ marginTop: 12 }}>
            Submit bị từ chối (problems):
            <FormProblems problems={submitProblems} />
          </div>
        )}
      </section>
      <section className="card">
        <h2>Page</h2>
        <AntdFormView
          key={`page-${locale}-${pageSource}-${identityKey}`}
          identity={identity}
          schema={pageSchema}
          locale={locale}
          handlers={handlers}
        />
      </section>
    </div>
  );
}

function mergeFiles(current: FileRef[], incoming: FileRef[]): FileRef[] {
  const byId = new Map(current.map((file) => [file.fileId, file]));
  for (const file of incoming) {
    byId.set(file.fileId, { ...byId.get(file.fileId), ...file });
  }
  return [...byId.values()];
}
