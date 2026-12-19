// Governance browser evidence: real Chromium (CDP) + real backend.
// Backend 18081 + Vite 15173 must already run on a fresh DB. Seeds a
// real v1->v2 change (sequence start 1->1000), a deployed baseline so
// the approval diff is small/readable, git commit and roles. Shots
// are clean states: menu closed, summary diff, no tenantId/raw user:.
import { spawn } from 'node:child_process';
import { writeFileSync } from 'node:fs';

const BASE = 'http://localhost:15173/';
const API = 'http://localhost:18081';
const OUT = new URL('.', import.meta.url).pathname;
const CHROME = process.env.CHROME
  ?? `${process.env.HOME}/.cache/ms-playwright/chromium-1259/chrome-linux64/chrome`;
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

const api = async (path, { method = 'GET', user = 'olivia', body } = {}) => {
  const res = await fetch(API + path, {
    method,
    headers: {
      'Content-Type': 'application/json',
      'X-Tenant': 'default', 'X-User': user,
      'X-Groups': 'access-design,access-inspect,access-hub,admin',
    },
    body: body ? JSON.stringify(body) : undefined,
  });
  const text = await res.text();
  if (!res.ok) throw new Error(`${method} ${path} HTTP ${res.status}: ${text}`);
  return text ? JSON.parse(text) : null;
};
const GOV = '/api/design/governance/apps/loanApp';
const WS = '?workspaceKey=default';
const SEQ = `${GOV}/models/sequence/caseSequence`;

const existing = await api(`${GOV}/approvals${WS}`);
if (existing.length === 0) {
await api(`${SEQ}/revisions${WS}`, { method: 'POST' });
await api('/api/design/apps/loanApp/package/deploy', {
  method: 'POST', body: { workspaceKey: 'default' },
});
const sequence = await api('/api/platform-api/sequence-models/caseSequence');
await api('/api/platform-api/sequence-models/caseSequence', {
  method: 'PUT', user: 'alice',
  body: { ...sequence.content, start: 1000 },
});
await api(`${SEQ}/revisions${WS}`, { method: 'POST', user: 'alice' });
const diff = await api(`${SEQ}/diff${WS}`);
console.log('seed diff', diff.from.seq, '->', diff.to.seq,
  JSON.stringify(diff.changes));
await api(`${GOV}/policy${WS}`, {
  method: 'PUT',
  body: { approvalRequired: true, approverUsers: ['bob'],
    approverGroups: ['release-managers'] },
});
const approval = await api(`${GOV}/approvals${WS}`, {
  method: 'POST', user: 'alice', body: { reason: 'Tăng số bắt đầu' },
});
console.log('seed approval', approval.requestKey, approval.status,
  'changed models',
  (approval.diff ?? []).filter((d) => d.total > 0)
    .map((d) => `${d.name}:+${d.added}/-${d.removed}/~${d.changed}`));
console.log('seed overview', JSON.stringify(approval.overview));
for (const [user, body] of [
  ['alice', 'Đã tăng số bắt đầu lên 1000, nhờ duyệt giúp'],
  ['bob', 'Đang kiểm tra, số này ổn'],
]) {
  await api(`/api/design/governance/approvals/${approval.id}/comments`,
    { method: 'POST', user, body: { body } });
}
const commit = await api(`${GOV}/git/commit${WS}`, {
  method: 'POST', body: { message: 'Snapshot loanApp' },
});
console.log('seed commit', commit.commit, commit.files);
await api(`${GOV}/git/branches${WS}`, {
  method: 'POST', body: { name: 'feature/evidence', create: true },
});
await api(`${GOV}/git/branches${WS}`, {
  method: 'POST', body: { name: 'main', create: false },
});
await api(`${GOV}/roles${WS}`, {
  method: 'POST',
  body: {
    key: 'appAdmin', name: 'App Admin',
    permissions: ['view', 'edit', 'deploy', 'approve', 'admin'],
  },
});
await api(`${GOV}/roles${WS}`, {
  method: 'POST',
  body: { key: 'viewer', name: 'Viewer', permissions: ['view'] },
});
for (const [roleKey, subjectKey] of [
  ['appAdmin', 'alice'], ['appAdmin', 'olivia'], ['viewer', 'carol'],
]) {
  await api(`${GOV}/roles/assignments${WS}`, {
    method: 'POST',
    body: { roleKey, subjectType: 'user', subjectKey },
  });
}
} else {
  console.log('seed already present, reusing');
}

const chrome = spawn(CHROME, [
  '--headless=new', '--no-sandbox', '--disable-gpu',
  '--remote-debugging-port=19223', '--window-size=1440,1000',
  'about:blank',
], { stdio: 'ignore' });
try {
  let targets;
  for (let i = 0; i < 30; i += 1) {
    try {
      targets = await (await fetch('http://localhost:19223/json')).json();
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
        (e.getAttribute('aria-label') || '')
          .includes(${JSON.stringify(text)})
        || (e.textContent || '').trim()
          .includes(${JSON.stringify(text)}));
      if (!el) return false;
      el.scrollIntoView();
      const target = el.querySelector('.ant-tabs-tab-btn') ?? el;
      for (const type of ['mousedown', 'mouseup', 'click']) {
        target.dispatchEvent(new MouseEvent(type,
          { bubbles: true, cancelable: true, view: window }));
      }
      return true;
    })()`);
    console.log('click', text, ok, await evaluate(`(() => {
      const els = [...document.querySelectorAll(
        'button, [role="tab"], a')];
      const el = els.find((e) =>
        (e.getAttribute('aria-label') || '')
          .includes(${JSON.stringify('__TEXT__')})
        || (e.textContent || '').trim()
          .includes(${JSON.stringify('__TEXT__')}));
      return el ? el.tagName + '.' + el.className + ' :: '
        + el.textContent.trim().slice(0, 60) : 'none';
    })()`.replaceAll('__TEXT__', text)));
    await sleep(1800);
    return ok;
  };
  const realClickText = async (text) => {
    const point = await evaluate(`(() => {
      const el = [...document.querySelectorAll(
        '.ant-modal .ant-tabs-tab-btn')]
        .find((e) => e.textContent.trim()
          .includes(${JSON.stringify('__T__')})
          && e.getBoundingClientRect().width > 0);
      if (!el) return null;
      el.scrollIntoView({ block: 'center' });
      const r = el.getBoundingClientRect();
      return { x: r.left + r.width / 2, y: r.top + r.height / 2 };
    })()`.replaceAll('__T__', text));
    console.log('real click', text, point);
    if (!point) return false;
    for (const type of ['mousePressed', 'mouseReleased']) {
      await send('Input.dispatchMouseEvent', {
        type, x: point.x, y: point.y, button: 'left', clickCount: 1,
      });
    }
    await sleep(1800);
    return true;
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
  const closeMenus = async () => {
    await evaluate(`document.dispatchEvent(new KeyboardEvent(
      'keydown', { key: 'Escape', bubbles: true }));
      window.scrollTo(0, 0)`);
    await sleep(500);
    await check('menu closed', `!document.querySelector('.design-menu')`);
  };

  await send('Page.enable');
  await send('Runtime.enable');
  await send('Emulation.setDeviceMetricsOverride', {
    width: 1440, height: 1000, deviceScaleFactor: 1, mobile: false,
  });
  await send('Page.navigate', { url: BASE });
  await sleep(4500);
  const bodyText = async () => (await evaluate(
    'document.body.innerText.slice(0, 500)')).replace(/\n+/g, ' | ');
  console.log('home:', await bodyText());
  await clickText('Workspace');
  console.log('workspace:', await bodyText());
  await clickText('Default Workspace');
  console.log('apps:', await bodyText());
  await clickText('Loan Application');
  console.log('app:', await bodyText());
  await closeMenus();
  await clickText('So sánh phiên bản Case Sequence');
  await sleep(1500);
  await evaluate('window.scrollTo(0, 0)');
  await check('menu closed', `!document.querySelector('.design-menu')`);
  await check('diff real change summary',
    `document.body.textContent.includes('Giá trị bắt đầu')
      && document.body.textContent.includes('1000')
      && !document.body.textContent.includes('tenantId')`);
  console.log('version selects:', await evaluate(`[...document
    .querySelectorAll('.gov-version-select')]
    .map((e) => e.textContent).join(' || ')`));
  await check('version selects distinguishable', `(() => {
    const selects = [...document.querySelectorAll(
      '.gov-version-select')].map((e) => e.textContent.trim());
    return selects.length === 2 && selects[0] !== selects[1]
      && selects[0].includes('v1') && selects[1].includes('v2');
  })()`);
  await shot('01-diff.png');
  await shot('02-diff-sequence.png');

  await realClickText('Duyệt triển khai');
  await check('approval overview + comments + approvers',
    `document.body.textContent.includes('Chờ duyệt')
      && document.body.textContent.includes('Case Sequence')
      && document.body.textContent.includes('Tổng quan thay đổi')
      && document.body.textContent.includes('Mô hình sửa')
      && document.body.textContent.includes('Thảo luận (2)')
      && document.body.textContent.includes('nhờ duyệt giúp')
      && document.body.textContent.includes('Đang chờ')
      && document.body.textContent.includes('bob')
      && !document.body.textContent.includes('tenantId')
      && !document.body.textContent.includes('types[name=')`);
  await evaluate(`document.querySelector('.gov-overview')
    ?.scrollIntoView({ block: 'center' })`);
  await sleep(600);
  await shot('03-approval-overview-comments.png');

  await realClickText('Git');
  await check('git branches + pull',
    `document.body.textContent.includes('feature/evidence')
      && document.body.textContent.includes('main')
      && document.body.textContent.includes('Kéo remote (pull)')`);
  await sleep(800);
  await shot('04-git-branches.png');

  await realClickText('Vai trò');
  await check('roles localized, no raw user:',
    `document.body.textContent.includes('Quyền của tôi')
      && document.body.textContent.includes('Quản trị')
      && document.body.textContent.includes('alice')
      && !document.body.textContent.includes('user:alice')`);
  await shot('05-roles.png');

  await send('Emulation.setDeviceMetricsOverride', {
    width: 390, height: 844, deviceScaleFactor: 2, mobile: true,
  });
  await sleep(1000);
  const overflow = await evaluate(
    'document.documentElement.scrollWidth - window.innerWidth');
  console.log('mobile overflow px:', overflow);
  if (overflow > 0) throw new Error('mobile overflow');
  await check('roles tab fully visible mobile', `(() => {
    const tab = [...document.querySelectorAll('.ant-tabs-tab')]
      .find((e) => e.textContent.includes('Vai trò'));
    if (!tab) return false;
    tab.scrollIntoView({ inline: 'center' });
    const r = tab.getBoundingClientRect();
    return r.left >= 0 && r.right <= window.innerWidth + 1;
  })()`);
  await sleep(500);
  await shot('06-mobile-390.png');

  console.log('pageerror count:', pageErrors.length, pageErrors);
  if (pageErrors.length) throw new Error('pageerrors present');
  ws.close();
} finally {
  chrome.kill();
}
