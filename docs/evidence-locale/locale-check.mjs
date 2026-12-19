// Evidence locale VI/EN: Chromium thật, chuyển VI<->EN qua Design/Work/
// Hub/Reports/Documents/Dashboards/editor, screenshot từng màn cả hai
// ngôn ngữ để đối chiếu, persist sau reload, mobile 390, pageerror 0.
const puppeteer = (await import(process.env.PUPPETEER_CORE ?? '/home/hatch/workspace/flowable-editor-spike/node_modules/puppeteer-core/lib/esm/puppeteer/puppeteer-core.js')).default;
const OUT = new URL('.', import.meta.url).pathname;
const BASE = process.env.BASE_URL ?? 'http://127.0.0.1:15175/';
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
await page.evaluate(() => localStorage.removeItem('orchestrate-locale'));
await page.reload({ waitUntil: 'networkidle2' });
await wait(2500);
const bodyText = () => page.evaluate(() => document.body.textContent);
const shot = async name => { await page.screenshot({ path: `${OUT}${name}.png` }); console.log('SHOT', name); };
const setLocale = async loc => {
  await page.evaluate(l => {
    const sel = document.querySelector('select.locale-select');
    sel.value = l;
    sel.dispatchEvent(new Event('change', { bubbles: true }));
  }, loc);
  await wait(900);
};
const clickText = async (text, selector = 'button') => page.evaluate((t, sel) => {
  const el = [...document.querySelectorAll(sel)]
    .find(e => e.textContent.trim().startsWith(t));
  if (el) { el.click(); return true; }
  return false;
}, text, selector);
const viChars = text => (text.match(/[àáảãạăắằẳẵặâấầẩẫậđèéẻẽẹêếềểễệìíỉĩịòóỏõọôốồổỗộơớờởỡợùúủũụưứừửữựỳýỷỹỵ]/gi) || []).length;

// Design VI -> EN -> persist -> VI
let text = await bodyText();
check('design VI mac dinh', text.includes('Gần đây') || text.includes('Tìm model'), '');
await shot('01-design-vi');
await setLocale('en');
text = await bodyText();
check('design EN', text.includes('Recent') || text.includes('Search models'));
check('design EN it tieng Viet (ten model mau duoc phep)', viChars(text) < 40, `viChars=${viChars(text)}`);
await shot('02-design-en');
await page.reload({ waitUntil: 'networkidle2' }); await wait(2000);
const persisted = await page.evaluate(() => document.querySelector('select.locale-select')?.value);
check('persist EN sau reload', persisted === 'en', persisted);
await setLocale('vi');

// Editor: mo model dau tien trong Design (neu co), VI/EN
const opened = await page.evaluate(() => {
  const el = [...document.querySelectorAll('button, a, [role="button"]')]
    .find(e => /loan|Loan/.test(e.textContent) && e.textContent.length < 80);
  if (el) { el.click(); return el.textContent.trim(); }
  return null;
});
await wait(2500);
if (opened) {
  await shot('03-editor-vi');
  await setLocale('en'); await shot('04-editor-en');
  text = await bodyText();
  check('editor EN it tieng Viet', viChars(text) < 60, `viChars=${viChars(text)} opened=${opened}`);
  await setLocale('vi');
  await page.keyboard.press('Escape');
  await wait(800);
} else {
  check('editor mo duoc model', false, 'khong thay model loan');
}

// Work + Tasks VI/EN
await clickText('Work'); await wait(2500);
await page.evaluate(() => {
  [...document.querySelectorAll('.work-nav')]
    .find(e => e.textContent.includes('Task'))?.click();
});
await wait(2500);
text = await bodyText();
check('work tasks VI', text.includes('Cho tôi') && text.includes('Chưa giao'));
await shot('05-work-tasks-vi');
await setLocale('en'); await wait(600);
text = await bodyText();
check('work tasks EN', text.includes('For me') && text.includes('Unassigned'));
await shot('06-work-tasks-en');
await setLocale('vi');

// Reports / Dashboards / Documents VI/EN (nav Work)
for (const [viLabel, enLabel, name, num] of [
  ['Báo cáo', 'Reports', 'reports', '07'],
  ['Dashboards', 'Dashboards', 'dashboards', '09'],
  ['Tài liệu', 'Documents', 'documents', '11'],
]) {
  await page.evaluate(l => {
    [...document.querySelectorAll('.work-nav')]
      .find(e => e.textContent.includes(l))?.click();
  }, viLabel);
  await wait(2200);
  await shot(`${num}-${name}-vi`);
  await setLocale('en'); await wait(600);
  text = await bodyText();
  check(`${name} EN`, text.includes(enLabel), `viChars=${viChars(text)}`);
  await shot(`${String(Number(num) + 1).padStart(2, '0')}-${name}-en`);
  await setLocale('vi'); await wait(400);
}

// Hub VI/EN
await clickText('Hub'); await wait(2500);
text = await bodyText();
await shot('13-hub-vi');
await setLocale('en'); await wait(600);
text = await bodyText();
check('hub EN it tieng Viet', viChars(text) < 40, `viChars=${viChars(text)}`);
await shot('14-hub-en');
await setLocale('vi');

// Mobile 390 Work VI + EN, overflow 0
await clickText('Work'); await wait(2000);
await page.setViewport({ width: 390, height: 844 });
await wait(1200);
await shot('15-mobile-work-vi');
await setLocale('en'); await wait(600);
await shot('16-mobile-work-en');
const overflow = await page.evaluate(() =>
  document.documentElement.scrollWidth - document.documentElement.clientWidth);
check('mobile 390 overflow 0', overflow <= 0, `overflow=${overflow}`);
await setLocale('vi');

check('pageerror 0', pe === 0, `pe=${pe}`);
await browser.close();
console.log(fail === 0 ? 'ALL PASS' : `${fail} FAIL`);
process.exit(fail === 0 ? 0 : 1);
