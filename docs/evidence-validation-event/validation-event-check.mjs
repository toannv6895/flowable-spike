// Evidence validation + event/action: regex chặn action trên page,
// computed tự cập nhật, onChange assign+reload, confirm hủy/chạy,
// response mapping hiện lên page, canvas không tràn.
// Backend 8080 + frontend preview 5173.
//   PUPPETEER_CORE=<path> node validation-event-check.mjs
const puppeteer = (await import(process.env.PUPPETEER_CORE ?? 'puppeteer-core')).default;
const BASE = process.env.BASE_URL ?? 'http://localhost:5173';
const OUT = new URL('.', import.meta.url).pathname;
const wait = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (name, ok, detail = '') => {
  console.log(ok ? 'PASS' : 'FAIL', name, detail);
  if (!ok) failures++;
};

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

const bodyText = () => page.evaluate(() => document.body.innerText);
async function clickButton(text) {
  const ok = await page.evaluate((t) => {
    const btn = [...document.querySelectorAll('button')]
      .find((e) => e.textContent.trim().startsWith(t) && e.offsetParent !== null);
    if (!btn) return false;
    btn.scrollIntoView(); btn.click(); return true;
  }, text);
  await wait(1200);
  return ok;
}
async function setInputByLabel(label, value) {
  const handle = await page.evaluateHandle((t) => {
    const items = [...document.querySelectorAll('.ant-form-item')];
    const item = items.find((e) => e.querySelector('.ant-form-item-label')
      ?.textContent.includes(t));
    return item?.querySelector('input') ?? null;
  }, label);
  const el = handle.asElement();
  if (!el) return false;
  await el.click({ clickCount: 3 });
  await page.keyboard.type(value);
  await page.keyboard.press('Tab');
  await wait(900);
  return true;
}
const inputValueByLabel = (label) => page.evaluate((t) => {
  const item = [...document.querySelectorAll('.ant-form-item')]
    .find((e) => e.querySelector('.ant-form-item-label')?.textContent.includes(t));
  return item?.querySelector('input')?.value ?? null;
}, label);

// Mở page demo trong Work qua Workspace App route.
await page.goto(`${BASE}/#/loan/validation-event`, { waitUntil: 'networkidle2', timeout: 60000 });
await wait(3000);
let text = await bodyText();
check('demo page renders', text.includes('Tạo khoản vay'), '');
check('default principal+fee+computed total',
  (await inputValueByLabel('Số tiền vay'))?.replace(/[.,]/g, '').includes('10000000')
  && (await inputValueByLabel('Tổng phải trả'))?.replace(/[.,]/g, '').includes('10100000'),
  `${await inputValueByLabel('Số tiền vay')} / ${await inputValueByLabel('Phí hồ sơ')} / ${await inputValueByLabel('Tổng phải trả')}`);

// Nhập sai regex -> message vi; bấm nút -> bị chặn, không confirm.
check('type invalid loan code', await setInputByLabel('Mã khoản vay', 'ABC'));
text = await bodyText();
check('regex message vi', text.includes('Mã khoản vay phải có dạng LN-1234'));
check('onChange assign loanCodeLabel', text.includes('Mã: ABC'));
await page.screenshot({ path: `${OUT}01-validation-regex-error.png`, fullPage: true });
check('click create while invalid', await clickButton('Tạo case khoản vay'));
text = await bodyText();
check('action blocked, no confirm dialog', !text.includes('Xác nhận tạo case'));
check('no case created yet', !/Case đã tạo:\s*[0-9a-f-]{8,}/.test(text.replace(/\n/g, ' ')));

// Computed tự cập nhật khi đổi principal; custom validation kỳ hạn.
check('change principal', await setInputByLabel('Số tiền vay', '20000000'));
const total = await inputValueByLabel('Tổng phải trả');
check('computed total updates', total?.replace(/[.,]/g, '').includes('20100000'), String(total));
check('term invalid custom', await setInputByLabel('Kỳ hạn', '10'));
text = await bodyText();
check('custom message vi', text.includes('Kỳ hạn phải là bội số của 3 tháng'));
check('term valid + onChange label', await setInputByLabel('Kỳ hạn', '12'));
text = await bodyText();
check('onChange termLabel', text.includes('Dài hạn'));

// Nhập đúng -> confirm hiện, hủy trước.
check('type valid loan code', await setInputByLabel('Mã khoản vay', 'LN-1234'));
check('click create valid', await clickButton('Tạo case khoản vay'));
text = await bodyText();
check('confirm dialog shows', text.includes('Xác nhận tạo case')
  && text.includes('Tạo case cho mã LN-1234?'));
await page.screenshot({ path: `${OUT}02-confirm-dialog.png`, fullPage: true });
check('cancel confirm', await clickButton('Hủy'));
text = await bodyText();
check('cancel keeps page, no case', !text.includes('Xác nhận tạo case'));

// Chạy thật -> response mapping createdCaseId hiện lên page.
check('click create again', await clickButton('Tạo case khoản vay'));
check('confirm OK', await clickButton('Đồng ý'));
await wait(2500);
text = await bodyText();
const created = /Case đã tạo:\s*([0-9a-f-]{8,})/.exec(text.replace(/\n/g, ' '));
check('response mapping createdCaseId shown', Boolean(created), created?.[1] ?? text.slice(0, 300));
await page.screenshot({ path: `${OUT}03-response-mapping.png`, fullPage: true });

// Design canvas của page demo không tràn.
await page.goto(BASE, { waitUntil: 'networkidle2' });
await wait(2000);
await page.evaluate(() => {
  const el = [...document.querySelectorAll('button, a, div')]
    .filter((e) => e.textContent?.trim() === 'Design')[0];
  el?.click();
});
await wait(2500);
await page.evaluate(() => {
  const el = [...document.querySelectorAll('div, li')]
    .filter((e) => e.textContent?.includes('validationEventDemoPage'))
    .sort((a, b) => a.textContent.length - b.textContent.length)[0];
  el?.scrollIntoView(); el?.click();
});
await wait(3000);
const overflow = await page.evaluate(() => {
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
check('design canvas no overflow', overflow.bad === 0
  && overflow.scrollW <= overflow.clientW, JSON.stringify(overflow));
await page.screenshot({ path: `${OUT}04-design-validation-event.png`, fullPage: true });

check('pageerror 0', pageerrors === 0, String(pageerrors));
await browser.close();
console.log(failures === 0 ? 'ALL PASS' : `${failures} FAIL`);
process.exit(failures === 0 ? 0 : 1);
