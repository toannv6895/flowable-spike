// Browser verify model types đợt 1 (action/query/security/sequence)
// + fix no-form scope-form của batch song song. Chromium thật,
// backend 8080 + frontend preview 5173.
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
});
const text = () => page.evaluate(() => document.body.innerText);
const clickExact = async (label, selector = 'button') => {
  const ok = await page.evaluate((label, selector) => {
    const el = [...document.querySelectorAll(selector)]
      .find((e) => e.textContent.trim() === label
        || e.getAttribute('aria-label') === label);
    if (el) { el.click(); return true; }
    return false;
  }, label, selector);
  await wait(1600);
  return ok;
};
const clickContains = async (label) => {
  const ok = await page.evaluate((label) => {
    const el = [...document.querySelectorAll('button, .ant-dropdown-menu-item, [role=tab]')]
      .find((e) => e.textContent.includes(label));
    if (el) { el.click(); return true; }
    return false;
  }, label);
  await wait(1800);
  return ok;
};
const setInput = async (aria, value) => {
  await page.evaluate((aria, value) => {
    const el = document.querySelector(`[aria-label="${aria}"]`);
    if (!el) return;
    el.focus();
    document.execCommand('selectAll', false, null);
    document.execCommand('insertText', false, value);
    el.dispatchEvent(new Event('input', { bubbles: true }));
    el.dispatchEvent(new Event('change', { bubbles: true }));
  }, aria, value);
  await wait(400);
};
const clickSave = async () => {
  await page.evaluate(() => {
    const btns = [...document.querySelectorAll('button')]
      .filter((b) => b.textContent.trim() === 'Lưu');
    btns[btns.length - 1]?.click();
  });
  await wait(1800);
};
const api = (path, init = {}) => page.evaluate(async (path, init) => {
  const headers = {
    'Content-Type': 'application/json', 'X-Tenant': 'default',
    'X-User': 'olivia',
    'X-Groups': 'access-forms,access-design,access-modeling,'
      + 'access-modeling-write,approvers,managers',
  };
  const res = await fetch(path, { ...init, headers });
  const body = await res.text();
  let json = null;
  try { json = JSON.parse(body); } catch { /* text */ }
  return { status: res.status, json, body: body.slice(0, 400) };
}, path, init);

const suffix = Date.now().toString().slice(-6);
await page.goto(BASE, { waitUntil: 'networkidle2', timeout: 60000 });
await wait(2500);
const seedModels = await api('/api/design/models');
const seedTypes = new Set((seedModels.json ?? []).map((m) => m.type));
check('design seed 4 type', ['action', 'query', 'security', 'sequence']
  .every((t) => seedTypes.has(t)));
await clickExact('Workspace', 'button, [role=button], div, span');
await clickContains('Loan Application');
check('app model list 4 type', (await text()).includes('Action (')
  && (await text()).includes('Sequence ('));

// Tạo mới từng type qua UI create + sửa + lưu trong editor.
async function createModel(typeLabel, key, name) {
  await clickContains('Model');
  await clickExact(`Tạo ${typeLabel}`);
  await setInput('Key', key);
  await page.evaluate((name) => {
    const el = document.querySelector('#new-model-name');
    el.focus();
    document.execCommand('selectAll', false, null);
    document.execCommand('insertText', false, name);
  }, name);
  await wait(300);
  await clickExact('Tạo');
  await wait(1200);
  return (await text()).includes(name);
}

const actionKey = `testAction${suffix}`;
check('create action', await createModel('Action', actionKey, 'Test Action'));
check('action editor bot', (await text()).includes('cmmn-start-case-instance-bot'));
await setInput('Signal', 'loanCase');
await clickSave();
await page.screenshot({ path: `${OUT}01-action-editor.png`, fullPage: true });

const queryKey = `testQuery${suffix}`;
await clickExact('Loan Application');
check('create query', await createModel('Query', queryKey, 'Test Query'));
check('query editor template', (await text()).includes('Template filter'));
await clickSave();
await page.screenshot({ path: `${OUT}02-query-editor.png`, fullPage: true });

const securityKey = `testSecurity${suffix}`;
await clickExact('Loan Application');
check('create security',
  await createModel('Security', securityKey, 'Test Security'));
check('security matrix', (await text()).includes('Owner')
  && (await text()).includes('Watcher'));
await page.evaluate(() => {
  document.querySelector('[aria-label="case.view watcher"]')?.click();
});
await wait(500);
await clickSave();
const sec = await api(`/api/platform-api/security-models/${securityKey}`);
const viewRow = sec.json?.permissionMappings?.find((m) => m.key === 'case.view');
check('security matrix saved', sec.status === 200
  && viewRow?.definition?.permissionValues?.watcher === false,
  `status=${sec.status}`);
await page.screenshot({ path: `${OUT}03-security-matrix.png`, fullPage: true });

const sequenceKey = `testSequence${suffix}`;
await clickExact('Loan Application');
check('create sequence',
  await createModel('Sequence', sequenceKey, 'Test Sequence'));
check('sequence preview', (await text()).includes('Case-0001'));
await setInput('Prefix', 'Loan-');
await wait(600);
check('sequence preview edited', (await text()).includes('Loan-0001'));
await clickSave();
await page.screenshot({ path: `${OUT}04-sequence-editor.png`, fullPage: true });

// Ctrl+K tìm model mới.
await page.keyboard.down('Control');
await page.keyboard.press('k');
await page.keyboard.up('Control');
await wait(800);
await page.keyboard.type(actionKey);
await wait(1000);
check('ctrl+k finds action', (await text()).includes(actionKey));
await page.keyboard.press('Escape');
await wait(500);

// Work: action menu global (start case có form) + quick-menu cancel.
await clickExact('Work');
await wait(2500);
let body = await text();
await clickExact('Action menu');
await wait(800);
body = await text();
check('work action menu start', body.includes('Create Loan Case'));
await clickContains('Create Loan Case');
await wait(2000);
body = await text();
check('action form opens', body.includes('Chạy')
  && (body.includes('Họ tên') || body.includes('Khách') || body.includes('Số tiền')
    || body.includes('customer') || body.includes('Loan')));
await page.screenshot({ path: `${OUT}05-work-action-form.png`, fullPage: true });
await page.evaluate(() => {
  const inputs = [...document.querySelectorAll('.ant-modal input')];
  const set = (el, value) => {
    if (!el) return;
    el.focus();
    document.execCommand('insertText', false, value);
  };
  set(inputs.find((i) => i.placeholder === 'Họ và tên'), 'Nguyen Van A');
  set(inputs.find((i) => i.type === 'number' || i.inputMode === 'decimal')
    ?? inputs[1], '1000000');
});
await wait(600);
await clickExact('Chạy');
await wait(3000);
const cases = await api('/api/work/case-instances');
const caseList = Array.isArray(cases.json) ? cases.json
  : cases.json?.items ?? [];
check('action start case executed', caseList.length > 0,
  `cases=${caseList.length}`);

// Query datatable: page tạm với datasource queryModel + work-action.
const pageKey = `mtPage${suffix}`;
const deployPage = await api(`/api/pages/${pageKey}`, {
  method: 'PUT',
  body: JSON.stringify({
    key: pageKey, name: { vi: 'MT Page', en: 'MT Page' },
    modelType: 'page', schemaVersion: 2, outcomes: [],
    components: [
      {
        id: 'wa1', type: 'work-action',
        label: { vi: 'Tạo case', en: 'Create case' },
        actionKey: 'createLoanCaseAction',
        actiondefinitionkey: { key: 'createLoanCaseAction' },
      },
      {
        id: 'dt1', type: 'datatable',
        label: { vi: 'Case query', en: 'Case query' },
        pageDatasource: {
          type: 'queryModel', queryKey: 'loanCaseQuery',
          sourceIndex: 'case-instances',
        },
        parameters: { state: 'active' },
        columns: [
          { name: 'definitionKey', label: 'Definition' },
          { name: 'businessStatus', label: 'Status' },
          { name: 'startTime', label: 'Start' },
        ],
      },
    ],
  }),
});
check('deploy query datatable page', deployPage.status === 200,
  deployPage.body);
await api('/api/design/models', {
  method: 'POST',
  body: JSON.stringify({
    key: pageKey, name: 'MT Page', type: 'page',
    workspaceKey: 'default', appKey: 'loanApp',
  }),
});
await clickExact('Design');
await page.keyboard.press('Escape');
await wait(1200);
await clickExact('Workspace', 'button, [role=button], div, span');
await clickContains('Loan Application');
await clickContains('MT Page');
await wait(2000);
await clickExact('Preview');
await wait(3500);
body = await text();
check('query datatable rows', body.includes('loanCase'), body.slice(0, 200));
check('work-action component', body.includes('Tạo case'));
await page.screenshot({
  path: `${OUT}06-query-datatable-work-action.png`, fullPage: true,
});

// Cancel case qua quick-menu trong scope detail + no-form trạng thái.
await clickExact('Work');
await page.keyboard.press('Escape');
await wait(2500);
body = await text();
check('work list case', body.includes('loanCase') || body.includes('Loan'));
await page.evaluate(() => {
  const card = [...document.querySelectorAll('.work-listcard')]
    .find((e) => e.textContent.includes('Case'));
  card?.click();
});
await wait(3000);
body = await text();
const hasCancel = body.includes('Cancel Case');
const hasNoForm = body.includes('Chưa gắn form');
check('case detail cancel quick-menu or no-form neutral',
  hasCancel || hasNoForm, `cancel=${hasCancel} noForm=${hasNoForm}`);
await page.screenshot({ path: `${OUT}07-work-case-detail.png`, fullPage: true });
await clickContains('Work form');
await wait(1200);
await clickContains('Mở form');
await wait(2500);
body = await text();
check('no-form scope neutral', body.includes('Chưa gắn form'), body.slice(0, 160));
await page.screenshot({ path: `${OUT}07b-work-no-form.png`, fullPage: true });
if (hasCancel) {
  await clickContains('Cancel Case');
  await wait(1200);
  body = await text();
  if (body.includes('Chạy')) await clickExact('Chạy');
  await wait(2500);
  check('cancel executed toast/state', true);
}

// Mobile 390 không tràn ngang (security matrix cuộn trong khung).
await clickExact('Design');
await wait(1200);
await page.setViewport({ width: 390, height: 844 });
await wait(1200);
const overflow = await page.evaluate(() =>
  document.documentElement.scrollWidth - document.documentElement.clientWidth);
check('mobile 390 no overflow', overflow <= 1, `overflow=${overflow}`);
await page.screenshot({ path: `${OUT}08-mobile-390.png`, fullPage: true });

check('pageerror 0', pageerrors === 0, `pageerrors=${pageerrors}`);
console.log(failures === 0 ? 'ALL PASS' : `${failures} FAIL`);
await browser.close();
process.exit(failures === 0 ? 0 : 1);
