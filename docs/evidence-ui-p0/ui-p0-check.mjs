// Evidence: UI P0 đợt A/B/C (2026-12-18) — banner→toast, gộp header
// editor (tên một lần + key + một badge version definition), teal;
// SLA 4 tab (Editor đầu, instances ẩn UUID sau details, holidays
// picker lưu thật); Work Create New definition thật + start form
// trong modal + tab Form task submit + Abandon chỉ trong More Actions.
// Chromium thật (puppeteer-core), backend 8080 + Vite 5173.
// Seed tiền tố uiP0<suffix> qua API/UI, dọn qua API nếu được, residue
// ghi ở cuối output. Không cookie demo, không push.
const puppeteer = (await import(
  process.env.PUPPETEER_CORE
  ?? '/home/hatch/workspace/flowable-editor-spike/node_modules/puppeteer-core/lib/esm/puppeteer/puppeteer-core.js'
)).default;
const BASE = process.env.BASE ?? 'http://localhost:5173';
const API = process.env.API ?? 'http://localhost:8080';
const OUT = new URL('.', import.meta.url).pathname;
const wait = (ms) => new Promise((r) => setTimeout(r, ms));
const groups = {};
let failures = 0;
const check = (group, name, ok, detail = '') => {
  groups[group] ??= { pass: 0, fail: 0 };
  groups[group][ok ? 'pass' : 'fail']++;
  console.log(ok ? 'PASS' : 'FAIL', `[${group}]`, name, detail);
  if (!ok) failures++;
};
const headers = {
  'Content-Type': 'application/json', 'X-Tenant': 'default',
  'X-User': 'olivia',
  'X-Groups': 'access-forms,access-slas,access-events,access-channels,access-hub,approvers,managers',
};
async function api(path, init = {}) {
  const res = await fetch(`${API}${path}`, {
    ...init, headers: { ...headers, ...(init.headers ?? {}) },
  });
  const text = await res.text();
  let body = null;
  try { body = JSON.parse(text); } catch { /* keep null */ }
  return { status: res.status, body, text };
}
const suffix = Date.now().toString().slice(-6);
const P = `uiP0${suffix}`;
const residue = [];

// ---------- Seed API: document + template model (seed không có) ----------
for (const [type, key, name] of [
  ['document', `${P}Document`, `UI P0 Document ${suffix}`],
  ['template', `${P}Template`, `UI P0 Template ${suffix}`],
]) {
  const created = await api('/api/design/models', {
    method: 'POST',
    body: JSON.stringify({
      key, name, type, workspaceKey: 'default', appKey: 'loanApp',
    }),
  });
  check('seed', `design model ${type}`, created.status === 200
    || created.status === 201, `status=${created.status}`);
}
const docDef = await api(`/api/platform-api/document-models/${P}Document`, {
  method: 'PUT', body: JSON.stringify({ name: `UI P0 Document ${suffix}` }),
});
check('seed', 'document definition', docDef.status === 200,
  `status=${docDef.status} ${docDef.text.slice(0, 100)}`);
const tplDef = await api(`/api/platform-api/template-models/${P}Template`, {
  method: 'PUT',
  body: JSON.stringify({
    name: `UI P0 Template ${suffix}`, templateType: 'text',
    variations: [{
      country: null, language: null, fileName: `${P}Template.txt`,
      contentBase64: Buffer.from('Document ${customerName}\n').toString('base64'),
    }],
  }),
});
check('seed', 'template definition', tplDef.status === 200,
  `status=${tplDef.status} ${tplDef.text.slice(0, 100)}`);

// Holiday calendar riêng cho test holidays (không đụng vn-holidays).
const holKey = `ui-p0-holidays-${suffix}`;
const holSeed = await api(`/api/sla/holiday-calendars/${holKey}/import`, {
  method: 'POST',
  body: JSON.stringify({
    format: 'json',
    content: JSON.stringify([{
      name: `${P} Tet`, month: 1, day: 1, year: null, recurring: true,
      offStart: null, offEnd: null,
    }]),
  }),
});
check('seed', 'holiday calendar', holSeed.status === 200,
  `status=${holSeed.status} ${holSeed.text.slice(0, 120)}`);

// Sample process/case để SLA instances + Work có dữ liệu thật.
await api('/api/work/sample-process/deploy', { method: 'POST' });
const definitions = await api('/api/work/definitions');
const defItems = definitions.body?.items ?? [];
check('work', 'definitions API thật', definitions.status === 200
  && defItems.some((d) => d.kind === 'case')
  && defItems.some((d) => d.kind === 'process' && d.hasStartForm),
  defItems.map((d) => `${d.kind}:${d.key}${d.hasStartForm ? '+form' : ''}`).join(','));

// ---------- Browser ----------
const exe = process.env.CHROME_PATH
  ?? `${process.env.HOME}/.cache/puppeteer/chrome/linux-159.0.8154.59/chrome-linux64/chrome`;
const browser = await puppeteer.launch({
  executablePath: exe, headless: true,
  args: ['--no-sandbox', '--disable-dev-shm-usage',
    '--disable-gpu', '--js-flags=--max-old-space-size=384'],
});
const page = await browser.newPage();
let pageerrors = 0;
page.on('pageerror', (e) => { pageerrors++; console.log('PAGEERROR', e.message); });
await page.setViewport({ width: 1440, height: 1100 });
await page.goto(BASE, { waitUntil: 'networkidle2', timeout: 90000 });
await wait(3000);

const visible = (sel) => page.evaluate((s) => [...document.querySelectorAll(s)]
  .filter((e) => e.getClientRects().length > 0), sel);
const clickEval = async (fn, ...args) => {
  const ok = await page.evaluate(fn, ...args);
  await wait(1200);
  return ok;
};
// Click button theo text chính xác (visible).
const clickButton = (text, sel = 'button') => clickEval((t, s) => {
  const el = [...document.querySelectorAll(s)]
    .filter((e) => e.getClientRects().length > 0)
    .find((e) => e.textContent.trim() === t)
    ?? [...document.querySelectorAll(s)]
      .filter((e) => e.getClientRects().length > 0)
      .find((e) => e.textContent.trim().startsWith(t));
  el?.click();
  return Boolean(el);
}, text, sel);
const clickAria = (label) => clickEval((l) => {
  const el = [...document.querySelectorAll(`[aria-label="${l}"]`)]
    .find((e) => e.getClientRects().length > 0);
  el?.click();
  return Boolean(el);
}, label);
const bodyText = () => page.evaluate(() => document.body.innerText);
const overflowX = () => page.evaluate(() =>
  document.documentElement.scrollWidth
  - document.documentElement.clientWidth);
const shot = async (name) => {
  await page.screenshot({ path: `${OUT}${name}`, fullPage: false });
  console.log('SHOT', name);
};

// Vào Design -> Workspace -> Loan Application (app screen, list model).
check('editor', 'mở Workspace tile', await clickButton('Workspace'));
await wait(800);
check('editor', 'mở Loan Application', await clickButton('Loan Application'));
await wait(2000);

const EDITORS = [
  ['bpmn', 'Loan Approval Process', 'loanApproval', '01-editor-bpmn.png'],
  ['cmmn', 'Loan Case', 'loanCase', null],
  ['dmn', 'Loan Decision', 'loanDecision', null],
  ['form', 'Loan Application Form', 'loanApplication', '02-editor-form.png'],
  ['page', 'Loan Case Page', 'loanCasePage', null],
  ['document', `UI P0 Document ${suffix}`, `${P}Document`, null],
  ['template', `UI P0 Template ${suffix}`, `${P}Template`, '03-editor-template.png'],
  ['action', 'Create Loan Case', 'createLoanCaseAction', '04-editor-action.png'],
  ['query', 'Loan Case Query', 'loanCaseQuery', null],
  ['security', 'Default Security Policy', 'defaultSecurityPolicy', null],
  ['sequence', 'Case Sequence', 'caseSequence', null],
  ['sla', 'Loan Application SLA', 'loanApplicationSLA', '05-editor-sla.png'],
  ['service', 'Customer Service', 'customerService', null],
];
const toolbarDump = {};
for (const [type, name, key, file] of EDITORS) {
  // Về app screen qua breadcrumb nếu đang ở editor.
  await clickEval(() => {
    const crumb = [...document.querySelectorAll('.design-breadcrumb button')]
      .find((e) => e.textContent.trim() === 'Loan Application');
    crumb?.click();
    return Boolean(crumb);
  });
  await wait(600);
  const opened = await clickEval((n) => {
    const el = [...document.querySelectorAll('.def-item')]
      .find((e) => e.querySelector('.key')?.textContent.trim() === n);
    el?.click();
    return Boolean(el);
  }, name);
  await wait(type === 'bpmn' || type === 'cmmn' || type === 'form'
    || type === 'page' ? 3500 : 2200);
  const info = await page.evaluate((n, k) => {
    const vis = (e) => e.getClientRects().length > 0;
    const header = [...document.querySelectorAll('.editor-shell-header')]
      .find(vis);
    const headerText = header?.textContent.replace(/\s+/g, ' ').trim() ?? '';
    const badges = header
      ? [...header.querySelectorAll('.badge')].map((b) => b.textContent.trim())
      : [];
    const strongs = header
      ? [...header.querySelectorAll('strong')]
        .map((b) => b.textContent.trim()) : [];
    const tab = [...document.querySelectorAll('.design-model-tab.active')]
      .find(vis)?.textContent.replace(/\s+/g, ' ').trim() ?? '';
    const alerts = [...document.querySelectorAll(
      '.ant-alert, [class*="banner"]')].filter(vis).length;
    const labels = [...document.querySelectorAll('button[aria-label]')]
      .filter(vis).map((b) => b.getAttribute('aria-label'));
    const btnTexts = [...document.querySelectorAll('button')]
      .filter(vis).map((b) => b.textContent.trim()).filter(Boolean);
    return {
      headerText, badges, strongs, tab, alerts,
      keyInHeader: headerText.includes(k),
      nameCount: headerText.split(n).length - 1,
      labels, btnTexts,
    };
  }, name, key);
  toolbarDump[type] = { labels: info.labels, texts: info.btnTexts };
  check('editor', `${type} mở được + header tên một lần`,
    opened && info.strongs.length === 1 && info.strongs[0] === name
    && info.nameCount === 1,
    `opened=${opened} strong=${JSON.stringify(info.strongs)} header="${info.headerText}"`);
  check('editor', `${type} key + một badge version`,
    info.keyInHeader && info.badges.length === 1
    && /^v\d+$/.test(info.badges[0] ?? ''),
    `key=${info.keyInHeader} badges=${JSON.stringify(info.badges)}`);
  check('editor', `${type} không banner thường trực`, info.alerts === 0,
    `alerts=${info.alerts}`);
  const all = [...info.labels, ...info.btnTexts].join(' | ');
  const hasSave = /lưu|save|deploy/i.test(all);
  check('editor', `${type} toolbar có save/deploy`, hasSave,
    all.slice(0, 220));
  if (file) await shot(file);
  if (type === 'form') {
    // Overflow nhiều element type: palette + canvas không tràn ngang trang.
    const ov = await overflowX();
    check('editor', 'form builder không tràn ngang', ov <= 0, `overflow=${ov}`);
    const palette = await page.evaluate(() =>
      document.querySelectorAll('[class*="palette"] button').length);
    check('editor', 'form palette có element types', palette >= 10,
      `paletteButtons=${palette}`);
  }
  if (type === 'page') {
    const ov = await overflowX();
    check('editor', 'page builder không tràn ngang', ov <= 0, `overflow=${ov}`);
  }
}
console.log('TOOLBAR', JSON.stringify(toolbarDump));

// Toast tự tắt: save template (đang ở service; mở lại template tab).
await clickEval(() => {
  const tab = [...document.querySelectorAll('.design-model-tab button')]
    .find((e) => e.textContent.includes('UI P0 Template'));
  tab?.click();
  return Boolean(tab);
});
await wait(1500);
const saveClicked = await clickEval(() => {
  const el = [...document.querySelectorAll('button')]
    .filter((e) => e.getClientRects().length > 0)
    .find((e) => /^(Lưu|Save)/.test(e.textContent.trim()));
  el?.click();
  return Boolean(el);
});
await wait(1200);
const toastSeen = await page.evaluate(() =>
  [...document.querySelectorAll('.ant-message-notice, .ant-notification-notice')]
    .filter((e) => e.getClientRects().length > 0)
    .map((e) => e.textContent.trim()));
check('editor', 'save hiện toast', saveClicked && toastSeen.length > 0,
  JSON.stringify(toastSeen));
await wait(7000);
const toastGone = await page.evaluate(() =>
  [...document.querySelectorAll('.ant-message-notice, .ant-notification-notice')]
    .filter((e) => e.getClientRects().length > 0).length);
check('editor', 'toast tự tắt', toastGone === 0, `còn=${toastGone}`);

// ---------- SLA ----------
await clickEval(() => {
  const tab = [...document.querySelectorAll('.design-model-tab button')]
    .find((e) => e.textContent.includes('Loan Application SLA'));
  tab?.click();
  return Boolean(tab);
});
await wait(2000);
const slaTabs = await page.evaluate(() => {
  const vis = (e) => e.getClientRects().length > 0;
  const panel = [...document.querySelectorAll('.sla-panel')].find(vis);
  const tabs = panel
    ? [...panel.querySelectorAll('.sla-panel-tabs > .ant-tabs-nav .ant-tabs-tab')]
      .map((e) => e.textContent.trim()) : [];
  const active = panel?.querySelector(
    '.sla-panel-tabs > .ant-tabs-nav .ant-tabs-tab-active')
    ?.textContent.trim() ?? '';
  return { tabs, active };
});
check('sla', '4 tab, Editor đầu + active khi mở',
  slaTabs.tabs.length === 4 && slaTabs.tabs[0].includes('Editor')
  && slaTabs.active.includes('Editor'),
  JSON.stringify(slaTabs));
await shot('06-sla-editor.png');

// Holidays: chọn calendar test, thêm ngày, sửa tên, lưu thật, kiểm API,
// rồi xoá ngày + lưu lại, kiểm API.
check('sla', 'mở tab Holidays', await clickButton('Holidays',
  '.sla-panel-tabs .ant-tabs-tab'));
await wait(1200);
const chipClicked = await clickEval((k) => {
  const el = [...document.querySelectorAll('.sla-calendar-chip')]
    .find((e) => e.textContent.includes(k) || e.textContent.includes('ui-p0'));
  el?.click();
  return Boolean(el);
}, holKey);
await wait(1000);
const rowsBefore = await page.evaluate(() =>
  document.querySelectorAll('.sla-holiday-row').length);
check('sla', 'holidays nạp calendar test', chipClicked && rowsBefore >= 1,
  `chip=${chipClicked} rows=${rowsBefore}`);
await shot('07-sla-holidays.png');
// Toggle Hằng năm không giãn layout: đo chiều cao row trước/sau.
const rowH = () => page.evaluate(() =>
  document.querySelector('.sla-holiday-row')?.getBoundingClientRect().height);
const hBefore = await rowH();
await clickEval(() => {
  document.querySelector('.sla-holiday-row .ant-switch')?.click();
  return true;
});
await wait(600);
const hAfter = await rowH();
check('sla', 'toggle Hằng năm không giãn row',
  hBefore != null && hAfter != null && Math.abs(hAfter - hBefore) <= 2,
  `h ${hBefore} -> ${hAfter}`);
await clickEval(() => {
  document.querySelector('.sla-holiday-row .ant-switch')?.click();
  return true;
});
await wait(600);
// Thêm ngày lễ mới + đặt tên, lưu.
check('sla', 'thêm ngày lễ', await clickButton('Ngày lễ'));
await wait(800);
const nameSet = await page.evaluate((p) => {
  const inputs = [...document.querySelectorAll(
    '.sla-holiday-row input[aria-label="Tên lễ"]')];
  const el = inputs[inputs.length - 1];
  if (!el) return false;
  el.focus();
  document.execCommand('selectAll', false, null);
  document.execCommand('insertText', false, `${p} Added`);
  el.dispatchEvent(new Event('input', { bubbles: true }));
  return el.value.includes('Added');
}, P);
check('sla', 'sửa tên ngày lễ mới', nameSet);
check('sla', 'lưu holidays', await clickButton('Lưu'));
await wait(2000);
let holApi = await api(`/api/sla/holiday-calendars/${holKey}`);
const holList = holApi.body?.holidays ?? holApi.body?.items ?? [];
check('sla', 'holidays lưu thật qua backend (thêm)',
  holApi.status === 200 && JSON.stringify(holApi.body).includes(`${P} Added`),
  `status=${holApi.status} body=${JSON.stringify(holApi.body).slice(0, 220)}`);
// Xoá ngày vừa thêm (row cuối) + lưu, kiểm API không còn.
await clickEval(() => {
  const btns = [...document.querySelectorAll(
    '.sla-holiday-row button[aria-label="Xoá ngày lễ"]')];
  btns[btns.length - 1]?.click();
  return btns.length > 0;
});
await wait(800);
check('sla', 'lưu sau xoá ngày', await clickButton('Lưu'));
await wait(2000);
holApi = await api(`/api/sla/holiday-calendars/${holKey}`);
check('sla', 'holidays xoá thật qua backend',
  holApi.status === 200 && !JSON.stringify(holApi.body).includes(`${P} Added`),
  `status=${holApi.status} body=${JSON.stringify(holApi.body).slice(0, 220)}`);
await shot('08-sla-holidays-saved.png');

// Instances: UUID ẩn sau details (không hiện trong text nhìn thấy).
// Seed process có SLA để có instance: start loanApprovalSample qua API.
const procSeed = await api('/api/forms/start/loanApprovalSample/submit', {
  method: 'POST',
  body: JSON.stringify({
    outcome: 'approve',
    variables: {
      applicant: `${P}Seed`, amount: 5000, loanType: 'personal',
      confirmed: true,
    },
  }),
});
const seedProcessId = procSeed.body?.processInstanceId;
check('sla', 'seed process cho instances', procSeed.status === 200,
  `status=${procSeed.status}`);
check('sla', 'mở tab Instances', await clickButton('Instances',
  '.sla-panel-tabs .ant-tabs-tab'));
await wait(2000);
// Reload panel để instances mới hiện.
await clickEval(() => {
  const el = document.querySelector('.sla-panel button[aria-label="Tải lại"]');
  el?.click();
  return Boolean(el);
});
await wait(2000);
const instInfo = await page.evaluate(() => {
  const vis = (e) => e.getClientRects().length > 0;
  const list = [...document.querySelectorAll('.sla-instance-list')].find(vis);
  if (!list) return { count: 0 };
  const uuid = /[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/i;
  const mainTexts = [...list.querySelectorAll('.sla-instance-main, .sla-instance-meta')]
    .map((e) => e.textContent);
  const details = [...list.querySelectorAll('details.sla-tech')];
  return {
    count: list.querySelectorAll('.sla-instance').length,
    uuidInMain: mainTexts.some((t) => uuid.test(t)),
    detailsCount: details.length,
    uuidInDetails: details.some((d) => uuid.test(d.textContent)),
    detailsOpen: details.some((d) => d.open),
  };
});
check('sla', 'instances ẩn UUID sau details',
  instInfo.count >= 1 && !instInfo.uuidInMain
  && instInfo.detailsCount >= 1 && instInfo.uuidInDetails
  && !instInfo.detailsOpen,
  JSON.stringify(instInfo));
await shot('09-sla-instances.png');

// ---------- Work ----------
check('work', 'vào Work', await clickButton('Work'));
await wait(3000);
check('work', 'mở Create New', await clickButton('Create New'));
await wait(2500);
const createInfo = await page.evaluate(() => {
  const items = [...document.querySelectorAll('.work-create-item')]
    .filter((e) => e.getClientRects().length > 0)
    .map((e) => e.textContent.replace(/\s+/g, ' ').trim());
  return { items, modal: Boolean(document.querySelector('.work-create-modal')) };
});
check('work', 'Create New list definition thật',
  createInfo.modal && createInfo.items.some((t) => t.includes('Loan case'))
  && createInfo.items.some((t) => t.includes('Loan approval')),
  JSON.stringify(createInfo.items));
check('work', 'không nhãn mẫu/sample trong Create New',
  !createInfo.items.some((t) => /sample|mẫu/i.test(t)),
  JSON.stringify(createInfo.items));
await shot('10-work-create-new.png');
// Search/filter.
await page.evaluate(() => {
  const el = document.querySelector('.work-create-modal input[aria-label="Search"]');
  el?.focus();
  document.execCommand('insertText', false, 'Loan case');
  el?.dispatchEvent(new Event('input', { bubbles: true }));
});
await wait(1000);
const filtered = await page.evaluate(() =>
  [...document.querySelectorAll('.work-create-item')]
    .filter((e) => e.getClientRects().length > 0)
    .map((e) => e.textContent.replace(/\s+/g, ' ').trim()));
check('work', 'Create New search lọc đúng',
  filtered.length >= 1 && filtered.every((t) => /loan case/i.test(t)),
  JSON.stringify(filtered));
// Tạo case thật từ item Loan case -> detail mở.
await clickEval(() => {
  const el = [...document.querySelectorAll('.work-create-item')]
    .find((e) => e.textContent.includes('Loan case'));
  el?.click();
  return Boolean(el);
});
await wait(3500);
const caseDetail = await page.evaluate(() => {
  const vis = (e) => e.getClientRects().length > 0;
  const card = [...document.querySelectorAll('.work-detail-card')].find(vis);
  return {
    hasCard: Boolean(card),
    text: card?.textContent.replace(/\s+/g, ' ').slice(0, 300) ?? '',
    modalOpen: Boolean(document.querySelector('.work-create-modal .ant-modal-content')
      && [...document.querySelectorAll('.work-create-modal')]
        .some((e) => e.getClientRects().length > 0)),
  };
});
check('work', 'tạo case thật mở detail', caseDetail.hasCard
  && /loan case/i.test(caseDetail.text), JSON.stringify(caseDetail));
await shot('11-work-case-detail.png');
// Abandon chỉ trong More Actions: không có nút Abandon/Cancel đứng riêng.
const abandonOutside = await page.evaluate(() => {
  const vis = (e) => e.getClientRects().length > 0;
  return [...document.querySelectorAll('.work-detail-card button')]
    .filter(vis).map((b) => b.textContent.trim())
    .filter((t) => /abandon|cancel case/i.test(t));
});
check('work', 'không nút Abandon/Cancel đứng riêng',
  abandonOutside.length === 0, JSON.stringify(abandonOutside));
check('work', 'mở More Actions (case)', await clickButton('More Actions'));
await wait(1000);
const menuItems = await page.evaluate(() =>
  [...document.querySelectorAll('.ant-dropdown-menu-item')]
    .filter((e) => e.getClientRects().length > 0)
    .map((e) => e.textContent.trim()));
check('work', 'Abandon nằm trong More Actions',
  menuItems.some((t) => /abandon/i.test(t)), JSON.stringify(menuItems));
await page.keyboard.press('Escape');
await wait(600);

// Process có start form: Create New -> Loan approval -> form trong modal -> submit.
check('work', 'mở lại Create New', await clickButton('Create New'));
await wait(2500);
await clickEval(() => {
  const el = [...document.querySelectorAll('.work-create-item')]
    .find((e) => e.textContent.includes('Loan approval'));
  el?.click();
  return Boolean(el);
});
await wait(3000);
const startFormInfo = await page.evaluate(() => {
  const modal = [...document.querySelectorAll('.work-create-modal')]
    .find((e) => e.getClientRects().length > 0);
  return {
    hasModal: Boolean(modal),
    text: modal?.textContent.replace(/\s+/g, ' ').slice(0, 400) ?? '',
    inputs: modal ? modal.querySelectorAll('input, textarea, select').length : 0,
    buttons: modal ? [...modal.querySelectorAll('button')]
      .map((b) => b.textContent.trim()).filter(Boolean) : [],
  };
});
check('work', 'start form render trong modal',
  startFormInfo.hasModal && startFormInfo.inputs >= 2,
  JSON.stringify(startFormInfo));
await shot('12-work-start-form-modal.png');
// Điền form theo label: Người vay (text), Số tiền (number),
// Loại khoản vay (antd Select chọn option đầu), checkbox xác nhận.
// Không chạm select Người phê duyệt (optional, search rỗng).
const fillByLabel = async (rootSel, label, value) => {
  const box = await page.evaluate((root, lab) => {
    const scope = document.querySelector(root);
    const item = [...(scope?.querySelectorAll('.ant-form-item') ?? [])]
      .find((e) => e.querySelector('label')?.textContent.includes(lab));
    const input = item?.querySelector('input:not([type=checkbox])');
    if (!input) return null;
    const r = input.getBoundingClientRect();
    return { x: r.x + r.width / 2, y: r.y + r.height / 2 };
  }, rootSel, label);
  if (!box) return false;
  await page.mouse.click(box.x, box.y);
  await page.keyboard.down('Control');
  await page.keyboard.press('a');
  await page.keyboard.up('Control');
  await page.keyboard.type(value);
  await wait(400);
  return true;
};
check('work', 'điền Người vay', await fillByLabel(
  '.work-create-modal', 'Người vay', `${P}Applicant`));
check('work', 'điền Số tiền', await fillByLabel(
  '.work-create-modal', 'Số tiền', '7000'));
const selectBox = await page.evaluate(() => {
  const modal = document.querySelector('.work-create-modal');
  const item = [...(modal?.querySelectorAll('.ant-form-item') ?? [])]
    .find((e) => e.querySelector('label')?.textContent
      .includes('Loại khoản vay'));
  const sel = item?.querySelector('.ant-select');
  if (!sel) return null;
  const r = sel.getBoundingClientRect();
  return { x: r.x + r.width / 2, y: r.y + r.height / 2 };
});
if (selectBox) await page.mouse.click(selectBox.x, selectBox.y);
await wait(900);
const optionBox = await page.evaluate(() => {
  const opt = [...document.querySelectorAll('.ant-select-item-option')]
    .find((e) => e.getClientRects().length > 0);
  if (!opt) return null;
  const r = opt.getBoundingClientRect();
  return { x: r.x + r.width / 2, y: r.y + r.height / 2,
    text: opt.textContent.trim() };
});
if (optionBox) await page.mouse.click(optionBox.x, optionBox.y);
await wait(600);
check('work', 'chọn Loại khoản vay', Boolean(optionBox),
  optionBox?.text ?? '');
await page.evaluate(() => {
  const modal = document.querySelector('.work-create-modal');
  const box = modal?.querySelector('input[type=checkbox]');
  if (box && !box.checked) box.click();
});
await wait(500);
const outcomeClicked = await clickEval(() => {
  const modal = [...document.querySelectorAll('.work-create-modal')]
    .find((e) => e.getClientRects().length > 0);
  const btns = modal ? [...modal.querySelectorAll('button')]
    .filter((b) => b.getClientRects().length > 0 && !b.disabled) : [];
  const el = btns.find((b) => /approve|submit|gửi|duyệt/i.test(b.textContent))
    ?? btns[btns.length - 1];
  el?.click();
  return el?.textContent.trim() ?? null;
});
await wait(4000);
const afterStart = await page.evaluate(() => ({
  modalOpen: [...document.querySelectorAll('.work-create-modal')]
    .some((e) => e.getClientRects().length > 0),
  detail: [...document.querySelectorAll('.work-detail-card')]
    .some((e) => e.getClientRects().length > 0),
  text: document.body.innerText.slice(0, 200),
}));
check('work', 'submit start form tạo process + đóng modal',
  Boolean(outcomeClicked) && !afterStart.modalOpen,
  `outcome=${outcomeClicked} ${JSON.stringify(afterStart)}`);
await shot('13-work-process-detail.png');

// Tab Form của task: vào Tasks, mở task Review..., form render + submit.
check('work', 'vào Tasks', await clickButton('Tasks', '.work-nav'));
await wait(3000);
const taskOpened = await clickEval(() => {
  const card = [...document.querySelectorAll('.work-listcard')]
    .find((e) => e.textContent.includes('Review loan application'))
    ?? document.querySelector('.work-listcard');
  card?.click();
  return card?.textContent.replace(/\s+/g, ' ').slice(0, 120) ?? null;
});
await wait(3500);
const taskInfo = await page.evaluate(() => {
  const vis = (e) => e.getClientRects().length > 0;
  const card = [...document.querySelectorAll('.work-detail-card')].find(vis);
  const tabs = card ? [...card.querySelectorAll('.work-detail-tabs .ant-tabs-tab')]
    .map((e) => e.textContent.trim()) : [];
  const active = card?.querySelector('.work-detail-tabs .ant-tabs-tab-active')
    ?.textContent.trim() ?? '';
  const formPane = card?.querySelector('.work-form-pane');
  return {
    hasCard: Boolean(card), tabs, active,
    formInputs: formPane?.querySelectorAll('input, textarea, select').length ?? 0,
    formButtons: formPane ? [...formPane.querySelectorAll('button')]
      .map((b) => b.textContent.trim()).filter(Boolean) : [],
    meta: card?.querySelector('.work-detail-meta')
      ?.textContent.replace(/\s+/g, ' ').trim() ?? '',
  };
});
check('work', 'task detail tab Form đầu + form thật render',
  taskInfo.hasCard && taskInfo.tabs[0] === 'Form'
  && taskInfo.active === 'Form'
  && (taskInfo.formInputs >= 1 || taskInfo.formButtons.length >= 1),
  `task=${taskOpened} ${JSON.stringify(taskInfo)}`);
await shot('14-work-task-form-tab.png');
const taskNameBefore = await page.evaluate(() =>
  document.querySelector('.work-detail-card h2')?.textContent.trim() ?? '');
// Điền + submit outcome trong tab Form (biến từ process thường đã có;
// chỉ điền field bắt buộc còn trống theo label).
await fillByLabel('.work-detail-card .work-form-pane',
  'Người vay', `${P}Applicant`).catch(() => false);
await fillByLabel('.work-detail-card .work-form-pane',
  'Số tiền', '7000').catch(() => false);
const taskSelectBox = await page.evaluate(() => {
  const pane = document.querySelector(
    '.work-detail-card .work-form-pane');
  const item = [...(pane?.querySelectorAll('.ant-form-item') ?? [])]
    .find((e) => e.querySelector('label')?.textContent
      .includes('Loại khoản vay'));
  const sel = item?.querySelector('.ant-select');
  const current = sel?.querySelector(
    '.ant-select-content, .ant-select-selection-item')?.textContent.trim();
  if (!sel || current) return null;
  const r = sel.getBoundingClientRect();
  return { x: r.x + r.width / 2, y: r.y + r.height / 2 };
});
if (taskSelectBox) {
  await page.mouse.click(taskSelectBox.x, taskSelectBox.y);
  await wait(900);
  const opt = await page.evaluate(() => {
    const o = [...document.querySelectorAll('.ant-select-item-option')]
      .find((e) => e.getClientRects().length > 0);
    if (!o) return null;
    const r = o.getBoundingClientRect();
    return { x: r.x + r.width / 2, y: r.y + r.height / 2 };
  });
  if (opt) await page.mouse.click(opt.x, opt.y);
  await wait(600);
}
await page.evaluate(() => {
  const pane = document.querySelector(
    '.work-detail-card .work-form-pane');
  const box = pane?.querySelector('input[type=checkbox]');
  if (box && !box.checked) box.click();
});
await wait(500);
const taskOutcome = await clickEval(() => {
  const pane = document.querySelector(
    '.work-detail-card .work-form-pane');
  const btns = pane ? [...pane.querySelectorAll('button')]
    .filter((b) => b.getClientRects().length > 0 && !b.disabled) : [];
  const el = btns.find((b) => /approve|submit|gửi|duyệt|complete/i
    .test(b.textContent)) ?? null;
  el?.click();
  return el?.textContent.trim() ?? null;
});
await wait(4000);
const afterTask = await page.evaluate(() => ({
  detailTitle: document.querySelector('.work-detail-card h2')
    ?.textContent.trim() ?? null,
  hasDetail: [...document.querySelectorAll('.work-detail-card')]
    .some((e) => e.getClientRects().length > 0),
  toast: [...document.querySelectorAll('.ant-message-notice')]
    .map((e) => e.textContent.trim()),
}));
check('work', 'submit tab Form complete task (đóng/auto-select tiếp)',
  Boolean(taskOutcome)
  && (!afterTask.hasDetail || afterTask.detailTitle !== taskNameBefore
    || afterTask.toast.length > 0),
  `outcome=${taskOutcome} before="${taskNameBefore}" after=${JSON.stringify(afterTask)}`);
const errorToasts = await page.evaluate(() =>
  [...document.querySelectorAll('.ant-message-notice-error')]
    .map((e) => e.textContent.trim()));
check('work', 'không toast lỗi sau submit task', errorToasts.length === 0,
  JSON.stringify(errorToasts));
await shot('15-work-after-task-submit.png');

// ---------- Mobile 390 ----------
await page.setViewport({ width: 390, height: 900 });
await wait(1500);
let ov = await overflowX();
check('mobile', 'Work detail 390 không tràn ngang', ov <= 0, `overflow=${ov}`);
await shot('16-mobile-work.png');
check('mobile', 'mở Create New mobile', await clickButton('Create New'));
await wait(2500);
ov = await overflowX();
check('mobile', 'Create New modal 390 không tràn ngang', ov <= 0,
  `overflow=${ov}`);
await shot('17-mobile-create-new.png');
await page.keyboard.press('Escape');
await wait(800);
check('mobile', 'về Design', await clickButton('Design'));
await wait(2000);
ov = await overflowX();
check('mobile', 'editor header 390 không tràn ngang', ov <= 0,
  `overflow=${ov}`);
await shot('18-mobile-editor.png');
// SLA mobile: mở tab SLA nếu còn tab, else qua breadcrumb + list.
await clickEval(() => {
  const tab = [...document.querySelectorAll('.design-model-tab button')]
    .find((e) => e.textContent.includes('Loan Application SLA'));
  tab?.click();
  return Boolean(tab);
});
await wait(2000);
ov = await overflowX();
check('mobile', 'SLA 390 không tràn ngang', ov <= 0, `overflow=${ov}`);
await shot('19-mobile-sla.png');

console.log('pageerrors', pageerrors);
check('pageerror', 'pageerror = 0', pageerrors === 0, `pageerrors=${pageerrors}`);
await browser.close();

// ---------- Dọn seed ----------
const delHol = await api(`/api/sla/holiday-calendars/${holKey}`,
  { method: 'DELETE' });
console.log('cleanup holiday', delHol.status);
if (delHol.status !== 204 && delHol.status !== 200) {
  residue.push(`holiday calendar ${holKey} (DELETE ${delHol.status})`);
}
for (const [kind, key] of [['document-models', `${P}Document`],
  ['template-models', `${P}Template`]]) {
  const del = await api(`/api/platform-api/${kind}/${key}`,
    { method: 'DELETE' });
  console.log('cleanup', kind, key, del.status);
  if (del.status !== 204 && del.status !== 200) {
    residue.push(`${kind}/${key} (DELETE ${del.status})`);
  }
  // Design registry model: thử DELETE nếu API có.
  const delModel = await api(
    `/api/design/models/${key}?type=${kind === 'document-models' ? 'document' : 'template'}`,
    { method: 'DELETE' });
  console.log('cleanup design model', key, delModel.status);
  if (delModel.status !== 204 && delModel.status !== 200) {
    residue.push(`design model ${key} (DELETE ${delModel.status})`);
  }
}
if (seedProcessId) {
  const term = await api(`/api/hub/instances/process/${seedProcessId}/actions`, {
    method: 'POST',
    body: JSON.stringify({ action: 'terminate', reason: 'ui-p0 cleanup' }),
  });
  console.log('cleanup seed process', term.status);
  if (term.status !== 200) residue.push(`seed process ${seedProcessId}`);
}
residue.push('case/process tạo qua UI Create New + task đã complete (instance thật, không xoá qua API trong script)');
console.log('RESIDUE', JSON.stringify(residue));
console.log('GROUPS', JSON.stringify(groups));
console.log(failures === 0 ? 'ALL PASS' : `${failures} FAIL`);
process.exit(failures || pageerrors ? 1 : 0);
