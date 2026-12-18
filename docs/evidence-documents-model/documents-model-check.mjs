// Browser verify DOC-04/05 (2026-12-18): Design document model editor
// gắn create/edit metadata form -> Work Documents gắn content type ->
// metadata form render + required chặn save -> lưu -> mở lại thấy đúng.
// Chạy: PUPPETEER_CORE=~/workspace/flowable-editor-spike/node_modules/puppeteer-core/lib/esm/puppeteer/puppeteer-core.js node documents-model-check.mjs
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

const stamp = Date.now().toString(36);
const modelKey = `loanContract${stamp}`;
const formKey = `contractMeta${stamp}`;
const fileName = `hop-dong-${stamp}.pdf`;
const modelName = `Loan Contract ${stamp}`;

// Seed: metadata form (required counterparty) + design document model
// (registry only) + pdf trong Personal.
const seed = await page.evaluate(async ({ modelKey, formKey, fileName, modelName }) => {
  const headers = { 'X-Tenant': 'default', 'X-User': 'olivia',
    'X-Groups': 'access-forms,access-slas,access-events,access-channels,approvers' };
  const json = { ...headers, 'Content-Type': 'application/json' };
  const form = await fetch(`/api/forms/${formKey}`, {
    method: 'PUT', headers: json,
    body: JSON.stringify({
      key: formKey, name: { vi: 'Metadata hợp đồng', en: 'Contract metadata' },
      components: [
        { id: 'counterparty', type: 'text', variable: 'counterparty',
          required: true, label: { vi: 'Đối tác', en: 'Counterparty' } },
        { id: 'amount', type: 'number', variable: 'amount',
          label: { vi: 'Giá trị', en: 'Amount' } },
      ],
      outcomes: [{ value: 'submit', primary: true,
        label: { vi: 'Gửi', en: 'Submit' } }],
    }),
  });
  const model = await fetch('/api/design/models', {
    method: 'POST', headers: json,
    body: JSON.stringify({ key: modelKey, name: modelName,
      type: 'document', workspaceKey: 'default', appKey: 'loanApp' }),
  });
  const top = await (await fetch('/api/platform-api/folder-items', { headers })).json();
  const personal = top.content.find((c) => c.name === 'Personal');
  const data = new FormData();
  data.append('file', new Blob(['%PDF-1.4\ncontract'], { type: 'application/pdf' }), fileName);
  data.append('name', fileName);
  data.append('parentFolderId', personal.id);
  const upload = await fetch('/api/platform-api/folder-items',
    { method: 'POST', headers, body: data });
  return { form: form.status, model: model.status, upload: upload.status };
}, { modelKey, formKey, fileName, modelName });
check('seed form/model/upload', seed.form === 200 && seed.upload === 201
  && (seed.model === 200 || seed.model === 201), JSON.stringify(seed));

const clickText = async (label) => {
  await page.evaluate((text) => {
    const el = [...document.querySelectorAll('button,a,[role=tab],li,span,div')]
      .filter((e) => e.textContent.trim() === text)
      .sort((a, b) => a.children.length - b.children.length)[0];
    el?.click();
  }, label);
  await wait(2200);
};
const bodyText = () => page.evaluate(() => document.body.innerText);
const pickSelect = async (ariaLabel, optionText) => {
  const input = await page.$(`input[aria-label="${ariaLabel}"]`);
  await input.click();
  await wait(700);
  await page.keyboard.type(optionText);
  await wait(1200);
  const clicked = await page.evaluate((text) => {
    const option = [...document.querySelectorAll(
      '.ant-select-dropdown:not(.ant-select-dropdown-hidden) .ant-select-item-option')]
      .find((e) => e.textContent.includes(text));
    if (!option) return false;
    option.dispatchEvent(new MouseEvent('mousedown', { bubbles: true }));
    option.click();
    return true;
  }, optionText);
  if (!clicked) {
    await page.keyboard.press('ArrowDown');
    await page.keyboard.press('Enter');
  }
  await wait(900);
};

// Design: Ctrl+K mở document model, gắn create + edit form, Save.
await clickText('Design');
await page.keyboard.down('Control');
await page.keyboard.press('k');
await page.keyboard.up('Control');
await wait(1200);
await page.type('input[aria-label="Quick Search"]', modelName);
await wait(1500);
await page.keyboard.press('Enter');
await wait(2500);
let text = await bodyText();
check('document model editor mở', text.includes('Create form')
  && text.includes('Edit form') && text.includes(modelKey));
await pickSelect('Create form', formKey);
await page.click('input[aria-label="Name"]');
await wait(700);
await pickSelect('Edit form', formKey);
await clickText('Save');
text = await bodyText();
check('deploy model v1 + create/edit form đã chọn', /v1/.test(text)
  && text.split(formKey).length >= 3, text.slice(0, 300));
await page.screenshot({ path: `${OUT}01-document-model-editor.png`, fullPage: true });

// Work > Documents > Personal > file: gắn content type, metadata form.
await clickText('Work');
await clickText('Documents');
await clickText('Personal');
await clickText(fileName);
text = await bodyText();
check('drawer metadata mở', text.includes('Content type'));
await pickSelect('Content type', modelName);
await wait(1800);
text = await bodyText();
check('metadata form render (Đối tác/Giá trị)',
  text.includes('Đối tác') && text.includes('Giá trị'));
await page.screenshot({ path: `${OUT}02-metadata-form.png`, fullPage: true });

// Required chặn save khi chưa nhập Đối tác.
await page.evaluate(() => {
  const save = [...document.querySelectorAll('.ant-drawer button')]
    .find((b) => b.textContent.trim() === 'Save');
  save?.click();
});
await wait(1500);
text = await bodyText();
check('required chặn save', /Đối tác|required|bắt buộc/i.test(text)
  && text.includes('Metadata'));

// Nhập metadata rồi lưu.
const metaInputs = await page.$$('.doc-metadata-form input');
await metaInputs[0].click();
await page.keyboard.type('ACME Corp');
await metaInputs[1].click();
await page.keyboard.type('5000');
await wait(800);
await page.evaluate(() => {
  const save = [...document.querySelectorAll('.ant-drawer button')]
    .find((b) => b.textContent.trim() === 'Save');
  save?.click();
});
await wait(2200);

// Đóng drawer, mở lại: metadata + type còn nguyên.
await page.keyboard.press('Escape');
await wait(1000);
await clickText(fileName);
await wait(2200);
const reopened = await page.evaluate(() => {
  const inputs = [...document.querySelectorAll('.doc-metadata-form input')]
    .map((i) => i.value);
  return { inputs, text: document.body.innerText };
});
check('mở lại thấy metadata đã lưu',
  reopened.inputs.includes('ACME Corp') && reopened.text.includes(modelName),
  JSON.stringify(reopened.inputs));
await page.screenshot({ path: `${OUT}03-metadata-saved.png`, fullPage: true });

// Mobile 390: drawer không tràn ngang.
await page.setViewport({ width: 390, height: 844 });
await wait(1200);
const overflow = await page.evaluate(() =>
  document.documentElement.scrollWidth - document.documentElement.clientWidth);
check('mobile 390 overflow 0', overflow <= 0, `overflow=${overflow}`);
await page.screenshot({ path: `${OUT}04-metadata-mobile-390.png`, fullPage: true });

check('pageerror 0', pageerrors === 0, `pageerrors=${pageerrors}`);
await browser.close();
console.log(failures === 0 ? 'ALL PASS' : `${failures} FAIL`);
process.exit(failures === 0 ? 0 : 1);
