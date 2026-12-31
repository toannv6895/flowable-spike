// P2 gate G1/G2: insert (palette designer thật) -> save (deploy PUT +
// GET lại definition) -> preview (wrapper render thật) từng component.
// Denominator đọc từ pageformGateBaseline.json (sinh từ PALETTE thật:
// Form 96 / Page 98 tại base 5f24f7c1). Validate-only KHÔNG tính PASS.
// Env: BASE, OUT, MODEL=form|page, CHUNK=12, TYPES=a,b (subset rerun/bisect)
import { chromium } from "playwright";
import { mkdirSync, readFileSync, writeFileSync } from "node:fs";
const BASE = process.env.BASE ?? "http://127.0.0.1:15303";
const OUT = process.env.OUT ?? "/home/ec2-user/work/pageform-p2-gate-evidence";
const MODEL = process.env.MODEL ?? "form";
const CHUNK = Number(process.env.CHUNK ?? 12);
mkdirSync(OUT, { recursive: true });
const baseline = JSON.parse(readFileSync(new URL(
  "../src/formspike/pageformGateBaseline.json", import.meta.url), "utf8"));
let types = baseline[MODEL];
if (process.env.TYPES) types = process.env.TYPES.split(",").filter(Boolean);
const browser = await chromium.launch({ args: ["--no-sandbox"] });
const ctx = await browser.newContext({ viewport: { width: 1440, height: 1000 } });
const page = await ctx.newPage();
page.setDefaultTimeout(30000);
const errors = [];
page.on("pageerror", (e) => errors.push(String(e).slice(0, 300)));
page.on("dialog", async (d) => { await d.accept(); });
await page.addInitScript(() => {
  localStorage.setItem("service-registry-identity", JSON.stringify({
    tenant: "default", user: "admin",
    groups: "admin,access-design,access-hub,access-inspect,access-forms,access-modeling-write",
  }));
});
const results = {};
const stamp = Date.now().toString(36);
const save = () => writeFileSync(`${OUT}/gate-${MODEL}.json`, JSON.stringify({
  model: MODEL, base: baseline.base, denominator: baseline[MODEL].length,
  ran: types.length, results, errors,
  summary: {
    pass: Object.values(results).filter((r) => r.verdict === "PASS").length,
    fail: Object.values(results).filter((r) => r.verdict === "FAIL").length,
    blocked: Object.values(results).filter((r) => r.verdict === "BLOCKED").length,
  },
}, null, 2));

async function createModel(key) {
  await page.goto(BASE + "/", { waitUntil: "domcontentloaded" });
  await page.waitForTimeout(1400);
  const ws = page.getByText("Default Workspace").first();
  if (await ws.count()) await ws.click().catch(() => null);
  await page.waitForTimeout(800);
  await page.getByText("Loan Application").first().click();
  await page.waitForTimeout(1000);
  await page.locator("button").filter({ hasText: /Mô hình/ })
    .filter({ hasNotText: /Phiên bản/ }).last().click();
  await page.waitForTimeout(800);
  await page.locator("#new-model-name").fill(`P2GATE ${MODEL} ${key}`);
  await page.locator("#new-model-key").fill(key);
  await page.locator(".create-type-tile")
    .filter({ hasText: MODEL === "page" ? /^Trang|Trang mẫu/ : /Biểu mẫu/ })
    .first().click();
  await page.waitForTimeout(350);
  await page.locator("button").filter({ hasText: /^Tạo$/ }).first().click();
  await page.waitForTimeout(1600);
  await page.locator(".form-builder-root").first()
    .waitFor({ state: "visible", timeout: 30000 });
  await page.waitForTimeout(1000);
  // Nâng cao: palette đầy đủ (Đơn giản chỉ 12 type)
  await page.locator(".builder-shell-segment button")
    .filter({ hasText: /^Nâng cao$/ }).first().click().catch(() => null);
  await page.waitForTimeout(600);
}

for (let i = 0; i < types.length; i += CHUNK) {
  const chunk = types.slice(i, i + CHUNK);
  const key = `p2g${MODEL[0]}${stamp}${i / CHUNK}`;
  const errBefore = errors.length;
  let putStatus = null; let putBody = "";
  const onResp = async (resp) => {
    const u = resp.url();
    if (resp.request().method() === "PUT"
      && (u.includes("/api/forms/") || u.includes("/api/pages/"))) {
      putStatus = resp.status();
      putBody = (await resp.text().catch(() => "")).slice(0, 600);
    }
  };
  page.on("response", onResp);
  try {
    await createModel(key);
    for (const type of chunk) {
      const r = { insert: false, canvas: false, save: false, preview: false };
      results[type] = r;
      try {
        const search = page.locator("input[aria-label='Tìm thành phần']").first();
        await search.fill(type);
        await page.waitForTimeout(450);
        const row = page.locator(`[data-palette-type='${type}']`).first();
        if (await row.count()) { await row.click(); r.insert = true; }
        await page.waitForTimeout(450);
        r.canvas = await page.evaluate((t) =>
          !!document.querySelector(`[data-component-type='${t}']`), type);
      } catch (e) { r.insertError = String(e).slice(0, 250); }
    }
    await page.locator("input[aria-label='Tìm thành phần']").first()
      .fill("").catch(() => null);
    await page.waitForTimeout(400);
    await page.locator(".builder-deploy").first().click();
    await page.waitForTimeout(2200);
    // GET lại definition đã lưu: type phải còn trong components
    const saved = await page.evaluate(async ({ model, k }) => {
      const resp = await fetch(model === "page" ? `/api/pages/${k}` : `/api/forms/${k}`, {
        headers: { "X-Tenant": "default", "X-User": "admin",
          "X-Groups": "admin,access-design,access-forms,access-modeling-write" },
      });
      const text = await resp.text();
      return { status: resp.status, text: text.slice(0, 200000) };
    }, { model: MODEL, k: key });
    let savedTypes = [];
    try {
      const def = JSON.parse(saved.text);
      const walk = (cs) => (cs ?? []).flatMap((c) => [c.type,
        ...walk(c.components),
        ...(c.tabs ?? []).flatMap((t) => walk(t.components)),
        ...(c.steps ?? []).flatMap((s) => walk(s.components)),
        ...(c.sections ?? []).flatMap((s) => walk(s.components))]);
      savedTypes = walk(def.components ?? def.schema?.components
        ?? def.definition?.components);
    } catch { /* savedTypes rỗng = save fail */ }
    // Preview thật
    for (const type of chunk) { results[type].putStatus = putStatus;
      results[type].getStatus = saved.status; results[type].savedTypes = savedTypes; }
    const clicked = await page.evaluate(() => {
      const b = [...document.querySelectorAll("button")].find((x) =>
        /xem thử|xem trước|preview/i.test(
          (x.getAttribute("aria-label") ?? "") + " " + x.textContent));
      if (b) { b.click(); return (b.getAttribute("aria-label") ?? b.textContent).trim(); }
      return null;
    });
    if (!clicked) throw new Error("preview button not found: " + await page.evaluate(() =>
      [...document.querySelectorAll("button")].map((b) =>
        (b.getAttribute("aria-label") ?? b.textContent).trim()).join(" | ").slice(0, 800)));
    await page.waitForTimeout(1300);
    const preview = await page.evaluate((chunkTypes) => Object.fromEntries(
      chunkTypes.map((t) => {
        const el = document.querySelector(`[data-preview-component='${t}']`);
        if (!el) return [t, null];
        const r = el.getBoundingClientRect();
        return [t, { h: Math.round(r.height), w: Math.round(r.width),
          text: (el.textContent ?? "").trim().slice(0, 80),
          controls: el.querySelectorAll("input,button,select,textarea,canvas,img,table,[role]").length }];
      })), chunk);
    await page.screenshot({ path: `${OUT}/${MODEL}-chunk${i / CHUNK}.png` })
      .catch(() => null);
    const chunkErrors = errors.slice(errBefore);
    for (const type of chunk) {
      const r = results[type];
      r.key = key; r.putStatus = putStatus; r.getStatus = saved.status;
      r.save = putStatus >= 200 && putStatus < 300 && savedTypes.includes(type);
      if (!r.save) r.putBody = putBody;
      r.previewInfo = preview[type];
      r.preview = !!preview[type] && preview[type].h > 0;
      r.pageerrors = chunkErrors;
      r.verdict = r.insert && r.canvas && r.save && r.preview
        && chunkErrors.length === 0 ? "PASS" : "FAIL";
    }
  } catch (e) {
    for (const type of chunk) {
      results[type] = { ...(results[type] ?? {}), key,
        verdict: "BLOCKED", blockedReason: String(e).slice(0, 300) };
    }
    await page.screenshot({ path: `${OUT}/fail-${MODEL}-chunk${i / CHUNK}.png` })
      .catch(() => null);
  }
  page.off("response", onResp);
  save();
  console.log("CHUNK", MODEL, i / CHUNK, chunk.join(","),
    chunk.map((t) => `${t}:${results[t].verdict}`).join(" "));
}
save();
console.log("DONE", MODEL, JSON.stringify(Object.values(results)
  .reduce((a, r) => ({ ...a, [r.verdict]: (a[r.verdict] ?? 0) + 1 }), {})),
  "pageerrors", errors.length);
await browser.close();
