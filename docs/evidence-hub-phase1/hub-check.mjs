// Evidence: Hub phase 1 (2026-12-18). Seed qua API thật (sample
// case/process + content upload), Chromium thật: Hub Instances ->
// detail -> suspend/activate thật -> Jobs -> Deployments + XML ->
// Content detail -> Indexes rebuild thật -> Identity -> Audit ->
// mobile 390. pageerror phải 0, seed được dọn qua Hub API.
const puppeteer = (await import(process.env.PUPPETEER_CORE ?? 'puppeteer-core')).default;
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

// ---- Seed ----
const caseSeed = await api('/api/work/sample-case/start', { method: 'POST' });
check('seed sample case', caseSeed.status === 200, `status=${caseSeed.status}`);
const caseId = caseSeed.body?.caseInstanceId;
await api('/api/work/sample-process/deploy', { method: 'POST' });
const procSeed = await api('/api/forms/start/loanApprovalSample/submit', {
  method: 'POST',
  body: JSON.stringify({ outcome: 'approve', variables: {
    applicant: 'HubSeed', amount: 5000, loanType: 'personal',
    confirmed: true } }),
});
check('seed sample process', procSeed.status === 200,
  `status=${procSeed.status} ${procSeed.text.slice(0, 120)}`);
const procList = await api(
  '/api/hub/instances?type=process&definitionKey=loanApprovalSample&perPage=5');
const processId = procList.body?.items?.[0]?.id
  ?? procSeed.body?.processInstanceId;
check('hub API finds seeded process', Boolean(processId),
  `total=${procList.body?.total}`);

// Content seed: upload txt vào Personal qua Documents API thật.
const top = await api('/api/platform-api/folder-items');
const personal = (top.body?.content ?? top.body?.items ?? [])
  .find((item) => /personal/i.test(item.name ?? ''));
let contentId = null;
if (personal?.id) {
  const form = new FormData();
  const png = Buffer.from(
    'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8Xw8AAwMCAO+ip1sAAAAASUVORK5CYII=',
    'base64');
  form.append('file', new Blob([png], { type: 'image/png' }),
    'hub-evidence.png');
  form.append('name', 'hub-evidence.png');
  form.append('parentFolderId', personal.id);
  const upload = await fetch(`${API}/api/platform-api/folder-items`, {
    method: 'POST',
    headers: { 'X-Tenant': 'default', 'X-User': 'olivia',
      'X-Groups': headers['X-Groups'] },
    body: form,
  });
  const uploaded = await upload.json().catch(() => null);
  contentId = uploaded?.id ?? null;
  check('seed content upload', upload.status === 201 && Boolean(contentId),
    `status=${upload.status}`);
} else {
  check('seed content upload', false, 'personal folder not found');
}

// Hub API đối chiếu + 403
const overview = await api('/api/hub/overview');
check('hub overview', overview.status === 200
  && overview.body.instances.cases >= 1
  && overview.body.instances.processes >= 1,
  JSON.stringify(overview.body?.instances));
const forbidden = await fetch(`${API}/api/hub/overview`, {
  headers: { 'X-Tenant': 'default', 'X-User': 'reviewer',
    'X-Groups': 'access-forms,approvers' },
});
check('hub 403 without access-hub', forbidden.status === 403,
  `status=${forbidden.status}`);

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
const clickText = async (text, selector = 'button') => page.evaluate((t, sel) => {
  const el = [...document.querySelectorAll(sel)]
    .find((e) => e.textContent.trim() === t
      || e.textContent.trim().startsWith(t));
  el?.click();
  return Boolean(el);
}, text, selector);
const clickAria = async (label) => page.evaluate((t) => {
  const el = document.querySelector(`[aria-label="${t}"]`);
  el?.click();
  return Boolean(el);
}, label);

check('enter Hub', await clickText('Hub'));
await wait(3000);
let text = await page.evaluate(() => document.body.innerText);
for (const label of ['Instances', 'Jobs', 'Deployments', 'Content',
  'Indexes', 'Identity', 'Audit']) {
  check(`hub nav ${label}`, text.includes(label));
}
check('instances rows', await page.evaluate(() =>
  document.querySelectorAll('.hub-row').length > 0));
await page.screenshot({ path: `${OUT}01-hub-instances.png`, fullPage: true });

// Process tab + detail drawer
await clickText('Process', '.ant-segmented-item');
await wait(2500);
await page.evaluate(() => {
  document.querySelector('.hub-row .hub-row-main')?.click();
});
await wait(2500);
text = await page.evaluate(() => document.body.innerText);
check('process detail variables/history',
  text.includes('Variables') && text.includes('History'));
await page.screenshot({ path: `${OUT}02-process-detail.png`, fullPage: true });
await page.evaluate(() => {
  document.querySelector('.ant-drawer-close')?.click();
});
await wait(800);

// Suspend -> Activate thật qua UI (confirm modal)
check('suspend button', await clickAria('Suspend'));
await wait(1000);
await page.evaluate(() => {
  [...document.querySelectorAll('.ant-modal button')]
    .find((e) => e.textContent.trim() === 'Suspend')?.click();
});
await wait(3000);
text = await page.evaluate(() => document.body.innerText);
check('process suspended in UI', text.includes('Suspended'));
const afterSuspend = await api(`/api/hub/instances/process/${processId}`);
check('process suspended via API',
  afterSuspend.body?.status === 'suspended',
  `status=${afterSuspend.body?.status}`);
check('activate button', await clickAria('Activate'));
await wait(1000);
await page.evaluate(() => {
  [...document.querySelectorAll('.ant-modal button')]
    .find((e) => e.textContent.trim() === 'Activate')?.click();
});
await wait(3000);
const afterActivate = await api(`/api/hub/instances/process/${processId}`);
check('process activated via API',
  afterActivate.body?.status === 'running',
  `status=${afterActivate.body?.status}`);

// Jobs
await clickText('Jobs', '.hub-nav');
await wait(2500);
await clickText('Timer', '.ant-segmented-item');
await wait(2500);
text = await page.evaluate(() => document.body.innerText);
check('jobs panel', text.includes('Dead letter') && text.includes('Timer'));
await page.screenshot({ path: `${OUT}03-hub-jobs.png`, fullPage: true });

// Deployments + XML
await clickText('Deployments', '.hub-nav');
await wait(3000);
check('deployment rows', await page.evaluate(() =>
  document.querySelectorAll('.hub-row').length > 0));
await page.evaluate(() => {
  document.querySelector('.hub-row .hub-row-main')?.click();
});
await wait(2000);
await page.evaluate(() => {
  [...document.querySelectorAll('.ant-drawer button')]
    .find((e) => e.textContent.trim() === 'XML')?.click();
});
await wait(2000);
text = await page.evaluate(() => document.body.innerText);
check('deployment XML visible', text.includes('<?xml')
  || text.includes('<definitions') || text.includes('<cmmn:definitions'));
await page.screenshot({ path: `${OUT}04-deployment-xml.png`, fullPage: true });
await page.evaluate(() => {
  document.querySelector('.ant-drawer-close')?.click();
});
await wait(800);

// Content
await clickText('Content', '.hub-nav');
await wait(3000);
await page.type('.hub-search input', 'hub-evidence');
await wait(2500);
check('content row', await page.evaluate(() =>
  document.body.innerText.includes('hub-evidence.png')));
await page.evaluate(() => {
  document.querySelector('.hub-row .hub-row-main')?.click();
});
await wait(3000);
text = await page.evaluate(() => document.body.innerText);
check('content detail versions', text.includes('Versions'));
await page.screenshot({ path: `${OUT}05-content-detail.png`, fullPage: true });
await page.evaluate(() => {
  document.querySelector('.ant-drawer-close')?.click();
});
await wait(800);

// Indexes rebuild thật
await clickText('Indexes', '.hub-nav');
await wait(2500);
await page.evaluate(() => {
  [...document.querySelectorAll('button')]
    .find((e) => e.textContent.trim() === 'Rebuild')?.click();
});
await wait(1000);
await page.evaluate(() => {
  [...document.querySelectorAll('.ant-modal button')]
    .find((e) => e.textContent.trim() === 'Rebuild')?.click();
});
await wait(5000);
text = await page.evaluate(() => document.body.innerText);
check('index rebuild completed in UI', /completed/i.test(text));
await page.screenshot({ path: `${OUT}06-indexes-rebuild.png`, fullPage: true });

// Identity + Audit
await clickText('Identity', '.hub-nav');
await wait(3000);
text = await page.evaluate(() => document.body.innerText);
check('identity users/groups', text.includes('Users') && text.includes('Groups')
  && text.toLowerCase().includes('olivia'));
await page.screenshot({ path: `${OUT}07-identity.png`, fullPage: true });
await clickText('Audit', '.hub-nav');
await wait(3000);
text = await page.evaluate(() => document.body.innerText);
check('audit hub rows', text.includes('instance.suspend')
  || text.includes('index.rebuild'));
await page.screenshot({ path: `${OUT}08-audit.png`, fullPage: true });

// Mobile 390
await clickText('Instances', '.hub-nav');
await wait(2000);
await page.setViewport({ width: 390, height: 900 });
await wait(1200);
const overflow = await page.evaluate(() =>
  document.documentElement.scrollWidth - document.documentElement.clientWidth);
check('mobile 390 no page overflow', overflow <= 0, `overflow=${overflow}`);
await page.screenshot({ path: `${OUT}09-mobile-390.png`, fullPage: true });

console.log('pageerrors', pageerrors);
await browser.close();

// ---- Dọn seed qua Hub API ----
if (contentId) {
  const del = await api(`/api/hub/content-items/${contentId}/delete`, {
    method: 'POST', body: JSON.stringify({ reason: 'evidence cleanup' }),
  });
  check('cleanup content', del.status === 200, `status=${del.status}`);
}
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
process.exit(failures || pageerrors ? 1 : 0);
