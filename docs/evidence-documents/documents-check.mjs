// Browser verify Work > Documents (content item nền, 2026-12-18).
// Chạy: PUPPETEER_CORE=~/workspace/flowable-editor-spike/node_modules/puppeteer-core/lib/esm/puppeteer/puppeteer-core.js node documents-check.mjs
// Cần backend 8080 + vite 5173 đang chạy.
const puppeteer = (await import(process.env.PUPPETEER_CORE ?? 'puppeteer-core')).default;
const BASE = 'http://localhost:5173';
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
await page.goto(BASE, { waitUntil: 'networkidle2', timeout: 60000 });
await wait(2500);

// Seed qua API trong page context: folder + pdf + png trong Personal.
const seed = await page.evaluate(async () => {
  const headers = { 'X-Tenant': 'default', 'X-User': 'olivia',
    'X-Groups': 'access-forms,approvers' };
  const top = await (await fetch('/api/platform-api/folder-items', { headers })).json();
  const personal = top.content.find((c) => c.name === 'Personal');
  const folderRes = await fetch('/api/platform-api/folder-items', {
    method: 'POST',
    headers: { ...headers, 'Content-Type': 'application/json' },
    body: JSON.stringify({ name: 'Hồ sơ vay', parentFolderId: personal.id,
      mimeType: 'inode/directory', type: 'folder' }),
  });
  const pdf = '%PDF-1.4\n1 0 obj<</Type/Catalog>>endobj\ntrailer<</Root 1 0 R>>\n%%EOF';
  const pngB64 = 'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8Xw8AAwMCAO+ip1sAAAAASUVORK5CYII=';
  const upload = async (name, blob) => {
    const form = new FormData();
    form.append('file', blob, name);
    form.append('name', name);
    form.append('parentFolderId', personal.id);
    const res = await fetch('/api/platform-api/folder-items',
      { method: 'POST', headers, body: form });
    return res.status;
  };
  const pngBytes = Uint8Array.from(atob(pngB64), (c) => c.charCodeAt(0));
  return {
    folder: folderRes.status,
    pdf: await upload('hop-dong.pdf', new Blob([pdf], { type: 'application/pdf' })),
    png: await upload('cccd.png', new Blob([pngBytes], { type: 'image/png' })),
  };
});
check('seed folder/pdf/png 201', seed.folder === 201 && seed.pdf === 201 && seed.png === 201,
  JSON.stringify(seed));

// Vào Work > Documents
const clickText = async (label) => {
  await page.evaluate((text) => {
    const el = [...document.querySelectorAll('button,a,[role=tab],li,span,div')]
      .filter((e) => e.textContent.trim() === text)
      .sort((a, b) => a.children.length - b.children.length)[0];
    el?.click();
  }, label);
  await wait(2500);
};
await clickText('Work');
await clickText('Documents');
let text = await page.evaluate(() => document.body.innerText);
check('documents library Personal/Work', text.includes('Personal') && text.includes('Work'));
await page.screenshot({ path: `${OUT}01-documents-top.png`, fullPage: true });

await clickText('Personal');
text = await page.evaluate(() => document.body.innerText);
check('personal files listed',
  text.includes('hop-dong.pdf') && text.includes('cccd.png') && text.includes('Hồ sơ vay'));
await page.screenshot({ path: `${OUT}02-documents-personal.png`, fullPage: true });

// Mở drawer chi tiết file png (preview + metadata + versions)
await clickText('cccd.png');
text = await page.evaluate(() => document.body.innerText);
check('detail drawer', /cccd\.png/.test(text) && /v1|Version/.test(text));
await page.screenshot({ path: `${OUT}03-documents-detail.png`, fullPage: true });
await page.keyboard.press('Escape');
await wait(800);

// Mobile 390
await page.setViewport({ width: 390, height: 900 });
await wait(1200);
const overflow = await page.evaluate(() =>
  document.documentElement.scrollWidth - document.documentElement.clientWidth);
check('mobile 390 no overflow', overflow <= 0, `overflow=${overflow}`);
await page.screenshot({ path: `${OUT}04-documents-mobile-390.png`, fullPage: true });

console.log('pageerrors', pageerrors);
await browser.close();
process.exit(failures || pageerrors ? 1 : 0);
