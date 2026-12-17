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
await page.evaluate(() => localStorage.removeItem('design-recent:default:olivia'));
await page.reload({ waitUntil: 'networkidle2' });
await wait(3500);
const clickText = async (sel, text) => page.evaluate(([s,t]) => {
  const el = [...document.querySelectorAll(s)].find(e => e.textContent.trim().startsWith(t));
  el?.click(); return Boolean(el);
}, [sel, text]);
const has = async (sel) => page.evaluate((s) => Boolean(document.querySelector(s)), sel);
const bodyHas = async (t) => page.evaluate((x) => document.body.textContent.includes(x), t);

// Home
check('home tiles', await page.evaluate(() => document.querySelectorAll('.design-home-tile').length) >= 6);
check('no left model panel on home', !(await has('.design-models')));
check('recent fallback shown', await bodyHas('Gần đây'));
await page.screenshot({ path: `${OUT}01-home.png` });

// Home -> Workspace/Application
await clickText('.design-home-tile', 'Workspace'); await wait(800);
check('scope screen', await has('.design-scope'));
await page.screenshot({ path: `${OUT}02-scope.png` });
// create workspace
await clickText('.design-scope-head .btn', ''); // first + Workspace (icon)
await wait(400);
const uniq = Date.now().toString(36);
await page.type('[aria-label="Key workspace mới"]', `ws${uniq}`);
await page.type('[aria-label="Tên workspace mới"]', `WS ${uniq}`);
await clickText('.design-scope-create .btn', 'Tạo'); await wait(1500);
check('workspace created shown', await bodyHas(`WS ${uniq}`));
// create app in it
await page.evaluate(() => [...document.querySelectorAll('.design-scope-head .btn')][1]?.click());
await wait(400);
await page.type('[aria-label="Key application mới"]', `app${uniq}`);
await page.type('[aria-label="Tên application mới"]', `App ${uniq}`);
await clickText('.design-scope-create .btn', 'Tạo'); await wait(2000);
check('app screen after create app', await has('.design-app-screen'));
await page.screenshot({ path: `${OUT}03-app-empty.png` });
// create model
await clickText('.design-add-model', ''); await wait(500);
await page.type('#new-model-key', `form${uniq}`);
await page.type('#new-model-name', `Form ${uniq}`);
await page.evaluate(() => [...document.querySelectorAll('.design-models .btn')].find(e=>e.textContent.trim()==='Tạo')?.click());
await wait(4000);
check('editor after create model', await has('.design-model-tabs'));
await page.screenshot({ path: `${OUT}04-editor.png` });
// breadcrumb back to app, recent updated on home
await page.evaluate((t) => [...document.querySelectorAll('.design-breadcrumb button')].find(e=>e.textContent.includes(t))?.click(), `App ${uniq}`);
await wait(800);
check('back to app list', await has('.design-app-screen'));
await page.evaluate(() => [...document.querySelectorAll('.design-breadcrumb button')][0]?.click());
await wait(800);
check('recent has new model', await bodyHas(`Form ${uniq}`));
await page.screenshot({ path: `${OUT}05-home-recent.png` });

// Ctrl+K search model in another app (seed loan form) + keyboard
await page.keyboard.down('Control'); await page.keyboard.press('k'); await page.keyboard.up('Control');
await wait(800);
check('ctrl+k open', await has('.quick-search'));
await page.type('.quick-search input', 'Organization');
await wait(500);
await page.keyboard.press('Enter'); await wait(2000);
check('ctrl+k opens Organization', await bodyHas('Organization'));
await page.screenshot({ path: `${OUT}06-org.png` });
// back home, ctrl+k model search
await page.evaluate(() => [...document.querySelectorAll('.design-breadcrumb button')][0]?.click());
await wait(800);
await page.keyboard.down('Control'); await page.keyboard.press('k'); await page.keyboard.up('Control');
await wait(600);
await page.type('.quick-search input', 'loanApplication');
await wait(1200);
const qsItems = await page.evaluate(() => [...document.querySelectorAll('.quick-search-item')].map(e=>e.textContent.trim()).slice(0,5));
console.log('qs', JSON.stringify(qsItems));
await page.keyboard.press('ArrowDown'); await page.keyboard.press('ArrowUp');
await page.keyboard.press('Enter'); await wait(3500);
check('ctrl+k opens model editor', await has('.design-model-tabs'));
await page.screenshot({ path: `${OUT}07-ctrlk-editor.png` });

// utility screens via home tiles
for (const [label, shot] of [['Identity','08-identity.png'],['Logs','09-logs.png'],['Import OpenAPI','10-import.png']]) {
  await page.evaluate(() => [...document.querySelectorAll('.design-breadcrumb button')][0]?.click());
  await wait(600);
  await clickText('.design-home-tile', label); await wait(2500);
  check(`${label} screen`, await bodyHas(label));
  await page.screenshot({ path: `${OUT}${shot}` });
}
// 900 viewport home no overflow
await page.evaluate(() => [...document.querySelectorAll('.design-breadcrumb button')][0]?.click());
await page.setViewport({ width: 900, height: 900 }); await wait(800);
const overflow = await page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth);
check('no horizontal overflow 900', overflow <= 0, String(overflow));
await page.screenshot({ path: `${OUT}11-home-900.png` });
check('pageerror 0', pageerrors === 0, String(pageerrors));
await browser.close();
console.log(failures ? `FAILURES ${failures}` : 'ALL PASS');
process.exit(failures ? 1 : 0);
