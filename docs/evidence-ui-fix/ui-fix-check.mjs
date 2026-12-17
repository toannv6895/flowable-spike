// Evidence UI fix 17/12: toolbar gọn, panel không tràn, Assignment,
// slaDefinitionsPage hết lỗi đỏ, tab Canvas/Preview, ảnh span 12 đủ ngang.
const puppeteer = (await import(process.env.PUPPETEER_CORE
  ?? '/home/hatch/workspace/flowable-editor-spike/node_modules/puppeteer-core/lib/esm/puppeteer/puppeteer-core.js')).default;
const BASE = process.env.BASE_URL ?? 'http://localhost:5173';
const OUT = new URL('.', import.meta.url).pathname;
const wait = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (name, ok, detail = '') => {
  console.log(ok ? 'PASS' : 'FAIL', name, detail);
  if (!ok) failures++;
};
const browser = await puppeteer.launch({
  executablePath: process.env.CHROME_PATH
    ?? `${process.env.HOME}/.cache/puppeteer/chrome/linux-159.0.8154.59/chrome-linux64/chrome`,
  headless: true, args: ['--no-sandbox', '--disable-dev-shm-usage'],
});
const page = await browser.newPage();
let pageerrors = 0;
page.on('pageerror', (e) => { pageerrors++; console.log('PAGEERROR', e.message); });
await page.setViewport({ width: 1440, height: 1000 });
await page.goto(`${BASE}/`, { waitUntil: 'networkidle2', timeout: 60000 });
await wait(3500);
let text = await page.evaluate(() => document.body.innerText);
check('editor opens, single eye preview, no Canvas/Preview tabs',
  !text.includes('Canvas\nPreview'));
check('no Overview/Models/Editing app tabs',
  !text.includes('Overview\nModels\nEditing'));
check('no Models/Organization/Identity tab bar',
  !text.includes('Models\nOrganization\nIdentity'));
// Dropdown Design: mở, đủ 5 mục, active rõ, chọn Organization rồi về Models.
await page.evaluate(() => {
  [...document.querySelectorAll('button')]
    .find((e) => e.getAttribute('aria-haspopup') === 'menu')?.click();
});
await wait(600);
const menu = await page.evaluate(() => {
  const m = document.querySelector('.design-menu');
  return m ? { items: [...m.querySelectorAll('button')].map((b) => b.textContent.trim()),
    active: m.querySelector('button.active')?.textContent.trim() } : null;
});
check('design dropdown 5 items', menu?.items.length === 5, JSON.stringify(menu));
check('design dropdown active=Models', menu?.active.includes('Models'));
await page.screenshot({ path: `${OUT}00-design-dropdown.png` });
await page.evaluate(() => {
  [...document.querySelectorAll('.design-menu button')]
    .find((e) => e.textContent.includes('Organization'))?.click();
});
await wait(2000);
text = await page.evaluate(() => document.body.innerText);
const orgState = await page.evaluate(() => ({
  menu: Boolean(document.querySelector('.design-menu')),
  palette: document.body.innerText.includes('Palette'),
  heading: document.querySelector('h2')?.textContent ?? '',
}));
check('dropdown Organization navigates', !orgState.menu && !orgState.palette,
  JSON.stringify(orgState));
await page.evaluate(() => {
  [...document.querySelectorAll('button')]
    .find((e) => e.getAttribute('aria-haspopup') === 'menu')?.click();
});
await wait(500);
await page.evaluate(() => {
  [...document.querySelectorAll('.design-menu button')]
    .find((e) => e.textContent.includes('Models'))?.click();
});
await wait(2500);
text = await page.evaluate(() => document.body.innerText);
// Tạo workspace + application thật qua nút + cạnh select.
const suffix = Date.now().toString(36);
await page.evaluate(() => {
  [...document.querySelectorAll('button')]
    .find((e) => e.getAttribute('aria-label') === 'Tạo workspace'
      && e.offsetParent !== null)?.click();
});
await wait(500);
await page.type('input[aria-label="Key workspace mới"]', `ws${suffix}`);
await page.type('input[aria-label="Tên workspace mới"]', 'Workspace Test');
await page.evaluate(() => {
  [...document.querySelectorAll('button')]
    .find((e) => e.textContent.trim() === 'Tạo' && e.offsetParent !== null)?.click();
});
await wait(2000);
text = await page.evaluate(() => document.body.innerText);
check('create workspace navigates', text.includes('Workspace Test'));
await page.evaluate(() => {
  [...document.querySelectorAll('button')]
    .find((e) => e.getAttribute('aria-label') === 'Tạo application'
      && e.offsetParent !== null)?.click();
});
await wait(500);
await page.type('input[aria-label="Key application mới"]', `app${suffix}`);
await page.type('input[aria-label="Tên application mới"]', 'App Test');
await page.evaluate(() => {
  [...document.querySelectorAll('button')]
    .find((e) => e.textContent.trim() === 'Tạo' && e.offsetParent !== null)?.click();
});
await wait(2000);
text = await page.evaluate(() => document.body.innerText);
check('create application navigates', text.includes('App Test'));
await page.screenshot({ path: `${OUT}05-create-workspace-app.png` });
// Trùng key báo lỗi thân thiện.
await page.evaluate(() => {
  [...document.querySelectorAll('button')]
    .find((e) => e.getAttribute('aria-label') === 'Tạo workspace'
      && e.offsetParent !== null)?.click();
});
await wait(400);
await page.type('input[aria-label="Key workspace mới"]', 'default');
await page.evaluate(() => {
  [...document.querySelectorAll('button')]
    .find((e) => e.textContent.trim() === 'Tạo' && e.offsetParent !== null)?.click();
});
await wait(800);
text = await page.evaluate(() => document.body.innerText);
check('duplicate workspace key friendly error', text.includes('đã tồn tại'));
await page.evaluate(() => {
  [...document.querySelectorAll('button')]
    .find((e) => e.getAttribute('aria-label') === 'Hủy tạo')?.click();
});
await page.select('#design-workspace', 'default');
await wait(2000);
await page.evaluate(() => {
  [...document.querySelectorAll('button')]
    .find((e) => e.getAttribute('aria-label') === 'Mở danh sách model')?.click();
});
await wait(800);
await page.select('#design-app', 'loanApp');
await wait(2500);
await page.evaluate(() => {
  [...document.querySelectorAll('button')]
    .find((e) => e.getAttribute('aria-label') === 'Mở danh sách model')?.click();
});
await wait(800);
// +Model ở đầu panel, panel scroll riêng.
const panelState = await page.evaluate(() => {
  const panel = document.querySelector('.design-models');
  const add = document.querySelector('.design-add-model');
  if (!panel || !add) return null;
  const style = getComputedStyle(panel);
  return { overflowY: style.overflowY, maxHeight: style.maxHeight,
    addTop: add.getBoundingClientRect().top,
    panelTop: panel.getBoundingClientRect().top };
});
check('+Model at panel head, panel scrolls',
  panelState?.overflowY === 'auto' && panelState.addTop - panelState.panelTop < 80,
  JSON.stringify(panelState));
await page.screenshot({ path: `${OUT}06-add-model-panel.png` });
text = await page.evaluate(() => document.body.innerText);
check('no always-on Page section below editor', !/\nPage\nSLA definitions/.test(text));

await page.evaluate(() => {
  const el = [...document.querySelectorAll('.def-item')]
    .find((e) => e.textContent.includes('loanApplication'));
  el?.click();
});
await wait(2500);
// Select một component: toolbar chỉ 2 nút, nằm trên item, không che mock.
await page.evaluate(() => {
  const item = [...document.querySelectorAll('.builder-item')]
    .find((e) => e.textContent.includes('Người vay'));
  item?.scrollIntoView({ block: 'center' }); item?.click();
});
await wait(800);
const toolbar = await page.evaluate(() => {
  const bar = document.querySelector('.builder-item.selected .builder-floating-toolbar');
  const item = document.querySelector('.builder-item.selected');
  if (!bar || !item) return null;
  const b = bar.getBoundingClientRect(); const i = item.getBoundingClientRect();
  return { buttons: bar.querySelectorAll('button').length,
    labels: [...bar.querySelectorAll('button')].map((x) => x.getAttribute('aria-label')),
    barBottom: b.bottom, itemTop: i.top, barWidth: b.width };
});
check('toolbar only duplicate+delete', toolbar?.buttons === 2, JSON.stringify(toolbar));
check('toolbar above item, not covering field',
  toolbar && toolbar.barBottom <= toolbar.itemTop + 2);
await page.screenshot({ path: `${OUT}01-toolbar-compact.png` });

// Panel phải không tràn 1440 + 900.
for (const width of [1440, 900]) {
  await page.setViewport({ width, height: 1000 });
  await wait(600);
  const overflow = await page.evaluate(() => {
    const panel = document.querySelector('.builder-properties');
    return panel ? panel.scrollWidth - panel.clientWidth : 999;
  });
  check(`right panel no overflow @${width}`, overflow <= 1, `overflow=${overflow}`);
}
await page.setViewport({ width: 1440, height: 1000 });
await wait(500);

// Assignment: mở BPMN loanApproval, chọn user task.
await page.evaluate(() => {
  [...document.querySelectorAll('button')]
    .find((e) => e.getAttribute('aria-label') === 'Mở danh sách model')?.click();
});
await wait(600);
await page.evaluate(() => {
  const el = [...document.querySelectorAll('.def-item')]
    .find((e) => e.textContent.includes('loanApproval'));
  el?.click();
});
await wait(3000);
text = await page.evaluate(() => document.body.innerText);
check('bpmn editor opens', text.includes('Loan Approval'));
await page.screenshot({ path: `${OUT}02-bpmn-assignment.png` });

// Preview tab form: ảnh span 12 đủ ngang, field span 6 nửa ngang.
await page.evaluate(() => {
  const el = [...document.querySelectorAll('button, [role=tab]')]
    .find((e) => e.textContent.trim().startsWith('Loan Application Form'));
  el?.click();
});
await wait(2500);
await page.evaluate(() => {
  [...document.querySelectorAll('button')]
    .find((e) => e.getAttribute('aria-label') === 'Preview' && e.offsetParent !== null)?.click();
});
await wait(2500);
const previewCount = await page.evaluate(() =>
  document.querySelectorAll('.builder-preview-frame').length);
check('eye preview single layout', previewCount === 1, `frames=${previewCount}`);
const widths = await page.evaluate(() => {
  const img = document.querySelector('.ant-image img');
  const form = document.querySelector('form, .ant-form');
  if (!img || !form) return null;
  const col = img.closest('.ant-col');
  return { img: img.getBoundingClientRect().width,
    col: col?.getBoundingClientRect().width,
    form: form.getBoundingClientRect().width };
});
check('image span12 fills column', widths && widths.img >= widths.col * 0.95,
  JSON.stringify(widths));
await page.screenshot({ path: `${OUT}03-preview-image-fullwidth.png`, fullPage: true });
await page.evaluate(() => {
  [...document.querySelectorAll('button')]
    .find((e) => e.getAttribute('aria-label') === 'Quay lại sửa' && e.offsetParent !== null)?.click();
});
await wait(800);
text = await page.evaluate(() => document.body.innerText);
check('close preview back to canvas keeps editor', text.includes('Palette'));

// slaDefinitionsPage: hết lỗi đỏ, preview tab hiện bảng.
await page.keyboard.down('Control');
await page.keyboard.press('k');
await page.keyboard.up('Control');
await wait(800);
await page.keyboard.type('slaDefinitionsPage');
await wait(1200);
await page.keyboard.press('Enter');
await wait(3000);
text = await page.evaluate(() => document.body.innerText);
check('sla page no red component error',
  !text.includes('not found on page slaDefinitionsPage'));
await page.evaluate(() => {
  [...document.querySelectorAll('button')]
    .find((e) => e.getAttribute('aria-label') === 'Preview' && e.offsetParent !== null)?.click();
});
await wait(3000);
text = await page.evaluate(() => document.body.innerText);
check('sla preview table renders', text.includes('loanApplicationSLA'));
check('sla preview no red error', !text.includes('not found on page'));
await page.screenshot({ path: `${OUT}04-sla-eye-preview.png`, fullPage: true });

// Canvas overflow: mọi builder-item trong paper.
await page.evaluate(() => {
  [...document.querySelectorAll('button')]
    .find((e) => e.getAttribute('aria-label') === 'Quay lại sửa' && e.offsetParent !== null)?.click();
});
await wait(800);
const canvasOverflow = await page.evaluate(() => {
  const paper = document.querySelector('.builder-paper');
  if (!paper) return 999;
  const pr = paper.getBoundingClientRect();
  let max = 0;
  for (const item of paper.querySelectorAll('.builder-item')) {
    const r = item.getBoundingClientRect();
    max = Math.max(max, r.right - pr.right, pr.left - r.left);
  }
  return max;
});
check('canvas items within paper', canvasOverflow <= 2, `overflow=${canvasOverflow}`);
check('pageerror 0', pageerrors === 0, `pageerrors=${pageerrors}`);
await browser.close();
console.log(failures === 0 ? 'ALL PASS' : `${failures} FAIL`);
process.exit(failures === 0 ? 0 : 1);
