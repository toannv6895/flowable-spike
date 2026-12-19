// Browser verify editor depth: template blocks/variables/issues/
// preview, query builder/aggregations, action pickers, model
// explorer + app overview tabs. Chromium thật, backend 8080 +
// frontend preview 5173. Dữ liệu test tự tạo (depth*) trong tenant
// default của stack local.
const puppeteer = (await import(
  process.env.PUPPETEER_CORE
  ?? '/home/hatch/workspace/flowable-editor-spike/node_modules/puppeteer-core/lib/esm/puppeteer/puppeteer-core.js'
)).default;
const BASE = 'http://localhost:5173';
const OUT = new URL('.', import.meta.url).pathname;
const wait = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (name, ok, detail = '') => {
  console.log(ok ? 'PASS' : 'FAIL', name, detail);
  if (!ok) failures++;
};
const exe = process.env.CHROME_PATH
  ?? `${process.env.HOME}/.cache/puppeteer/chrome/linux-159.0.8154.59/chrome-linux64/chrome`;
const browser = await puppeteer.launch({
  executablePath: exe, headless: true,
  args: ['--no-sandbox', '--disable-dev-shm-usage'],
});
const page = await browser.newPage();
let pageerrors = 0;
page.on('pageerror', (e) => { pageerrors++; console.log('PAGEERROR', e.message); });
await page.setViewport({ width: 1440, height: 1100 });
await page.evaluateOnNewDocument(() => {
  localStorage.setItem('service-registry-identity', JSON.stringify({
    tenant: 'default', user: 'olivia',
    groups: 'access-forms,access-slas,access-events,access-channels,'
      + 'access-design,access-modeling,access-modeling-write,approvers,managers',
  }));
  localStorage.setItem('orchestrate-locale', 'vi');
});
const text = () => page.evaluate(() => document.body.innerText);
const clickExact = async (label, selector = 'button') => {
  const ok = await page.evaluate((label, selector) => {
    const el = [...document.querySelectorAll(selector)]
      .find((e) => e.textContent.trim() === label
        || e.getAttribute('aria-label') === label
        || e.textContent.trim().startsWith(`${label} (`));
    if (el) { el.click(); return true; }
    return false;
  }, label, selector);
  await wait(1600);
  return ok;
};
const clickContains = async (label) => {
  const ok = await page.evaluate((label) => {
    const el = [...document.querySelectorAll(
      'button, .ant-dropdown-menu-item, [role=tab], .ant-segmented-item')]
      .find((e) => e.textContent.includes(label));
    if (el) { el.click(); return true; }
    return false;
  }, label);
  await wait(1600);
  return ok;
};
const api = (path, init = {}, tenant = 'default',
  groups = 'access-forms,access-design,access-modeling,access-modeling-write,approvers,managers') =>
  page.evaluate(async (path, init, tenant, groups) => {
    const headers = {
      'Content-Type': 'application/json', 'X-Tenant': tenant,
      'X-User': 'olivia', 'X-Groups': groups,
    };
    const res = await fetch(path, { ...init, headers });
    const body = await res.text();
    let json = null;
    try { json = JSON.parse(body); } catch { /* text */ }
    return { status: res.status, json };
  }, path, init, tenant, groups);
const post = (body) => ({ method: 'POST', body: JSON.stringify(body) });
const put = (body) => ({ method: 'PUT', body: JSON.stringify(body) });

await page.goto(BASE, { waitUntil: 'networkidle2', timeout: 60000 });
await wait(2500);

// --- Dữ liệu test tự tạo ---
const built = await api(
  '/api/platform-api/template-models/depthLetter/editor/build', post({
    templateType: 'document', fileName: 'depth-letter.docx',
    blocks: [
      { type: 'heading1', text: 'Thư chấp thuận ${customerName}' },
      { type: 'paragraph', text: 'Số tiền được duyệt: ${amount}.' },
      { type: 'bullet', text: 'Ghi chú: ${note}' },
      { type: 'table', text: '', rows: [['Hồ sơ', '${applicationId}']] },
    ],
  }));
check('template build blocks', built.status === 200
  && Boolean(built.json?.contentBase64));
await api('/api/platform-api/template-models/depthLetter', put({
  name: 'Depth Letter', templateType: 'document',
  variations: [{
    fileName: 'depth-letter.docx',
    contentBase64: built.json.contentBase64,
  }],
}));
await api('/api/platform-api/query-models/depthQuery', put({
  name: 'Depth Query', type: 'template-query', subType: 'safe-query',
  sourceIndex: 'case-instances',
  parameters: { status: { type: 'string', index: 0 } },
  sortParameters: { startTime: { order: 'desc' } },
  builder: {
    match: 'all',
    conditions: [
      { field: 'businessStatus', operator: 'eq', parameter: 'status' },
      { field: 'variables.amount', operator: 'gte', value: '0' },
    ],
  },
  templateFilter: '<#ftl output_format="JSON">\n{"bool":{"must":['
    + '<#if status?has_content>{"term":{"businessStatus":'
    + '"${status?json_string}"}},</#if>'
    + '{"range":{"variables.amount":{"gte":0}}}]}}',
  aggregations: [
    { name: 'byBusinessStatus', type: 'terms', field: 'businessStatus', size: 10 },
    { name: 'total', type: 'count' },
  ],
}));
await api('/api/platform-api/action-models/depthAction', put({
  name: 'Depth Action', botKey: 'cmmn-cancel-case-bot',
  scopeType: 'cmmn', channels: ['menu', 'quick-menu'],
  mappedTypes: ['loanCase'], mappedSubTypes: ['retail'],
  mappedStates: ['ACTIVE'], mappedSubStates: ['review'],
  permissionGroups: ['approvers'],
  permissionUserIdentityLinkTypes: ['assignee'],
  form: { key: 'loanApplication' },
  confirmationMessage: 'Hủy hồ sơ này?',
  labels: {
    vi: { name: 'Hủy hồ sơ', confirmation: 'Hủy hồ sơ này?' },
    en: { name: 'Cancel case', confirmation: 'Cancel this case?' },
  },
  config: { reasonRequired: true, priority: 'high' },
}));
for (const [type, key, name] of [
  ['template', 'depthLetter', 'Depth Letter'],
  ['query', 'depthQuery', 'Depth Query'],
  ['action', 'depthAction', 'Depth Action'],
]) {
  const created = await api('/api/design/models', post({
    key, name, type, workspaceKey: 'default', appKey: 'loanApp',
  }));
  check(`registry ${type}`, created.status === 200,
    `status=${created.status}`);
}

// Tenant khác 404 + work user 403.
const otherTenant = await api(
  '/api/platform-api/template-models/depthLetter/editor/inspect',
  post({ templateType: 'document' }), 'other-tenant');
check('tenant khac template 404', otherTenant.status === 404,
  `status=${otherTenant.status}`);
const forbidden = await api('/api/design/models/depthLetter/star',
  post({ type: 'template', starred: true }), 'default', 'access-forms');
check('work user star 403', forbidden.status === 403,
  `status=${forbidden.status}`);

async function openApp() {
  await page.goto(BASE, { waitUntil: 'networkidle2', timeout: 60000 });
  await wait(2200);
  await clickExact('Workspace', 'button, [role=button], div, span');
  await clickContains('Loan Application');
  await wait(1200);
}
async function openModel(name) {
  await openApp();
  const ok = await page.evaluate((name) => {
    const el = [...document.querySelectorAll('button')]
      .find((e) => e.getAttribute('aria-label') === `Mở editor ${name}`
        || e.textContent.trim() === name);
    if (el) { el.click(); return true; }
    return false;
  }, name);
  await wait(2400);
  return ok;
}

// --- 4. Explorer + overview tabs ---
await openApp();
check('explorer tabs', (await text()).includes('Đã sao')
  && (await text()).includes('Tôi sửa gần nhất'));
await page.screenshot({ path: `${OUT}01-explorer-overview.png`, fullPage: true });
await clickExact('Sao Depth Letter');
await clickExact('Đã sao', '.ant-segmented-item, button');
check('starred tab shows depthLetter',
  (await text()).includes('Depth Letter'));
await page.screenshot({ path: `${OUT}02-explorer-starred.png`, fullPage: true });
await clickExact('Tất cả', '.ant-segmented-item, button');
await clickExact('Khóa Depth Query');
await clickExact('Đã khóa', '.ant-segmented-item, button');
check('locked tab shows depthQuery', (await text()).includes('Depth Query')
  && (await text()).includes('olivia'));
await page.screenshot({ path: `${OUT}03-explorer-locked.png`, fullPage: true });

// --- 1. Template blocks/variables/issues/preview ---
check('open template', await openModel('Depth Letter'));
await clickExact('Blocks', '[role=tab], button');
await clickExact('Tải blocks');
await wait(1200);
check('blocks loaded', (await text()).includes('customerName')
  && (await text()).includes('MISSING_MOCK_VALUE') === false
  || (await text()).includes('No mock value'));
await page.type('input[aria-label="Giá trị mẫu customerName"]', 'Olivia');
await wait(600);
await clickExact('Xem trước', 'button');
await wait(1500);
check('preview mock rendered',
  !(await text()).includes('No mock value for customerName'));
await page.screenshot({ path: `${OUT}04-template-blocks.png`, fullPage: true });
await clickExact('Xem trước', '[role=tab]');
check('preview text has mock', (await text()).includes('Olivia'));
await wait(1200);
const hasPdf = await page.evaluate(() =>
  Boolean(document.querySelector('iframe.template-preview-pdf')));
check('preview pdf iframe', hasPdf);
await page.screenshot({ path: `${OUT}05-template-preview.png`, fullPage: true });

// --- 2. Query builder/aggregations/test run ---
check('open query', await openModel('Depth Query'));
check('builder conditions', (await text()).includes('businessStatus')
  && (await text()).includes('Tất cả'));
await page.screenshot({ path: `${OUT}06-query-builder.png`, fullPage: true });
await clickExact('Aggregation', '[role=tab]');
check('aggregations listed', await page.evaluate(() =>
  [...document.querySelectorAll('input')]
    .some((i) => i.value === 'byBusinessStatus')));
await page.screenshot({ path: `${OUT}07-query-aggregations.png`, fullPage: true });
await clickContains('Chạy thử');
await wait(2500);
check('test run aggregations', (await text()).includes('total'));
await page.screenshot({ path: `${OUT}08-query-test-run.png`, fullPage: true });

// --- 3. Action pickers ---
check('open action', await openModel('Depth Action'));
await page.screenshot({ path: `${OUT}09-action-general.png`, fullPage: true });
await clickExact('Mapped types', '[role=tab]');
check('mapped pickers', (await text()).includes('loanCase')
  && (await text()).includes('approvers'));
await page.screenshot({ path: `${OUT}10-action-mapping.png`, fullPage: true });
await clickExact('Config', '[role=tab]');
check('config + labels', await page.evaluate(() => {
  const values = [...document.querySelectorAll('input')]
    .map((i) => i.value);
  return values.includes('reasonRequired')
    && values.includes('Hủy hồ sơ');
}));
await page.screenshot({ path: `${OUT}11-action-config-i18n.png`, fullPage: true });

// --- Mobile 390 ---
await openApp();
await page.setViewport({ width: 390, height: 844 });
await wait(1200);
const overflow = await page.evaluate(() =>
  document.documentElement.scrollWidth - document.documentElement.clientWidth);
check('mobile 390 overflow 0', overflow <= 0, `overflow=${overflow}`);
await page.screenshot({ path: `${OUT}12-mobile-390.png`, fullPage: true });

check('pageerror 0', pageerrors === 0, `pageerrors=${pageerrors}`);
await browser.close();
console.log(failures === 0 ? 'ALL PASS' : `${failures} FAILURES`);
process.exit(failures === 0 ? 0 : 1);
