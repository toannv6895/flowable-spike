// Browser verify DOC-06 (2026-12-18): builder cấu hình attachment
// multi + require content model -> runtime preview: submit thiếu file
// bị chặn, sai extension bị chặn, upload 2 file + chọn type + metadata
// -> submit thành công -> gallery hiện file -> mobile 390.
// Chạy: PUPPETEER_CORE=~/workspace/flowable-editor-spike/node_modules/puppeteer-core/lib/esm/puppeteer/puppeteer-core.js node attachment-check.mjs
// Cần backend 8080 + vite 5173 đang chạy.
import { writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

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
const formKey = `attachForm${stamp}`;
const formName = `Attach Form ${stamp}`;
const modelKey = `loanContract${stamp}`;
const modelName = `Loan Contract ${stamp}`;
const metaFormKey = `contractMeta${stamp}`;

// Seed: metadata form + document model (create/edit form) + design form
// model + form definition (file plain + gallery contentQuery).
const seed = await page.evaluate(async (args) => {
  const headers = { 'X-Tenant': 'default', 'X-User': 'olivia',
    'X-Groups': 'access-forms,access-slas,access-events,access-channels,approvers' };
  const json = { ...headers, 'Content-Type': 'application/json' };
  const meta = await fetch(`/api/forms/${args.metaFormKey}`, {
    method: 'PUT', headers: json,
    body: JSON.stringify({
      key: args.metaFormKey, name: { vi: 'Metadata hợp đồng', en: 'Contract metadata' },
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
  const model = await fetch(`/api/platform-api/document-models/${args.modelKey}`, {
    method: 'PUT', headers: json,
    body: JSON.stringify({ name: args.modelName,
      createFormKey: args.metaFormKey, editFormKey: args.metaFormKey }),
  });
  const design = await fetch('/api/design/models', {
    method: 'POST', headers: json,
    body: JSON.stringify({ key: args.formKey, name: args.formName,
      type: 'form', workspaceKey: 'default', appKey: 'loanApp' }),
  });
  const form = await fetch(`/api/forms/${args.formKey}`, {
    method: 'PUT', headers: json,
    body: JSON.stringify({
      key: args.formKey, name: { vi: args.formName, en: args.formName },
      components: [
        { id: 'docs', type: 'file', variable: 'docs', required: true,
          label: { vi: 'Hồ sơ đính kèm', en: 'Attachments' } },
        { id: 'gallery', type: 'documentGallery',
          label: { vi: 'Thư viện hồ sơ', en: 'Document library' },
          previewType: 'gallery', openDocument: true,
          contentQuery: { scopeType: 'user',
            definitionKeys: [args.modelKey] } },
      ],
      outcomes: [{ value: 'submit', primary: true,
        label: { vi: 'Gửi', en: 'Submit' } }],
    }),
  });
  return { meta: meta.status, model: model.status,
    design: design.status, form: form.status };
}, { formKey, formName, modelKey, modelName, metaFormKey });
check('seed meta/model/design/form',
  seed.meta === 200 && seed.form === 200
  && (seed.model === 200 || seed.model === 201)
  && (seed.design === 200 || seed.design === 201), JSON.stringify(seed));

const clickText = async (label) => {
  await page.evaluate((text) => {
    const el = [...document.querySelectorAll('button,a,[role=tab],li,span,div')]
      .filter((e) => e.textContent.trim() === text)
      .sort((a, b) => a.children.length - b.children.length)[0];
    el?.click();
  }, label);
  await wait(1800);
};
const bodyText = () => page.evaluate(() => document.body.innerText);
const waitText = async (needle, timeout = 15000) => {
  try {
    await page.waitForFunction(
      (text) => document.body.innerText.includes(text),
      { timeout }, needle);
    return true;
  } catch { return false; }
};

// Builder: Design Ctrl+K mở form, chọn file component, cấu hình.
await clickText('Design');
await page.keyboard.down('Control');
await page.keyboard.press('k');
await page.keyboard.up('Control');
await wait(1200);
await page.type('input[aria-label="Quick Search"]', formName);
await wait(1500);
await page.keyboard.press('Enter');
await wait(3000);
let text = await bodyText();
check('builder mở form', text.includes(formKey) && text.includes('Hồ sơ đính kèm'));
await page.evaluate(() => {
  const el = [...document.querySelectorAll('div,span,button')]
    .filter((e) => e.textContent.trim().startsWith('Hồ sơ đính kèm'))
    .sort((a, b) => a.textContent.length - b.textContent.length)[0];
  el?.click();
});
await wait(1500);
check('props attachment hiện', await waitText('Nhiều tệp', 5000));
const setCheck = async (ariaLabel, wanted = true) => {
  await page.evaluate(({ ariaLabel: label, wanted: want }) => {
    const input = document.querySelector(`input[aria-label="${label}"]`);
    if (input && input.checked !== want) input.click();
  }, { ariaLabel, wanted });
  await wait(700);
};
await setCheck('Nhiều tệp');
await setCheck('Loại tài liệu');
await setCheck('Bắt buộc loại');
await setCheck(`Loại được phép: ${modelName}`);
const setInput = async (selector, value) => {
  await page.click(selector, { clickCount: 3 });
  await page.keyboard.type(value);
  await page.keyboard.press('Tab');
  await wait(500);
};
await setInput('#prop-minfiles', '2');
await setInput('#prop-maxfiles', '3');
await setInput('#prop-extensions', 'pdf, png');
await page.select('#prop-preview', 'gallery');
await wait(800);
await page.screenshot({ path: `${OUT}01-builder.png`, fullPage: true });
await clickText('Deploy');
check('deploy thành công', await waitText('Đã deploy', 15000),
  (await bodyText()).slice(0, 200));

// Runtime preview.
await page.evaluate(() => {
  document.querySelector('button[aria-label="Preview"]')?.click();
});
await wait(2500);
text = await bodyText();
check('runtime attachment + gallery hiện',
  text.includes('Tải tệp lên') && text.includes('Thư viện hồ sơ'));

// Submit thiếu file -> lỗi min.
await clickText('Gửi');
check('submit thiếu file bị chặn', await waitText('ít nhất 2', 8000));

// Sai extension -> lỗi rõ field.
const exePath = join(tmpdir(), `bad-${stamp}.exe`);
writeFileSync(exePath, 'MZ not a document');
const fileInput = await page.$(
  '[data-testid="attachment-field"] input[type="file"]');
await fileInput.uploadFile(exePath);
check('sai extension bị chặn', await waitText('không đúng loại', 8000));

// Upload pdf + png: metadata modal từng file.
const pdfPath = join(tmpdir(), `hop-dong-${stamp}.pdf`);
writeFileSync(pdfPath, [
  '%PDF-1.4',
  '1 0 obj<</Type/Catalog/Pages 2 0 R>>endobj',
  '2 0 obj<</Type/Pages/Kids[3 0 R]/Count 1>>endobj',
  '3 0 obj<</Type/Page/Parent 2 0 R/MediaBox[0 0 300 200]'
    + '/Contents 4 0 R/Resources<</Font<</F1 5 0 R>>>>>>endobj',
  '4 0 obj<</Length 44>>stream',
  'BT /F1 18 Tf 30 110 Td (Hop dong) Tj ET',
  'endstream endobj',
  '5 0 obj<</Type/Font/Subtype/Type1/BaseFont/Helvetica>>endobj',
  'trailer<</Root 1 0 R>>',
  '%%EOF',
].join('\n'));
const pngPath = join(tmpdir(), `anh-${stamp}.png`);
writeFileSync(pngPath, Buffer.from(
  'iVBORw0KGgoAAAANSUhEUgAAAEAAAABACAIAAAAlC+aJAAAAeklEQVR4nO3PUQkAIBTAwFfGZMa3hCH8OITBAtxm7fN1wwUNaEEDWtCAFjSgBQ1oQQNa0IAWNKAFDWhBA1rQgBY0oAUNaEEDWtCAFjSgBQ1oQQNa0IAWNKAFDWhBA1rQgBY0oAUNaEEDWtCAFjSgBQ1oQQNa0IAWPHYBmGYxWlLxJbIAAAAASUVORK5CYII=',
  'base64'));
await fileInput.uploadFile(pdfPath, pngPath);

const fillMetadata = async (counterparty, screenshot) => {
  try {
    await page.waitForSelector('[data-testid="attachment-metadata"]',
      { timeout: 10000 });
  } catch { return false; }
  await wait(900);
  // Chọn content type (chỉ model được phép hiện trong select).
  const alreadySelected = await page.evaluate((name) =>
    document.querySelector('[data-testid="attachment-metadata"]')
      ?.innerText.includes(name), modelName);
  const selectInput = await page.$(
    '[data-testid="attachment-metadata"] input[aria-label="Loại tài liệu"]');
  if (!alreadySelected) await selectInput.click();
  await wait(800);
  if (!alreadySelected) {
    await page.evaluate((name) => {
      const option = [...document.querySelectorAll(
        '.ant-select-dropdown:not(.ant-select-dropdown-hidden) .ant-select-item-option')]
        .find((e) => e.textContent.includes(name));
      option?.dispatchEvent(new MouseEvent('mousedown', { bubbles: true }));
      option?.click();
    }, modelName);
  }
  await wait(1500);
  const hasForm = await waitText('Đối tác', 8000);
  if (screenshot) {
    await page.screenshot({ path: `${OUT}03-metadata.png`, fullPage: true });
  }
  const inputs = await page.$$(
    '[data-testid="attachment-metadata"] input:not([aria-label="Loại tài liệu"])');
  if (inputs.length > 0) {
    await inputs[0].click();
    await page.keyboard.type(counterparty);
  }
  await wait(500);
  await page.evaluate(() => {
    const ok = [...document.querySelectorAll('.ant-modal button')]
      .find((b) => b.textContent.trim() === 'Tải lên');
    ok?.click();
  });
  await wait(2500);
  return hasForm;
};
check('metadata modal file 1 (type + form)', await fillMetadata('ACME Corp', true));
check('metadata modal file 2', await fillMetadata('Beta Ltd', false));
text = await bodyText();
check('2 file hiện preview + type',
  text.includes(`hop-dong-${stamp}.pdf`) && text.includes(`anh-${stamp}.png`)
  && text.includes(modelName));
await page.screenshot({ path: `${OUT}02-runtime-upload.png`, fullPage: true });

// Submit thành công, variable mảng 2 reference kèm definitionKey.
await clickText('Gửi');
const submitted = await waitText('Đã submit', 15000);
text = await bodyText();
check('submit thành công', submitted);
check('variable mảng + definitionKey',
  text.includes('"docs"') && text.includes(modelKey)
  && text.includes(`hop-dong-${stamp}.pdf`));

// Gallery query hiện file đã upload (scope user + definitionKeys).
await page.evaluate(() => {
  document.querySelector('[data-testid="document-gallery"]')
    ?.scrollIntoView();
});
await wait(2500);
const galleryText = await page.evaluate(() =>
  document.querySelector('[data-testid="document-gallery"]')?.innerText ?? '');
check('gallery hiện file', galleryText.includes(`hop-dong-${stamp}.pdf`)
  && galleryText.includes(`anh-${stamp}.png`), galleryText.slice(0, 200));
await page.screenshot({ path: `${OUT}04-gallery.png`, fullPage: true });

// Mobile 390 không tràn ngang.
await page.setViewport({ width: 390, height: 844 });
await wait(1200);
const overflow = await page.evaluate(() =>
  document.documentElement.scrollWidth - document.documentElement.clientWidth);
check('mobile 390 overflow 0', overflow <= 0, `overflow=${overflow}`);
await page.screenshot({ path: `${OUT}05-mobile-390.png`, fullPage: true });

check('pageerror 0', pageerrors === 0, `pageerrors=${pageerrors}`);
await browser.close();
console.log(failures === 0 ? 'ALL PASS' : `${failures} FAIL`);
process.exit(failures === 0 ? 0 : 1);
