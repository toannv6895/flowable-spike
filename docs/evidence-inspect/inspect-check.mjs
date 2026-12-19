// Inspect browser evidence: real Chromium (CDP) + real backend.
// Backend 18081 + Vite 15173 must already run. Seeds test-run
// instances via the Inspect API, asserts the centred diagram +
// right context panel layout, zoom/node menu, evaluate, context
// tabs, VI/EN labels, no raw ids/system variables, mobile 390.
import { spawn } from 'node:child_process';
import { writeFileSync } from 'node:fs';

const BASE = 'http://localhost:15173/';
const API = 'http://localhost:18081';
const OUT = new URL('.', import.meta.url).pathname;
const CHROME = process.env.CHROME
  ?? `${process.env.HOME}/.cache/ms-playwright/chromium-1259/chrome-linux64/chrome`;
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const headers = {
  'Content-Type': 'application/json',
  'X-Tenant': 'default', 'X-User': 'olivia',
  'X-Groups': 'access-design,access-inspect,access-hub,admin',
};
const api = async (path, body) => {
  const res = await fetch(API + path, {
    method: body ? 'POST' : 'GET', headers,
    body: body ? JSON.stringify(body) : undefined,
  });
  if (!res.ok) throw new Error(`${path} HTTP ${res.status}`);
  return res.json();
};

// Seed: process first, case second so the case is newest and
// auto-select must land on it.
await api('/api/inspect/test-runs', {
  type: 'process', definitionKey: 'loanApproval',
  variables: { amount: 5000 },
});
const caseDetail = await api('/api/inspect/test-runs', {
  type: 'case', definitionKey: 'loanCase',
  variables: { customerName: 'An' },
});
console.log('seed case connectors:',
  (caseDetail.connectors ?? []).map((c) => c.kind).join(','));
console.log('seed current names:', caseDetail.currentActivityNames);
console.log('seed variables:',
  caseDetail.variables.map((v) => v.name).join(','));

const chrome = spawn(CHROME, [
  '--headless=new', '--no-sandbox', '--disable-gpu',
  '--remote-debugging-port=19222', '--window-size=1440,1000',
  'about:blank',
], { stdio: 'ignore' });
try {
  let targets;
  for (let i = 0; i < 30; i += 1) {
    try {
      targets = await (await fetch('http://localhost:19222/json')).json();
      break;
    } catch { await sleep(500); }
  }
  const page = targets.find((t) => t.type === 'page');
  const ws = new WebSocket(page.webSocketDebuggerUrl);
  await new Promise((r) => ws.addEventListener('open', r, { once: true }));
  let id = 0;
  const pending = new Map();
  const pageErrors = [];
  ws.addEventListener('message', (event) => {
    const msg = JSON.parse(event.data);
    if (msg.id && pending.has(msg.id)) {
      pending.get(msg.id)(msg);
      pending.delete(msg.id);
    }
    if (msg.method === 'Runtime.exceptionThrown') {
      pageErrors.push(msg.params.exceptionDetails?.text ?? 'exception');
    }
  });
  const send = (method, params = {}) => new Promise((resolve) => {
    const mid = ++id;
    pending.set(mid, resolve);
    ws.send(JSON.stringify({ id: mid, method, params }));
  });
  const evaluate = async (expression) => {
    const res = await send('Runtime.evaluate', {
      expression, awaitPromise: true, returnByValue: true,
    });
    if (res.result?.exceptionDetails) {
      throw new Error(JSON.stringify(res.result.exceptionDetails));
    }
    return res.result?.result?.value;
  };
  const shot = async (name) => {
    const res = await send('Page.captureScreenshot', { format: 'png' });
    writeFileSync(OUT + name, Buffer.from(res.result.data, 'base64'));
    console.log('shot', name);
  };
  const clickText = async (text) => {
    const ok = await evaluate(`(() => {
      const els = [...document.querySelectorAll(
        'button, [role="tab"], a')];
      const el = els.find((e) =>
        (e.getAttribute('aria-label') || '') === ${JSON.stringify(text)}
        || (e.textContent || '').trim() === ${JSON.stringify(text)}
        || (e.textContent || '').trim().startsWith(${JSON.stringify(text)}));
      if (!el) return false;
      el.scrollIntoView(); el.click(); return true;
    })()`);
    console.log('click', text, ok);
    await sleep(1800);
    return ok;
  };
  const check = async (name, expression) => {
    let value = false;
    for (let i = 0; i < 10 && !value; i += 1) {
      value = await evaluate(expression);
      if (!value) await sleep(700);
    }
    console.log('check', name, value);
    if (!value) throw new Error(`check failed: ${name}`);
  };

  await send('Page.enable');
  await send('Runtime.enable');
  await send('Emulation.setDeviceMetricsOverride', {
    width: 1440, height: 1000, deviceScaleFactor: 1, mobile: false,
  });
  await send('Page.navigate', { url: BASE });
  await sleep(4500);
  await clickText('Inspect');
  await sleep(1500);
  // Auto-select: detail pane populated without any row click.
  await check('auto-select detail',
    `document.body.innerText.includes('Loan Case')
      && document.body.innerText.includes('Chi tiết phiên')`);
  await check('no system variable / raw stage id',
    `!document.body.innerText.includes('_inspectTestRun')
      && !document.body.innerText.includes('reviewStage')
      && !document.body.innerText.includes('additionalChecks')`);
  await check('VI labels',
    `document.body.innerText.includes('Phiên chạy')
      && document.body.innerText.includes('Chạy thử')
      && document.body.innerText.includes('Bộ kiểm thử')
      && document.body.innerText.includes('Sơ đồ')`);
  await check('detail grid: diagram left, context panel right', `(() => {
    const grid = document.querySelector('.inspect-detail-grid');
    const diagram = document.querySelector('.inspect-diagram-card');
    const context = document.querySelector('.inspect-context');
    const viewport = document.querySelector(
      '.inspect-diagram-viewport');
    const svg = document.querySelector('.inspect-diagram');
    if (!grid || !diagram || !context || !viewport || !svg) return false;
    const d = diagram.getBoundingClientRect();
    const c = context.getBoundingClientRect();
    return c.left > d.left + 100 && Math.abs(c.top - d.top) < 4
      && viewport.getBoundingClientRect().height >= 500
      && svg.getAttribute('preserveAspectRatio') === 'xMidYMid meet'
      && document.body.innerText.includes('Việc & sự kiện')
      && document.body.innerText.includes('Chi tiết');
  })()`);
  await check('connectors + sentry diamonds',
    `document.querySelectorAll('.inspect-link path').length >= 4
      && document.querySelectorAll('.inspect-node.kind-sentry polygon')
        .length >= 2
      && document.querySelectorAll('.inspect-node.kind-stage rect')
        .length >= 2`);
  await shot('01-inspect-shell.png');

  // Test set result is its own tab context, detail hidden meanwhile.
  await clickText('Chạy test');
  await check('result tab separated',
    `document.body.innerText.includes('Kết quả kiểm thử')
      && document.body.textContent.includes('Kỳ vọng')
      && !document.querySelector('.inspect-diagram')`);
  await shot('02-test-set-expected-actual.png');

  await clickText('Chi tiết phiên');
  await evaluate(`document.querySelector('.inspect-detail-grid')
    ?.scrollIntoView({ block: 'start' })`);
  await sleep(600);
  await shot('03-diagram-context-variables.png');

  // Evaluate in instance scope from the variables tab.
  await evaluate(`(() => {
    const input = document.querySelector(
      '.inspect-evaluate input');
    const setter = Object.getOwnPropertyDescriptor(
      HTMLInputElement.prototype, 'value').set;
    setter.call(input, "\${customerName == 'An'}");
    input.dispatchEvent(new Event('input', { bubbles: true }));
  })()`);
  await sleep(400);
  await clickText('Tính biểu thức');
  await check('evaluate result true',
    `document.querySelector('.inspect-eval-result')
      ?.textContent.includes('true')`);
  await shot('04-evaluate.png');

  // Zoom in, then node menu -> breakpoint on the Review stage.
  await clickText('Phóng to');
  await check('zoom 130%',
    `document.querySelector('.inspect-zoom-level')
      ?.textContent.includes('130%')`);
  await evaluate(`(() => {
    const node = [...document.querySelectorAll('.inspect-node')]
      .find((e) => e.querySelector('title')?.textContent === 'Review');
    const r = node.getBoundingClientRect();
    node.dispatchEvent(new MouseEvent('click', {
      bubbles: true, clientX: r.left + 10, clientY: r.top + 10 }));
  })()`);
  await sleep(600);
  await check('node menu open',
    `Boolean(document.querySelector('.inspect-node-menu'))`
      + ` && document.body.innerText.includes('Thêm điểm dừng')`);
  await shot('05-zoom-node-menu.png');
  await clickText('Thêm điểm dừng');
  await check('breakpoint dot',
    `Boolean(document.querySelector('.inspect-bp'))`);

  // Waiting + details + timeline context tabs.
  await clickText('Vừa khung');
  await clickText('Việc & sự kiện');
  await check('waiting tab',
    `document.body.innerText.includes('Tín hiệu')
      || document.body.innerText.includes('Không có việc')`);
  await shot('06-waiting-events.png');
  await evaluate(`[...document.querySelectorAll(
    '.inspect-context [role="tab"]')]
    .find((e) => e.textContent.trim() === 'Chi tiết')?.click()`);
  await sleep(800);
  await check('details tab no raw uuid surface',
    `document.body.innerText.includes('Người bắt đầu')
      && document.body.innerText.includes('Mã kỹ thuật')`);
  await shot('07-details.png');
  await clickText('Dòng thời gian');
  await check('timeline tab',
    `Boolean(document.querySelector('.inspect-timeline li'))`);

  // Mobile 390: no overflow, Inspect tab fully inside viewport.
  await send('Emulation.setDeviceMetricsOverride', {
    width: 390, height: 844, deviceScaleFactor: 2, mobile: true,
  });
  await evaluate(`document.querySelector('.inspect-detail-grid')
    ?.scrollIntoView({ block: 'start' })`);
  await sleep(1000);
  const overflow = await evaluate(
    'document.documentElement.scrollWidth - window.innerWidth');
  console.log('mobile overflow px:', overflow);
  if (overflow > 0) throw new Error('mobile overflow');
  await check('inspect tab visible mobile', `(() => {
    const tab = [...document.querySelectorAll('.topbar-nav .tab')]
      .find((e) => e.textContent.includes('Inspect'));
    if (!tab) return false;
    const r = tab.getBoundingClientRect();
    return r.left >= 0 && r.right <= window.innerWidth + 1;
  })()`);
  await shot('08-mobile-390.png');

  // EN locale: same surface fully English.
  await send('Emulation.setDeviceMetricsOverride', {
    width: 1440, height: 1000, deviceScaleFactor: 1, mobile: false,
  });
  await evaluate(`localStorage.setItem('orchestrate-locale', 'en')`);
  await send('Page.navigate', { url: BASE });
  await sleep(4500);
  await clickText('Inspect');
  await check('EN labels',
    `document.body.innerText.includes('Instances')
      && document.body.innerText.includes('Test sets')
      && document.body.innerText.includes('Diagram')
      && document.body.innerText.includes('Jobs & events')
      && document.body.innerText.includes('Details')`);
  await shot('09-locale-en.png');
  await evaluate(`localStorage.setItem('orchestrate-locale', 'vi')`);

  console.log('pageerror count:', pageErrors.length, pageErrors);
  if (pageErrors.length) throw new Error('pageerrors present');
  ws.close();
} finally {
  chrome.kill();
}
