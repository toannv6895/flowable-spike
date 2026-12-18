// Evidence: SLA bề mặt (2026-12-18). Seed qua API thật (sample process
// mang sla:reference loanApplicationSLA + sample case), Chromium thật:
// Design SLA editor 6 tab -> sửa key/completion due/calendar preset ->
// preview due-date -> validate + deploy -> Work Tasks chip indicator
// list + detail, filter/sort SLA -> Work items filter -> BPMN SLA
// picker -> mobile 390. pageerror phải 0, seed dọn qua API (Hub
// terminate + DELETE definition evidence).
// Provenance: 5 tab Definition/Initialization/Assignment/Escalation/
// Completion khớp observed demo bundle/docs; tab Suspension là
// PRD/own-decision (demo chỉ render 5 tab, Suspension là i18n tồn dư).
const puppeteer = (await import(
  process.env.PUPPETEER_CORE
  ?? '/home/hatch/workspace/flowable-editor-spike/node_modules/puppeteer-core/lib/esm/puppeteer/puppeteer-core.js'
)).default;
const BASE = process.env.BASE ?? 'http://localhost:5173';
const API = process.env.API ?? 'http://localhost:8080';
const OUT = new URL('.', import.meta.url).pathname;
const wait = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (name, ok, detail = '') => {
  console.log(ok ? 'PASS' : 'FAIL', name, detail);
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
const evidenceKey = `slaSurfaceEvidence${suffix}`;

// ---- Seed qua API thật ----
// Holiday calendar để preview của sample doc (vn-holidays) không báo
// holidayCalendarNotFound.
const holidaySeed = await api('/api/sla/holiday-calendars/vn-holidays/import', {
  method: 'POST',
  body: JSON.stringify({ format: 'csv', content:
    'name,month,day,year,recurring,offStart,offEnd\nTet Nguyen Dan,1,1,,true,,' }),
});
check('seed holiday calendar', holidaySeed.status === 200,
  `status=${holidaySeed.status}`);
await api('/api/work/sample-process/deploy', { method: 'POST' });
const procSeed = await api('/api/forms/start/loanApprovalSample/submit', {
  method: 'POST',
  body: JSON.stringify({ outcome: 'approve', variables: {
    applicant: 'SlaSeed', amount: 5000, loanType: 'personal',
    confirmed: true } }),
});
check('seed sample process', procSeed.status === 200,
  `status=${procSeed.status} ${procSeed.text.slice(0, 120)}`);
const processId = procSeed.body?.processInstanceId;
const caseSeed = await api('/api/work/sample-case/start', { method: 'POST' });
check('seed sample case', caseSeed.status === 200,
  `status=${caseSeed.status}`);
const caseId = caseSeed.body?.caseInstanceId;

// Indicator API: task của sample process mang SLA atRisk (due 4h).
const tasks = await api('/api/work/tasks?filter=open');
const slaTask = (tasks.body?.items ?? [])
  .find((t) => t.processInstanceId === processId);
check('task indicator API atRisk', slaTask?.sla?.status === 'atRisk'
  && slaTask.sla.definitionKey === 'loanApplicationSLA'
  && typeof slaTask.sla.minutesRemaining === 'number',
  JSON.stringify(slaTask?.sla ?? null));

// Preview API xác định: Mon 2026-12-21 08:00 ICT, standard, 8h -> 16:00 ICT.
const previewApi = await api('/api/sla/definitions/loanApplicationSLA/preview', {
  method: 'POST',
  body: JSON.stringify({
    definition: {
      key: 'loanApplicationSLA', name: 'Loan Application SLA',
      slaType: 'all', businessCalendarType: 'working_week',
      businessCalendarValue: 'standard',
      completionDueDateValue: '8', completionDueDateTimeUnit: 'hour',
      inProgressStartDueDateValue: '1',
      inProgressStartDueDateTimeUnit: 'hour',
    },
    startAt: '2026-12-21T01:00:00Z',
  }),
});
check('preview API due dates', previewApi.status === 200
  && previewApi.body?.reactionDue === '2026-12-21T02:00:00Z'
  && previewApi.body?.completionDue === '2026-12-21T09:00:00Z'
  && (previewApi.body?.problems ?? []).length === 0,
  JSON.stringify(previewApi.body));

// ---- Browser ----
const exe = process.env.CHROME_PATH
  ?? `${process.env.HOME}/.cache/puppeteer/chrome/linux-159.0.8154.59/chrome-linux64/chrome`;
const browser = await puppeteer.launch({ executablePath: exe, headless: true,
  args: ['--no-sandbox', '--disable-dev-shm-usage'] });
const page = await browser.newPage();
let pageerrors = 0;
page.on('pageerror', (e) => { pageerrors++; console.log('PAGEERROR', e.message); });
await page.setViewport({ width: 1440, height: 1100 });
await page.goto(BASE, { waitUntil: 'networkidle2', timeout: 60000 });
await wait(2500);
const bodyText = () => page.evaluate(() => document.body.innerText);
const clickText = async (text, selector = 'button') => {
  const ok = await page.evaluate((t, sel) => {
    const els = [...document.querySelectorAll(sel)];
    const el = els.find((e) => e.textContent.trim() === t)
      ?? els.find((e) => e.textContent.trim().startsWith(t)
        && e.children.length <= 3);
    el?.click();
    return Boolean(el);
  }, text, selector);
  await wait(1500);
  return ok;
};
const setInput = async (aria, value) => {
  const ok = await page.evaluate((aria, value) => {
    const el = document.querySelector(
      `.sla-editor-tabs [aria-label="${aria}"]`);
    if (!el) return false;
    el.focus();
    document.execCommand('selectAll', false, null);
    document.execCommand('insertText', false, value);
    el.dispatchEvent(new Event('input', { bubbles: true }));
    el.dispatchEvent(new Event('change', { bubbles: true }));
    return true;
  }, aria, value);
  await wait(400);
  return ok;
};
const setNativeSelect = async (aria, value) => {
  const ok = await page.evaluate((aria, value) => {
    const el = document.querySelector(`select[aria-label="${aria}"]`);
    if (!el) return false;
    const setter = Object.getOwnPropertyDescriptor(
      window.HTMLSelectElement.prototype, 'value').set;
    setter.call(el, value);
    el.dispatchEvent(new Event('change', { bubbles: true }));
    return el.value === value;
  }, aria, value);
  await wait(1200);
  return ok;
};

// Design -> Workspace -> Loan Application -> SLA model.
check('open workspace', await clickText('Workspace',
  'button, [role=button], div, span'));
check('open loan app', await clickText('Loan Application',
  'button, [role=button], div, span, a'));
await wait(1500);
check('open SLA editor', await clickText('Loan Application SLA',
  'button, [role=button], div, span, a'));
await wait(2500);

const tabLabels = await page.evaluate(() =>
  [...document.querySelectorAll('.sla-editor-tabs .ant-tabs-tab')]
    .map((e) => e.textContent.trim()));
check('editor 6 tab + JSON', ['Definition', 'Initialization', 'Assignment',
  'Escalation', 'Completion', 'Suspension']
  .every((t) => tabLabels.includes(t))
  && tabLabels.some((t) => t.includes('JSON')),
  tabLabels.join('|'));

// Sửa definition: key riêng cho evidence, completion 4h -> 8h,
// calendar preset standard -> extended.
check('edit key', await setInput('Key', evidenceKey));
check('edit name', await setInput('Name', 'SLA Surface Evidence'));
check('edit completion due 8', await setInput('Completion due', '8'));
const presetBox = await page.evaluate(() => {
  const el = document.querySelector('[aria-label="Working week preset"]');
  const rect = el?.getBoundingClientRect();
  return rect ? { x: rect.x + rect.width / 2, y: rect.y + rect.height / 2 }
    : null;
});
if (presetBox) await page.mouse.click(presetBox.x, presetBox.y);
await wait(800);
const optionBox = await page.evaluate(() => {
  const opt = [...document.querySelectorAll('.ant-select-item-option')]
    .find((e) => e.textContent.includes('extended ·'));
  const rect = opt?.getBoundingClientRect();
  return rect ? { x: rect.x + rect.width / 2, y: rect.y + rect.height / 2 }
    : null;
});
const presetPicked = Boolean(optionBox);
if (optionBox) await page.mouse.click(optionBox.x, optionBox.y);
await wait(600);
check('calendar preset extended', presetPicked);

// Preview due-date trong editor (start = now).
check('click preview', await clickText('Preview'));
await wait(1500);
const previewText = await page.evaluate(() =>
  document.querySelector('.sla-preview-result')?.textContent ?? '');
check('preview result visible', previewText.includes('Reaction:')
  && previewText.includes('Completion:')
  && previewText.includes('working_week/extended'),
  previewText.slice(0, 160));
await page.screenshot({ path: `${OUT}01-sla-editor-definition-preview.png`,
  fullPage: true });

// Đi qua từng tab còn lại.
for (const tab of ['Initialization', 'Assignment', 'Escalation',
  'Completion', 'Suspension']) {
  check(`tab ${tab}`, await clickText(tab, '.sla-editor-tabs .ant-tabs-tab'));
  await wait(700);
  const active = await page.evaluate(() =>
    document.querySelector(
      '.sla-editor-tabs .ant-tabs-tab-active')?.textContent.trim());
  check(`tab ${tab} active`, active === tab, `active=${active}`);
  if (tab === 'Escalation') {
    check('escalation step visible',
      (await bodyText()).includes('Priority'));
    await page.screenshot({ path: `${OUT}02-sla-editor-escalation.png`,
      fullPage: true });
  }
  if (tab === 'Suspension') {
    check('suspension fields visible',
      (await bodyText()).includes('Allow suspension'));
    await page.screenshot({ path: `${OUT}03-sla-editor-suspension.png`,
      fullPage: true });
  }
}
check('tab JSON', await clickText('JSON', '.sla-editor-tabs .ant-tabs-tab'));
await wait(700);
const jsonValue = await page.evaluate(() =>
  document.querySelector('[aria-label="SLA JSON"]')?.value ?? '');
check('json tab reflects edits', jsonValue.includes(evidenceKey)
  && jsonValue.includes('"completionDueDateValue": "8"')
  && jsonValue.includes('"businessCalendarValue": "extended"'),
  jsonValue.slice(0, 160));
await page.screenshot({ path: `${OUT}04-sla-editor-json.png`, fullPage: true });
await clickText('Definition', '.sla-editor-tabs .ant-tabs-tab');
await wait(700);

// Validate + Deploy qua UI, đối chiếu API.
check('click validate', await clickText('Validate'));
await wait(1500);
check('validate valid notice', (await bodyText()).includes('Hợp lệ.'));
check('click deploy', await clickText('Deploy'));
await wait(2500);
check('deploy notice', (await bodyText())
  .includes(`Đã deploy ${evidenceKey} v1.`));
const deployed = await api(`/api/sla/definitions/${evidenceKey}`);
check('deployed definition via API', deployed.status === 200
  && deployed.body?.completionDueDateValue === '8'
  && deployed.body?.businessCalendarValue === 'extended',
  `status=${deployed.status} completion=${deployed.body?.completionDueDateValue} calendar=${deployed.body?.businessCalendarValue}`);

// ---- Work: chip indicator list + detail, filter/sort ----
check('enter Work', await clickText('Work'));
await wait(2500);
check('enter Tasks', await clickText('Tasks', '.work-nav'));
await wait(2500);
const chipCount = await page.evaluate(() =>
  document.querySelectorAll('.work-listcards .sla-chip.atRisk').length);
check('task list SLA chip atRisk', chipCount >= 1, `chips=${chipCount}`);
await page.evaluate(() => {
  [...document.querySelectorAll('.work-listcard')]
    .find((e) => e.textContent.includes('Review loan application'))
    ?.click();
});
await wait(2500);
const detailText = await page.evaluate(() =>
  document.querySelector('.sla-detail')?.textContent ?? '');
check('task detail SLA block', detailText.includes('loanApplicationSLA')
  && detailText.includes('Completion:'),
  detailText.slice(0, 160));
await page.screenshot({ path: `${OUT}05-work-task-sla-chip-detail.png`,
  fullPage: true });

// Filter atRisk giữ task, breached loại hết, sort SLA due.
check('filter atRisk', await setNativeSelect('Lọc SLA', 'atRisk'));
check('filter atRisk keeps chip', await page.evaluate(() =>
  document.querySelectorAll('.work-listcards .sla-chip.atRisk').length >= 1));
check('filter breached', await setNativeSelect('Lọc SLA', 'breached'));
check('filter breached empties list', await page.evaluate(() =>
  document.querySelectorAll('.work-listcards .work-listcard').length === 0));
check('filter all', await setNativeSelect('Lọc SLA', 'all'));
check('sort slaDue', await setNativeSelect('Sắp xếp', 'slaDue'));
check('sort slaDue keeps chip first', await page.evaluate(() =>
  Boolean(document.querySelector(
    '.work-listcards .work-listcard .sla-chip'))));
await page.screenshot({ path: `${OUT}06-work-sla-filter-sort.png`,
  fullPage: true });

// Work items (case/process): filter SLA áp cả list này (seed không có
// SLA scope-level nên atRisk rỗng, none có item).
check('enter Work items', await clickText('Work', '.work-nav'));
await wait(2500);
check('work items filter atRisk', await setNativeSelect('Lọc SLA', 'atRisk'));
const workAtRisk = await page.evaluate(() =>
  document.querySelectorAll('.work-listcards .work-listcard').length);
check('work items filter none', await setNativeSelect('Lọc SLA', 'none'));
const workNone = await page.evaluate(() =>
  document.querySelectorAll('.work-listcards .work-listcard').length);
check('work items SLA filter applies', workNone >= 1 && workAtRisk === 0,
  `atRisk=${workAtRisk} none=${workNone}`);
await setNativeSelect('Lọc SLA', 'all');

// ---- BPMN SLA picker ----
check('back Design', await clickText('Design'));
await wait(1500);
await page.keyboard.press('Escape');
await wait(800);
await clickText('Workspace', 'button, [role=button], div, span');
await clickText('Loan Application', 'button, [role=button], div, span, a');
await wait(1500);
check('open BPMN editor', await clickText('Loan Approval Process',
  'button, [role=button], div, span, a'));
await wait(3500);
const nodeClicked = await page.evaluate(() => {
  const label = [...document.querySelectorAll('svg text, .djs-label')]
    .find((e) => e.textContent.trim() === 'Review application');
  const target = label?.closest('.djs-element') ?? label;
  if (!target) return false;
  const rect = target.getBoundingClientRect();
  const opts = { bubbles: true, clientX: rect.x + rect.width / 2,
    clientY: rect.y + rect.height / 2 };
  target.dispatchEvent(new MouseEvent('mousedown', opts));
  target.dispatchEvent(new MouseEvent('mouseup', opts));
  target.dispatchEvent(new MouseEvent('click', opts));
  return true;
});
await wait(1500);
const pickerText = await page.evaluate(() => {
  const el = document.querySelector('[aria-label="SLA"]');
  if (!el) return null;
  const select = el.closest('.ant-select');
  return select?.querySelector(
    '.ant-select-content, .ant-select-selection-item')?.textContent
    ?? el.value ?? el.textContent ?? '';
});
check('bpmn SLA picker shows loanApplicationSLA', nodeClicked
  && pickerText !== null && pickerText.includes('loanApplicationSLA'),
  `node=${nodeClicked} picker=${pickerText}`);
await page.screenshot({ path: `${OUT}07-bpmn-sla-picker.png`,
  fullPage: true });

// Mobile 390: Work Tasks không tràn ngang.
await clickText('Work');
await wait(2000);
await clickText('Tasks', '.work-nav');
await wait(2000);
await page.setViewport({ width: 390, height: 900 });
await wait(1200);
const overflow = await page.evaluate(() =>
  document.documentElement.scrollWidth
  - document.documentElement.clientWidth);
check('mobile 390 no page overflow', overflow <= 0, `overflow=${overflow}`);
await page.screenshot({ path: `${OUT}08-mobile-390.png`, fullPage: true });

console.log('pageerrors', pageerrors);
check('pageerror 0', pageerrors === 0, `pageerrors=${pageerrors}`);
await browser.close();

// ---- Dọn seed qua API ----
const delDef = await api(`/api/sla/definitions/${evidenceKey}`,
  { method: 'DELETE' });
check('cleanup evidence definition', delDef.status === 204,
  `status=${delDef.status}`);
const delHoliday = await api('/api/sla/holiday-calendars/vn-holidays',
  { method: 'DELETE' });
check('cleanup holiday calendar', delHoliday.status === 204,
  `status=${delHoliday.status}`);
if (processId) {
  const term = await api(`/api/hub/instances/process/${processId}/actions`, {
    method: 'POST',
    body: JSON.stringify({ action: 'terminate', reason: 'evidence cleanup' }),
  });
  check('cleanup process', term.status === 200, `status=${term.status}`);
}
if (caseId) {
  const term = await api(`/api/hub/instances/case/${caseId}/actions`, {
    method: 'POST',
    body: JSON.stringify({ action: 'terminate', reason: 'evidence cleanup' }),
  });
  check('cleanup case', term.status === 200, `status=${term.status}`);
}
console.log(failures === 0 ? 'ALL PASS' : `${failures} FAIL`);
process.exit(failures || pageerrors ? 1 : 0);
