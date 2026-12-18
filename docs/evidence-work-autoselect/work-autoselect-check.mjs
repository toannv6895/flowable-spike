const puppeteer = (await import(process.env.PUPPETEER_CORE ?? '/home/hatch/workspace/flowable-editor-spike/node_modules/puppeteer-core/lib/esm/puppeteer/puppeteer-core.js')).default;
const OUT = new URL('.', import.meta.url).pathname;
const wait = ms => new Promise(r => setTimeout(r, ms));
let fail = 0;
const check = (n, ok, d = '') => { console.log(ok ? 'PASS' : 'FAIL', n, d); if (!ok) fail++; };
const browser = await puppeteer.launch({
  executablePath: process.env.CHROME_PATH ?? `${process.env.HOME}/.cache/puppeteer/chrome/linux-159.0.8154.59/chrome-linux64/chrome`,
  headless: true, args: ['--no-sandbox', '--disable-dev-shm-usage'],
});
const page = await browser.newPage();
let pe = 0;
page.on('pageerror', e => { pe++; console.log('PAGEERROR', e.message); });
await page.setViewport({ width: 1440, height: 1000 });
await page.goto('http://127.0.0.1:5173/', { waitUntil: 'networkidle2', timeout: 60000 });
await wait(1500);
// Seed 2 case mẫu để có danh sách + task thật.
await page.evaluate(async () => {
  for (let i = 0; i < 2; i++) {
    await fetch('/api/work/sample-case/start', {
      method: 'POST', headers: { 'Content-Type': 'application/json' }, body: '{}',
    });
  }
});
await page.evaluate(() => {
  [...document.querySelectorAll('button')].find(e => e.textContent.trim() === 'Work')?.click();
});
await wait(4000);
check('auto-select first + detail header', await page.evaluate(() =>
  document.querySelector('.work-listcard.active') !== null
  && document.body.textContent.includes('Assignee:')
  && document.body.textContent.includes('Started By:')
  && document.body.textContent.includes('Abandon')
  && document.body.textContent.includes('More Actions')));
check('detail tabs', await page.evaluate(() =>
  ['Open tasks', 'Work form', 'Comments', 'People', 'Sub-items',
   'Documents', 'Audit trail', 'History']
    .every(t => document.body.textContent.includes(t))));
check('one locale select in topbar', await page.evaluate(() => {
  const locale = [...document.querySelectorAll('select.locale-select')];
  return locale.length === 1
    && locale[0].closest('.topbar') !== null
    && document.querySelector('.work-sidebar select.locale-select') === null;
}));
await page.screenshot({ path: `${OUT}01-work-autoselect-detail.png` });

// Tab People/Documents/History có nội dung thật.
for (const tab of ['People', 'Documents', 'History']) {
  await page.evaluate((t) => {
    [...document.querySelectorAll('.ant-tabs-tab')]
      .find(e => e.textContent.includes(t))?.click();
  }, tab);
  await wait(700);
  check('tab ' + tab, await page.evaluate((t) =>
    document.querySelector('.ant-tabs-tab-active')?.textContent.includes(t), tab));
}
await page.screenshot({ path: `${OUT}02-case-detail-history.png` });

// Search không khớp -> empty state; xoá search -> tự chọn lại mục đầu.
await page.evaluate(() => {
  const input = document.querySelector('.work-listcol input');
  const setter = Object.getOwnPropertyDescriptor(
    window.HTMLInputElement.prototype, 'value').set;
  setter.call(input, 'zzz-khong-khop-zzz');
  input.dispatchEvent(new Event('input', { bubbles: true }));
});
await wait(1200);
check('empty state', await page.evaluate(() =>
  document.body.textContent.includes('Chưa có mục nào.')
  && document.querySelector('.work-listcard.active') === null));
await page.evaluate(() => {
  const input = document.querySelector('.work-listcol input');
  const setter = Object.getOwnPropertyDescriptor(
    window.HTMLInputElement.prototype, 'value').set;
  setter.call(input, '');
  input.dispatchEvent(new Event('input', { bubbles: true }));
});
await wait(2500);
check('reselect after clear search', await page.evaluate(() =>
  document.querySelector('.work-listcard.active') !== null
  && document.body.textContent.includes('Assignee:')));

// Đóng detail chủ động -> không tự chọn lại; đổi sort -> chọn lại.
await page.evaluate(() => {
  document.querySelector('.work-detail-card [aria-label="Đóng"]')?.click();
});
await wait(1500);
check('manual close stays closed', await page.evaluate(() =>
  document.querySelector('.work-detail-card') === null));
await page.click('.work-listcol .ant-select');
await wait(600);
const option = await page.evaluateHandle(() =>
  [...document.querySelectorAll('.ant-select-item-option')]
    .find(e => e.textContent.includes('Oldest')));
await option.asElement()?.click();
await wait(2500);
check('reselect after sort change', await page.evaluate(() =>
  document.querySelector('.work-listcard.active') !== null
  && document.querySelector('.work-detail-card') !== null));

// Tasks: vào là tự chọn task đầu, đổi filter detail cập nhật/empty.
await page.evaluate(() => {
  [...document.querySelectorAll('.work-nav')]
    .find(e => e.textContent.trim() === 'Tasks')?.click();
});
await wait(3000);
check('tasks auto-select', await page.evaluate(() =>
  document.querySelector('.work-listcard.active') !== null
  && document.body.textContent.includes('Work form')));
await page.screenshot({ path: `${OUT}03-tasks-autoselect.png` });
await page.evaluate(() => {
  [...document.querySelectorAll('.work-chip')]
    .find(e => e.textContent.includes('Unassigned'))?.click();
});
await wait(2500);
check('filter change detail consistent', await page.evaluate(() => {
  const cards = document.querySelectorAll('.work-listcard');
  return cards.length === 0
    ? document.body.textContent.includes('Chưa có mục nào.')
    : document.querySelector('.work-listcard.active') !== null;
}));

await page.setViewport({ width: 390, height: 844 });
await wait(1200);
const m = await page.evaluate(() => ({
  sw: document.documentElement.scrollWidth, iw: innerWidth,
}));
check('mobile 390', m.sw <= m.iw + 1, JSON.stringify(m));
await page.screenshot({ path: `${OUT}04-work-mobile-390.png` });
check('pageerror 0', pe === 0, String(pe));
await browser.close();
console.log('FAILURES', fail);
process.exit(fail ? 1 : 0);
