import { useEffect, useMemo, useRef, useState } from 'react';
import { Model } from 'survey-core';
import { Survey } from 'survey-react-ui';
import 'survey-core/survey-core.min.css';
import 'survey-core/i18n/vietnamese';
import { Identity } from '../api/types';
import { describeError, FormApiError, identityHeaders, requestJson, workApi } from '../formspike/api';
import {
  FILE_UPLOAD_URL, formSubmitUrl, IDENTITY_GROUPS_URL, IDENTITY_USERS_URL,
  LOAN_FORM_KEY,
} from '../formspike/constants';
import { FormComponent, FormSchema, Locale } from '../formspike/schema';
import { formToSurvey, ResolvedChoices } from './adapter';

interface Item { label?: string; value?: string; id?: string; name?: string }
const toChoices = (items: Item[]) => items.map((i) => ({
  value: String(i.value ?? i.id ?? i.name ?? ''),
  text: String(i.label ?? i.name ?? i.id ?? i.value ?? ''),
}));

/** Schema wizard demo: bọc component Loan thành 2 bước + signature. */
function wizardSchema(schema: FormSchema): FormSchema {
  const fields = schema.components.filter((c) => c.variable !== 'outcome');
  const half = Math.ceil(fields.length / 2);
  return { ...schema, components: [{
    id: 'wiz', type: 'wizard', label: schema.name,
    steps: [
      { label: { vi: 'Bước 1: Thông tin vay', en: 'Step 1: Loan info' }, components: fields.slice(0, half) },
      { label: { vi: 'Bước 2: Xác nhận', en: 'Step 2: Confirm' }, components: [
        ...fields.slice(half),
        { id: 'sig', type: 'signature', variable: 'signature',
          label: { vi: 'Chữ ký', en: 'Signature' } } as FormComponent,
      ] },
    ],
  }] };
}

export function SurveyPanel({ identity }: { identity: Identity }) {
  const [schema, setSchema] = useState<FormSchema | null>(null);
  const [choices, setChoices] = useState<ResolvedChoices>({});
  const [locale, setLocale] = useState<Locale>('vi');
  const [wizard, setWizard] = useState(false);
  const [result, setResult] = useState('');
  const [error, setError] = useState('');
  const modelRef = useRef<Model | null>(null);

  useEffect(() => {
    (async () => {
      try {
        const def = await workApi.getFormDefinition(identity, LOAN_FORM_KEY) as
          { definition?: FormSchema } & FormSchema;
        setSchema(def.definition ?? def);
        const [md, users, groups] = await Promise.all([
          requestJson<{ items: Item[] }>(identity,
            '/api/forms/datasources/master-data/businessTypes'),
          requestJson<Item[] | { items: Item[] }>(identity, IDENTITY_USERS_URL),
          requestJson<Item[] | { items: Item[] }>(identity, IDENTITY_GROUPS_URL),
        ]);
        const list = (x: Item[] | { items: Item[] }) => Array.isArray(x) ? x : x.items;
        setChoices({
          loanType: toChoices(md.items),
          approver: [...toChoices(list(users)), ...toChoices(list(groups))],
        });
      } catch (e) { setError(String(e)); }
    })();
  }, [identity]);

  const model = useMemo(() => {
    if (!schema) return null;
    const effective = wizard ? wizardSchema(schema) : schema;
    const m = new Model(formToSurvey(effective, locale, choices));
    m.completeText = locale === 'vi' ? 'Phê duyệt' : 'Approve';
    m.onUploadFiles.add(async (_s, options) => {
      const uploaded: { name: string; type: string; content: string }[] = [];
      for (const file of options.files) {
        const fd = new FormData();
        fd.append('file', file);
        const res = await fetch(FILE_UPLOAD_URL, {
          method: 'POST', headers: identityHeaders(identity), body: fd,
        });
        const body = await res.json() as { fileId?: string; id?: string };
        uploaded.push({ name: file.name, type: file.type,
          content: String(body.fileId ?? body.id ?? '') });
      }
      options.callback('success', uploaded);
    });
    m.onCompleting.add((_s, options) => {
      options.allow = false;
      void submit('approve');
    });
    modelRef.current = m;
    return m;
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [schema, choices, locale, wizard]);

  async function submit(outcome: string) {
    const m = modelRef.current;
    if (!m) return;
    const variables = { ...m.data } as Record<string, unknown>;
    if (Array.isArray(variables.document) && variables.document[0]) {
      const f = variables.document[0] as { name: string; content: string };
      variables.document = { fileId: f.content, name: f.name };
    }
    try {
      const res = await requestJson<Record<string, unknown>>(
        identity, formSubmitUrl(LOAN_FORM_KEY),
        { method: 'POST', body: JSON.stringify({ outcome, variables }) });
      setResult(`OK ${outcome}: ${JSON.stringify(res)}`);
      setError('');
    } catch (e) { setError(describeError(e) + (e instanceof FormApiError && e.problems.length ? ' ' + JSON.stringify(e.problems) : '')); setResult(''); }
  }

  return (
    <div data-testid="survey-panel">
      <h2>SurveyJS spike (thay amis renderer)</h2>
      <div style={{ display: 'flex', gap: 8, marginBottom: 12 }}>
        <button onClick={() => setLocale(locale === 'vi' ? 'en' : 'vi')}>
          Locale: {locale.toUpperCase()}
        </button>
        <button onClick={() => setWizard(!wizard)}>
          {wizard ? 'Form thường' : 'Wizard 2 bước'}
        </button>
        <button data-testid="survey-reject" onClick={() => void submit('reject')}>
          {locale === 'vi' ? 'Từ chối (bỏ validation)' : 'Reject (skip validation)'}
        </button>
      </div>
      {error && <div className="alert error" data-testid="survey-error">{error}</div>}
      {result && <div className="alert success" data-testid="survey-result">{result}</div>}
      {model ? <Survey model={model} /> : <p>Đang tải form Loan từ backend…</p>}
      <h3>Page datatable</h3>
      <p>SurveyJS không có CRUD datatable: phương án giữ amis CRUD riêng cho
        page, hoặc bảng tự xây tối thiểu. Spike này không render page.</p>
    </div>
  );
}
