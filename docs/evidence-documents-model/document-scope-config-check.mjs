// Browser verify case-model document config UI (2026-12-18):
// Design > CMMN case > panel Case có Documents on root only +
// Document folder path. Cần backend 8080 + vite 5173.
const puppeteer = (await import(process.env.PUPPETEER_CORE ?? 'puppeteer-core')).default;
const OUT = new URL('.', import.meta.url).pathname;
const wait = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (name, ok, detail = '') => {
  console.log(ok ? 'PASS' : 'FAIL', name, detail);
  if (!ok) failures++;
};
const exe = process.env.CHROME_PATH
  ?? `${process.env.HOME}/.cache/puppeteer/chrome/linux-159.0.8154.59/chrome-linux64/chrome`;
const browser = await puppeteer.launch({ executablePath: exe, headless: true,
  args: ['--no-sandbox', '--disable-dev-shm-usage'] });
const page = await browser.newPage();
let pageerrors = 0;
page.on('pageerror', (e) => { pageerrors++; console.log('PAGEERROR', e.message); });
await page.setViewport({ width: 1440, height: 1100 });
await page.goto('http://localhost:5173', { waitUntil: 'networkidle2', timeout: 60000 });
await wait(2500);
await page.evaluate(() => {
  const el = [...document.querySelectorAll('button,a,span,div')]
    .filter((e) => e.textContent.trim() === 'Design')
    .sort((a, b) => a.children.length - b.children.length)[0];
  el?.click();
});
await wait(2200);
await page.keyboard.down('Control');
await page.keyboard.press('k');
await page.keyboard.up('Control');
await wait(1000);
await page.type('input[aria-label="Quick Search"]', 'loanCase');
await wait(1500);
await page.keyboard.press('Enter');
await wait(3500);
let text = await page.evaluate(() => document.body.innerText);
check('case editor mở', /Case|Lifecycle|Diagram/.test(text));
await page.evaluate(() => {
  const el = [...document.querySelectorAll('button')]
    .find((b) => b.textContent.trim() === 'Diagram');
  el?.click();
});
await wait(2500);
const checkbox = await page.$('input[aria-label="Documents on root only"]');
const pathInput = await page.$('input[aria-label="Document folder path"]');
check('config fields hiện', !!checkbox && !!pathInput);
if (checkbox) {
  await page.evaluate(() => {
    const el = document.querySelector(
      'input[aria-label="Documents on root only"]');
    el?.scrollIntoView({ block: 'center' });
    el?.click();
  });
  await wait(500);
}
if (pathInput) {
  await page.evaluate(() => {
    const el = document.querySelector(
      'input[aria-label="Document folder path"]');
    const visible = [...document.querySelectorAll(
      'input[aria-label="Document folder path"]')]
      .find((entry) => entry.getBoundingClientRect().width > 0) ?? el;
    visible?.scrollIntoView({ block: 'center' });
    visible?.focus();
  });
  await wait(500);
  await page.keyboard.type('Hồ sơ/Gốc');
}
await wait(800);
const state = await page.evaluate(() => {
  const visible = (el) => el && el.getBoundingClientRect().width > 0;
  const box = [...document.querySelectorAll(
    'input[aria-label="Documents on root only"]')].find(visible);
  const path = [...document.querySelectorAll(
    'input[aria-label="Document folder path"]')].find(visible);
  return { checked: box?.checked, path: path?.value,
    boxes: document.querySelectorAll(
      'input[aria-label="Documents on root only"]').length };
});
check('toggle + path nhập được', state.checked === true
  && state.path === 'Hồ sơ/Gốc', JSON.stringify(state));
await page.screenshot({ path: `${OUT}05-case-document-config.png`, fullPage: true });
await page.setViewport({ width: 390, height: 844 });
await wait(1000);
const overflow = await page.evaluate(() =>
  document.documentElement.scrollWidth - document.documentElement.clientWidth);
check('mobile 390 overflow 0', overflow <= 0, `overflow=${overflow}`);
check('pageerror 0', pageerrors === 0, `pageerrors=${pageerrors}`);
await browser.close();
console.log(failures === 0 ? 'ALL PASS' : `${failures} FAIL`);
process.exit(failures === 0 ? 0 : 1);
