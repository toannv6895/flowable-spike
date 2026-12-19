const puppeteer = (await import(process.env.PUPPETEER_CORE ?? '/home/hatch/workspace/flowable-editor-spike/node_modules/puppeteer-core/lib/esm/puppeteer/puppeteer-core.js')).default;
const OUT = new URL('.', import.meta.url).pathname;
const BASE = process.env.BASE_URL ?? 'http://127.0.0.1:15174/';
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
await page.goto(BASE, { waitUntil: 'networkidle2', timeout: 60000 });
await wait(2500);
const clickText = async (text, selector = 'button') => page.evaluate((t, sel) => {
  const el = [...document.querySelectorAll(sel)]
    .find(e => e.textContent.trim().startsWith(t));
  if (el) { el.click(); return true; }
  return false;
}, text, selector);
const bodyText = () => page.evaluate(() => document.body.textContent);

// Vào Work > Tasks
await page.evaluate(() => {
  [...document.querySelectorAll('button, a')]
    .find(e => e.textContent.trim() === 'Work')?.click();
});
await wait(2000);
await page.evaluate(() => {
  [...document.querySelectorAll('.work-nav')]
    .find(e => e.textContent.trim() === 'Tasks')?.click();
});
await wait(2500);
let text = await bodyText();
check('filters demo', ['For me', 'Unassigned', 'Open', 'Sort by: Default']
  .every(t => text.includes(t)));
check('no Created by me', !text.includes('Created by me'));
await page.screenshot({ path: `${OUT}01-tasks-filters.png` });

// Ad-hoc unassigned: Claim thay Complete
await clickText('Browser adhoc task', '.work-listcard');
await wait(2000);
text = await bodyText();
check('claim visible unassigned', text.includes('Claim'));
check('no audit tab in task', !text.includes('Audit trail'));
await page.screenshot({ path: `${OUT}02-task-claim.png` });
await clickText('Claim');
await wait(800);
await page.evaluate(() => {
  const btns = [...document.querySelectorAll('.ant-modal button')];
  btns.find(e => e.textContent.trim() === 'Claim')?.click();
});
await wait(2000);
text = await bodyText();
check('save/complete after claim', text.includes('Save') && text.includes('Complete'));

// Save draft + comment + history typed
await clickText('Save');
await wait(1200);
await page.evaluate(() => {
  [...document.querySelectorAll('.ant-tabs-tab')]
    .find(e => e.textContent.startsWith('Comments'))?.click();
});
await wait(800);
await page.type('input[aria-label="Comment"]', 'browser comment t1t10');
await clickText('Submit');
await wait(1500);
text = await bodyText();
check('comment added', text.includes('browser comment t1t10'));
await page.screenshot({ path: `${OUT}03-task-comments.png` });
await page.evaluate(() => {
  [...document.querySelectorAll('.ant-tabs-tab')]
    .find(e => e.textContent.startsWith('History'))?.click();
});
await wait(800);
text = await bodyText();
check('typed history', text.includes('USER_TASK_CREATED'));

// Complete (không form) -> nhảy task tiếp / rời Open
await page.evaluate(() => {
  [...document.querySelectorAll('.ant-tabs-tab')]
    .find(e => e.textContent.startsWith('Form'))?.click();
});
await wait(600);
await clickText('Complete');
await wait(800);
await page.evaluate(() => {
  const btns = [...document.querySelectorAll('.ant-modal button')];
  btns.find(e => e.textContent.trim() === 'Complete')?.click();
});
await wait(2500);

// Completed filter qua chevron
await page.evaluate(() => {
  document.querySelector('button[aria-label="Thêm bộ lọc"]')?.click();
});
await wait(800);
await page.evaluate(() => {
  [...document.querySelectorAll('.ant-dropdown-menu-item')]
    .find(e => e.textContent.startsWith('Completed'))?.click();
});
await wait(2000);
text = await bodyText();
check('completed filter shows task', text.includes('Browser adhoc task')
  && text.includes('Completed'));
await clickText('Browser adhoc task', '.work-listcard');
await wait(2000);
text = await bodyText();
check('completed detail typed history', text.includes('USER_TASK_COMPLETED')
  || text.includes('Completed'));
await page.screenshot({ path: `${OUT}04-task-completed.png` });

// Create New > Task ad-hoc qua UI
await clickText('Create New');
await wait(1200);
await page.evaluate(() => {
  [...document.querySelectorAll('.work-create-item')]
    .find(e => e.textContent.trim().startsWith('Task'))?.click();
});
await wait(800);
await page.type('input[aria-label="Task name"]', 'UI adhoc task');
await clickText('Create task');
await wait(2500);
text = await bodyText();
check('adhoc created via UI', text.includes('UI adhoc task'));

await page.setViewport({ width: 390, height: 844 });
await wait(1000);
const m = await page.evaluate(() => ({
  sw: document.documentElement.scrollWidth, iw: innerWidth,
}));
check('mobile 390 no overflow', m.sw <= m.iw + 1, JSON.stringify(m));
await page.screenshot({ path: `${OUT}05-mobile-390.png` });
check('pageerror 0', pe === 0, String(pe));
await browser.close();
console.log('FAILURES', fail);
process.exit(fail ? 1 : 0);
