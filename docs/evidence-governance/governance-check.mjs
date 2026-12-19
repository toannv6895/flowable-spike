// Governance browser evidence: real Chromium via CDP.
// Backend 18081 + Vite 15173 must already run; seed via API first
// (revision seq1/2, approval APR-1 pending, git commit, roles).
import { writeFileSync } from 'node:fs';

const BASE = 'http://localhost:15173/';
const OUT = new URL('.', import.meta.url).pathname;
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

const targets = await (await fetch('http://localhost:19222/json')).json();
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
    const els = [...document.querySelectorAll('button, [role="tab"], a, [role="option"], .ant-select-item-option')];
    const el = els.find((e) => (e.getAttribute('aria-label') || '')
      .includes(${JSON.stringify(text)})
      || (e.textContent || '').trim().includes(${JSON.stringify(text)}));
    if (!el) return false;
    el.scrollIntoView(); el.click(); return true;
  })()`);
  console.log('click', text, ok);
  await sleep(1600);
  return ok;
};

await send('Page.enable');
await send('Runtime.enable');
await send('Emulation.setDeviceMetricsOverride', {
  width: 1440, height: 1000, deviceScaleFactor: 1, mobile: false,
});
await send('Page.navigate', { url: BASE });
await sleep(5000);
await clickText('Design');
// Open the loan app from Design home / scope screens.
await clickText('Loan');
await clickText('Loan');
const bodyText = await evaluate('document.body.innerText.slice(0, 600)');
console.log('body:', bodyText.replace(/\n+/g, ' | '));
await clickText('So version Case Sequence');
await sleep(2500);
await shot('01-diff.png');
await sleep(1500);
await shot('02-diff-sequence.png');
await clickText('Duyệt deploy');
await sleep(2000);
await shot('03-approval.png');
await clickText('Git');
await sleep(1500);
await shot('04-git.png');
await clickText('Vai trò');
await sleep(1500);
await shot('05-roles.png');
// Mobile 390.
await send('Emulation.setDeviceMetricsOverride', {
  width: 390, height: 844, deviceScaleFactor: 2, mobile: true,
});
await sleep(1200);
const overflow = await evaluate(
  'document.documentElement.scrollWidth - window.innerWidth');
console.log('mobile overflow px:', overflow);
await shot('06-mobile-390.png');
console.log('pageerror count:', pageErrors.length, pageErrors);
ws.close();
