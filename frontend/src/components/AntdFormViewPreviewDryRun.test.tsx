// @vitest-environment jsdom
import { act } from 'react';
import { createRoot, type Root } from 'react-dom/client';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { AntdFormView } from './AntdFormView';
import type { FormSchema } from '../formspike/schema';

(globalThis as Record<string, unknown>).IS_REACT_ACT_ENVIRONMENT = true;
window.matchMedia = window.matchMedia ?? ((query: string) => ({
  matches: false, media: query, onchange: null,
  addListener: () => undefined, removeListener: () => undefined,
  addEventListener: () => undefined, removeEventListener: () => undefined,
  dispatchEvent: () => false,
} as MediaQueryList));

const identity = {
  tenant: 'default', user: 'tester',
  groups: 'access-forms,access-design,access-modeling-write',
};

const schema: FormSchema = {
  key: 'pfPreviewDryRun',
  name: { vi: 'Xem trước thử', en: 'Preview probe' },
  components: [
    {
      id: 'c1', type: 'text', label: { vi: 'Họ tên', en: 'Name' },
      variable: 'name',
    },
    {
      id: 'c2', type: 'select', label: { vi: 'Thành phố', en: 'City' },
      variable: 'city',
      datasource: {
        type: 'static',
        options: [
          { label: { vi: 'Hà Nội', en: 'Hanoi' }, value: 'hn' },
          { label: { vi: 'Đà Nẵng', en: 'Da Nang' }, value: 'dn' },
        ],
      },
    },
    {
      id: 'c3', type: 'text', label: { vi: 'Kết quả', en: 'Result' },
      variable: 'result',
    },
    {
      id: 'b1', type: 'actionButton',
      label: { vi: 'Gọi dịch vụ', en: 'Call service' },
      actions: [{
        kind: 'service', serviceKey: 'svc', operationKey: 'writeOp',
      }],
    },
    {
      id: 'b2', type: 'actionButton',
      label: { vi: 'Rời trang', en: 'Leave page' },
      actions: [{ kind: 'navigation', navigationUrl: '#/elsewhere' }],
    },
    {
      id: 'b3', type: 'actionButton',
      label: { vi: 'Gán cục bộ', en: 'Local assign' },
      actions: [{
        kind: 'assign', targetVariable: 'result', expression: "'da-gan'",
      }],
    },
  ],
  outcomes: [{
    value: 'submit', label: { vi: 'Gửi thử', en: 'Submit probe' },
    primary: true, navigationUrl: '#/after-submit',
  }],
};

let container: HTMLDivElement;
let root: Root;
let fetchMock: ReturnType<typeof vi.fn>;

async function render(dryRun: boolean) {
  await act(async () => {
    root.render(
      <AntdFormView identity={identity} schema={schema} locale="vi"
        dryRun={dryRun || undefined} />,
    );
  });
  await act(async () => { await new Promise((r) => setTimeout(r, 50)); });
}

async function clickButton(text: string) {
  const button = [...container.querySelectorAll('button')]
    .find((b) => b.textContent?.includes(text));
  expect(button, `button ${text}`).toBeTruthy();
  await act(async () => {
    button!.dispatchEvent(new MouseEvent('click', { bubbles: true }));
    await new Promise((r) => setTimeout(r, 50));
  });
}

function writeCalls(): string[] {
  return fetchMock.mock.calls
    .map(([url, init]) => `${(init as RequestInit)?.method ?? 'GET'} ${String(url)}`)
    .filter((line) => !line.startsWith('GET '));
}

beforeEach(() => {
  container = document.createElement('div');
  document.body.appendChild(container);
  root = createRoot(container);
  fetchMock = vi.fn(async () => ({
    ok: true, status: 200,
    text: async () => '{}', json: async () => ({}),
  }));
  vi.stubGlobal('fetch', fetchMock);
  window.location.hash = '#/design/form/pfPreviewDryRun';
});

afterEach(async () => {
  await act(async () => { root.unmount(); });
  container.remove();
  vi.unstubAllGlobals();
});

describe('AntdFormView preview dry-run (DOM)', () => {
  it('banner shows, outcome/action writes blocked, local assign + read data work', async () => {
    await render(true);
    expect(container.querySelector('[data-preview-dry-run]')).toBeTruthy();
    expect(container.textContent).toContain('dữ liệu mẫu');

    await clickButton('Gửi thử');
    expect(container.querySelector('[data-preview-blocked]')).toBeTruthy();
    await clickButton('Gọi dịch vụ');
    await clickButton('Rời trang');

    expect(writeCalls()).toEqual([]);
    expect(window.location.hash).toBe('#/design/form/pfPreviewDryRun');

    await clickButton('Gán cục bộ');
    const result = container.querySelector<HTMLInputElement>(
      'input[id$="result"], input[name="result"]')
      ?? [...container.querySelectorAll('input')]
        .find((input) => input.value === 'da-gan');
    expect(result?.value).toBe('da-gan');
    expect(writeCalls()).toEqual([]);
  });

  it('control: runtime without dryRun still submits outcome POST', async () => {
    await render(false);
    expect(container.querySelector('[data-preview-dry-run]')).toBeNull();
    await clickButton('Gửi thử');
    expect(writeCalls().some(
      (line) => line.includes('/api/forms/pfPreviewDryRun/submit'),
    )).toBe(true);
  });
});
