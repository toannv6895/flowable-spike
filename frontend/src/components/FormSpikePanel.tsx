import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { render as amisRender } from '../formspike/amis-selective';
import '../formspike/amis-theme.scss';
import 'amis/sdk/iconfont.css';
import { Identity } from '../api/types';
import { formToAmis, pageToAmis, parseFormDefinition } from '../formspike/adapter';
import {
  FormSchema,
  Locale,
  loanForm,
  slaDefinitionsPage,
} from '../formspike/schema';
import { registerUserPicker } from '../formspike/UserPicker';

registerUserPicker();

// Form Engine: schema của mình -> adapter -> amis render.
// Outcome gọi POST /api/forms/{key}/submit thật; datasource masterData/
// serviceRegistry resolve qua /api/forms/datasources/*; builder sửa JSON
// definition, validate/deploy qua /api/forms. Fetcher gắn identity header
// như api client hiện tại và chuyển response sang định dạng amis ({status, data}).

interface FetcherConfig {
  url: string;
  method?: string;
  data?: unknown;
  headers?: Record<string, string>;
}

interface FormProblem {
  problemId?: string;
  variable?: string;
  description?: string;
}

interface Submission {
  submissionId?: string;
  outcome?: string;
  variables?: Record<string, unknown>;
  definitionVersion?: number;
}

function identityHeaders(identity: Identity): Record<string, string> {
  return {
    'X-Tenant': identity.tenant || 'default',
    'X-User': identity.user || 'anonymous',
    ...(identity.groups ? { 'X-Groups': identity.groups } : {}),
  };
}

function extractProblems(body: unknown): FormProblem[] {
  const record = body as { problems?: unknown; validations?: unknown } | null;
  const list = record?.problems ?? record?.validations;
  return Array.isArray(list) ? (list as FormProblem[]) : [];
}

function ProblemList({ problems }: { problems: FormProblem[] }) {
  return (
    <ul style={{ margin: '8px 0', paddingLeft: 20 }}>
      {problems.map((problem, index) => (
        <li key={index}>
          <code>{problem.problemId ?? 'PROBLEM'}</code>
          {problem.variable ? <> — <code>{problem.variable}</code></> : null}
          {problem.description ? <>: {problem.description}</> : null}
        </li>
      ))}
    </ul>
  );
}

export function FormSpikePanel({ identity }: { identity: Identity }) {
  const [locale, setLocale] = useState<Locale>('vi');
  const [mode, setMode] = useState<'run' | 'builder'>('run');
  const [formSchema, setFormSchema] = useState<FormSchema>(loanForm);
  const [formSource, setFormSource] = useState('hardcoded fallback');
  const [submission, setSubmission] = useState<Submission | null>(null);
  const [submitProblems, setSubmitProblems] = useState<FormProblem[]>([]);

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
    fetch('/api/forms/loanApplication', { headers: identityHeaders(identity) })
      .then(async (response) => {
        if (!response.ok) throw new Error(String(response.status));
        return response.json();
      })
      .then((definition) => {
        const content = definition?.content ?? definition;
        if (!cancelled && content?.components && content?.outcomes) {
          setFormSchema(content as FormSchema);
          setFormSource(`backend /api/forms/loanApplication v${definition?.version ?? '?'}`);
          if (!editorDirty.current) {
            setEditorText(JSON.stringify(content, null, 2));
            setLastValidSchema(content as FormSchema);
          }
        }
      })
      .catch(() => undefined);
    return () => { cancelled = true; };
  }, [identity]);

  const parsedEditor = useMemo(() => parseFormDefinition(editorText), [editorText]);

  useEffect(() => {
    if (parsedEditor.schema) {
      setLastValidSchema(parsedEditor.schema);
    }
  }, [parsedEditor.schema]);

  const env = useMemo(
    () => ({
      fetcher: async (config: FetcherConfig) => {
        const headers: Record<string, string> = {
          ...identityHeaders(identity),
          'Content-Type': 'application/json',
          ...config.headers,
        };

        // User/group picker: mock datasource (chưa có API identity thật).
        if (config.url.includes('/spike/users')) {
          return {
            status: 200,
            data: { status: 0, data: { options: [
              { label: 'Olivia (user)', value: 'olivia' },
              { label: 'Approvers (group)', value: 'group:approvers' },
              { label: 'Managers (group)', value: 'group:managers' },
            ] } },
          };
        }

        // File upload: chưa có backend, trả metadata thay vì lưu file.
        if (config.url.includes('/spike/upload')) {
          const file = (config.data as FormData | undefined)?.get?.('file') as File | null;
          return {
            status: 200,
            data: { status: 0, data: { value: file ? `${file.name} (${file.size} bytes)` : 'uploaded' } },
          };
        }

        const response = await fetch(config.url, {
          method: config.method ?? 'get',
          headers,
          body: config.data ? JSON.stringify(config.data) : undefined,
        });
        const body = await response.json().catch(() => null);

        // Outcome submit thật: hiển thị submissionId hoặc problems 422.
        if (/\/api\/forms\/[^/]+\/submit/.test(config.url)) {
          if (response.ok) {
            setSubmission(body as Submission);
            setSubmitProblems([]);
            return { status: 200, data: { status: 0, msg: 'Submitted', data: body } };
          }
          const problems = extractProblems(body);
          setSubmission(null);
          setSubmitProblems(problems.length > 0 ? problems : [{
            problemId: `HTTP_${response.status}`,
            description: (body as { message?: string })?.message ?? 'Submit thất bại',
          }]);
          return {
            status: response.status,
            data: {
              status: response.status,
              msg: response.status === 422 ? 'Validation failed' : 'Submit failed',
              data: { problems },
            },
          };
        }

        if (!response.ok) {
          return { status: response.status, data: { status: response.status, msg: 'Request failed', data: {} } };
        }

        // Datasource resolve (masterData/serviceRegistry) -> select options.
        if (config.url.includes('/api/forms/datasources/')
          && Array.isArray((body as { items?: unknown })?.items)) {
          const items = (body as { items: { label: string; value: unknown }[] }).items;
          return {
            status: 200,
            data: {
              status: 0,
              data: { options: items.map((item) => ({ label: item.label, value: item.value })) },
            },
          };
        }

        // SLA definitions list -> CRUD items, filter/sort/paginate phía client
        // vì API hiện tại trả toàn bộ danh sách.
        if (config.url.includes('/api/sla/definitions') && Array.isArray(body)) {
          const query = new URLSearchParams(config.url.split('?')[1] ?? '');
          const keyword = (query.get('keyword') ?? '').toLowerCase();
          const orderBy = query.get('orderBy') ?? '';
          const orderDir = query.get('orderDir') ?? 'asc';
          const page = Number(query.get('page') ?? 1);
          const perPage = Number(query.get('perPage') ?? 5);
          let items = body as Record<string, unknown>[];
          if (keyword) {
            items = items.filter((i) =>
              `${i.key ?? ''} ${i.name ?? ''}`.toLowerCase().includes(keyword));
          }
          if (orderBy) {
            items = [...items].sort((a, b) => {
              const cmp = String(a[orderBy] ?? '').localeCompare(String(b[orderBy] ?? ''));
              return orderDir === 'desc' ? -cmp : cmp;
            });
          }
          const total = items.length;
          items = items.slice((page - 1) * perPage, page * perPage);
          return { status: 200, data: { status: 0, data: { items, total } } };
        }

        return { status: 200, data: { status: 0, data: body } };
      },
      notify: () => undefined,
      alert: () => undefined,
      confirm: () => Promise.resolve(true),
    }),
    [identity],
  );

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
      const content = (body?.content ?? parsedEditor.schema) as FormSchema;
      const version = body?.version ?? body?.content?.version;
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

  const renderAmisForm = (schema: FormSchema, key: string) => {
    try {
      return (
        <div key={key}>
          {amisRender(formToAmis(schema, locale) as never, {}, env as never)}
        </div>
      );
    } catch (error) {
      return (
        <div className="alert error">
          Không render được form: {error instanceof Error ? error.message : String(error)}
        </div>
      );
    }
  };

  const previewSchema = parsedEditor.schema ?? lastValidSchema;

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
              (businessTypes) qua endpoint resolve. Approve validate đầy đủ, Reject bỏ qua
              validation; cả hai POST /api/forms/{formSchema.key}/submit thật.
              Nguồn schema: {formSource}.
            </p>
            {renderAmisForm(formSchema, `run-${locale}-${formSource}`)}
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
                    <ProblemList problems={builderProblems} />
                  </div>
                )}
              </div>
              <div>
                <h3 style={{ marginTop: 0 }}>Preview</h3>
                {renderAmisForm(previewSchema, `preview-${locale}`)}
              </div>
            </div>
          </>
        )}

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
            <ProblemList problems={submitProblems} />
          </div>
        )}
      </section>
      <section className="card">
        <h2>Page spike (amis CRUD)</h2>
        <p className="muted">
          Bảng SLA definitions từ API thật, có filter keyword, sort cột và pagination.
        </p>
        <div key={`page-${locale}`}>
          {amisRender(pageToAmis(slaDefinitionsPage, locale) as never, {}, env as never)}
        </div>
      </section>
    </div>
  );
}
