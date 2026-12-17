// Regression check: mọi component trên canvas Design (Form + Page) phải nằm
// gọn trong lưới 12 cột, không tràn/clip rìa phải — kể cả container lồng
// (panel/tabs/wizard/accordion/modal/subform/masterDetail), label dài không
// khoảng trắng, span/offset đa dạng, viewport hẹp và zoom Fit/100%.
//
// Chạy: backend 8080 + frontend preview 5173 đang chạy, rồi
//   PUPPETEER_CORE=<path puppeteer-core> node canvas-overflow-check.mjs
// Script tự seed page/form ma trận qua API (idempotent theo key), mở Design,
// đo bounding box từng .builder-item so với canvas, chụp screenshot,
// exit 1 nếu có component tràn quá dung sai 2px hoặc pageerror > 0.
const puppeteer = (await import(process.env.PUPPETEER_CORE ?? 'puppeteer-core')).default;

const BASE = process.env.BASE_URL ?? 'http://localhost:5173';
const API = process.env.API_URL ?? 'http://localhost:8080';
const OUT = new URL('.', import.meta.url).pathname;
const HEADERS = {
  'Content-Type': 'application/json',
  'X-User': 'olivia', 'X-Tenant': 'default',
  'X-Groups': 'admin,access-forms,access-design',
};
const LONG = 'NhãnRấtDàiKhôngCóKhoảngTrắngĐểKiểmTraTrànCanvas0123456789ABCDEF';
let seq = 0;
const c = (type, span, extra = {}) => ({
  id: `${type}${seq++}`, type, span,
  label: { vi: `${type} ${LONG}`, en: `${type} ${LONG}` },
  variable: `${type}Var${seq}`, ...extra,
});
const opts = { datasource: { type: 'static', options: [
  { label: 'Một lựa chọn rất dài không khoảng trắng ABCDEFGHIJKLMNOP', value: 'a' },
  { label: 'B', value: 'b' }] } };
const cols = Array.from({ length: 10 }, (_, i) => ({
  name: `col${i}`, label: `CộtSố${i}RấtDàiKhôngKhoảngTrắng`, width: 180,
}));

function matrixComponents(page) {
  seq = 0;
  const list = [
    c('heading', 12), c('text', 6), c('number', 3), c('date', 3),
    c('textarea', 8), c('password', 4), c('richText', 6), c('slider', 6),
    c('select', 4, opts), c('multiSelect', 4, opts), c('radio', 4, opts),
    c('checkboxGroup', 6, opts), c('checkbox', 3), c('switch', 3),
    c('person', 6), c('userPicker', 6), c('groupOfPeople', 12),
    c('file', 6), c('signature', 6),
    c('label', 4), c('textDisplay', 4), c('badge', 4, { text: LONG }),
    c('alert', 12, { text: LONG }), c('progress', 6, { value: 70 }),
    c('image', 6, { src: '/placeholder.png' }), c('divider', 12), c('blankSpace', 3),
    c('validationPanel', 9), c('chart', 6, { chartType: 'bar', data: [{ label: 'A', value: 3 }] }), c('iframe', 6, { src: '/about' }),
    c('button', 3), c('link', 3, { href: '/work' }), c('actionButton', 3, { action: { kind: 'script', script: "status = 'done'" } }),
    c('expressionButton', 3, { expression: "status = 'done'" }), c('serviceButton', 6, { action: { kind: 'service', serviceKey: 'demo', operationKey: 'ping' } }),
    c('createInstanceButton', 6, { instanceKind: 'case', definitionKey: 'loanCaseSample' }),
    c('taskList', 6), c('processList', 6), c('caseList', 6), c('list', 6),
    c('textList', 6), c('attachmentList', 6), c('imageGallery', 6),
    c('documentGallery', 6), c('pdfViewer', 6), c('queryTable', 12, { query: { source: 'dataObject', definitionKey: 'demo', filters: [] }, columns: cols }),
    c('dataObjectSelect', 6, { definitionKey: 'demo' }), c('dataObjectTable', 12, { definitionKey: 'demo', columns: cols }),
    c('serviceModelSelect', 6, { datasource: { type: 'serviceRegistry', serviceKey: 'demo', operationKey: 'list' } }), c('serviceModelTable', 12, { datasource: { type: 'serviceRegistry', serviceKey: 'demo', operationKey: 'list' }, columns: cols }),
    // offset + span đa dạng
    { ...c('text', 4), offset: 4 }, { ...c('number', 4), offset: 0 },
    // container lồng 2-3 cấp
    c('panel', 12, { components: [
      c('text', 6), c('select', 6, opts),
      c('subform', 12, { repeat: true, components: [c('text', 8), c('number', 4)] }),
    ] }),
    c('tabs', 12, { tabs: [
      { label: { vi: 'TabMộtRấtDài', en: 'TabOne' }, components: [
        c('chart', 6, { chartType: 'bar', data: [{ label: 'A', value: 3 }] }), c('text', 6),
        c('panel', 12, { components: [c('textarea', 12)] }),
      ] },
      { label: { vi: 'TabHai', en: 'TabTwo' }, components: [c('taskList', 12)] },
    ] }),
    c('accordion', 12, { sections: [
      { label: { vi: 'MụcMột', en: 'SectionOne' }, components: [c('text', 6), c('date', 6)] },
    ] }),
    c('wizard', 12, { steps: [
      { label: { vi: 'BướcMột', en: 'StepOne' }, components: [c('text', 12)] },
      { label: { vi: 'BướcHai', en: 'StepTwo' }, components: [c('number', 6)] },
    ] }),
    c('modal', 6, { components: [c('text', 12)] }),
    c('subform', 6, { repeat: true, components: [c('text', 12)] }),
    c('masterDetail', 12, { detailComponents: [c('text', 6), c('number', 6)] }),
  ];
  if (page) {
    list.push(
      c('kpi', 4, { aggregate: 'count', pageDatasource: { type: 'tasks' } }),
      c('datatable', 12, { pageDatasource: { type: 'slaDefinitions' }, columns: cols,
        groupBy: 'slaType', selectable: 'multiple', showTotal: true }),
      c('scopeDetail', 12),
    );
  } else {
    list.push(c('userEventListenerButton', 6, { planItemDefinitionId: 'listener1' }));
  }
  return list;
}

async function api(path, body) {
  const res = await fetch(`${API}${path}`, {
    method: 'POST', headers: HEADERS, body: JSON.stringify(body),
  });
  const text = await res.text();
  console.log(path, res.status, res.ok ? '' : text.slice(0, 2000));
  return res.ok;
}

async function seed() {
  await api('/api/pages', {
    key: 'canvasMatrixPage', modelType: 'page', schemaVersion: 2,
    name: { vi: 'Canvas Matrix Page', en: 'Canvas Matrix Page' },
    outcomes: [], components: matrixComponents(true),
  });
  await api('/api/forms', {
    key: 'canvasMatrixForm',
    name: { vi: 'Canvas Matrix Form', en: 'Canvas Matrix Form' },
    outcomes: [], components: matrixComponents(false),
  });
  for (const [type, key, name] of [
    ['page', 'canvasMatrixPage', 'Canvas Matrix Page'],
    ['form', 'canvasMatrixForm', 'Canvas Matrix Form'],
  ]) {
    await api('/api/design/models', {
      key, name, type, workspaceKey: 'default', appKey: 'loanApp', refKey: key,
    });
  }
}

const exe = process.env.CHROME_PATH
  ?? `${process.env.HOME}/.cache/puppeteer/chrome/linux-159.0.8154.59/chrome-linux64/chrome`;
await seed();
const browser = await puppeteer.launch({
  executablePath: exe, headless: true,
  args: ['--no-sandbox', '--disable-dev-shm-usage'],
});
const page = await browser.newPage();
let pageerrors = 0;
page.on('pageerror', (e) => { pageerrors++; console.log('PAGEERROR', e.message); });

async function clickText(text) {
  const ok = await page.evaluate((t) => {
    const els = [...document.querySelectorAll('button, a, [role=button], .def-item, li, div')];
    const el = els.filter((e) => e.textContent?.trim().startsWith(t))
      .sort((a, b) => a.textContent.length - b.textContent.length)[0];
    if (!el) return false;
    el.scrollIntoView(); el.click(); return true;
  }, text);
  await new Promise((r) => setTimeout(r, 2500));
  return ok;
}

async function measure(label) {
  const report = await page.evaluate(() => {
    const canvas = [...document.querySelectorAll('.builder-canvas')]
      .find((e) => e.getBoundingClientRect().width > 0);
    if (!canvas) return { error: 'no visible canvas' };
    const cr = canvas.getBoundingClientRect();
    const bad = [];
    let count = 0;
    for (const el of canvas.querySelectorAll('.builder-item')) {
      const r = el.getBoundingClientRect();
      if (r.width === 0) continue;
      count++;
      if (r.right > cr.right + 2 || r.left < cr.left - 2) {
        bad.push({ title: el.getAttribute('title'),
          overflowRight: Math.round(r.right - cr.right),
          overflowLeft: Math.round(cr.left - r.left) });
      }
    }
    const badScroll = [...canvas.querySelectorAll('*')]
      .filter((el) => { const r = el.getBoundingClientRect();
        return r.width > 0 && (r.right > cr.right + 2 || r.left < cr.left - 2); })
      .slice(0, 12)
      .map((el) => ({ cls: el.className?.toString().slice(0, 60),
        text: el.textContent?.slice(0, 40),
        right: Math.round(el.getBoundingClientRect().right - cr.right) }));
    return { badScroll, canvasWidth: Math.round(cr.width),
      scrollW: canvas.scrollWidth, clientW: canvas.clientWidth,
      items: count, bad };
  });
  console.log(label, JSON.stringify(report));
  return report;
}

const results = [];
await page.setViewport({ width: 1440, height: 1000 });
await page.goto(BASE, { waitUntil: 'networkidle2', timeout: 60000 });
await new Promise((r) => setTimeout(r, 2000));
await clickText('Design');
for (const [name, shot] of [
  ['Operations Dashboard Page', '01-seed-dashboard-canvas.png'],
  ['Canvas Matrix Page', '02-matrix-page-canvas.png'],
  ['Canvas Matrix Form', '03-matrix-form-canvas.png'],
]) {
  console.log('open', name, await clickText(name));
  results.push([`${name} desktop Fit`, await measure(`${name} desktop Fit`)]);
  if (name.startsWith('Operations')) {
    const toolbar = await page.evaluate(() => {
      const canvas = [...document.querySelectorAll('.builder-canvas')]
        .find((e) => e.getBoundingClientRect().width > 0);
      const tabs = [...canvas.querySelectorAll('.builder-item')]
        .find((e) => e.getAttribute('title')?.includes('· tabs'));
      tabs.click();
      return new Promise((resolve) => setTimeout(() => {
        const bar = tabs.querySelector('.builder-floating-toolbar');
        const cr = canvas.getBoundingClientRect();
        const br = bar.getBoundingClientRect();
        resolve({ selected: tabs.className.includes('selected'),
          toolbarOverflowRight: Math.round(br.right - cr.right),
          toolbarOverflowLeft: Math.round(cr.left - br.left) });
      }, 400));
    });
    console.log('select tabs + toolbar', JSON.stringify(toolbar));
    if (!toolbar.selected || toolbar.toolbarOverflowRight > 2
        || toolbar.toolbarOverflowLeft > 2) {
      results.push(['toolbar', { error: 'toolbar overflow', bad: [toolbar] }]);
    }
  }
  await page.screenshot({ path: OUT + shot, fullPage: true });
  // zoom 100% rồi về Fit
  await page.evaluate(() => {
    const sel = [...document.querySelectorAll('select[aria-label="Zoom canvas"]')]
      .find((e) => e.getBoundingClientRect().width > 0);
    if (sel) {
      const setter = Object.getOwnPropertyDescriptor(
        HTMLSelectElement.prototype, 'value').set;
      setter.call(sel, '1');
      sel.dispatchEvent(new Event('input', { bubbles: true }));
      sel.dispatchEvent(new Event('change', { bubbles: true }));
    }
  });
  await new Promise((r) => setTimeout(r, 800));
  results.push([`${name} desktop 100%`, await measure(`${name} desktop 100%`)]);
  await page.setViewport({ width: 900, height: 900 });
  await new Promise((r) => setTimeout(r, 800));
  results.push([`${name} narrow 900 Fit`, await measure(`${name} narrow 900 Fit`)]);
  await page.setViewport({ width: 1440, height: 1000 });
  await new Promise((r) => setTimeout(r, 800));
}
console.log('pageerrors', pageerrors);
const failed = results.filter(([, r]) => r.error || (r.bad && r.bad.length > 0)
  || r.scrollW > r.clientW + 2);
console.log(failed.length === 0 && pageerrors === 0
  ? 'PASS canvas overflow matrix' : `FAIL ${failed.length} case tràn`);
await browser.close();
process.exit(failed.length === 0 && pageerrors === 0 ? 0 : 1);
