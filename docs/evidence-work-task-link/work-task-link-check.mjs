const puppeteer = (await import(process.env.PUPPETEER_CORE ?? '/home/hatch/workspace/flowable-editor-spike/node_modules/puppeteer-core/lib/esm/puppeteer/puppeteer-core.js')).default;
const OUT = new URL('.', import.meta.url).pathname;
const wait = ms => new Promise(r => setTimeout(r, ms));
let fail = 0;
const check = (n, ok, d = '') => { console.log(ok ? 'PASS' : 'FAIL', n, d); if (!ok) fail++; };
const UUID = /[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/i;

// Cho backend len.
for (let i = 0; i < 60; i++) {
  try {
    const r = await fetch('http://127.0.0.1:8080/actuator/health');
    if (r.ok) break;
  } catch { /* chua len */ }
  await wait(2000);
}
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
await wait(3500);
// Sang Tasks o sidebar.
await page.evaluate(() => {
  [...document.querySelectorAll('.work-nav')].find(e => e.textContent.includes('Tasks'))?.click();
});
await wait(2500);

const state = await page.evaluate(() => {
  const links = [...document.querySelectorAll('.work-task-link')];
  return {
    linkCount: links.length,
    linkText: links[0]?.textContent.trim() ?? '',
    hasIcon: !!links[0]?.querySelector('.anticon'),
    body: document.body.textContent,
    detail: document.querySelector('[aria-label="Task detail"]')?.textContent ?? '',
  };
});
check('task link gon co icon', state.linkCount > 0 && state.hasIcon
  && state.linkText.includes('Review loan case'), `links=${state.linkCount}`);
check('khong UUID tho tren Tasks', !UUID.test(state.body));
check('detail khong UUID, co tab', state.detail.includes('Work form')
  && !UUID.test(state.detail));
await page.screenshot({ path: `${OUT}01-tasks-task-link.png` });

// Click link task thu hai -> detail doi, chuc nang giu nguyen.
const clicked = await page.evaluate(() => {
  const links = [...document.querySelectorAll('.work-task-link')];
  if (links.length < 2) return false;
  links[1].click();
  return true;
});
await wait(1500);
check('click task link mo detail', clicked && await page.evaluate(() =>
  document.querySelector('[aria-label="Task detail"]') !== null
  && ![...document.querySelectorAll('.work-task-link')]
    .some(e => /[0-9a-f]{8}-/.test(e.textContent))));

// Mobile 390.
await page.setViewport({ width: 390, height: 844 });
await wait(1200);
const mobile = await page.evaluate(() => ({
  sw: document.documentElement.scrollWidth,
  uuid: /[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/i
    .test(document.body.textContent),
}));
check('mobile 390 khong tran, khong UUID', mobile.sw <= 390 && !mobile.uuid,
  `scrollWidth=${mobile.sw}`);
await page.screenshot({ path: `${OUT}02-tasks-mobile-390.png` });

check('pageerror 0', pe === 0, `pageerror=${pe}`);
await browser.close();
console.log(fail === 0 ? 'ALL PASS' : `${fail} FAIL`);
process.exit(fail === 0 ? 0 : 1);
