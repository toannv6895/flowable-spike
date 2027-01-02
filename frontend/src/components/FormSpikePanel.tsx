import { t as tr, useLocale } from '../i18n';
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
import { usePublishEditorVersion } from './editorVersion';
import { useToastNotice } from './ui';

// Form Engine: schema của mình -> adapter -> antd render.
// Outcome gọi POST /api/forms/{key}/submit thật; file upload POST
// /api/forms/files; user/group picker /api/identity/users|groups;
// datasource masterData/serviceRegistry resolve qua /api/forms/datasources/*;
// mode page tải definition GET /api/pages/{pageKey} (lỗi thì giữ fallback
// local; riêng page mẫu slaDefinitionsPage có fallback hardcode);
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
  const locale = useLocale();
  const [mode] = useState<'run' | 'builder' | 'page'>(initialMode);
  // Preview duy nhất qua nút eye trong toolbar FormBuilder; không còn
  // section preview phía dưới editor (tránh duplicate layout).
  const initialForm: FormSchema = formKey === LOAN_FORM_KEY ? loanForm
    : { ...loanForm, key: formKey, name: tr('formBuilder.newFormName') };
  // Fallback hardcode slaDefinitionsPage chỉ ở mode page (mở đúng page mẫu);
  // mode form/run không mang default SLA page theo (residue rò builder).
  const initialPage: UnifiedPageSchema = mode === 'page' && pageKey === SAMPLE_PAGE_KEY
    ? legacyPageToUnified(slaDefinitionsPage)
    : {
        // Definition chưa có (404): giấy trắng trung tính, không hiện
        // key thô làm tiêu đề (finding Page builder UI9B).
        key: pageKey, name: tr('formBuilder.newPageName'),
        modelType: 'page', schemaVersion: 2,
        components: [{ id: 'title', type: 'heading',
          label: tr('formBuilder.newPageName') }],
        outcomes: [],
      };
  const [formSchema, setFormSchema] = useState<FormSchema>(initialForm);
  const [formSource, setFormSource] = useState(tr('formBuilder.hardcodedFallbackBackendNotLoadedYet'));
  const [submission, setSubmission] = useState<Submission | null>(null);
  const [submitProblems, setSubmitProblems] = useState<FormProblem[]>([]);
  const [uploadedFiles, setUploadedFiles] = useState<FileRef[]>([]);
  const [apiError, setApiError] = useState<string | null>(null);
  // Version definition báo lên shell header (nguồn duy nhất).
  const [definitionVersion, setDefinitionVersion] = useState<number | null>(null);
  // Nonce deploy qua save-all: builder xoá dirty theo tín hiệu này.
  const [externalDeployedNonce, setExternalDeployedNonce] = useState(0);
  usePublishEditorVersion(saveTabId, definitionVersion);
  useToastNotice(null, apiError);

  // Schema builder giữ ở panel để chuyển tab không mất bản sửa dở;
  // definition tải từ backend chỉ ghi đè khi chưa sửa.
  const [builderSchema, setBuilderSchema] = useState<FormSchema>(initialForm);
  const builderDirty = useRef(false);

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
          if (typeof version === 'number') setDefinitionVersion(version);
          setFormSchema(content);
          setFormSource(`backend /api/forms/${formKey} v${version ?? '?'}`);
          if (!builderDirty.current) {
            setBuilderSchema(content);
          }
        } else if (!cancelled) {
          setFormSource(tr('formBuilder.hardcodedFallbackBackendReturnedADefinitionWithout'));
        }
      })
      .catch((error: unknown) => {
        if (!cancelled) {
          setFormSource(tr('formBuilder.hardcodedFallbackBackendLoadError', [describeError(error)]));
        }
      });
    return () => { cancelled = true; };
  }, [identity, formKey]);

  // Page definition từ backend /api/pages/{key} — chỉ ở mode page, mode
  // form/run không tải page (trước đây builder form cũng GET page mẫu).
  // Lỗi thì giữ fallback local trong builder.
  useEffect(() => {
    if (mode !== 'page') return undefined;
    let cancelled = false;
    workApi.getPageDefinition(identity, pageKey)
      .then((definition) => {
        const version = (definition as { version?: unknown })?.version;
        if (typeof version === 'number') setDefinitionVersion(version);
        const page = normalizeUnifiedPageDefinition(definition, pageKey);
        if (!cancelled && page) {
          if (!pageBuilderDirty.current) {
            setPageBuilderSchema(page);
          }
        }
        // Lỗi tải: giữ fallback hardcode trong builder.
      })
      .catch(() => undefined);
    return () => { cancelled = true; };
  }, [identity, mode, pageKey]);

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
        const deployed = state.mode === 'page'
          ? await workApi.deployPageDefinition(
            state.identity, state.pageBuilderSchema)
          : await workApi.deployFormDefinition(
            state.identity, state.builderSchema);
        const version = (deployed as { version?: unknown })?.version;
        if (typeof version === 'number') setDefinitionVersion(version);
        if (state.mode === 'page') pageBuilderDirty.current = false;
        else builderDirty.current = false;
        onDirtyChange?.(false);
        setExternalDeployedNonce((nonce) => nonce + 1);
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
              externalDeployed={{ nonce: externalDeployedNonce, version: definitionVersion ?? undefined }}
              onDeployed={(_deployed, version) => {
                if (typeof version === 'number') {
                  setDefinitionVersion(version);
                }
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
              externalDeployed={{ nonce: externalDeployedNonce, version: definitionVersion ?? undefined }}
              onDeployed={(deployed, version) => {
                if (typeof version === 'number') {
                  setDefinitionVersion(version);
                }
                setFormSchema(deployed);
                setFormSource(`backend /api/forms/${deployed.key} v${version ?? '?'}`);
              }}
            />
          </>
        )}

        <FileDownloadLinks identity={identity} files={uploadedFiles} />
        {submission && (
          <details className="inline-error-details" style={{ marginTop: 12 }}>
            <summary>
              {tr('formBuilder.submitted')}{submission.outcome ? ` · ${submission.outcome}` : ''}
            </summary>
            <pre style={{ marginTop: 8 }}>
              {JSON.stringify(submission.variables ?? {}, null, 2)}
            </pre>
          </details>
        )}
        {submitProblems.length > 0 && (
          <div className="inline-error" role="alert">
            <span className="inline-error-text">
              <FormProblems problems={submitProblems} />
            </span>
          </div>
        )}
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
