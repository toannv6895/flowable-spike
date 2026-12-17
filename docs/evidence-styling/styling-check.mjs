// Evidence styling: variant button canvas khớp runtime, style màu/viền,
// theme Workspace App, canvas không tràn. Backend 8080 + preview 5173.
//   PUPPETEER_CORE=<path> node styling-check.mjs
const puppeteer = (await import(process.env.PUPPETEER_CORE ?? 'puppeteer-core')).default;
const BASE = process.env.BASE_URL ?? 'http://localhost:5173';
const API = process.env.API_URL ?? 'http://localhost:8080';
const OUT = new URL('.', import.meta.url).pathname;
const HEADERS = {
  'Content-Type': 'application/json',
  'X-User': 'olivia', 'X-Tenant': 'default',
  'X-Groups': 'admin,access-forms,access-design',
};
const wait = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (name, ok, detail = '') => {
  console.log(ok ? 'PASS' : 'FAIL', name, detail);
  if (!ok) failures++;
};

async function api(method, path, body) {
  const res = await fetch(`${API}${path}`, {
    method, headers: HEADERS,
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  const text = await res.text();
  let json = null;
  try { json = JSON.parse(text); } catch { /* keep null */ }
  console.log(method, path, res.status, res.ok ? '' : text.slice(0, 500));
  return { ok: res.ok, status: res.status, json };
}

await api('POST', '/api/pages', {
  key: 'stylingDemoPage', modelType: 'page', schemaVersion: 2,
  name: { vi: 'Styling Demo Page', en: 'Styling Demo Page' },
  outcomes: [],
  components: [
    { id: 'h1', type: 'heading', span: 12,
      label: { vi: 'Tiêu đề màu cam', en: 'Orange heading' },
      style: { textColor: '#d46b08', align: 'center', styleClass: 'highlight' } },
    { id: 'bPrimary', type: 'createInstanceButton', span: 4,
      label: { vi: 'Tạo case', en: 'Create case' }, variant: 'primary',
      instanceKind: 'case', definitionKey: 'loanCaseSample' },
    { id: 'bDanger', type: 'button', span: 4,
      label: { vi: 'Xóa', en: 'Delete' }, variant: 'danger', size: 'large' },
    { id: 'bDashed', type: 'button', span: 4,
      label: { vi: 'Thêm', en: 'Add' }, variant: 'dashed',
      style: { background: '#f6ffed', borderColor: '#389e0d',
        textColor: '#135200', borderWidth: 2, borderRadius: 16 } },
    { id: 'p1', type: 'panel', span: 12,
      label: { vi: 'Panel nền xanh nhạt', en: 'Light panel' },
      style: { background: '#e6f4ff', borderColor: '#1677ff',
        borderWidth: 2, borderRadius: 12, styleClass: 'card-shadow' },
      components: [
        { id: 't1', type: 'text', span: 6, variable: 'keyword',
          label: { vi: 'Tìm kiếm', en: 'Search' } },
        { id: 'bLink', type: 'button', span: 6,
          label: { vi: 'Liên kết', en: 'Link button' }, variant: 'link' },
      ] },
    { id: 'a1', type: 'alert', span: 12, level: 'success',
      label: { vi: 'Thông báo', en: 'Notice' },
      text: { vi: 'Style áp được', en: 'Style applied' },
      style: { borderColor: '#389e0d', borderWidth: 2 } },
  ],
});
await api('POST', '/api/design/models', {
  key: 'stylingDemoPage', name: 'Styling Demo Page', type: 'page',
  workspaceKey: 'default', appKey: 'loanApp', refKey: 'stylingDemoPage',
});

// Theme green cho loanApp, khôi phục sau khi chụp.
const config = (await api('GET', '/api/design/apps/loanApp/workspace-app')).json;
const originalTheme = config?.theme ?? 'default';
if (config) {
  await api('PUT', '/api/design/apps/loanApp/workspace-app',
    { ...config, theme: 'green' });
}

const exe = process.env.CHROME_PATH
  ?? `${process.env.HOME}/.cache/puppeteer/chrome/linux-159.0.8154.59/chrome-linux64/chrome`;
const browser = await puppeteer.launch({
  executablePath: exe, headless: true,
  args: ['--no-sandbox', '--disable-dev-shm-usage'],
});
const page = await browser.newPage();
let pageerrors = 0;
page.on('pageerror', (e) => { pageerrors++; console.log('PAGEERROR', e.message); });
await page.setViewport({ width: 1440, height: 1000 });

async function clickText(text) {
  const ok = await page.evaluate((t) => {
    const els = [...document.querySelectorAll('button, a, [role=button], .def-item, li, div')];
    const el = els.filter((e) => e.textContent?.trim().startsWith(t))
      .sort((a, b) => a.textContent.length - b.textContent.length)[0];
    if (!el) return false;
    el.scrollIntoView(); el.click(); return true;
  }, text);
  await wait(2500);
  return ok;
}

async function overflow() {
  return page.evaluate(() => {
    const canvas = [...document.querySelectorAll('.builder-canvas')]
      .find((e) => e.getBoundingClientRect().width > 0);
    if (!canvas) return { error: 'no canvas' };
    const cr = canvas.getBoundingClientRect();
    const bad = [...canvas.querySelectorAll('.builder-item')]
      .filter((el) => {
        const r = el.getBoundingClientRect();
        return r.width > 0 && (r.right > cr.right + 2 || r.left < cr.left - 2);
      }).length;
    return { bad, scrollW: canvas.scrollWidth, clientW: canvas.clientWidth };
  });
}

await page.goto(BASE, { waitUntil: 'networkidle2', timeout: 60000 });
await wait(2000);
await clickText('Design');
check('open dashboard', await clickText('Operations Dashboard Page'));
const canvasPrimary = await page.evaluate(() => {
  const mock = [...document.querySelectorAll('.mock-button')]
    .find((e) => e.textContent.includes('Tạo case'));
  return mock ? {
    cls: mock.className,
    bg: getComputedStyle(mock).backgroundColor,
  } : null;
});
console.log('canvas primary', JSON.stringify(canvasPrimary));
check('canvas create-case primary blue',
  canvasPrimary?.cls.includes('mock-button-primary')
    && canvasPrimary?.bg === 'rgb(22, 119, 255)');
const previewPrimary = await page.evaluate(() => {
  const btn = [...document.querySelectorAll('.ant-btn-primary')]
    .find((e) => e.textContent.includes('Tạo case'));
  return btn ? getComputedStyle(btn).backgroundColor : null;
});
check('preview runtime primary blue', previewPrimary === 'rgb(22, 119, 255)',
  String(previewPrimary));
const ov1 = await overflow();
check('dashboard canvas no overflow', ov1.bad === 0 && ov1.scrollW <= ov1.clientW,
  JSON.stringify(ov1));
await page.screenshot({ path: `${OUT}01-design-dashboard-primary.png`, fullPage: true });

check('open styling demo', await clickText('Styling Demo Page'));
const mocks = await page.evaluate(() => [...document.querySelectorAll('.mock-button')]
  .map((e) => ({ text: e.textContent.trim(), cls: e.className,
    bg: getComputedStyle(e).backgroundColor })));
console.log('mocks', JSON.stringify(mocks));
check('danger mock red', mocks.some((m) => m.cls.includes('mock-button-danger')
  && m.bg === 'rgb(255, 77, 79)'));
check('dashed styled mock green bg', mocks.some(
  (m) => m.cls.includes('mock-button-dashed') && m.bg === 'rgb(246, 255, 237)'));
const ov2 = await overflow();
check('styling canvas no overflow', ov2.bad === 0 && ov2.scrollW <= ov2.clientW,
  JSON.stringify(ov2));
await page.screenshot({ path: `${OUT}02-design-styling-canvas.png`, fullPage: true });

// Chọn nút Tạo case -> tab Hiển thị -> đổi variant danger, mock đổi theo.
await page.evaluate(() => {
  const item = [...document.querySelectorAll('.builder-item')]
    .find((e) => e.getAttribute('title')?.includes('createInstanceButton'));
  item?.click();
});
await wait(600);
await clickText('Hiển thị');
await wait(600);
const variantValue = await page.evaluate(
  () => document.querySelector('#prop-variant')?.value);
check('editor variant=primary', variantValue === 'primary', String(variantValue));
await page.select('#prop-variant', 'danger');
await wait(800);
const afterDanger = await page.evaluate(() => {
  const mock = [...document.querySelectorAll('.mock-button')]
    .find((e) => e.textContent.includes('Tạo case'));
  return mock ? mock.className : null;
});
check('editor variant change -> mock danger',
  Boolean(afterDanger?.includes('mock-button-danger')), String(afterDanger));
await page.screenshot({ path: `${OUT}03-design-style-tab.png`, fullPage: true });

// Work runtime: theme green + nút primary xanh.
await page.goto(`${BASE}/#/loan/dashboard`, { waitUntil: 'networkidle2' });
await wait(3000);
const work = await page.evaluate(() => {
  const layout = document.querySelector('.workspace-app-layout');
  const btn = [...document.querySelectorAll('.ant-btn-primary')]
    .find((e) => e.textContent.includes('Tạo case'));
  return {
    theme: layout?.getAttribute('data-wa-theme'),
    accent: layout ? getComputedStyle(layout).getPropertyValue('--wa-accent').trim() : null,
    btnBg: btn ? getComputedStyle(btn).backgroundColor : null,
  };
});
console.log('work', JSON.stringify(work));
check('work theme green applied', work.theme === 'green' && work.accent === '#389e0d');
check('work runtime primary blue', work.btnBg === 'rgb(22, 119, 255)');
await page.screenshot({ path: `${OUT}04-work-theme-green.png`, fullPage: true });

if (config) {
  await api('PUT', '/api/design/apps/loanApp/workspace-app',
    { ...config, theme: originalTheme });
}
check('pageerror 0', pageerrors === 0, String(pageerrors));
await browser.close();
console.log(failures === 0 ? 'ALL PASS' : `${failures} FAIL`);
process.exit(failures === 0 ? 0 : 1);
