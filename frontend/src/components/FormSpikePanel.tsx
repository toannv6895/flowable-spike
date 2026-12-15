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
  normalizePageDefinition,
} from '../formspike/normalize';
import {
  FormSchema,
  Locale,
  loanForm,
  PageSchema,
  slaDefinitionsPage,
} from '../formspike/schema';
import { AntdFormView, AntdPageView } from './AntdFormView';
import { FormBuilder } from './FormBuilder';
import { PageBuilder } from './PageBuilder';
import { FileDownloadLinks } from './FileDownloadLinks';
import { FormProblems } from './FormProblems';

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
  pageKey = SAMPLE_PAGE_KEY }: {
  identity: Identity;
  initialMode?: 'run' | 'builder' | 'page';
  formKey?: string;
  pageKey?: string;
}) {
  const [locale, setLocale] = useState<Locale>('vi');
  const [mode, setMode] = useState<'run' | 'builder' | 'page'>(initialMode);
  const initialForm: FormSchema = formKey === LOAN_FORM_KEY ? loanForm
    : { ...loanForm, key: formKey, name: formKey };
  const initialPage: PageSchema = pageKey === SAMPLE_PAGE_KEY ? slaDefinitionsPage
    : { ...slaDefinitionsPage, key: pageKey, name: pageKey };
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

  const [pageSchema, setPageSchema] = useState<PageSchema>(initialPage);
  const [pageSource, setPageSource] = useState('hardcoded fallback (chưa tải backend)');
  // Page builder giữ schema riêng ở panel như form builder.
  const [pageBuilderSchema, setPageBuilderSchema] = useState<PageSchema>(initialPage);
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
        const page = normalizePageDefinition(definition, pageKey);
        if (!cancelled && page) {
          setPageSchema(page);
          if (!pageBuilderDirty.current) {
            setPageBuilderSchema(page);
          }
          setPageSource(`backend /api/pages/${pageKey}, data ${page.datasource.url}`);
        } else if (!cancelled) {
          setPageSchema(initialPage);
          setPageSource('hardcoded fallback (backend trả page definition không có columns[]), '
            + `data ${initialPage.datasource.url}`);
        }
      })
      .catch((error: unknown) => {
        if (!cancelled) {
          setPageSchema(initialPage);
          setPageSource(`hardcoded fallback (lỗi tải backend: ${describeError(error)}), `
            + `data ${initialPage.datasource.url}`);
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

  return (
    <div>
      <section className="card" style={{ marginBottom: 16 }}>
        <div className="row" style={{ justifyContent: 'space-between' }}>
          <h2 style={{ margin: 0 }}>Form Engine (antd)</h2>
          <div className="row">
            <div className="tabs" style={{ marginBottom: 0 }}>
              <button
                type="button"
                className={`tab${mode === 'run' ? ' active' : ''}`}
                onClick={() => setMode('run')}
              >
                Chạy form
              </button>
              <button
                type="button"
                className={`tab${mode === 'builder' ? ' active' : ''}`}
                onClick={() => setMode('builder')}
              >
                Builder
              </button>
              <button
                type="button"
                className={`tab${mode === 'page' ? ' active' : ''}`}
                onClick={() => setMode('page')}
              >
                Page builder
              </button>
            </div>
            <div className="tabs" style={{ marginBottom: 0 }}>
              <button
                type="button"
                className={`tab${locale === 'vi' ? ' active' : ''}`}
                onClick={() => setLocale('vi')}
              >
                VI
              </button>
              <button
                type="button"
                className={`tab${locale === 'en' ? ' active' : ''}`}
                onClick={() => setLocale('en')}
              >
                EN
              </button>
            </div>
          </div>
        </div>

        {mode === 'page' ? (
          <>
            <p className="muted">
              Page builder kéo-thả: palette cột, kéo sắp xếp cột, sửa
              name/label/sortable, filter field và datasource
              (masterData/serviceRegistry/slaDefinitions/static), preview
              datatable ProTable trực tiếp, validate/deploy qua /api/pages.
            </p>
            <PageBuilder
              identity={identity}
              locale={locale}
              page={pageBuilderSchema}
              onPageChange={(next, options) => {
                pageBuilderDirty.current = options?.dirty ?? true;
                setPageBuilderSchema(next);
              }}
              onDeployed={(deployed, version) => {
                setPageSchema(deployed);
                setPageSource(`backend /api/pages/${deployed.key} v${version ?? '?'}, `
                  + `data /api/pages/${deployed.key}/data`);
              }}
            />
          </>
        ) : mode === 'run' ? (
          <>
            <p className="muted">
              Form Loan từ schema của mình qua adapter. Amount trên 100,000 sẽ hiện field
              Collateral và bắt buộc nhập. Loan type lấy từ datasource masterData
              (businessTypes) qua endpoint resolve; approver từ /api/identity/users|groups;
              file upload thật POST /api/forms/files, biến form lưu fileId/metadata.
              Approve validate đầy đủ, Reject bỏ qua validation; cả hai
              POST /api/forms/{formSchema.key}/submit thật.
              Nguồn schema: {formSource}.
            </p>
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
            <p className="muted">
              Builder kéo-thả trên schema của mình (không editor ngoài): kéo từ
              palette vào canvas, kéo sắp xếp lại, bấm để sửa thuộc tính,
              preview antd cập nhật trực tiếp. Mở definition có sẵn từ
              GET /api/forms, tạo mới, validate/deploy version mới; JSON là
              chế độ nâng cao.
            </p>
            <FormBuilder
              identity={identity}
              locale={locale}
              schema={builderSchema}
              onSchemaChange={(next, options) => {
                builderDirty.current = options?.dirty ?? true;
                setBuilderSchema(next);
              }}
              handlers={handlers}
              onClose={() => setMode('run')}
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
        <h2>Page datatable (ProTable)</h2>
        <p className="muted">
          Definition từ GET /api/pages/{pageKey}, data từ
          GET /api/pages/{pageKey}/data {'{items,total}'}, có filter keyword,
          sort cột và pagination. Nguồn definition: {pageSource}.
        </p>
        <AntdPageView
          key={`page-${locale}-${pageSource}-${identityKey}`}
          identity={identity}
          page={pageSchema}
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
