// B4 gate harness semantics B (Toan chot 20:35 VN 31/12/2026):
// insert (palette designer that) -> Luu nhap (PUT ?draft=true, element
// chua cau hinh van luu) -> GET ?draft=true con type -> Xuat ban
// (POST /publish: chunk co type chua cau hinh bi chan 4xx structured
// problems elementType/field dung tung type; chunk sach publish 2xx)
// -> preview wrapper render that. Denominator baseline Form 96/Page 98.
// Publish chan dung 31 case = Form 16 + Page 15 type chua cau hinh.
// Env: BASE, OUT, MODEL=form|page, CHUNK=12, TYPES=a,b, TAG=-iso
import { chromium } from "playwright";
import { mkdirSync, readFileSync, writeFileSync } from "node:fs";
const BASE = process.env.BASE ?? "http://127.0.0.1:15320";
const OUT = process.env.OUT ?? "/home/ec2-user/work/pageform-gate-b-int-evidence";
const MODEL = process.env.MODEL ?? "form";
const CHUNK = Number(process.env.CHUNK ?? 12);
const TAG = process.env.TAG ?? "";
mkdirSync(OUT, { recursive: true });
const baseline = JSON.parse(readFileSync(new URL(
  "../src/formspike/pageformGateBaseline.json", import.meta.url), "utf8"));
const UNCONFIGURED = new Set(["queryTable", "gridData", "dataObjectTable",
  "pdfViewer", "iframe", "image", "dataObjectSelect", "serviceModelSelect",
  "serviceModelTable", "createInstanceButton", "serviceButton",
  "work-action", "record", "kanban", "calendar", "userEventListenerButton"]);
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
const save = () => writeFileSync(`${OUT}/gateb-${MODEL}${TAG}.json`, JSON.stringify({
  model: MODEL, base: baseline.base, denominator: baseline[MODEL].length,
  ran: types.length, results, errors,
  summary: {
    draftPass: Object.values(results).filter((r) => r.verdict === "PASS").length,
    draftFail: Object.values(results).filter((r) => r.verdict === "FAIL").length,
    blocked: Object.values(results).filter((r) => r.verdict === "BLOCKED").length,
    publishBlockedCorrect: Object.values(results)
      .filter((r) => r.publish === "BLOCKED_STRUCTURED").length,
    publishBlockedWrong: Object.values(results)
      .filter((r) => r.publish === "BLOCKED_WRONG" || r.publish === "LEAKED").length,
    configuredPublishPass: Object.values(results)
      .filter((r) => r.publish === "PUBLISHED").length,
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
  await page.locator("#new-model-name").fill(`GATEB ${MODEL} ${key}`);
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
  await page.locator(".builder-shell-segment button")
    .filter({ hasText: /^Nâng cao$/ }).first().click().catch(() => null);
  await page.waitForTimeout(600);
}

for (let i = 0; i < types.length; i += CHUNK) {
  const chunk = types.slice(i, i + CHUNK);
  const key = `gb${MODEL[0]}${stamp}${i / CHUNK}`;
  const errBefore = errors.length;
  let draftStatus = null; let draftBody = "";
  let publishStatus = null; let publishBody = "";
  const onResp = async (resp) => {
    const u = resp.url(); const m = resp.request().method();
    if (m === "PUT" && u.includes("draft=true")
      && (u.includes("/api/forms/") || u.includes("/api/pages/"))) {
      draftStatus = resp.status();
      draftBody = (await resp.text().catch(() => "")).slice(0, 4000);
    }
    if (m === "POST" && u.includes("/publish")
      && (u.includes("/api/forms/") || u.includes("/api/pages/"))) {
      publishStatus = resp.status();
      publishBody = await resp.text().catch(() => "");
    }
  };
  page.on("response", onResp);
  try {
    await createModel(key);
    for (const type of chunk) {
      const r = { insert: false, canvas: false, draftSave: false,
        preview: false, unconfigured: UNCONFIGURED.has(type) };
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
    // Luu nhap: chua cau hinh van phai luu duoc
    await page.locator("button").filter({ hasText: /^Lưu nháp$/ })
      .first().click();
    await page.waitForTimeout(2000);
    // GET draft lai: type phai con trong components
    const saved = await page.evaluate(async ({ model, k }) => {
      const resp = await fetch(
        (model === "page" ? `/api/pages/${k}` : `/api/forms/${k}`) + "?draft=true", {
          headers: { "X-Tenant": "default", "X-User": "admin",
            "X-Groups": "admin,access-design,access-forms,access-modeling-write" },
        });
      const text = await resp.text();
      return { status: resp.status, text: text.slice(0, 200000) };
    }, { model: MODEL, k: key });
    let savedTypes = []; let draftMeta = {};
    try {
      const def = JSON.parse(saved.text);
      draftMeta = { status: def.status, publishable: def.publishable,
        validations: (def.validations ?? []).map((v) => ({
          elementType: v.elementType, field: v.field, path: v.path })) };
      const walk = (cs) => (cs ?? []).flatMap((c) => [c.type,
        ...walk(c.components),
        ...(c.tabs ?? []).flatMap((t) => walk(t.components)),
        ...(c.steps ?? []).flatMap((s) => walk(s.components)),
        ...(c.sections ?? []).flatMap((s) => walk(s.components))]);
      savedTypes = walk(def.components ?? def.schema?.components
        ?? def.definition?.components);
    } catch { /* savedTypes rong = draft fail */ }
    // Xuat ban: chan structured neu chunk co type chua cau hinh
    await page.locator(".builder-deploy").first().click();
    await page.waitForTimeout(2400);
    await page.screenshot({ path: `${OUT}/${MODEL}${TAG}-publish${i / CHUNK}.png` })
      .catch(() => null);
    let problems = [];
    try {
      const b = JSON.parse(publishBody);
      problems = (b.problems ?? b.validations ?? []).map((v) => ({
        code: v.code, elementId: v.elementId, elementType: v.elementType,
        field: v.field, path: v.path }));
    } catch { /* khong parse duoc = structured fail */ }
    // Preview that
    const clicked = await page.evaluate(() => {
      const b = [...document.querySelectorAll("button")].find((x) =>
        /xem thử|xem trước|preview/i.test(
          (x.getAttribute("aria-label") ?? "") + " " + x.textContent));
      if (b) { b.click(); return (b.getAttribute("aria-label") ?? b.textContent).trim(); }
      return null;
    });
    if (!clicked) throw new Error("preview button not found");
    await page.waitForTimeout(1300);
    const preview = await page.evaluate((chunkTypes) => Object.fromEntries(
      chunkTypes.map((t) => {
        const el = document.querySelector(`[data-preview-component='${t}']`);
        if (!el) return [t, null];
        const r = el.getBoundingClientRect();
        return [t, { h: Math.round(r.height), w: Math.round(r.width),
          text: (el.textContent ?? "").trim().slice(0, 80) }];
      })), chunk);
    await page.screenshot({ path: `${OUT}/${MODEL}${TAG}-chunk${i / CHUNK}.png` })
      .catch(() => null);
    const chunkErrors = errors.slice(errBefore);
    const chunkUnconfigured = chunk.filter((t) => UNCONFIGURED.has(t));
    for (const type of chunk) {
      const r = results[type];
      r.key = key; r.draftStatus = draftStatus; r.getDraftStatus = saved.status;
      r.draftMeta = draftMeta; r.savedTypes = savedTypes;
      r.draftSave = draftStatus >= 200 && draftStatus < 300
        && saved.status === 200 && savedTypes.includes(type);
      if (!r.draftSave) r.draftBody = draftBody.slice(0, 600);
      r.publishStatus = publishStatus; r.problems = problems;
      if (r.unconfigured) {
        const hit = problems.some((p) => p.elementType === type && p.field);
        r.publish = publishStatus >= 400 && publishStatus < 500 && hit
          ? "BLOCKED_STRUCTURED"
          : (publishStatus >= 200 && publishStatus < 300 ? "LEAKED" : "BLOCKED_WRONG");
        if (r.publish !== "BLOCKED_STRUCTURED") r.publishBody = publishBody.slice(0, 600);
      } else if (chunkUnconfigured.length === 0) {
        r.publish = publishStatus >= 200 && publishStatus < 300
          ? "PUBLISHED" : "BLOCKED_WRONG";
        if (r.publish !== "PUBLISHED") r.publishBody = publishBody.slice(0, 600);
      } else {
        r.publish = "BLOCKED_BY_CHUNK";
      }
      r.previewInfo = preview[type];
      r.preview = !!preview[type] && preview[type].h > 0;
      r.pageerrors = chunkErrors;
      r.verdict = r.insert && r.canvas && r.draftSave && r.preview
        && chunkErrors.length === 0 ? "PASS" : "FAIL";
    }
  } catch (e) {
    for (const type of chunk) {
      results[type] = { ...(results[type] ?? {}), key,
        verdict: "BLOCKED", blockedReason: String(e).slice(0, 300) };
    }
    await page.screenshot({ path: `${OUT}/fail-${MODEL}${TAG}-chunk${i / CHUNK}.png` })
      .catch(() => null);
  }
  page.off("response", onResp);
  save();
  console.log("CHUNK", MODEL, i / CHUNK,
    chunk.map((t) => `${t}:${results[t].verdict}/${results[t].publish ?? "?"}`).join(" "));
}
save();
console.log("DONE", MODEL, JSON.stringify(Object.values(results)
  .reduce((a, r) => ({ ...a, [r.verdict]: (a[r.verdict] ?? 0) + 1 }), {})),
  "pageerrors", errors.length);
await browser.close();
