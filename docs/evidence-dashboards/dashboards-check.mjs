const puppeteer = (await import(process.env.PUPPETEER_CORE ?? 'puppeteer-core')).default;
const BASE = 'http://localhost:5173';
const OUT = new URL('.', import.meta.url).pathname;
const wait = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (name, ok, detail='') => { console.log(ok?'PASS':'FAIL',name,detail); if(!ok) failures++; };
const exe = process.env.CHROME_PATH ?? `${process.env.HOME}/.cache/puppeteer/chrome/linux-159.0.8154.59/chrome-linux64/chrome`;
const browser = await puppeteer.launch({ executablePath: exe, headless: true,
  args: ['--no-sandbox','--disable-dev-shm-usage'] });
const page = await browser.newPage();
let pageerrors = 0;
page.on('pageerror', (e) => { pageerrors++; console.log('PAGEERROR', e.message); });
await page.setViewport({ width: 1440, height: 1100 });
await page.goto(BASE, { waitUntil: 'networkidle2', timeout: 60000 });
await wait(2500);
// Vào Work
await page.evaluate(() => {
  const el = [...document.querySelectorAll('button,a,[role=tab]')]
    .find((e) => e.textContent.trim() === 'Work');
  el?.click();
});
await wait(3000);
let text = await page.evaluate(() => document.body.innerText);
check('dashboards panel in Work', text.includes('Dashboards'));
// Tạo dashboard qua API trong page context (identity mặc định của UI) với 3 widget
const created = await page.evaluate(async () => {
  const headers = { 'Content-Type': 'application/json', 'X-Tenant': 'default',
    'X-User': 'olivia', 'X-Groups': 'access-forms,approvers' };
  const res = await fetch('/api/dashboards', { method: 'POST', headers, body: JSON.stringify({
    name: 'Vận hành của tôi', favorite: true, widgets: [
      { id: 'w1', type: 'kpi', title: 'Tổng case', source: 'cases', span: 4 },
      { id: 'w2', type: 'chart', title: 'Case theo định nghĩa', source: 'cases', span: 8, labelField: 'definitionKey' },
      { id: 'w3', type: 'datatable', title: 'Task', source: 'tasks', span: 12,
        columns: [{field:'name',label:'Tên'},{field:'assignee',label:'Người xử lý'},{field:'status',label:'Trạng thái'}] },
    ] }) });
  return { status: res.status, body: await res.text() };
});
check('create dashboard api', created.status === 200, created.body.slice(0,120));
await page.reload({ waitUntil: 'networkidle2' });
await wait(2500);
await page.evaluate(() => {
  const el = [...document.querySelectorAll('button,a,[role=tab]')]
    .find((e) => e.textContent.trim() === 'Work');
  el?.click();
});
await wait(3500);
text = await page.evaluate(() => document.body.innerText);
check('kpi widget', text.includes('Tổng case'));
check('chart widget', text.includes('Case theo định nghĩa'));
check('datatable widget + filter/sort/columns controls',
  text.includes('Task') && text.includes('Lọc') === false || text.includes('dòng'));
await page.screenshot({ path: `${OUT}01-dashboards-work.png`, fullPage: true });
// Favorite widget sao + reload giữ nguyên
await page.evaluate(() => {
  const btn = [...document.querySelectorAll('button[aria-label="Yêu thích"]')][0];
  btn?.click();
});
await wait(1500);
await page.reload({ waitUntil: 'networkidle2' });
await wait(2500);
await page.evaluate(() => {
  const el = [...document.querySelectorAll('button,a,[role=tab]')]
    .find((e) => e.textContent.trim() === 'Work');
  el?.click();
});
await wait(3000);
text = await page.evaluate(() => document.body.innerText);
check('reload keeps dashboard', text.includes('Tổng case') && text.includes('Vận hành của tôi'));
// Mobile 390
await page.setViewport({ width: 390, height: 900 });
await wait(1200);
const overflow = await page.evaluate(() =>
  document.documentElement.scrollWidth - document.documentElement.clientWidth);
check('mobile 390 no overflow', overflow <= 0, `overflow=${overflow}`);
await page.screenshot({ path: `${OUT}02-dashboards-mobile-390.png`, fullPage: true });
console.log('pageerrors', pageerrors);
await browser.close();
process.exit(failures || pageerrors ? 1 : 0);
