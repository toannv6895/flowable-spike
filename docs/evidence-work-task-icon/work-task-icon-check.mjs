const puppeteer = (await import(process.env.PUPPETEER_CORE ?? '/home/hatch/workspace/flowable-editor-spike/node_modules/puppeteer-core/lib/esm/puppeteer/puppeteer-core.js')).default;
const OUT = new URL('.', import.meta.url).pathname;
const wait = ms => new Promise(r => setTimeout(r, ms));
let fail = 0;
const check = (n, ok, d = '') => { console.log(ok ? 'PASS' : 'FAIL', n, d); if (!ok) fail++; };
for (let i = 0; i < 60; i++) { try { const r = await fetch('http://127.0.0.1:8080/actuator/health'); if (r.ok) break; } catch {} await wait(2000); }
const browser = await puppeteer.launch({ executablePath: process.env.CHROME_PATH ?? `${process.env.HOME}/.cache/puppeteer/chrome/linux-159.0.8154.59/chrome-linux64/chrome`, headless: true, args: ['--no-sandbox','--disable-dev-shm-usage'] });
const page = await browser.newPage();
let pe = 0; page.on('pageerror', e => { pe++; console.log('PAGEERROR', e.message); });
await page.setViewport({ width: 1440, height: 1000 });
await page.goto('http://127.0.0.1:5173/', { waitUntil: 'networkidle2', timeout: 60000 });
await wait(1500);
await page.evaluate(async () => { for (let i=0;i<2;i++) await fetch('/api/work/sample-case/start',{method:'POST',headers:{'Content-Type':'application/json'},body:'{}'}); });
await page.evaluate(() => [...document.querySelectorAll('button')].find(e => e.textContent.trim() === 'Work')?.click());
await wait(3500);
await page.evaluate(() => [...document.querySelectorAll('.work-nav')].find(e => e.textContent.includes('Tasks'))?.click());
await wait(2500);
const st = await page.evaluate(() => {
  const row = document.querySelector('.work-listcard');
  const btns = row ? [...row.querySelectorAll('button')] : [];
  return {
    name: row?.querySelector('strong')?.textContent.trim() ?? '',
    nameIsButton: row?.tagName === 'BUTTON',
    hasTable: !!document.querySelector('.work-detailcol table'),
    casePanels: [...document.querySelectorAll('.work-detailcol h2')].filter(h=>h.textContent.includes('Loan case')).length,
    labels: btns.map(b => b.getAttribute('aria-label') || b.title || b.textContent.trim()),
  };
});
check('khong bang task trung', !st.hasTable);
check('khong case detail trung o Tasks', st.casePanels === 0, String(st.casePanels));
check('ten task text gon', st.name.length > 0 && !st.nameIsButton, st.name);
const fi = st.labels.indexOf('Mở form'), ei = st.labels.indexOf('Xem chi tiết');
check('icon review sau edit', fi >= 0 && ei === fi + 1, st.labels.join('|'));
// click review icon cua dong thu hai neu co, detail doi theo
const clicked = await page.evaluate(() => {
  const rows = [...document.querySelectorAll('.work-listcard')];
  const target = rows[1] ?? rows[0];
  const name = target?.querySelector('strong')?.textContent.trim();
  [...target.querySelectorAll('button')].find(b => (b.getAttribute('aria-label')||b.title) === 'Xem chi tiết')?.click();
  return name;
});
await wait(2000);
const detail = await page.evaluate(() => document.querySelector('[aria-label="Task detail"]')?.textContent ?? '');
check('click review mo dung detail', detail.includes(clicked), clicked);
await page.screenshot({ path: OUT + '01-tasks-review-icon.png' });
await page.setViewport({ width: 390, height: 844 });
await wait(1200);
const sw = await page.evaluate(() => document.documentElement.scrollWidth);
check('mobile 390 khong tran', sw <= 390, String(sw));
await page.screenshot({ path: OUT + '02-tasks-mobile-390.png' });
check('pageerror 0', pe === 0, String(pe));
await browser.close();
process.exit(fail ? 1 : 0);
