// Draft-load live proof (real BE): draft-only reopen qua UI designer,
// draft de published load dung draft, publish xong load published.
// Form + Page, moi loai 3 case. Env: BASE, OUT.
import { chromium } from "playwright";
import { mkdirSync, writeFileSync } from "node:fs";
const BASE = process.env.BASE ?? "http://127.0.0.1:15321";
const OUT = process.env.OUT ?? "/home/ec2-user/work/pageform-draft-load-evidence";
mkdirSync(OUT, { recursive: true });
const HEADERS = { "X-Tenant": "default", "X-User": "admin",
  "X-Groups": "admin,access-design,access-hub,access-inspect,access-forms,access-modeling-write",
  "Content-Type": "application/json" };
const stamp = Date.now().toString(36);
const result = { base: BASE, stamp, cells: {}, errors: [] };

async function api(method, path, body) {
  const resp = await fetch(BASE + path, { method, headers: HEADERS,
    body: body ? JSON.stringify(body) : undefined });
  const text = await resp.text();
  let json = null; try { json = JSON.parse(text); } catch { /* keep null */ }
  return { status: resp.status, json, text: text.slice(0, 500) };
}
function definition(model, key, marker, expectedVersion) {
  const base = { key, name: { vi: marker, en: marker },
    components: [{ id: "t1", type: "text", variable: "note",
      label: { vi: marker, en: marker } }],
    outcomes: model === "form" ? [{ value: "submit" }] : [],
    expectedVersion };
  if (model === "page") { base.modelType = "page"; base.schemaVersion = 2; }
  return base;
}

const browser = await chromium.launch({ args: ["--no-sandbox"] });
const ctx = await browser.newContext({ viewport: { width: 1600, height: 1000 } });
const page = await ctx.newPage();
page.setDefaultTimeout(30000);
page.on("pageerror", (e) => result.errors.push(String(e).slice(0, 300)));
page.on("dialog", async (d) => { await d.accept(); });
await page.addInitScript(() => {
  localStorage.setItem("service-registry-identity", JSON.stringify({
    tenant: "default", user: "admin",
    groups: "admin,access-design,access-hub,access-inspect,access-forms,access-modeling-write",
  }));
});
let draftGets = [];
page.on("response", async (resp) => {
  const u = resp.url();
  if (resp.request().method() === "GET" && u.includes("draft=true")
      && (u.includes("/api/forms/") || u.includes("/api/pages/"))) {
    let status = null;
    try { status = (await resp.json())?.status ?? null; } catch { /* ignore */ }
    draftGets.push({ url: u.split("/api/")[1], http: resp.status(), status });
  }
});
const shot = async (name) => page.screenshot({ path: `${OUT}/${name}.png` }).catch(() => null);
async function openDesigner(model, key) {
  draftGets = [];
  await page.goto(`${BASE}/#/design/${model}/${key}`,
    { waitUntil: "domcontentloaded" });
  // Cung hash SPA khong refetch: reload that de chung minh mo lai.
  await page.reload({ waitUntil: "domcontentloaded" });
  await page.locator(".form-builder-root").first()
    .waitFor({ state: "visible", timeout: 30000 });
  await page.waitForTimeout(2200);
  await page.locator(".builder-shell-segment button")
    .filter({ hasText: /^Nâng cao$/ }).first().click().catch(() => null);
  await page.waitForTimeout(500);
  return page.locator("body").innerText();
}
async function listOption(key) {
  await page.locator("button[aria-label='Cài đặt biểu mẫu'], button[aria-label='Form Settings']")
    .first().click().catch(() => null);
  await page.locator("#builder-open").waitFor({ state: "attached", timeout: 10000 }).catch(() => null);
  await page.waitForTimeout(700);
  const text = await page.evaluate((k) => {
    const opt = [...document.querySelectorAll("#builder-open option")]
      .find((o) => o.value === k);
    return opt ? opt.textContent.trim() : null;
  }, key);
  await page.keyboard.press("Escape").catch(() => null);
  await page.waitForTimeout(400);
  return text;
}
async function publishViaUi() {
  const before = draftGets.length;
  await page.locator(".builder-deploy").first().click();
  await page.waitForTimeout(2600);
  return before;
}

for (const model of ["form", "page"]) {
  const key = `pfdl${model}${stamp}`;
  const apiBase = model === "form" ? "/api/forms" : "/api/pages";
  const m1 = `DraftOnly${model}${stamp}`;
  const m2 = `DraftOver${model}${stamp}`;
  const cell = { key };
  result.cells[model] = cell;
  try {
    // 1) Draft-only: seed draft, plain read 404, UI mo lai thay draft.
    const seed = await api("PUT", `${apiBase}/${key}?draft=true`,
      definition(model, key, m1, 0));
    cell.seedDraft = seed.status;
    cell.plainReadDraftOnly = (await api("GET", `${apiBase}/${key}`)).status;
    const list1 = await api("GET", apiBase);
    const item1 = (list1.json?.items ?? []).find((i) => i.key === key);
    cell.listDraftOnly = item1 && { status: item1.status, hasDraft: item1.hasDraft };
    let body = await openDesigner(model, key);
    cell.uiDraftOnlyMarker = body.includes(m1);
    cell.uiDraftOnlyGets = [...draftGets];
    cell.uiListOptionDraftOnly = await listOption(key);
    await shot(`${model}-1-draft-only`);
    // 2) Publish qua UI -> load lai published.
    await publishViaUi();
    const afterPub = await api("GET", `${apiBase}/${key}`);
    cell.afterPublish = { http: afterPub.status,
      status: afterPub.json?.status, version: afterPub.json?.version,
      hasDraft: afterPub.json?.hasDraft };
    body = await openDesigner(model, key);
    cell.uiPublishedMarker = body.includes(m1);
    cell.uiPublishedGets = [...draftGets];
    cell.uiListOptionPublished = await listOption(key);
    await shot(`${model}-2-published`);
    // 3) Draft de published: UI load draft, plain read van published cu.
    const seed2 = await api("PUT", `${apiBase}/${key}?draft=true`,
      definition(model, key, m2, 1));
    cell.seedDraftOver = seed2.status;
    const plain = await api("GET", `${apiBase}/${key}`);
    cell.plainStillPublished = plain.json?.status === "PUBLISHED"
      && JSON.stringify(plain.json).includes(m1)
      && !JSON.stringify(plain.json).includes(m2);
    const list2 = await api("GET", apiBase);
    const item2 = (list2.json?.items ?? []).find((i) => i.key === key);
    cell.listDraftOver = item2 && { status: item2.status, hasDraft: item2.hasDraft };
    body = await openDesigner(model, key);
    cell.uiDraftOverMarker = body.includes(m2);
    cell.uiDraftOverGets = [...draftGets];
    cell.uiListOptionDraftOver = await listOption(key);
    await shot(`${model}-3-draft-over`);
    // 4) Publish draft-over qua UI -> published v2 marker2.
    await publishViaUi();
    const final = await api("GET", `${apiBase}/${key}`);
    cell.final = { http: final.status, status: final.json?.status,
      version: final.json?.version, hasDraft: final.json?.hasDraft,
      marker2: JSON.stringify(final.json).includes(m2) };
    body = await openDesigner(model, key);
    cell.uiFinalMarker = body.includes(m2);
    cell.uiFinalGets = [...draftGets];
    await shot(`${model}-4-final-published`);
    cell.verdict =
      cell.seedDraft >= 200 && cell.seedDraft < 300
      && cell.plainReadDraftOnly === 404
      && cell.listDraftOnly?.status === "DRAFT" && cell.listDraftOnly?.hasDraft === true
      && cell.uiDraftOnlyMarker
      && cell.uiDraftOnlyGets.some((g) => g.http === 200 && g.status === "DRAFT")
      && /bản nháp|draft/i.test(cell.uiListOptionDraftOnly ?? "")
      && cell.afterPublish.status === "PUBLISHED" && cell.afterPublish.version === 1
      && cell.afterPublish.hasDraft === false && cell.uiPublishedMarker
      && cell.uiPublishedGets.some((g) => g.http === 200 && g.status === "PUBLISHED")
      && cell.seedDraftOver >= 200 && cell.seedDraftOver < 300
      && cell.plainStillPublished
      && cell.listDraftOver?.status === "PUBLISHED" && cell.listDraftOver?.hasDraft === true
      && cell.uiDraftOverMarker
      && cell.uiDraftOverGets.some((g) => g.http === 200 && g.status === "DRAFT")
      && /có bản nháp|has draft/i.test(cell.uiListOptionDraftOver ?? "")
      && cell.final.status === "PUBLISHED" && cell.final.version === 2
      && cell.final.hasDraft === false && cell.final.marker2 && cell.uiFinalMarker
      ? "PASS" : "FAIL";
  } catch (e) {
    cell.verdict = "BLOCKED";
    cell.error = String(e).slice(0, 400);
    await shot(`${model}-blocked`);
  }
}
result.pageerror = result.errors.length;
result.verdict = Object.values(result.cells).every((c) => c.verdict === "PASS")
  && result.errors.length === 0 ? "PASS" : "FAIL";
writeFileSync(`${OUT}/draft-load.json`, JSON.stringify(result, null, 2));
console.log(JSON.stringify(result, null, 2));
await browser.close();
process.exit(result.verdict === "PASS" ? 0 : 1);
