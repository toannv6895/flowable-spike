// Evidence: Search index + Reports heat-map frontend (2026-12-18).
// Seed qua API thật (sample case/process), rồi Chromium thật:
// Reports overview -> heat-map -> đổi date-range/group-by -> human-tasks
// -> Ctrl+K global search -> mở detail -> mobile 390. pageerror phải 0.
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
  'X-Groups': 'access-forms,access-slas,access-events,access-channels,approvers,managers',
};
async function api(path, init = {}) {
  const res = await fetch(`${API}${path}`, { ...init, headers });
  const text = await res.text();
  let body = null;
  try { body = JSON.parse(text); } catch { /* keep null */ }
  return { status: res.status, body, text };
}

// ---- Seed: đủ case/process/task để heat-map nhiều ô màu ----
for (let i = 0; i < 6; i++) {
  const r = await api('/api/work/sample-case/start', { method: 'POST' });
  if (i === 0) check('seed sample case', r.status === 200, `status=${r.status}`);
}
await api('/api/work/sample-process/deploy', { method: 'POST' });
for (let i = 0; i < 5; i++) {
  const r = await api('/api/forms/start/loanApprovalSample/submit', {
    method: 'POST',
    body: JSON.stringify({ outcome: 'approve', variables: {
      applicant: `SearchSeed ${i}`, amount: 1000 * (i + 1),
      loanType: 'personal', confirmed: true } }),
  });
  if (i === 0) check('seed sample process', r.status === 200, `status=${r.status} ${r.text.slice(0, 120)}`);
}
// Claim + complete vài task cho human-tasks open/done; đặt due quá khứ cho overdue.
const taskList = await api('/api/work/tasks?filter=open');
const tasks = taskList.body?.items ?? [];
check('seed tasks present', tasks.length >= 3, `tasks=${tasks.length}`);
for (const task of tasks.slice(0, 2)) {
  await api(`/api/work/tasks/${task.taskId}/claim`, { method: 'POST' }).catch(() => {});
  await api(`/api/work/tasks/${task.taskId}/actions`, {
    method: 'POST', body: JSON.stringify({ action: 'complete' }) });
}
if (tasks[2]) {
  await api(`/api/work/tasks/${tasks[2].taskId}/claim`, { method: 'POST' }).catch(() => {});
  const due = await api(`/api/work/tasks/${tasks[2].taskId}/actions`, {
    method: 'POST',
    body: JSON.stringify({ action: 'dueDate', dueDate: '2026-12-01T00:00:00Z' }) });
  console.log('due action status', due.status);
}

// ---- API đối chiếu ----
const search = await api('/api/search/work?q=loan&perPage=50');
check('search API q=loan', search.status === 200 && search.body.total > 0,
  `total=${search.body?.total}`);
const searchSeed = await api('/api/search/work?q=SearchSeed&perPage=50');
check('search API variable text', searchSeed.body?.total >= 1,
  `total=${searchSeed.body?.total}`);
const heat = await api('/api/reports/heat-map?groupBy=status&bucket=day');
const matrixSum = (heat.body?.matrix ?? []).flat().reduce((a, b) => a + b, 0);
check('heat-map API matrix sum = total',
  heat.status === 200 && matrixSum === heat.body.total && heat.body.max >= 2,
  `total=${heat.body?.total} sum=${matrixSum} max=${heat.body?.max} rows=${heat.body?.rows?.length} cols=${heat.body?.cols?.length}`);
const human = await api('/api/reports/human-tasks');
check('human-tasks API groups open/completed/overdue',
  (human.body?.groups ?? []).some((g) => 'open' in g && 'completed' in g && 'overdue' in g),
  JSON.stringify(human.body?.groups?.slice(0, 3)));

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
    .find((e) => e.textContent.trim() === t || e.textContent.trim().startsWith(t));
  el?.click();
  return Boolean(el);
}, text, selector);
check('enter Work', await clickText('Work'));
await wait(3000);
check('enter Reports', await clickText('Reports'));
await wait(3500);
let text = await page.evaluate(() => document.body.innerText);
for (const label of ['Case count', 'Case instances', 'Process count',
  'Process instances', 'Heat map', 'Human tasks']) {
  check(`report card ${label}`, text.includes(label));
}
const cardTotals = await page.evaluate(() =>
  [...document.querySelectorAll('.reports-cards .work-report-card strong')]
    .map((e) => e.textContent.trim()));
check('report card totals numeric', cardTotals.length === 6
  && cardTotals.every((v) => /^\d+$/.test(v)), cardTotals.join(','));
check('groups table visible', await page.evaluate(() =>
  Boolean(document.querySelector('.reports-table'))));
await page.screenshot({ path: `${OUT}01-reports-overview.png`, fullPage: true });

// Heat map
await page.evaluate(() => {
  [...document.querySelectorAll('.reports-cards .work-report-card')]
    .find((e) => e.textContent.includes('Heat map'))?.click();
});
await wait(3000);
const heatCells = await page.evaluate(() =>
  [...document.querySelectorAll('.reports-heat-cell')].map((e) => ({
    count: e.textContent.trim(), bg: e.style.background })));
const colored = heatCells.filter((c) => c.count !== '');
const distinctBg = new Set(colored.map((c) => c.bg));
check('heat-map cells colored', colored.length >= 3 && distinctBg.size >= 2,
  `cells=${heatCells.length} colored=${colored.length} shades=${distinctBg.size}`);
check('heat-map legend', await page.evaluate(() =>
  document.querySelectorAll('.reports-heat-swatch').length === 5));
await page.screenshot({ path: `${OUT}02-heat-map.png`, fullPage: true });

// Đổi group-by (status -> type) + date-range (30d -> 7d -> All): số/nhãn đổi
const rowsBefore = await page.evaluate(() =>
  [...document.querySelectorAll('.reports-heat-rowlabel')].map((e) => e.textContent.trim()));
await page.evaluate(() => {
  document.querySelector('.reports-filters .ant-select')?.dispatchEvent(
    new MouseEvent('mousedown', { bubbles: true }));
});
await wait(800);
await page.evaluate(() => {
  [...document.querySelectorAll('.ant-select-item-option')]
    .find((e) => e.textContent.trim() === 'Type')?.click();
});
await wait(3000);
const rowsAfter = await page.evaluate(() =>
  [...document.querySelectorAll('.reports-heat-rowlabel')].map((e) => e.textContent.trim()));
check('group-by change re-renders rows',
  JSON.stringify(rowsBefore) !== JSON.stringify(rowsAfter),
  `before=${rowsBefore.join('|')} after=${rowsAfter.join('|')}`);
await clickText('30d', '.ant-segmented-item');
await wait(3000);
const cols30d = await page.evaluate(() =>
  document.querySelectorAll('.reports-heat thead th').length - 1);
check('date-range 30d cols', cols30d === 30, `cols=${cols30d}`);
await clickText('7d', '.ant-segmented-item');
await wait(3000);
const cols7d = await page.evaluate(() =>
  document.querySelectorAll('.reports-heat thead th').length - 1);
await clickText('All', '.ant-segmented-item');
await wait(3000);
const colsAll = await page.evaluate(() =>
  document.querySelectorAll('.reports-heat thead th').length - 1);
check('date-range change re-renders cols', cols7d === 7 && colsAll !== cols7d,
  `7d cols=${cols7d} all cols=${colsAll}`);
await page.screenshot({ path: `${OUT}03-date-range-group-by.png`, fullPage: true });

// Human tasks open/done/overdue
await page.evaluate(() => {
  [...document.querySelectorAll('.reports-cards .work-report-card')]
    .find((e) => e.textContent.includes('Human tasks'))?.click();
});
await wait(3000);
text = await page.evaluate(() => document.body.innerText);
check('human-tasks columns', ['OPEN', 'DONE', 'OVERDUE']
  .every((h) => text.toUpperCase().includes(h)),
  text.slice(0, 200).replace(/\n/g, ' | '));
check('human-tasks items clickable', await page.evaluate(() =>
  document.querySelectorAll('.reports-item').length > 0));

// Global search Ctrl+K
await page.keyboard.down('Control');
await page.keyboard.press('k');
await page.keyboard.up('Control');
await wait(1500);
check('ctrl+k opens search', await page.evaluate(() =>
  Boolean(document.querySelector('.gsearch-controls'))));
await page.type('.gsearch-controls input', 'loan');
await wait(2500);
const results = await page.evaluate(() =>
  [...document.querySelectorAll('.gsearch-results .reports-item')]
    .map((e) => e.textContent.trim().slice(0, 60)));
check('global search results', results.length >= 3, results.slice(0, 3).join(' // '));
await page.screenshot({ path: `${OUT}04-global-search.png`, fullPage: true });
await page.evaluate(() => {
  document.querySelector('.gsearch-results .reports-item')?.click();
});
await wait(3500);
text = await page.evaluate(() => document.body.innerText);
check('search result opens detail',
  !await page.evaluate(() => Boolean(document.querySelector('.gsearch-controls')))
  && (text.includes('Case') || text.includes('Task') || text.includes('Process')));
await page.screenshot({ path: `${OUT}05-search-detail.png`, fullPage: true });

// Mobile 390: Reports heat-map không tràn ngang trang
await clickText('Reports');
await wait(2500);
await page.evaluate(() => {
  [...document.querySelectorAll('.reports-cards .work-report-card')]
    .find((e) => e.textContent.includes('Heat map'))?.click();
});
await wait(2500);
await page.setViewport({ width: 390, height: 900 });
await wait(1200);
const overflow = await page.evaluate(() =>
  document.documentElement.scrollWidth - document.documentElement.clientWidth);
check('mobile 390 no page overflow', overflow <= 0, `overflow=${overflow}`);
await page.screenshot({ path: `${OUT}06-mobile-390.png`, fullPage: true });

console.log('pageerrors', pageerrors);
await browser.close();
process.exit(failures || pageerrors ? 1 : 0);
