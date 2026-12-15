import { afterEach, describe, expect, it, vi } from 'vitest';
import { formToAmis, pageToAmis } from './adapter';
import { conditionToAmis, translateFlwExpression } from './condition';
import { classifySubmitUrl, createAmisEnv } from './env';
import {
  extractFileRefs,
  identityItemsToOptions,
  normalizeFileList,
  normalizeFormDefinitionList,
  normalizeInitialVariables,
  normalizePageDefinition,
  normalizeRuntimeForm,
  normalizeScopeForm,
  normalizeWorkInstances,
  normalizeWorkTasks,
} from './normalize';
import { loanForm, slaDefinitionsPage } from './schema';

/** Mở phẳng hàng grid layout thành danh sách component để tra theo name. */
function flattenBody(body: Record<string, unknown>[]): Record<string, unknown>[] {
  return body.flatMap((c) => c.type === 'grid'
    ? (c.columns as { body: Record<string, unknown>[] }[]).flatMap((col) => col.body)
    : [c]);
}


const identity = { tenant: 'default', user: 'olivia', groups: 'approvers' };

describe('flw.* condition translation', () => {
  it('translates flw.isEmpty / flw.isNotEmpty like condition tree empty ops', () => {
    expect(conditionToAmis('flw.isEmpty(collateral)'))
      .toBe('${(collateral == null || collateral === \'\' || (Array.isArray(collateral) && collateral.length === 0))}');
    expect(conditionToAmis('flw.isNotEmpty(applicant)'))
      .toBe('${(applicant != null && applicant !== \'\' && !(Array.isArray(applicant) && applicant.length === 0))}');
    expect(conditionToAmis({ op: 'empty', variable: 'collateral' }))
      .toBe(conditionToAmis('flw.isEmpty(collateral)'));
  });

  it('translates flw.currentUser comparisons to the injected variable', () => {
    expect(conditionToAmis("flw.currentUser == 'olivia'"))
      .toBe("${__flwCurrentUser == 'olivia'}");
    expect(conditionToAmis('flw.currentUser !== "admin" && amount > 0'))
      .toBe('${__flwCurrentUser !== "admin" && amount > 0}');
  });

  it('combines helpers with boolean logic and unwraps ${...}', () => {
    expect(conditionToAmis('${flw.isNotEmpty(applicant) && !flw.isEmpty(guarantors)}'))
      .toContain('applicant != null');
    expect(conditionToAmis('${flw.isNotEmpty(applicant) && !flw.isEmpty(guarantors)}'))
      .toContain('!(guarantors == null');
  });

  it('does not touch flw.* inside string literals or other identifiers', () => {
    expect(translateFlwExpression("note === 'flw.isEmpty(x)'")).toBe("note === 'flw.isEmpty(x)'");
    expect(translateFlwExpression('xflw.isEmpty(a)')).toBe('xflw.isEmpty(a)');
    expect(translateFlwExpression('amount > 100000')).toBe('amount > 100000');
  });

  it('rejects unsupported flw helpers clearly', () => {
    expect(() => translateFlwExpression('flw.today() > dueDate'))
      .toThrow(/Unsupported flw helper.*flw\.today/);
    expect(() => conditionToAmis('flw.isEmpty(a;evil())'))
      .toThrow(/Unsupported flw helper/);
  });
});

describe('adapter: task/start form, file, picker, page', () => {
  it('submitUrl override applies to form api and ignoreValidation outcome', () => {
    const amis = formToAmis(loanForm, 'vi', {
      submitUrl: '/api/forms/tasks/task-1/submit',
      initialData: { applicant: 'Olivia', amount: 5000 },
      currentUser: 'olivia',
    }) as {
      body: {
        api: { url: string };
        data: Record<string, unknown>;
        body: Record<string, unknown>[];
        actions: { onEvent: { click: { actions: Record<string, unknown>[] } } }[];
      };
    };
    expect(amis.body.api.url).toBe('/api/forms/tasks/task-1/submit');
    const rejectApi = (amis.body.actions[1].onEvent.click.actions[0].args as {
      api: { url: string };
    }).api;
    expect(rejectApi.url).toBe('/api/forms/tasks/task-1/submit');
    expect(amis.body.data.applicant).toBe('Olivia');
    expect(amis.body.data.__flwCurrentUser).toBe('olivia');
  });

  it('file component uploads to the real endpoint, picker defaults to userGroup', () => {
    const amis = formToAmis(loanForm, 'vi') as {
      body: { body: Record<string, unknown>[] };
    };
    const byName = Object.fromEntries(flattenBody(amis.body.body).map((c) => [c.name, c]));
    expect(byName.document.receiver).toBe('post:/api/forms/files');
    expect(byName.document.extractValue).toBe(false);
    expect(byName.approver.pickerKind).toBe('userGroup');
  });

  it('page CRUD reads {items,total} from the page data endpoint', () => {
    const amis = pageToAmis(slaDefinitionsPage, 'vi') as {
      body: { api: string; columns: { name: string }[] };
    };
    expect(slaDefinitionsPage.key).toBe('slaDefinitionsPage');
    expect(amis.body.api).toContain('get:/api/pages/slaDefinitionsPage/data?page=');
    expect(amis.body.columns.map((c) => c.name)).toContain('key');
  });
});

describe('normalize backend payloads', () => {
  it('page definition unwraps content, maps field/title, forces /data endpoint', () => {
    const page = normalizePageDefinition({
      key: 'slaDefinitionsPage',
      version: 2,
      content: {
        name: { vi: 'SLA', en: 'SLA' },
        datasource: { url: '/api/sla/definitions' },
        columns: [
          { field: 'key', title: 'Key', sortable: true },
          { name: 'name', label: { vi: 'Tên', en: 'Name' } },
          'version',
        ],
      },
    }, 'slaDefinitionsPage');
    expect(page?.datasource.url).toBe('/api/pages/slaDefinitionsPage/data');
    expect(page?.columns).toEqual([
      { name: 'key', label: 'Key', sortable: true },
      { name: 'name', label: { vi: 'Tên', en: 'Name' }, sortable: false },
      { name: 'version', label: 'version' },
    ]);
    expect(normalizePageDefinition({ columns: [] }, 'x')).toBeNull();
    expect(normalizePageDefinition(null, 'x')).toBeNull();
  });

  it('runtime form unwraps definition/variables/outcomes', () => {
    const runtime = normalizeRuntimeForm({
      taskId: 't1',
      formKey: 'loanApplication',
      definition: { key: 'loanApplication', name: 'Loan', components: [], outcomes: [] },
      variables: { amount: 10 },
      outcomes: [{ value: 'approve', label: 'Approve', primary: true }],
    });
    expect(runtime.schema?.key).toBe('loanApplication');
    expect(runtime.schema?.outcomes[0].value).toBe('approve');
    expect(runtime.variables).toEqual({ amount: 10 });
  });

  it('work tasks keep dueDate and SLA summary, drop rows without id', () => {
    const tasks = normalizeWorkTasks({
      items: [
        {
          taskId: 't1', name: 'Approve', assignee: 'olivia',
          createTime: '2026-12-15T00:00:00Z', dueDate: '2026-12-15T04:00:00Z',
          processInstanceId: 'p1', formKey: 'loanApplication',
          sla: { state: 'running', completionDue: '2026-12-15T04:00:00Z', reactionDue: null, breached: false },
        },
        { name: 'no id' },
        { taskId: 't2', name: 'No SLA', sla: null },
      ],
    });
    expect(tasks).toHaveLength(2);
    expect(tasks[0].sla?.breached).toBe(false);
    expect(tasks[0].dueDate).toBe('2026-12-15T04:00:00Z');
    expect(tasks[1].sla).toBeNull();
    expect(normalizeWorkTasks({})).toEqual([]);
  });

  it('identity items become options with group: prefix', () => {
    expect(identityItemsToOptions(
      { items: [{ id: 'olivia', label: 'Olivia' }] }, 'user',
    )).toEqual([{ label: 'Olivia', value: 'olivia' }]);
    expect(identityItemsToOptions(
      { items: [{ id: 'approvers', label: 'Approvers' }] }, 'group',
    )).toEqual([{ label: 'Approvers (group)', value: 'group:approvers' }]);
    expect(identityItemsToOptions(null, 'user')).toEqual([]);
  });

  it('file refs extracted from nested variables; initial file value normalized', () => {
    expect(extractFileRefs({
      document: { fileId: 'f1', name: 'a.pdf', size: 12, contentType: 'application/pdf' },
      guarantors: [{ doc: { fileId: 'f2', name: 'b.pdf' } }],
      note: 'f1',
    })).toEqual([
      { fileId: 'f1', name: 'a.pdf', size: 12, contentType: 'application/pdf' },
      { fileId: 'f2', name: 'b.pdf', size: undefined, contentType: undefined },
    ]);
    const initial = normalizeInitialVariables(loanForm, { document: 'file-123' });
    expect(initial.document).toEqual({
      fileId: 'file-123', name: 'file-123', value: 'file-123',
      url: '/api/forms/files/file-123',
    });
  });
});

describe('amis env fetcher', () => {
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  function stubFetch(handler: (url: string, init: RequestInit) => unknown) {
    const fetchMock = vi.fn(async (url: string, init: RequestInit = {}) => {
      const result = handler(url, init) as { status?: number; body?: unknown };
      const status = result.status ?? 200;
      return {
        ok: status >= 200 && status < 300,
        status,
        statusText: '',
        text: async () => JSON.stringify(result.body ?? null),
      };
    });
    vi.stubGlobal('fetch', fetchMock);
    return fetchMock;
  }

  it('classifies submit urls', () => {
    expect(classifySubmitUrl('/api/forms/loanApplication/submit')).toBe('form');
    expect(classifySubmitUrl('/api/forms/tasks/t1/submit')).toBe('task');
    expect(classifySubmitUrl('/api/forms/start/loanApprovalSample/submit')).toBe('start');
    expect(classifySubmitUrl('/api/forms/process-instances/p1/submit')).toBe('processScope');
    expect(classifySubmitUrl('/api/forms/case-instances/c1/submit')).toBe('caseScope');
    expect(classifySubmitUrl('/api/work/tasks')).toBeNull();
  });

  it('upload posts multipart with identity headers and maps fileId to value', async () => {
    const onUpload = vi.fn();
    const fetchMock = stubFetch(() => ({
      body: { fileId: 'f1', name: 'a.pdf', size: 12, contentType: 'application/pdf' },
    }));
    const env = createAmisEnv(identity, { onUpload });
    const formData = new FormData();
    formData.append('file', new Blob(['x']), 'a.pdf');
    const result = await env.fetcher({ url: '/api/forms/files', method: 'post', data: formData }) as { data: { data: unknown } };

    const [, init] = fetchMock.mock.calls[0] as [string, RequestInit];
    expect(init.body).toBe(formData);
    expect(init.headers).toMatchObject({ 'X-Tenant': 'default', 'X-User': 'olivia' });
    expect((init.headers as Record<string, string>)['Content-Type']).toBeUndefined();
    expect(result.data.data).toEqual({
      fileId: 'f1', name: 'a.pdf', size: 12, contentType: 'application/pdf',
      value: 'f1', url: '/api/forms/files/f1',
    });
    expect(onUpload).toHaveBeenCalledWith(expect.objectContaining({ fileId: 'f1' }));
  });

  it('identity and page data responses are mapped for amis', async () => {
    stubFetch((url) => url.startsWith('/api/identity/groups')
      ? { body: { items: [{ id: 'approvers', label: 'Approvers' }] } }
      : { body: { items: [{ key: 'sla1' }], total: 1 } });
    const env = createAmisEnv(identity);
    const groups = await env.fetcher({ url: '/api/identity/groups', method: 'get' }) as { data: { data: { options: unknown } } };
    expect(groups.data.data.options).toEqual([{ label: 'Approvers (group)', value: 'group:approvers' }]);
    const page = await env.fetcher({
      url: '/api/pages/slaDefinitionsPage/data?page=1&perPage=5', method: 'get',
    }) as { data: { data: unknown } };
    expect(page.data.data).toEqual({ items: [{ key: 'sla1' }], total: 1 });
  });

  it('start submit success and task submit 422 problems reach handlers', async () => {
    const onSubmit = vi.fn();
    stubFetch((url) => url.includes('/start/')
      ? { body: { processInstanceId: 'p1' } }
      : { status: 422, body: { problems: [{ problemId: 'required', variable: 'amount' }] } });
    const env = createAmisEnv(identity, { onSubmit });

    const start = await env.fetcher({
      url: '/api/forms/start/loanApprovalSample/submit', method: 'post',
      data: { outcome: 'submit', variables: {} },
    }) as { data: { status: number } };
    expect(start.data.status).toBe(0);
    expect(onSubmit).toHaveBeenCalledWith(expect.objectContaining({
      kind: 'start', ok: true, body: { processInstanceId: 'p1' },
    }));

    const task = await env.fetcher({
      url: '/api/forms/tasks/t1/submit', method: 'post',
      data: { outcome: 'approve', variables: {} },
    }) as { data: { status: number } };
    expect(task.data.status).toBe(422);
    expect(onSubmit).toHaveBeenCalledWith(expect.objectContaining({
      kind: 'task', ok: false,
      problems: [{ problemId: 'required', variable: 'amount' }],
    }));
  });

  it('network failure on submit reports NETWORK_ERROR instead of throwing', async () => {
    const onSubmit = vi.fn();
    vi.stubGlobal('fetch', vi.fn(async () => { throw new Error('down'); }));
    const env = createAmisEnv(identity, { onSubmit });
    const result = await env.fetcher({
      url: '/api/forms/tasks/t1/submit', method: 'post', data: {},
    }) as { data: { status: number } };
    expect(result.data.status).toBe(500);
    expect(onSubmit).toHaveBeenCalledWith(expect.objectContaining({
      kind: 'task', ok: false,
      problems: [expect.objectContaining({ problemId: 'NETWORK_ERROR' })],
    }));
  });
});


describe('work form scope contract (process/case instance)', () => {
  it('normalizes process/case instance lists from {items}', () => {
    expect(normalizeWorkInstances({
      items: [{
        id: 'p1', processDefinitionKey: 'loanApprovalSample',
        name: 'Loan 1', startTime: '2026-12-15T10:00:00Z',
      }, { processDefinitionKey: 'noId' }],
    }, 'process')).toEqual([{
      id: 'p1', scopeType: 'process', definitionKey: 'loanApprovalSample',
      name: 'Loan 1', startTime: '2026-12-15T10:00:00Z',
    }]);
    expect(normalizeWorkInstances({
      items: [{ id: 'c1', caseDefinitionKey: 'loanCase', name: null, startTime: null }],
    }, 'case')).toEqual([{
      id: 'c1', scopeType: 'case', definitionKey: 'loanCase',
      name: 'loanCase', startTime: null,
    }]);
    expect(normalizeWorkInstances(null, 'process')).toEqual([]);
    expect(normalizeWorkInstances({ items: 'nope' }, 'case')).toEqual([]);
  });

  it('normalizes scope form payload {scopeType,scopeId,formKey,definition,variables,outcomes}', () => {
    const scope = normalizeScopeForm({
      scopeType: 'case',
      scopeId: 'c1',
      formKey: 'loanApplication',
      definition: {
        key: 'loanApplication',
        name: { vi: 'Đơn vay', en: 'Loan' },
        components: [{ id: 'c1', type: 'text', label: 'Applicant', variable: 'applicant' }],
        outcomes: [{ value: 'approve', label: 'Approve', primary: true }],
      },
      variables: { applicant: 'Olivia' },
      outcomes: [{ value: 'save', label: 'Save', primary: true }],
    });
    expect(scope.scopeType).toBe('case');
    expect(scope.scopeId).toBe('c1');
    expect(scope.formKey).toBe('loanApplication');
    expect(scope.variables).toEqual({ applicant: 'Olivia' });
    expect(scope.schema?.components).toHaveLength(1);
    // outcomes ở lớp ngoài thắng outcomes trong definition.
    expect(scope.schema?.outcomes[0].value).toBe('save');
    expect(normalizeScopeForm(null).schema).toBeNull();
  });

  it('normalizes form definition list for the builder picker', () => {
    expect(normalizeFormDefinitionList({
      items: [
        { key: 'loanApplication', name: { vi: 'Đơn vay', en: 'Loan' }, version: 3 },
        { key: 'leaveRequest' },
        { name: 'no key' },
      ],
    })).toEqual([
      { key: 'loanApplication', name: { vi: 'Đơn vay', en: 'Loan' }, version: 3 },
      { key: 'leaveRequest', name: 'leaveRequest', version: undefined },
    ]);
    expect(normalizeFormDefinitionList([{ key: 'a', name: 'A' }]))
      .toEqual([{ key: 'a', name: 'A', version: undefined }]);
    expect(normalizeFormDefinitionList(null)).toEqual([]);
  });

  it('scope submit urls carry {outcome, variables} via adapter data mapping', () => {
    const amis = formToAmis(loanForm, 'vi', {
      submitUrl: '/api/forms/case-instances/c1/submit',
    }) as { body: { api: { url: string; data: Record<string, unknown> } } };
    expect(amis.body.api.url).toBe('/api/forms/case-instances/c1/submit');
    expect(amis.body.api.data.outcome).toBe('${outcome}');
    expect(amis.body.api.data.variables).toMatchObject({ applicant: '${applicant}' });
  });
});

describe('work claim/candidates/files contract', () => {
  it('tasks keep candidate users/groups (array, object and string forms)', () => {
    const tasks = normalizeWorkTasks({
      items: [{
        taskId: 't9', name: 'Review', assignee: null,
        candidateUsers: ['olivia', { id: 'bob' }],
        candidateGroups: 'approvers',
      }, { taskId: 't10', name: 'Plain' }],
    });
    expect(tasks[0].candidateUsers).toEqual(['olivia', 'bob']);
    expect(tasks[0].candidateGroups).toEqual(['approvers']);
    expect(tasks[1].candidateUsers).toEqual([]);
    expect(tasks[1].candidateGroups).toEqual([]);
  });

  it('file list normalizes fileId/id and metadata', () => {
    expect(normalizeFileList({
      items: [
        { fileId: 'f1', name: 'a.pdf', size: 10, contentType: 'application/pdf', uploadedBy: 'olivia' },
        { id: 42, name: 'b.png' },
        { name: 'no id' },
      ],
    })).toEqual([
      {
        fileId: 'f1', name: 'a.pdf', size: 10,
        contentType: 'application/pdf', uploadedBy: 'olivia',
        createdAt: undefined,
      },
      {
        fileId: '42', name: 'b.png', size: undefined, contentType: undefined,
        uploadedBy: undefined, createdAt: undefined,
      },
    ]);
    expect(normalizeFileList(null)).toEqual([]);
  });
});
