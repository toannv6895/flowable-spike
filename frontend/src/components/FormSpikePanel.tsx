import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { Identity } from '../api/types';
import { describeError, identityHeaders, workApi } from '../formspike/api';
import { parseFormDefinition } from '../formspike/adapter';
import { LOAN_FORM_KEY, SAMPLE_PAGE_KEY } from '../formspike/constants';
import { AmisEnvHandlers, SubmitResult } from '../formspike/env';
import {
  extractFileRefs,
  extractProblems,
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
import { AmisFormView, AmisPageView } from './AmisFormView';
import { FileDownloadLinks } from './FileDownloadLinks';
import { FormProblems } from './FormProblems';

// Form Engine: schema của mình -> adapter -> amis render.
// Outcome gọi POST /api/forms/{key}/submit thật; file upload POST
// /api/forms/files; user/group picker /api/identity/users|groups;
// datasource masterData/serviceRegistry resolve qua /api/forms/datasources/*;
// page datatable tải definition GET /api/pages/slaDefinitionsPage và data
// GET .../data (lỗi thì fallback definition hardcode, ghi rõ nguồn);
// builder sửa JSON definition, validate/deploy qua /api/forms.

interface Submission {
  submissionId?: string;
  outcome?: string;
  variables?: Record<string, unknown>;
  definitionVersion?: number;
}

export function FormSpikePanel({ identity }: { identity: Identity }) {
  const [locale, setLocale] = useState<Locale>('vi');
  const [mode, setMode] = useState<'run' | 'builder'>('run');
  const [formSchema, setFormSchema] = useState<FormSchema>(loanForm);
  const [formSource, setFormSource] = useState('hardcoded fallback (chưa tải backend)');
  const [submission, setSubmission] = useState<Submission | null>(null);
  const [submitProblems, setSubmitProblems] = useState<FormProblem[]>([]);
  const [uploadedFiles, setUploadedFiles] = useState<FileRef[]>([]);
  const [apiError, setApiError] = useState<string | null>(null);

  const [pageSchema, setPageSchema] = useState<PageSchema>(slaDefinitionsPage);
  const [pageSource, setPageSource] = useState('hardcoded fallback (chưa tải backend)');

  // Builder state.
  const [editorText, setEditorText] = useState(() => JSON.stringify(loanForm, null, 2));
  const editorDirty = useRef(false);
  const [lastValidSchema, setLastValidSchema] = useState<FormSchema>(loanForm);
  const [builderProblems, setBuilderProblems] = useState<FormProblem[] | null>(null);
  const [builderMessage, setBuilderMessage] = useState<string | null>(null);
  const [builderBusy, setBuilderBusy] = useState(false);

  // Form definition từ backend /api/forms nếu có; lỗi thì dùng bản hardcode.
  useEffect(() => {
    let cancelled = false;
    workApi.getFormDefinition(identity, LOAN_FORM_KEY)
      .then((definition) => {
        const content = normalizeFormDefinition(definition, LOAN_FORM_KEY);
        if (!cancelled && content) {
          const version = (definition as { version?: unknown })?.version;
          setFormSchema(content);
          setFormSource(`backend /api/forms/${LOAN_FORM_KEY} v${version ?? '?'}`);
          if (!editorDirty.current) {
            setEditorText(JSON.stringify(content, null, 2));
            setLastValidSchema(content);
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
  }, [identity]);

  // Page definition từ backend /api/pages/{key}; lỗi thì fallback hardcode
  // (data vẫn từ /api/pages/{key}/data) và ghi rõ nguồn.
  useEffect(() => {
    let cancelled = false;
    workApi.getPageDefinition(identity, SAMPLE_PAGE_KEY)
      .then((definition) => {
        const page = normalizePageDefinition(definition, SAMPLE_PAGE_KEY);
        if (!cancelled && page) {
          setPageSchema(page);
          setPageSource(`backend /api/pages/${SAMPLE_PAGE_KEY}, data ${page.datasource.url}`);
        } else if (!cancelled) {
          setPageSchema(slaDefinitionsPage);
          setPageSource('hardcoded fallback (backend trả page definition không có columns[]), '
            + `data ${slaDefinitionsPage.datasource.url}`);
        }
      })
      .catch((error: unknown) => {
        if (!cancelled) {
          setPageSchema(slaDefinitionsPage);
          setPageSource(`hardcoded fallback (lỗi tải backend: ${describeError(error)}), `
            + `data ${slaDefinitionsPage.datasource.url}`);
        }
      });
    return () => { cancelled = true; };
  }, [identity]);

  const parsedEditor = useMemo(() => parseFormDefinition(editorText), [editorText]);

  useEffect(() => {
    if (parsedEditor.schema) {
      setLastValidSchema(parsedEditor.schema);
    }
  }, [parsedEditor.schema]);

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

  const handlers: AmisEnvHandlers = useMemo(() => ({
    onSubmit: handleSubmit,
    onUpload: (file) => setUploadedFiles((current) => mergeFiles(current, [file])),
    onApiError: (message) => setApiError(message),
  }), [handleSubmit]);

  const builderRequest = useCallback(
    async (path: string, method: string, payload: unknown) => {
      const response = await fetch(path, {
        method,
        headers: { ...identityHeaders(identity), 'Content-Type': 'application/json' },
        body: JSON.stringify(payload),
      });
      const body = await response.json().catch(() => null);
      return { response, body };
    },
    [identity],
  );

  const validateDefinition = async () => {
    if (!parsedEditor.schema) return;
    setBuilderBusy(true);
    setBuilderMessage(null);
    try {
      const key = parsedEditor.schema.key || formSchema.key;
      const { response, body } = await builderRequest(
        `/api/forms/${encodeURIComponent(key)}/validate`, 'POST', parsedEditor.schema);
      const problems = extractProblems(body);
      setBuilderProblems(problems);
      setBuilderMessage(response.ok
        ? (problems.length === 0 ? 'Definition hợp lệ.' : null)
        : `Validate lỗi HTTP ${response.status}.`);
    } catch {
      setBuilderProblems(null);
      setBuilderMessage('Không kết nối được backend để validate.');
    } finally {
      setBuilderBusy(false);
    }
  };

  const deployDefinition = async () => {
    if (!parsedEditor.schema) return;
    setBuilderBusy(true);
    setBuilderMessage(null);
    try {
      const key = parsedEditor.schema.key || formSchema.key;
      const { response, body } = await builderRequest(
        `/api/forms/${encodeURIComponent(key)}`, 'PUT', parsedEditor.schema);
      if (!response.ok) {
        const problems = extractProblems(body);
        setBuilderProblems(problems.length > 0 ? problems : null);
        setBuilderMessage(`Deploy lỗi HTTP ${response.status}`
          + `${(body as { message?: string })?.message ? `: ${(body as { message: string }).message}` : ''}.`);
        return;
      }
      const content = normalizeFormDefinition(body, key) ?? parsedEditor.schema;
      const version = (body as { version?: unknown })?.version;
      setFormSchema(content);
      setFormSource(`backend /api/forms/${key} v${version ?? '?'}`);
      setEditorText(JSON.stringify(content, null, 2));
      editorDirty.current = false;
      setBuilderProblems([]);
      setBuilderMessage(`Đã deploy ${key} version ${version ?? 'mới'}.`);
    } catch {
      setBuilderMessage('Không kết nối được backend để deploy.');
    } finally {
      setBuilderBusy(false);
    }
  };

  const previewSchema = parsedEditor.schema ?? lastValidSchema;
  const identityKey = `${identity.tenant}-${identity.user}-${identity.groups}`;

  return (
    <div>
      <section className="card" style={{ marginBottom: 16 }}>
        <div className="row" style={{ justifyContent: 'space-between' }}>
          <h2 style={{ margin: 0 }}>Form Engine (amis)</h2>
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

        {mode === 'run' ? (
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
            <AmisFormView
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
              Sửa definition JSON, preview cập nhật trực tiếp. Validate qua
              POST /api/forms/{'{key}'}/validate, deploy lưu version mới qua
              PUT /api/forms/{'{key}'}.
            </p>
            <div className="grid-2">
              <div>
                <textarea
                  value={editorText}
                  spellCheck={false}
                  rows={28}
                  style={{ width: '100%', fontFamily: 'monospace', fontSize: 12 }}
                  onChange={(event) => {
                    editorDirty.current = true;
                    setEditorText(event.target.value);
                  }}
                />
                {parsedEditor.error && (
                  <div className="alert error" style={{ marginTop: 10 }}>
                    {parsedEditor.error} Preview giữ bản hợp lệ gần nhất.
                  </div>
                )}
                <div className="row" style={{ marginTop: 10 }}>
                  <button
                    type="button"
                    className="btn secondary"
                    disabled={builderBusy || !parsedEditor.schema}
                    onClick={validateDefinition}
                  >
                    Validate
                  </button>
                  <button
                    type="button"
                    className="btn"
                    disabled={builderBusy || !parsedEditor.schema}
                    onClick={deployDefinition}
                  >
                    Deploy version mới
                  </button>
                  <button
                    type="button"
                    className="btn secondary"
                    onClick={() => {
                      editorDirty.current = false;
                      setEditorText(JSON.stringify(formSchema, null, 2));
                      setBuilderProblems(null);
                      setBuilderMessage(null);
                    }}
                  >
                    Reset từ definition hiện tại
                  </button>
                </div>
                {builderMessage && (
                  <div className="alert info" style={{ marginTop: 10 }}>{builderMessage}</div>
                )}
                {builderProblems !== null && builderProblems.length > 0 && (
                  <div className="alert error" style={{ marginTop: 10 }}>
                    Problems:
                    <FormProblems problems={builderProblems} />
                  </div>
                )}
              </div>
              <div>
                <h3 style={{ marginTop: 0 }}>Preview</h3>
                <AmisFormView
                  key={`preview-${locale}-${identityKey}`}
                  identity={identity}
                  schema={previewSchema}
                  locale={locale}
                  handlers={handlers}
                />
              </div>
            </div>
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
        <h2>Page datatable (amis CRUD)</h2>
        <p className="muted">
          Definition từ GET /api/pages/{SAMPLE_PAGE_KEY}, data từ
          GET /api/pages/{SAMPLE_PAGE_KEY}/data {'{items,total}'}, có filter keyword,
          sort cột và pagination. Nguồn definition: {pageSource}.
        </p>
        <AmisPageView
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
