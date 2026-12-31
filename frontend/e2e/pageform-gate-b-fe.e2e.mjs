// Gate B FE live proof: insert element chưa cấu hình (iframe) ->
// dock Vấn đề hiện ngay -> Lưu nháp PASS (draft PUT ?draft=true) ->
// Xuất bản bị chặn structured error map đúng element/field, thông
// báo nghiệp vụ không mã thô/UUID/HTTP -> cấu hình đủ -> publish PASS.
// Env: BASE, OUT. Draft/publish route được mock đúng contract BE B1
// (PUT ?draft=true, POST /{key}/publish) khi BE chưa merge; bỏ mock
// bằng GATEB_REAL_BE=1 để chạy thật sau integrator.
import { chromium } from "playwright";
import { mkdirSync, writeFileSync } from "node:fs";
const BASE = process.env.BASE ?? "http://127.0.0.1:15280";
const OUT = process.env.OUT ?? "/home/ec2-user/work/pageform-gate-b-fe-evidence";
const REAL = process.env.GATEB_REAL_BE === "1";
mkdirSync(OUT, { recursive: true });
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
const calls = [];
page.on("response", (resp) => {
  const u = resp.url(); const m = resp.request().method();
  if (m === "PUT" && u.includes("draft=true")) calls.push({ kind: "draft", method: m, url: u, status: resp.status() });
  if (m === "POST" && u.includes("/publish")) calls.push({ kind: "publish", method: m, url: u, status: resp.status() });
});
let publishBlocked = true;
if (!REAL) {
  await page.route("**/api/forms/**", async (route) => {
    const req = route.request();
    const url = req.url();
    if (req.method() === "PUT" && url.includes("draft=true")) {
      calls.push({ kind: "draft", method: "PUT", url });
      return route.fulfill({ status: 200, contentType: "application/json",
        body: JSON.stringify({ key: "gatebfe", version: 0, status: "DRAFT" }) });
    }
    if (req.method() === "POST" && url.includes("/publish")) {
      calls.push({ kind: "publish", method: "POST", url });
      if (publishBlocked) {
        return route.fulfill({ status: 422, contentType: "application/json",
          body: JSON.stringify({ problems: [{
            problemId: "invalidIframe", code: "invalidIframe",
            path: "components[0]", field: "src",
            message: "Iframe chưa có địa chỉ nhúng để xuất bản.",
            suggestion: "Bổ sung địa chỉ nhúng rồi xuất bản lại.",
          }] }) });
      }
      return route.fulfill({ status: 200, contentType: "application/json",
        body: JSON.stringify({ key: "gatebfe", version: 1,
          name: { vi: "Gate B FE", en: "Gate B FE" }, components: [] }) });
    }
    return route.continue();
  });
}
const result = { base: BASE, realBe: REAL, steps: {}, calls, errors };
const shot = async (name) => page.screenshot({ path: `${OUT}/${name}.png` });

// Tạo form model mới qua UI thật (như P2 gate harness).
await page.goto(BASE + "/", { waitUntil: "domcontentloaded" });
await page.waitForTimeout(1600);
const ws = page.getByText("Default Workspace").first();
if (await ws.count()) await ws.click().catch(() => null);
await page.waitForTimeout(800);
await page.getByText("Loan Application").first().click();
await page.waitForTimeout(1000);
await page.locator("button").filter({ hasText: /Mô hình/ })
  .filter({ hasNotText: /Phiên bản/ }).last().click();
await page.waitForTimeout(800);
const key = `gatebfe${Date.now().toString(36)}`;
await page.locator("#new-model-name").fill(`Gate B FE ${key}`);
await page.locator("#new-model-key").fill(key);
await page.locator(".create-type-tile").filter({ hasText: /Biểu mẫu/ })
  .first().click();
await page.waitForTimeout(350);
await page.locator("button").filter({ hasText: /^Tạo$/ }).first().click();
await page.waitForTimeout(1800);
await page.locator(".form-builder-root").first()
  .waitFor({ state: "visible", timeout: 30000 });
await page.locator(".builder-shell-segment button")
  .filter({ hasText: /^Nâng cao$/ }).first().click().catch(() => null);
await page.waitForTimeout(600);
result.steps.designerOpen = true;

// Insert iframe chưa cấu hình qua palette.
const search = page.locator("input[aria-label='Tìm thành phần']").first();
await search.fill("iframe");
await page.waitForTimeout(500);
await page.locator("[data-palette-type='iframe']").first().click();
await page.waitForTimeout(700);
result.steps.canvasIframe = await page.evaluate(() =>
  !!document.querySelector("[data-component-type='iframe']"));
const dockText = await page.locator(".builder-status-dock").innerText();
result.steps.dockAfterInsert = dockText.replace(/\s+/g, " ").slice(0, 200);
result.steps.dockShowsProblem = /Vấn đề \([1-9]/.test(dockText);
await shot("01-unconfigured-dock");

// Mở dock, vấn đề chỉ đúng element/field, click chọn element.
await page.locator(".builder-status-dock button")
  .filter({ hasText: /Vấn đề/ }).first().click();
await page.waitForTimeout(500);
const problem = page.locator(".form-problems li").first();
result.steps.problemText = (await problem.innerText()).slice(0, 300);
result.steps.problemField = await problem.getAttribute("data-problem-field");
result.steps.problemPath = await problem.getAttribute("data-problem-path");
await shot("02-problems-open");
await problem.locator("button").first().click();
await page.waitForTimeout(500);

// Lưu nháp: PASS dù chưa cấu hình.
await page.locator("button").filter({ hasText: /^Lưu nháp$/ }).first().click();
await page.waitForTimeout(1200);
result.steps.draftCall = calls.some((c) => c.kind === "draft" && c.status >= 200 && c.status < 300);
await shot("03-draft-saved");

// Xuất bản: bị chặn structured, thông báo nghiệp vụ.
await page.locator(".builder-deploy").first().click();
await page.waitForTimeout(1500);
const bodyText = await page.locator("body").innerText();
result.steps.publishCall = calls.some((c) => c.kind === "publish" && c.status >= 400 && c.status < 500);
result.steps.publishBlockedText = /Chưa xuất bản được|chưa có địa chỉ nhúng/
  .test(bodyText);
result.steps.noRawCode = !/invalidIframe|HTTP 4\d\d|[0-9a-f]{8}-[0-9a-f]{4}-/
  .test(bodyText);
await shot("04-publish-blocked");

// Cấu hình đủ src iframe qua inspector thật -> xuất bản được.
publishBlocked = false;
await page.locator("[data-component-type='iframe']").first().click();
await page.waitForTimeout(600);
await page.locator("input[placeholder^='https://']").first()
  .fill("https://example.com");
await page.waitForTimeout(600);
await page.locator(".builder-deploy").first().click();
await page.waitForTimeout(1500);
result.steps.publishAfterConfig = calls.filter(
  (c) => c.kind === "publish").length >= 2
  && calls.filter((c) => c.kind === "publish").at(-1).status >= 200
  && calls.filter((c) => c.kind === "publish").at(-1).status < 300;
await shot("05-publish-pass");

result.pageerror = errors.length;
result.verdict = result.steps.canvasIframe && result.steps.dockShowsProblem
  && result.steps.problemField === "src" && result.steps.draftCall
  && result.steps.publishBlockedText && result.steps.noRawCode
  && result.steps.publishAfterConfig && errors.length === 0
  ? "PASS" : "FAIL";
writeFileSync(`${OUT}/gate-b-fe.json`, JSON.stringify(result, null, 2));
console.log(JSON.stringify(result, null, 2));
await browser.close();
process.exit(result.verdict === "PASS" ? 0 : 1);
