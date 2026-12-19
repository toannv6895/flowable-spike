// Browser verify model types đợt 3 (user/businessApi/test).
// Chromium thật, backend 8080 + frontend preview 5173.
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

await page.goto(BASE, { waitUntil: 'networkidle2', timeout: 60000 });
await wait(2500);
const seedModels = await api('/api/design/models');
const seedTypes = new Set((seedModels.json ?? []).map((m) => m.type));
check('design seed 3 type', ['user', 'businessApi', 'test']
  .every((t) => seedTypes.has(t)), [...seedTypes].join(','));
await clickExact('Workspace', 'button, [role=button], div, span');
await clickContains('Loan Application');
await page.screenshot({ path: `${OUT}00-home.png`, fullPage: true });
check('app list shows seeds', (await text()).includes('Default User')
  || (await text()).includes('Loan Business API'));

async function openSeed(name) {
  await clickExact('Loan Application');
  await wait(800);
  const ok = await page.evaluate((name) => {
    const el = [...document.querySelectorAll('button, a, div, span, td')]
      .find((e) => e.textContent.trim() === name);
    if (el) { el.click(); return true; }
    return false;
  }, name);
  await wait(2200);
  return ok;
}

// User editor + resolve thật.
check('open defaultUser', await openSeed('Default User'));
check('user editor fields', await page.evaluate(() =>
  [...document.querySelectorAll('input')].some((i) =>
    i.value.includes('flowableUser'))));
await clickExact('Resolve');
await wait(1500);
check('user resolve result', (await text()).includes('active'));
await page.screenshot({ path: `${OUT}01-user-editor.png`, fullPage: true });

// BusinessApi editor + invoke thật (start loanCase).
check('open loanBusinessApi', await openSeed('Loan Business API'));
check('businessApi endpoints', (await text()).includes('/loans'));
await clickExact('Gọi thử');
await wait(2500);
const apiText = await text();
check('businessApi invoke result', apiText.includes('startInstance'));
await page.screenshot({ path: `${OUT}02-business-api-editor.png`, fullPage: true });

// Test editor + run thật (DMN loanDecision).
check('open loanDecisionTest', await openSeed('Loan Decision Test'));
check('test editor assertions', await page.evaluate(() =>
  [...document.querySelectorAll('input')].some((i) =>
    i.value.includes('APPROVE'))));
await clickExact('Chạy test');
await wait(2500);
const testText = await text();
check('test run passed', testText.includes('Đạt 2')
  || testText.includes('passed'));
await page.screenshot({ path: `${OUT}03-test-editor.png`, fullPage: true });

// Ctrl+K tìm model đợt 3.
await page.keyboard.down('Control');
await page.keyboard.press('k');
await page.keyboard.up('Control');
await wait(800);
await page.keyboard.type('loanBusinessApi');
await wait(1000);
check('ctrl+k finds businessApi', (await text()).includes('loanBusinessApi'));
await page.keyboard.press('Escape');
await wait(500);

// Mobile 390 overflow.
await page.setViewport({ width: 390, height: 844 });
await wait(1200);
const overflow = await page.evaluate(() =>
  document.documentElement.scrollWidth - document.documentElement.clientWidth);
check('mobile 390 overflow 0', overflow <= 0, `overflow=${overflow}`);
await page.screenshot({ path: `${OUT}04-mobile-390.png`, fullPage: true });

check('pageerror 0', pageerrors === 0, `pageerrors=${pageerrors}`);
await browser.close();
console.log(failures === 0 ? 'ALL PASS' : `${failures} FAILURES`);
process.exit(failures === 0 ? 0 : 1);
