// Evidence chart instance-report + click dòng mở detail.
// Backend 8080 (đã tạo 2 case mẫu) + frontend preview 5173.
const puppeteer = (await import(process.env.PUPPETEER_CORE ?? 'puppeteer-core')).default;
const BASE = process.env.BASE_URL ?? 'http://localhost:5173';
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
await page.setViewport({ width: 1440, height: 1000 });
const bodyText = () => page.evaluate(() => document.body.innerText);

await page.goto(`${BASE}/#/loan/dashboard`, { waitUntil: 'networkidle2', timeout: 60000 });
await wait(3500);
let text = await bodyText();
check('dashboard renders', text.includes('Vận hành khoản vay'));
check('chart cases by definition', text.includes('Case theo định nghĩa')
  && text.includes('loanCaseSample'));
check('chart tasks by day', text.includes('Task theo ngày tạo'));
await page.screenshot({ path: `${OUT}01-dashboard-chart.png`, fullPage: true });

// Tab Task -> click dòng -> drawer detail task thật.
await page.evaluate(() => {
  const tab = [...document.querySelectorAll('.ant-tabs-tab')]
    .find((e) => e.textContent.trim() === 'Task');
  tab?.click();
});
await wait(2500);
text = await bodyText();
check('task table rows', text.includes('Review loan case'));
const clicked = await page.evaluate(() => {
  const row = [...document.querySelectorAll('.ant-table-tbody tr')]
    .find((e) => e.textContent.includes('Review loan case'));
  if (!row) return false;
  row.scrollIntoView(); row.click(); return true;
});
check('click task row', clicked);
await wait(2000);
text = await bodyText();
check('drawer opens with task detail', text.includes('ASSIGNEE')
  && text.includes('olivia'));
await page.screenshot({ path: `${OUT}02-row-click-detail.png`, fullPage: true });
await page.keyboard.press('Escape');
await wait(800);

// Page validation demo: bảng case click dòng mở detail case.
await page.goto(`${BASE}/#/loan/validation-event`, { waitUntil: 'networkidle2', timeout: 60000 });
await wait(3000);
const clickedCase = await page.evaluate(() => {
  const rows = [...document.querySelectorAll('.ant-table-tbody tr')]
    .filter((e) => e.textContent.trim().length > 10);
  const row = rows[rows.length - 1];
  if (!row) return false;
  row.scrollIntoView(); row.click(); return true;
});
check('click case row', clickedCase);
await wait(2000);
text = await bodyText();
check('case drawer opens', await page.evaluate(
  () => Boolean(document.querySelector('.ant-drawer-open, .ant-drawer'))));
await page.screenshot({ path: `${OUT}03-case-row-detail.png`, fullPage: true });

check('pageerror 0', pageerrors === 0, String(pageerrors));
await browser.close();
console.log(failures === 0 ? 'ALL PASS' : `${failures} FAIL`);
process.exit(failures === 0 ? 0 : 1);
