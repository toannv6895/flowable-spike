// Browser verify DOC-06 autoupload=false: file staged (Pending), chưa
// lên server; submit mới upload rồi gửi variable.
// Cần backend 8080 + vite 5173 đang chạy.
import { writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

const puppeteer = (await import(process.env.PUPPETEER_CORE ?? 'puppeteer-core')).default;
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
await page.setViewport({ width: 1280, height: 1000 });
await page.goto('http://localhost:5173', { waitUntil: 'networkidle2', timeout: 60000 });
await wait(2500);

const stamp = Date.now().toString(36);
const formKey = `pendingForm${stamp}`;
const formName = `Pending Form ${stamp}`;
const fileName = `cho-gui-${stamp}.pdf`;

const seed = await page.evaluate(async (args) => {
  const headers = { 'X-Tenant': 'default', 'X-User': 'olivia',
    'X-Groups': 'access-forms,access-slas,access-events,access-channels,approvers' };
  const json = { ...headers, 'Content-Type': 'application/json' };
  const design = await fetch('/api/design/models', {
    method: 'POST', headers: json,
    body: JSON.stringify({ key: args.formKey, name: args.formName,
      type: 'form', workspaceKey: 'default', appKey: 'loanApp' }),
  });
  const form = await fetch(`/api/forms/${args.formKey}`, {
    method: 'PUT', headers: json,
    body: JSON.stringify({
      key: args.formKey, name: { vi: args.formName, en: args.formName },
      components: [{
        id: 'docs', type: 'file', variable: 'docs', required: true,
        multiple: true, autoupload: false, previewType: 'list',
        label: { vi: 'Hồ sơ chờ gửi', en: 'Pending attachments' },
      }],
      outcomes: [{ value: 'submit', primary: true,
        label: { vi: 'Gửi', en: 'Submit' } }],
    }),
  });
  return { design: design.status, form: form.status };
}, { formKey, formName });
check('seed form autoupload=false', seed.form === 200, JSON.stringify(seed));

const clickText = async (label) => {
  await page.evaluate((text) => {
    const el = [...document.querySelectorAll('button,a,[role=tab],li,span,div')]
      .filter((e) => e.textContent.trim() === text)
      .sort((a, b) => a.children.length - b.children.length)[0];
    el?.click();
  }, label);
  await wait(1800);
};
await clickText('Design');
await page.keyboard.down('Control');
await page.keyboard.press('k');
await page.keyboard.up('Control');
await wait(1200);
await page.type('input[aria-label="Quick Search"]', formName);
await wait(1500);
await page.keyboard.press('Enter');
await wait(3000);
await page.evaluate(() => {
  document.querySelector('button[aria-label="Preview"]')?.click();
});
await wait(2500);

const pdfPath = join(tmpdir(), fileName);
writeFileSync(pdfPath, '%PDF-1.4\ntrailer<</Root 1 0 R>>\n%%EOF');
const fileInput = await page.$(
  '[data-testid="attachment-field"] input[type="file"]');
await fileInput.uploadFile(pdfPath);
await wait(1500);
let text = await page.evaluate(() => document.body.innerText);
check('file staged Pending', text.includes(fileName) && text.includes('Chờ gửi'));

const onServerBefore = await page.evaluate(async (name) => {
  const headers = { 'X-Tenant': 'default', 'X-User': 'olivia',
    'X-Groups': 'access-forms,access-slas,access-events,access-channels,approvers' };
  const body = await (await fetch('/api/forms/files', { headers })).json();
  return (body.items ?? []).some((item) => item.name === name);
}, fileName);
check('chưa upload lên server trước submit', onServerBefore === false);

await clickText('Gửi');
try {
  await page.waitForFunction(
    () => document.body.innerText.includes('Đã submit'), { timeout: 15000 });
} catch { /* check below reports */ }
text = await page.evaluate(() => document.body.innerText);
check('submit upload + thành công',
  text.includes('Đã submit') && text.includes(fileName),
  text.slice(text.indexOf('Hồ sơ chờ gửi'), text.indexOf('Hồ sơ chờ gửi') + 600));
const onServerAfter = await page.evaluate(async (name) => {
  const headers = { 'X-Tenant': 'default', 'X-User': 'olivia',
    'X-Groups': 'access-forms,access-slas,access-events,access-channels,approvers' };
  const body = await (await fetch('/api/forms/files', { headers })).json();
  const item = (body.items ?? []).find((entry) => entry.name === name);
  return item ? { found: true, submitted: item.submitted } : { found: false };
}, fileName);
check('file trên server + submitted=true',
  onServerAfter.found && onServerAfter.submitted === true,
  JSON.stringify(onServerAfter));
check('pageerror 0', pageerrors === 0, `pageerrors=${pageerrors}`);
await browser.close();
console.log(failures === 0 ? 'ALL PASS' : `${failures} FAIL`);
process.exit(failures === 0 ? 0 : 1);
