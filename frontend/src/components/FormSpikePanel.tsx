import { useEffect, useMemo, useState } from 'react';
import { render as amisRender } from '../formspike/amis-selective';
import 'amis/lib/themes/cxd.css';
import 'amis/lib/helper.css';
import 'amis/sdk/iconfont.css';
import { Identity } from '../api/types';
import { formToAmis, pageToAmis } from '../formspike/adapter';
import { FormSchema, loanForm, slaDefinitionsPage } from '../formspike/schema';
import { registerUserPicker } from '../formspike/UserPicker';

registerUserPicker();

// Spike amis: schema của mình -> adapter -> amis render.
// Fetcher gắn identity header như api client hiện tại và chuyển
// response backend sang định dạng amis mong đợi ({status, data}).

interface FetcherConfig {
  url: string;
  method?: string;
  data?: unknown;
  headers?: Record<string, string>;
}

export function FormSpikePanel({ identity }: { identity: Identity }) {
  const [outcomePayload, setOutcomePayload] = useState<unknown>(null);
  const [formSchema, setFormSchema] = useState<FormSchema>(loanForm);
  const [formSource, setFormSource] = useState('hardcoded fallback');

  // Form definition từ backend /api/forms nếu có; lỗi thì dùng bản hardcode.
  useEffect(() => {
    let cancelled = false;
    fetch('/api/forms/loanApplication', {
      headers: {
        'X-Tenant': identity.tenant || 'default',
        'X-User': identity.user || 'anonymous',
        ...(identity.groups ? { 'X-Groups': identity.groups } : {}),
      },
    })
      .then(async (response) => {
        if (!response.ok) throw new Error(String(response.status));
        return response.json();
      })
      .then((definition) => {
        const content = definition?.content ?? definition;
        if (!cancelled && content?.components && content?.outcomes) {
          setFormSchema(content as FormSchema);
          setFormSource(`backend /api/forms/loanApplication v${definition?.version ?? '?'}`);
        }
      })
      .catch(() => undefined);
    return () => { cancelled = true; };
  }, [identity]);

  const env = useMemo(
    () => ({
      fetcher: async (config: FetcherConfig) => {
        const headers: Record<string, string> = {
          'X-Tenant': identity.tenant || 'default',
          'X-User': identity.user || 'anonymous',
          ...(identity.groups ? { 'X-Groups': identity.groups } : {}),
          'Content-Type': 'application/json',
          ...config.headers,
        };

        // Outcome submit: chặn tại fetcher, ghi payload thay vì gọi backend.
        if (config.url.includes('/spike/outcome')) {
          setOutcomePayload(config.data);
          return { status: 200, data: { status: 0, msg: 'Outcome recorded', data: {} } };
        }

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
        if (!response.ok) {
          return { status: response.status, data: { status: response.status, msg: 'Request failed', data: {} } };
        }

        // Master data autocomplete -> select options.
        if (config.url.includes('/autocomplete') && Array.isArray(body)) {
          return {
            status: 200,
            data: {
              status: 0,
              data: { options: body.map((i: { label: string; value?: string; id: string }) => ({ label: i.label, value: i.value ?? i.id })) },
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

  return (
    <div>
      <section className="card" style={{ marginBottom: 16 }}>
        <h2>Form spike (amis)</h2>
        <p className="muted">
          Form Loan từ schema của mình qua adapter. Amount trên 100,000 sẽ hiện field
          Collateral và bắt buộc nhập. Loan type lấy từ master data
          (businessTypes). Approve validate đầy đủ, Reject bỏ qua validation; payload ghi bên dưới. Nguồn schema: {formSource}.
        </p>
        {amisRender(formToAmis(formSchema) as never, {}, env as never)}
        {outcomePayload !== null && (
          <pre style={{ marginTop: 12 }}>{JSON.stringify(outcomePayload, null, 2)}</pre>
        )}
      </section>
      <section className="card">
        <h2>Page spike (amis CRUD)</h2>
        <p className="muted">
          Bảng SLA definitions từ API thật, có filter keyword, sort cột và pagination.
        </p>
        {amisRender(pageToAmis(slaDefinitionsPage) as never, {}, env as never)}
      </section>
    </div>
  );
}
