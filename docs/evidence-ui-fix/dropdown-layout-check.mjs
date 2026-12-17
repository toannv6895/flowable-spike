const puppeteer = (await import(process.env.PUPPETEER_CORE ?? '/home/hatch/workspace/flowable-editor-spike/node_modules/puppeteer-core/lib/esm/puppeteer/puppeteer-core.js')).default;
const OUT = new URL('.', import.meta.url).pathname;
const wait = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (n, ok, d='') => { console.log(ok?'PASS':'FAIL', n, d); if(!ok) failures++; };
const browser = await puppeteer.launch({ executablePath: process.env.CHROME_PATH ?? `${process.env.HOME}/.cache/puppeteer/chrome/linux-159.0.8154.59/chrome-linux64/chrome`, headless: true, args: ['--no-sandbox','--disable-dev-shm-usage'] });
const page = await browser.newPage();
let pageerrors = 0; page.on('pageerror', e => { pageerrors++; console.log('PAGEERROR', e.message); });
await page.setViewport({ width: 1440, height: 1000 });
await page.goto('http://127.0.0.1:5173/', { waitUntil: 'networkidle2', timeout: 60000 });
await wait(3500);
await page.evaluate(() => [...document.querySelectorAll('button')].find(e => e.getAttribute('aria-haspopup')==='menu')?.click());
await wait(600);
const align = await page.evaluate(() => [...document.querySelectorAll('.design-menu button')].map(b => ({
  label: b.textContent.trim(),
  iconX: Math.round(b.querySelector('.anticon').getBoundingClientRect().x),
  labelX: Math.round(b.querySelector('.design-menu-label').getBoundingClientRect().x),
})));
console.log(JSON.stringify(align));
check('dropdown icons left-aligned', new Set(align.map(a=>a.iconX)).size===1);
check('dropdown labels left-aligned', new Set(align.map(a=>a.labelX)).size===1);
await page.screenshot({ path: `${OUT}00-design-dropdown.png` });
await page.keyboard.press('Escape'); await wait(400);
// Select first canvas field with Layout editor
await page.evaluate(() => { document.querySelector('.builder-item')?.dispatchEvent(new MouseEvent('click',{bubbles:true})); });
await wait(800);
let hasLayout = await page.evaluate(() => Boolean(document.querySelector('.layout-editor')));
if (!hasLayout) { // click a field mock
  await page.evaluate(() => { [...document.querySelectorAll('.builder-item')].find(e=>e.textContent.includes('Người vay'))?.click(); });
  await wait(800); hasLayout = await page.evaluate(() => Boolean(document.querySelector('.layout-editor')));
}
check('layout editor visible', hasLayout);
const before = await page.evaluate(() => document.querySelector('.layout-stepper strong')?.textContent);
await page.evaluate(() => document.querySelector('[aria-label="Giảm span"]')?.click());
await wait(500);
await page.evaluate(() => document.querySelector('[aria-label="Tăng offset"]')?.click());
await wait(500);
const after = await page.evaluate(() => [...document.querySelectorAll('.layout-stepper strong')].map(e=>e.textContent));
const strip = await page.evaluate(() => document.querySelectorAll('.layout-strip span.on').length);
console.log('span before', before, 'after', after, 'strip on', strip);
check('span/offset steppers work', after[1]==='1' && strip===Number(after[0].split('/')[0]));
await page.evaluate(() => document.querySelector('.layout-editor')?.scrollIntoView({block:'center'}));
await wait(400);
await page.screenshot({ path: `${OUT}07-layout-editor.png` });
await page.setViewport({ width: 900, height: 900 }); await wait(600);
const overflow = await page.evaluate(() => { const e=document.querySelector('.layout-editor'); return e ? e.scrollWidth - e.clientWidth : 999; });
check('layout no overflow 900', overflow<=0, String(overflow));
await page.screenshot({ path: `${OUT}08-layout-editor-900.png` });
check('pageerror 0', pageerrors===0);
await browser.close();
process.exit(failures?1:0);
