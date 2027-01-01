import { afterEach, describe, expect, it, vi } from 'vitest';
import { designApi, MODEL_TYPES } from './design';

const identity = { tenant: 'default', user: 'olivia', groups: 'access-forms' };

afterEach(() => vi.restoreAllMocks());

describe('designApi', () => {
  it('lists models with workspace/app/type/query filters', async () => {
    const fetchMock = vi.fn(async (_url: string, _init?: RequestInit) =>
      new Response(JSON.stringify([]), { status: 200 }));
    vi.stubGlobal('fetch', fetchMock);
    await designApi.listModels(identity, {
      workspaceKey: 'default', appKey: 'loanApp', type: 'form', q: 'loan',
    });
    const url = String(fetchMock.mock.calls[0][0]);
    expect(url).toContain('/api/design/models?');
    expect(url).toContain('workspaceKey=default');
    expect(url).toContain('appKey=loanApp');
    expect(url).toContain('type=form');
    expect(url).toContain('q=loan');
  });

  it('creates a model with identity headers', async () => {
    const fetchMock = vi.fn(async (_url: string, _init?: RequestInit) => new Response(
      JSON.stringify({ key: 'xForm', type: 'form', version: 1 }), { status: 200 }));
    vi.stubGlobal('fetch', fetchMock);
    const created = await designApi.createModel(identity, {
      key: 'xForm', name: 'X Form', type: 'form', workspaceKey: 'default', appKey: 'loanApp',
    });
    expect(created.version).toBe(1);
    const init = fetchMock.mock.calls[0][1] as RequestInit;
    expect(init.method).toBe('POST');
    expect(JSON.parse(String(init.body)).key).toBe('xForm');
  });

  it('registers every model type the shell can open', () => {
    expect(MODEL_TYPES.map((t) => t.type)).toEqual([
      'form', 'page', 'service', 'dataDictionary', 'dataObject',
      'masterData', 'sla', 'bpmn', 'cmmn', 'dmn', 'event', 'channel', 'document',
      'template', 'action', 'query', 'security', 'sequence',
      'dashboardComponent', 'notification', 'decisionService',
      'user', 'businessApi', 'test', 'report', 'variableExtractor',
    ]);
  });
});

describe('designApi app package', () => {
  it('deploy/rollback/get đúng contract URL + body workspaceKey', async () => {
    const fetchMock = vi.fn(async (url: string, _init?: RequestInit) =>
      new Response(JSON.stringify(String(url).includes('/package/status')
        ? { packageVersion: 2, status: 'DEPLOYED' }
        : {
          packageVersion: 2, status: 'DEPLOYED',
          deployed: [{ type: 'bpmn', key: 'loan', version: 3 }],
        }), { status: 200 }));
    vi.stubGlobal('fetch', fetchMock);
    const deployed = await designApi.deployAppPackage(
      identity, 'loanApp', 'default',
    );
    expect(deployed.packageVersion).toBe(2);
    expect(deployed.deployed?.[0]).toEqual(
      { type: 'bpmn', key: 'loan', version: 3 },
    );
    expect(String(fetchMock.mock.calls[0][0]))
      .toBe('/api/design/apps/loanApp/package/deploy');
    expect(JSON.parse(String(
      (fetchMock.mock.calls[0][1] as RequestInit).body,
    ))).toEqual({ workspaceKey: 'default' });

    await designApi.rollbackAppPackage(identity, 'loanApp', 'default');
    expect(String(fetchMock.mock.calls[1][0]))
      .toBe('/api/design/apps/loanApp/package/rollback');

    const info = await designApi.getAppPackage(identity, 'loanApp', 'default');
    expect(info.currentVersion).toBe(2);
    expect(String(fetchMock.mock.calls[2][0]))
      .toBe('/api/design/apps/loanApp/package/status?workspaceKey=default');
  });

  it('export/import/undeploy zip đúng contract (DES-04/EVT-05)', async () => {
    const fetchMock = vi.fn(async (url: string, _init?: RequestInit) =>
      new Response(JSON.stringify(String(url).includes('/package/status')
        ? { packageVersion: 3, status: 'UNDEPLOYED' }
        : { packageVersion: 3, status: 'DEPLOYED', appKey: 'loanApp' }),
      { status: 200 }));
    vi.stubGlobal('fetch', fetchMock);

    const file = new File(['zip-bytes'], 'loanApp.zip',
      { type: 'application/zip' });
    const imported = await designApi.importAppPackage(
      identity, file, true);
    expect(imported.packageVersion).toBe(3);
    expect(String(fetchMock.mock.calls[0][0]))
      .toBe('/api/design/apps/package/import');
    const form = (fetchMock.mock.calls[0][1] as RequestInit)
      .body as FormData;
    expect(form.get('overwrite')).toBe('true');
    expect((form.get('file') as File).name).toBe('loanApp.zip');

    await designApi.undeployAppPackage(identity, 'loanApp', 'default');
    expect(String(fetchMock.mock.calls[1][0]))
      .toBe('/api/design/apps/loanApp/package/undeploy');
    expect(JSON.parse(String(
      (fetchMock.mock.calls[1][1] as RequestInit).body,
    ))).toEqual({ workspaceKey: 'default' });

    const info = await designApi.getAppPackage(
      identity, 'loanApp', 'default');
    expect(info.currentVersion).toBe(3);
    expect(info.status).toBe('UNDEPLOYED');
  });

  it('export zip lỗi ném FormApiError giữ errorCode', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => new Response(
      JSON.stringify({
        errorCode: 'DESIGN_PACKAGE_EMPTY', message: 'no models',
      }), { status: 422 })));
    await expect(designApi.exportAppPackage(
      identity, 'loanApp', 'default'))
      .rejects.toMatchObject({
        status: 422, errorCode: 'DESIGN_PACKAGE_EMPTY',
      });
  });

  it('403 permission ném FormApiError status 403 cho UI toast', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => new Response(
      JSON.stringify({ errorCode: 'FORBIDDEN', message: 'no deploy permission' }),
      { status: 403 },
    )));
    await expect(designApi.deployAppPackage(identity, 'loanApp', 'default'))
      .rejects.toMatchObject({ status: 403, errorCode: 'FORBIDDEN' });
  });
});

describe('design shell locale labels (ui-4)', () => {
  it('model type labels are Vietnamese in vi locale, no grey zone', async () => {
    const { setLocale } = await import('../i18n');
    setLocale('vi');
    const labels = Object.fromEntries(
      MODEL_TYPES.map((t) => [t.type, t.label]));
    expect(labels.form).toBe('Biểu mẫu');
    expect(labels.page).toBe('Trang mẫu');
    expect(labels.service).toBe('Dịch vụ');
    expect(labels.event).toBe('Sự kiện');
    expect(labels.channel).toBe('Kênh');
    expect(labels.template).toBe('Mẫu');
    expect(labels.businessApi).toBe('API nghiệp vụ');
    setLocale('en');
    expect(MODEL_TYPES.find((t) => t.type === 'form')?.label)
      .toBe('Form');
    setLocale('vi');
  });
});
