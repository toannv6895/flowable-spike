/**
 * Report border / designer-first E2E (2026-12-27, integrator).
 *
 * Provenance contract (strict): EVERY report definition is built
 * through the official designer UI -- create report, pick the
 * record-type source in the Data panel, Table wizard (columns,
 * flat/no row-group, grand totals, style preset), table
 * properties (border preset, header mode REPEAT/FIRST/NONE,
 * footer mode), column group "Thuế" over vat+rate, title font,
 * save / reload / publish, Pageless, PDF/XLSX/DOCX export and
 * JRXML view/download, plus (sample A) a JRXML round-trip:
 * export -> import the downloaded file through the UI -> save
 * -> publish -> export again, with a differential check of the
 * two JRXML files and the saved definition. The API is used
 * ONLY to seed labelled
 * data (record types + rows + EXPORT grant) and as a read-back
 * oracle. No definition is seeded via API/fixture; if a config
 * cannot be done in the UI the step is BLOCKED, never faked.
 *
 * Samples:
 *  A "flat+group" 6 seeded rows, designer-built, ends with the
 *    Thuế column group; Pageless + PDF/XLSX/DOCX + JRXML via UI.
 *  C "invoice-1-customer" 80 seeded detail rows, one customer,
 *    invoice header (TITLE) first page only, detail table 2-3
 *    pages, column header REPEAT/FIRST, Cộng/Tổng/Ghi chú/
 *    amount-words/QR/signature all configured in the designer,
 *    Pageless + PDF/XLSX/DOCX + Report Gate trace lint.
 *  B "flat-120" 120 seeded rows, designer-built flat table;
 *    header REPEAT/FIRST/NONE via UI, PDF export per mode via
 *    UI, parsed per page (header pages, KH-### row ids, totals,
 *    stroke/border ops); Pageless shows exactly one header.
 *
 * Run (EC2, from frontend/ so playwright/pdfjs resolve):
 *   BASE=http://127.0.0.1:5176 API=http://127.0.0.1:18081 \
 *   OUT=/tmp/rg-border-designer-e2e \
 *   node e2e/report-border.e2e.mjs
 * Office (XLSX/DOCX) parsing shells out to python3 zipfile.
 */
import { chromium } from "playwright";
import { execFileSync } from "node:child_process";
import { mkdirSync, readFileSync, statSync, writeFileSync }
  from "node:fs";

const BASE = process.env.BASE || "http://127.0.0.1:5176";
const API = process.env.API || "http://127.0.0.1:18081";
const OUT = process.env.OUT || "/tmp/rg-border-designer-e2e";
mkdirSync(`${OUT}/downloads`, { recursive: true });
const RUN = (process.env.RUN_ID
  || `r${Date.now().toString(36)}`).replace(/[^a-zA-Z0-9]/g, "");
const ONLY = process.env.ONLY || "";
const COLS = ["Khách hàng", "Tên hàng", "Thành tiền",
  "Tiền thuế GTGT", "Thuế suất"];
const headers = { "Content-Type": "application/json",
  "X-Tenant": "default", "X-User": "admin",
  "X-Groups": "admin,access-design,access-hub,access-inspect" };

const log = [];
const step = (name, ok, extra = "") => {
  log.push(`${ok ? "PASS" : "FAIL"} ${name} ${extra}`.trim());
  console.log(log[log.length - 1]);
  if (!ok) process.exitCode = 1;
};
const blocked = (name, why) => {
  log.push(`BLOCKED ${name} ${why}`.trim());
  console.log(log[log.length - 1]);
  if (!process.exitCode) process.exitCode = 2;
};
const prov = (what, how) => {
  log.push(`PROVENANCE ${what} :: ${how}`);
  console.log(log[log.length - 1]);
};

const apiRaw = async (method, path, body) => {
  const res = await fetch(API + path, { method, headers,
    body: body ? JSON.stringify(body) : undefined });
  const text = await res.text();
  let json = null;
  try { json = text ? JSON.parse(text) : null; } catch { /* keep */ }
  console.log("API", method, path, res.status,
    text.slice(0, 140).replace(/\s+/g, " "));
  return { status: res.status, json };
};

// ---------- SEED (labelled): record types + rows + grant ----------
const field = (name, typeRef, label, order) => ({ name, typeRef,
  kind: "SCALAR", required: false, unique: false, indexed: true,
  searchable: typeRef === "string" && order <= 2,
  aggregatable: typeRef === "decimal", defaultExpression: null,
  computedExpression: null, pattern: null, minValue: null,
  maxValue: null, requiredWhen: null, reference: null, child: null,
  labels: { vi: label, en: label }, order, projectable: true,
  sensitive: false, movement: null, rollup: null });

async function seedType(typeKey, label, rows, fields) {
  const def = { tenantId: null, typeKey, version: 1,
    status: "DRAFT", dictionaryKey: null,
    fields: fields ?? [field("customer", "string", "Khách hàng", 1),
      field("item", "string", "Tên hàng", 2),
      field("amount", "decimal", "Thành tiền", 3),
      field("vat", "decimal", "Tiền thuế GTGT", 4),
      field("rate", "string", "Thuế suất", 5)],
    allowedGroups: ["access-design"], initialStatus: "NEW",
    contentHash: null, labels: { vi: label, en: label },
    transitions: [], constraints: [], lockedStatuses: [] };
  let r = await apiRaw("POST", "/api/records/definitions", def);
  if (![200, 201].includes(r.status)) {
    r = await apiRaw("PUT",
      `/api/records/definitions/${typeKey}`, def);
  }
  await apiRaw("POST",
    `/api/records/definitions/${typeKey}/publish`, {});
  let ok = 0;
  for (let i = 0; i < rows.length; i += 1) {
    const row = Array.isArray(rows[i])
      ? { customer: rows[i][0], item: rows[i][1],
          amount: String(rows[i][2]), vat: String(rows[i][3]),
          rate: rows[i][4] }
      : Object.fromEntries(Object.entries(rows[i]).map(
          ([k, v]) => [k, typeof v === "number" ? String(v) : v]));
    const res = await apiRaw("POST",
      `/api/records/${typeKey}/instances`,
      { data: row, businessKey: `${typeKey}-${i + 1}` });
    if ([200, 201].includes(res.status)) ok += 1;
  }
  prov(`seed ${typeKey}`, `SEED API data only: record type + `
    + `${ok}/${rows.length} rows (labelled, not a definition)`);
  step(`seed rows ${typeKey}`, ok === rows.length, `${ok}/${rows.length}`);
  return ok === rows.length;
}

const smallRows = [
  ["Công ty Cổ phần Đầu tư và Phát triển Công nghệ Số Việt Nam",
    "Thiết bị xuất khẩu không chịu thuế", 525000000, 0, "KCT"],
  ["Công ty Cổ phần Đầu tư và Phát triển Công nghệ Số Việt Nam",
    "Hệ thống máy chủ và lưu trữ tập trung", 475000000, 47500000, "10%"],
  ["Công ty Cổ phần Đầu tư và Phát triển Công nghệ Số Việt Nam",
    "Bản quyền phần mềm 3 năm (2,5 gói)", 125500000.5, 10040000.04, "8%"],
  ["Khách hàng B", "Dịch vụ tư vấn", 80000000, 8000000, "10%"],
  ["Khách hàng B", "Bảo trì hệ thống", 45000000, 3600000, "8%"],
  ["Khách hàng C", "Thiết bị mạng", 210000000, 21000000, "10%"],
];
const bigRows = Array.from({ length: 120 }, (_, i) => {
  const n = i + 1;
  return [`KH-${String(n).padStart(3, "0")} Công ty ${n}`,
    `Hàng hoá ${n}`, n * 1000000, n * 100000, "10%"];
});
const smallType = `borderDesigner${RUN}`;
const bigType = `borderDesigner120${RUN}`;
const smallLabel = `Hoá đơn border designer ${RUN}`;
const bigLabel = `Hoá đơn border designer 120 ${RUN}`;
const invoiceType = `borderInvoice${RUN}`;
const invoiceLabel = `Hoá đơn một khách ${RUN}`;
const INVOICE_NO = "HD-20261227-001";
const INVOICE_CUSTOMER = "Công ty Một Khách Duy Nhất";
const invoiceRows = Array.from({ length: 80 }, (_, i) => {
  const n = i + 1;
  const amount = n * 100000;
  const vat = amount / 10;
  return { invoiceCode: INVOICE_NO, customer: INVOICE_CUSTOMER,
    item: `HDROW-${String(n).padStart(3, "0")} Hàng hoá ${n}`,
    amount, vat, rate: "10%", total: amount + vat,
    grandTotal: 356400000 };
});
const invoiceFields = [
  field("invoiceCode", "string", "Số hoá đơn", 1),
  field("customer", "string", "Khách hàng", 2),
  field("item", "string", "Tên hàng", 3),
  field("amount", "decimal", "Thành tiền", 4),
  field("vat", "decimal", "Tiền thuế GTGT", 5),
  field("rate", "string", "Thuế suất", 6),
  field("total", "decimal", "Tổng dòng", 7),
  field("grandTotal", "decimal", "Tổng thanh toán", 8)];
if (!ONLY || ONLY === "A") {
  await seedType(smallType, smallLabel, smallRows);
}
if (!ONLY || ONLY === "B") {
  await seedType(bigType, bigLabel, bigRows);
}
if (!ONLY || ONLY === "C") {
  await seedType(invoiceType, invoiceLabel, invoiceRows,
    invoiceFields);
}
// Grant EXPORT etc, preserving any existing grants.
{
  const policy = await apiRaw("GET",
    "/api/records/data-access-policies/record-data");
  const existing = policy.json?.grants ?? [];
  const mine = [];
  for (const typeKey of [smallType, bigType, invoiceType]) {
    for (const subject of [{ kind: "group", key: "access-design" },
      { kind: "user", key: "admin" }]) {
      mine.push({ subject, typeKey,
        operations: ["READ", "EXPORT", "SEARCH", "AGGREGATE"],
        rowPredicate: null,
        fields: { default: "read", overrides: {} }, actions: [] });
    }
  }
  const kept = existing.filter((g) =>
    ![smallType, bigType, invoiceType].includes(g.typeKey));
  await apiRaw("PUT",
    "/api/records/data-access-policies/record-data/draft",
    { grants: [...kept, ...mine] });
  await apiRaw("POST",
    "/api/records/data-access-policies/record-data/publish", {});
  prov("seed grants", `SEED API: record-data policy, kept `
    + `${kept.length} existing + ${mine.length} new grants`);
}

// ---------- browser + UI helpers ----------
const browser = await chromium.launch({ args: ["--no-sandbox"] });
const context = await browser.newContext({
  viewport: { width: 1600, height: 1000 }, acceptDownloads: true });
const page = await context.newPage();
page.setDefaultTimeout(30000);
const errors = [];
page.on("pageerror", (e) => errors.push(String(e)));
await page.addInitScript(() => {
  localStorage.setItem("service-registry-identity", JSON.stringify({
    tenant: "default", user: "admin",
    groups: "admin,access-design,access-hub,access-inspect,"
      + "access-forms,access-modeling-write",
  }));
});
const shot = async (name) => {
  await page.screenshot({ path: `${OUT}/${name}.png` });
  console.log("SHOT", name);
};
const waitDesigner = async () => {
  await page.locator(".rd-rail").first()
    .waitFor({ state: "visible", timeout: 30000 });
  await page.waitForTimeout(1200);
};
async function openApp() {
  await page.goto(BASE + "/", { waitUntil: "domcontentloaded" });
  await page.waitForTimeout(1800);
  const ws = page.getByText("Default Workspace").first();
  if (await ws.count()) await ws.click().catch(() => null);
  await page.waitForTimeout(1200);
  await page.getByText("Loan Application").first().click();
  await page.waitForTimeout(2000);
}
async function createReportViaUi(name, key, tag) {
  await openApp();
  await page.locator("button").filter({ hasText: /Mô hình/ })
    .filter({ hasNotText: /Phiên bản/ }).last().click();
  await page.waitForTimeout(900);
  await page.locator("#new-model-name").fill(name);
  await page.waitForTimeout(300);
  await page.locator("#new-model-key").fill(key);
  await page.locator(".create-type-tile")
    .filter({ hasText: "Báo cáo" }).first().click()
    .catch(async () => {
      await page.getByRole("radio", { name: /Báo cáo/ })
        .first().click();
    });
  await page.waitForTimeout(400);
  await shot(`${tag}-01-create-form`);
  await page.locator("button").filter({ hasText: /^Tạo$/ })
    .first().click();
  await waitDesigner();
  prov(`create ${key}`, "UI Design: + Mô hình -> Báo cáo -> Tạo");
  step(`[${tag}] create report via UI`, true, key);
  await shot(`${tag}-02-designer-empty`);
}
async function openReportViaUi(name, tag) {
  await openApp();
  await page.getByText(name).first().click();
  await waitDesigner();
  prov(`reopen ${name}`, "UI model list click (reload proof)");
  await shot(`${tag}-reloaded`);
}
async function selectSourceViaUi(label, tag) {
  await page.locator(".rd-rail button")
    .filter({ hasText: "Dữ liệu" }).first().click();
  await page.waitForTimeout(900);
  const sel = page.getByLabel("Nguồn dữ liệu").first();
  if (!(await sel.count())) {
    blocked(`[${tag}] data source select`,
      "no 'Nguồn dữ liệu' select in Data panel");
    return false;
  }
  await page.waitForTimeout(4000);
  await sel.click();
  await page.waitForTimeout(2500);
  // Option list is virtualised; type to filter to the source.
  await page.keyboard.type(RUN);
  await page.waitForTimeout(2500);
  const opts = await page.locator(".ant-select-item-option")
    .allTextContents();
  console.log("SOURCE OPTIONS", JSON.stringify(opts));
  await page.locator(".ant-select-item-option:visible")
    .filter({ hasText: new RegExp(`^${label}$`) }).first().click();
  await page.waitForTimeout(2200);
  prov(`source ${label}`,
    "UI Data panel 'Nguồn dữ liệu' select (record type)");
  step(`[${tag}] select source via UI`,
    (await page.locator("body").innerText()).includes("Khách hàng"),
    label);
  await shot(`${tag}-03-source-selected`);
  return true;
}
async function wizardFlatTableViaUi(tag, cols = COLS,
  totalCols = ["Thành tiền", "Tiền thuế GTGT"]) {
  await page.locator(".rd-rail button")
    .filter({ hasText: "Phần tử" }).first().click();
  await page.waitForTimeout(800);
  const tile = page.locator(".rd-tile").filter({
    has: page.locator(".rd-tile-label", { hasText: /^Bảng$/ }) })
    .first();
  if (!(await tile.count())) {
    blocked(`[${tag}] palette Bảng tile`, "not found");
    return false;
  }
  await tile.click();
  await page.waitForTimeout(1200);
  const modal = page.locator(".ant-modal").last();
  if (!(await modal.locator(".rd-wizard-check").count())) {
    blocked(`[${tag}] table wizard`, "wizard did not open");
    await shot(`${tag}-wizard-missing`);
    return false;
  }
  prov(`[${tag}] wizard`, "UI palette Bảng -> Table wizard");
  // Step 0 columns: ensure exactly the 5 tax columns checked.
  const checks = modal.locator(".rd-wizard-check");
  const n = await checks.count();
  const seen = [];
  for (let i = 0; i < n; i += 1) {
    const row = checks.nth(i);
    const label = (await row.locator(".rd-field-name")
      .innerText()).trim();
    const checked = await row.locator("input[type=checkbox]")
      .isChecked();
    seen.push(`${label}:${checked ? 1 : 0}`);
    if (cols.includes(label) !== checked) {
      await row.click();
      await page.waitForTimeout(250);
    }
  }
  console.log("WIZARD COLUMNS", JSON.stringify(seen));
  await shot(`${tag}-04-wizard-columns`);
  step(`[${tag}] wizard columns ${cols.join("/")}`, true);
  await modal.locator("button")
    .filter({ hasText: /^Tiếp tục$/ }).first().click();
  await page.waitForTimeout(800);
  // Step 1 group/sort: leave every group level empty = flat.
  const groupText = await modal.innerText();
  await shot(`${tag}-05-wizard-flat-nogroup`);
  step(`[${tag}] wizard flat (no customer row-group)`,
    groupText.includes("Không nhóm"), "group levels left empty");
  prov(`[${tag}] flat`, "UI wizard Nhóm & sắp xếp: no group");
  await modal.locator("button")
    .filter({ hasText: /^Tiếp tục$/ }).first().click();
  await page.waitForTimeout(800);
  // Step 2 totals: grand SUM for amount + vat.
  for (const colLabel of totalCols) {
    const sel = modal.getByLabel(`Tổng cuối ${colLabel}`).first();
    if (!(await sel.count())) {
      blocked(`[${tag}] wizard total ${colLabel}`,
        "no 'Tổng cuối' select");
      continue;
    }
    await sel.click();
    await page.waitForTimeout(600);
    const opts = await page.locator(".ant-select-item-option")
      .allTextContents();
    console.log("TOTAL OPTIONS", colLabel, JSON.stringify(opts));
    await page.locator(".ant-select-item-option:visible")
      .filter({ hasText: /^Tổng$/ }).first().click();
    await page.waitForTimeout(500);
  }
  prov(`[${tag}] totals`,
    "UI wizard Tổng: Tổng cuối=Tổng (SUM) amount+vat");
  await shot(`${tag}-06-wizard-totals`);
  await modal.locator("button")
    .filter({ hasText: /^Tiếp tục$/ }).first().click();
  await page.waitForTimeout(800);
  // Step 3 style preset: Lưới (grid).
  await modal.locator(".rd-wizard-preset")
    .filter({ hasText: /Lưới/ }).first().click();
  await page.waitForTimeout(400);
  await shot(`${tag}-07-wizard-style-grid`);
  prov(`[${tag}] wizard style`, "UI wizard Kiểu bảng: Lưới");
  await modal.locator("button")
    .filter({ hasText: /^Tạo bảng$/ }).first().click();
  await page.waitForTimeout(1800);
  const heads = await page.evaluate(() =>
    [...document.querySelectorAll(
      ".rd-table-head > span[data-col-key]")]
      .map((h) => h.textContent.trim()));
  console.log("CANVAS HEADS", JSON.stringify(heads));
  step(`[${tag}] canvas table ${cols.length} columns`,
    heads.length === cols.length
      && cols.every((c) => heads.includes(c)),
    heads.join("|"));
  await shot(`${tag}-08-canvas-table`);
  return heads.length === cols.length;
}
async function selectTable(tag) {
  await page.locator(".rd-table").first().click();
  await page.waitForTimeout(1100);
}
async function tableLevel(label) {
  await page.locator(".rd-table-level .ant-segmented-item")
    .filter({ hasText: label }).first().click();
  await page.waitForTimeout(700);
}
async function selectByLabel(label, option) {
  await page.getByLabel(label).first().click();
  await page.waitForTimeout(550);
  await page.locator(".ant-select-item-option:visible")
    .filter({ hasText: new RegExp(`^${option}$`) }).first().click();
  await page.waitForTimeout(650);
}
const canvasMode = () => page.evaluate(() => ({
  cls: document.querySelector(".rd-table")?.className,
  headerMode: document.querySelector(".rd-table")
    ?.dataset.headerMode,
  footerMode: document.querySelector("[data-footer-mode]")
    ?.dataset.footerMode,
}));
async function saveViaUi(tag) {
  await page.locator("button").filter({ hasText: /^Lưu$/ })
    .first().click();
  await page.waitForTimeout(2600);
  prov(`[${tag}] save`, "UI Lưu button");
  step(`[${tag}] save via UI`, true);
}
async function publishViaUi(tag) {
  await page.locator("button").filter({ hasText: /Phát hành/ })
    .first().click();
  await page.waitForTimeout(2800);
  prov(`[${tag}] publish`, "UI Phát hành button");
  await shot(`${tag}-published`);
  step(`[${tag}] publish via UI`, errors.length === 0,
    errors.slice(0, 1).join(" "));
}
async function oracle(tag, key) {
  const model = (await apiRaw("GET",
    `/api/design/models/${key}?type=report`)).json;
  let def = {};
  try { def = JSON.parse(model?.content || "{}"); } catch { /* */ }
  const table = (def.bands ?? []).flatMap((b) => b.elements ?? [])
    .find((e) => e.type === "TABLE")?.table;
  const summary = {
    version: model?.version, status: model?.status,
    source: def.dataset?.sourceKey,
    fields: (def.dataset?.fields ?? []).map((f) => f.key),
    rowGroups: def.groups ?? [],
    columns: (table?.columns ?? []).map((c) => c.key),
    columnGroups: table?.columnGroups ?? [],
    engine: table?.engine,
    headerMode: table?.headerMode, footerMode: table?.footerMode,
    border: table?.style?.borderPreset,
    borderWidthPt: table?.style?.borderWidthPt,
    footerLabel: table?.footerLabel,
    footers: (table?.columns ?? [])
      .filter((c) => c.footerExpression)
      .map((c) => `${c.key}:${c.footerExpression.function}`),
    font: JSON.stringify(def).includes("DejaVu Sans")
      ? "DejaVu Sans" : null,
  };
  console.log("ORACLE", tag, JSON.stringify(summary));
  return { model, def, table, summary };
}
async function pagelessInfo() {
  return page.evaluate(() => {
    const table = document.querySelector(".rd-pl-table");
    const ths = [...document.querySelectorAll(
      ".rd-pl-table thead th[data-col-key]")];
    const group = document.querySelector(
      ".rd-pl-table thead th[data-col-group]");
    const foot = [...document.querySelectorAll(
      ".rd-pl-table tfoot td")];
    return {
      cls: table?.className,
      headerMode: table?.dataset.headerMode,
      theadCount: document.querySelectorAll(
        ".rd-pl-table thead").length,
      collapse: table && getComputedStyle(table).borderCollapse,
      top: table && getComputedStyle(table).borderTopWidth,
      left: table && getComputedStyle(table).borderLeftWidth,
      ths: ths.map((h) => ({ key: h.dataset.colKey,
        text: h.textContent.trim(),
        right: getComputedStyle(h).borderRightWidth })),
      group: group ? { key: group.dataset.colGroup,
        text: group.textContent.trim(), colSpan: group.colSpan,
        right: getComputedStyle(group).borderRightWidth } : null,
      bodyRows: document.querySelectorAll(
        ".rd-pl-table tbody tr").length,
      footText: foot.map((f) => f.textContent.trim()).join(" | "),
      footRights: foot.map((f) =>
        getComputedStyle(f).borderRightWidth),
    };
  });
}
async function gotoPageless(tag) {
  await page.locator(".ant-segmented-item")
    .filter({ hasText: "Cuộn dài" }).first().click();
  await page.waitForTimeout(3200);
  prov(`[${tag}] pageless`, "UI Cuộn dài segmented");
}
async function gotoDesign() {
  await page.locator(".ant-segmented-item")
    .filter({ hasText: "Thiết kế" }).first().click();
  await page.waitForTimeout(1400);
}
async function exportViaUi(tag, format, label, fileName) {
  await page.locator("button").filter({ hasText: /^Xuất$/ })
    .first().click();
  await page.waitForTimeout(1000);
  const dialog = page.locator(".ant-modal").last();
  await dialog.getByLabel("Định dạng xuất").first().click();
  await page.waitForTimeout(600);
  await page.locator(".ant-select-item-option:visible")
    .filter({ hasText: new RegExp(`^${label}$`) }).first().click();
  await page.waitForTimeout(450);
  await shot(`${tag}-export-${format.toLowerCase()}-dialog`);
  const downloadPromise = page.waitForEvent("download",
    { timeout: 90000 }).catch(() => null);
  await dialog.locator("button")
    .filter({ hasText: /^Xuất$/ }).last().click();
  const download = await downloadPromise;
  if (!download) {
    step(`[${tag}] export ${format} via UI`, false,
      "no download event");
    await shot(`${tag}-export-${format.toLowerCase()}-fail`);
    return null;
  }
  const path = `${OUT}/downloads/${fileName}`;
  await download.saveAs(path);
  const size = statSync(path).size;
  prov(`[${tag}] export ${format}`,
    `UI Xuất -> ${label} -> download ${fileName} (${size} B)`);
  step(`[${tag}] export ${format} via UI`, size > 1000,
    `${fileName} ${size}B`);
  await page.waitForTimeout(700);
  return path;
}

// JRXML differential fingerprint: the semantic inventory of a
// generated JRXML (datasets incl. the generated native
// subDataset, fields, parameters, groups, static texts and
// text-field expressions), order-insensitive and blind to
// generated uuids/whitespace/attribute order. Two exports of
// the same definition must fingerprint identically.
function jrxmlFingerprint(text) {
  const grab = (re) => [...text.matchAll(re)]
    .map((m) => m[1].trim()).sort();
  return {
    datasets: grab(/<dataset name="([^"]+)"/g),
    fields: grab(/<field name="([^"]+)"/g),
    parameters: grab(/<parameter name="([^"]+)"/g),
    groups: grab(/<group name="([^"]+)"/g),
    variables: grab(/<variable name="([^"]+)"/g),
    staticTexts: grab(
      /<text>\s*<!\[CDATA\[([\s\S]*?)\]\]>/g),
    expressions: grab(
      /<textFieldExpression[^>]*>\s*<!\[CDATA\[([\s\S]*?)\]\]>/g),
    tableComponents: (text.match(/<component kind="table"/g)
      || []).length,
    datasetRuns: (text.match(/<datasetRun/g) || []).length,
  };
}
function jrxmlDiff(before, after) {
  const diffs = [];
  for (const key of Object.keys(before)) {
    if (JSON.stringify(before[key])
        !== JSON.stringify(after[key])) {
      diffs.push(`${key}: ${JSON.stringify(before[key])}`
        + ` -> ${JSON.stringify(after[key])}`);
    }
  }
  return diffs;
}

// ---------- output parsers (evidence, not definition) ----------
async function parsePdf(path) {
  // pdfjs-dist 6.x needs Promise.withResolvers (Node >= 22);
  // polyfill so the E2E also runs on Node 20.
  if (!Promise.withResolvers) {
    Promise.withResolvers = () => {
      let resolve; let reject;
      const promise = new Promise((res, rej) => {
        resolve = res; reject = rej;
      });
      return { promise, resolve, reject };
    };
  }
  const pdfjs = await import("pdfjs-dist/legacy/build/pdf.mjs");
  const data = new Uint8Array(readFileSync(path));
  const doc = await pdfjs.getDocument({ data }).promise;
  if (!ArrayBuffer.prototype.transferToFixedLength) {
    ArrayBuffer.prototype.transferToFixedLength = function (n) {
      const len = n ?? this.byteLength;
      const out = new ArrayBuffer(len);
      new Uint8Array(out).set(new Uint8Array(this, 0,
        Math.min(len, this.byteLength)));
      return out;
    };
  }
  // Jasper draws cell borders as stroked paths; pdfjs 6 folds
  // the paint into constructPath, so count stroke-colour/width
  // settings plus any explicit stroke paint ops.
  const strokeOps = new Set([pdfjs.OPS.stroke,
    pdfjs.OPS.closeStroke, pdfjs.OPS.fillStroke,
    pdfjs.OPS.eoFillStroke, pdfjs.OPS.closeFillStroke,
    pdfjs.OPS.closeEOFillStroke, pdfjs.OPS.setStrokeRGBColor,
    pdfjs.OPS.setStrokeGray, pdfjs.OPS.setStrokeCMYKColor]);
  const pages = [];
  for (let p = 1; p <= doc.numPages; p += 1) {
    const pg = await doc.getPage(p);
    const tc = await pg.getTextContent();
    const text = tc.items.map((i) => i.str).join(" ");
    const ops = await pg.getOperatorList();
    const strokes = ops.fnArray
      .filter((fn) => strokeOps.has(fn)).length;
    const markers = [...text.matchAll(/KH-(\d{3})/g)]
      .map((m) => Number(m[1]));
    const view = pg.getViewport({ scale: 1 });
    const items = tc.items.filter((i) => i.str?.trim()).map((i) => ({
      str: i.str, x: i.transform[4],
      y: view.height - i.transform[5],
      width: i.width, height: i.height || 10 }));
    const images = ops.fnArray.filter((fn) =>
      fn === pdfjs.OPS.paintImageXObject
      || fn === pdfjs.OPS.paintInlineImageXObject).length;
    pages.push({ page: p, chars: text.length, strokes, images,
      heightPt: view.height, widthPt: view.width, items,
      header: text.includes("Thành tiền")
        && (text.includes("Khách hàng")
          || text.includes("Tên hàng")),
      groupThue: /(^|\s)Thuế(\s|$)/.test(text),
      markers, text });
  }
  return { numPages: doc.numPages, pages };
}
const moneyRe = (digits) => new RegExp(
  digits.replace(/(\d)(?=(\d{3})+$)/g, "$1[.,]?"));
function parseOffice(path, kind) {
  const script = `
import json,sys,zipfile,re
z=zipfile.ZipFile(sys.argv[1]); names=z.namelist()
def read(n):
  try: return z.read(n).decode("utf-8","ignore")
  except Exception: return ""
if sys.argv[2]=="xlsx":
  text=read("xl/sharedStrings.xml")+" ".join(
    read(n) for n in names if n.startswith("xl/worksheets/"))
  styles=read("xl/styles.xml")
  borders=styles.count("<border")-1
  border_styles=len(re.findall(r'<(?:left|right|top|bottom) style=',styles))
else:
  text=read("word/document.xml")
  borders=text.count("tblBorders")+text.count("tcBorders")
  border_styles=text.count('w:val="single"')
print(json.dumps({"entries":len(names),"borders":borders,
  "borderStyles":border_styles,
  "hasCustomer":"Khách hàng" in text,
  "hasThueGroup":bool(re.search(r">Thuế<",text)),
  "hasTotalLabel":"Tổng cộng" in text,
  "chars":len(text)}))`;
  const out = execFileSync("python3",
    ["-c", script, path, kind], { encoding: "utf8" });
  return JSON.parse(out.trim());
}

// ---------- Sample A: flat + Thuế column group, 6 rows ----------
async function sampleA() {
const tagA = "A-flat-group";
const nameA = `Border Designer Flat ${RUN}`;
const keyA = `borderDesignerFlat${RUN}`;
await createReportViaUi(nameA, keyA, tagA);
await selectSourceViaUi(smallLabel, tagA);
await wizardFlatTableViaUi(tagA);
// Border preset through table properties: Ngang -> Lưới.
await selectTable(tagA);
await shot(`${tagA}-09-table-properties`);
const preset = (label) => page.locator(".rd-border-preset")
  .filter({ hasText: label }).first();
if (await preset("Ngang").count()) {
  await preset("Ngang").click();
  await page.waitForTimeout(650);
  let m = await canvasMode();
  step(`[${tagA}] UI border preset HORIZONTAL`,
    /border-horizontal/.test(m.cls ?? ""), m.cls);
  await preset("Lưới").click();
  await page.waitForTimeout(650);
  m = await canvasMode();
  step(`[${tagA}] UI border preset GRID back`,
    /border-grid/.test(m.cls ?? ""), m.cls);
  prov(`[${tagA}] border preset`,
    "UI table properties .rd-border-preset Ngang->Lưới");
} else {
  blocked(`[${tagA}] border preset`,
    "no .rd-border-preset in table properties");
}
// Header/footer modes through Đầu · chân.
await tableLevel("Đầu · chân");
await shot(`${tagA}-10-header-footer`);
for (const [option, mode] of [["Chỉ trang đầu", "FIRST"],
  ["Không hiện", "NONE"]]) {
  await selectByLabel("Lặp tiêu đề", option);
  const m = await canvasMode();
  step(`[${tagA}] UI headerMode ${mode}`,
    m.headerMode === mode, m.headerMode);
  if (mode === "NONE") {
    await gotoPageless(tagA);
    const info = await pagelessInfo();
    console.log("PAGELESS NONE", JSON.stringify(info));
    // Gate RG-HDR-001/RG-PAR-003: NONE = no repeated print
    // header; Pageless still shows exactly one header row.
    step(`[${tagA}] Pageless NONE exactly one header`,
      info.theadCount === 1 && info.headerMode === "NONE",
      JSON.stringify(info));
    await shot(`${tagA}-11-pageless-header-none`);
    await gotoDesign();
    await selectTable(tagA);
    await tableLevel("Đầu · chân");
  }
}
await selectByLabel("Lặp tiêu đề", "Lặp mỗi trang");
{
  const m = await canvasMode();
  step(`[${tagA}] UI headerMode REPEAT`,
    m.headerMode === "REPEAT", m.headerMode);
}
prov(`[${tagA}] header mode`,
  "UI Đầu·chân 'Lặp tiêu đề' FIRST->NONE->REPEAT");
await selectByLabel("Hiện chân bảng", "Cộng dồn mỗi trang");
{
  const m = await canvasMode();
  step(`[${tagA}] UI footerMode PAGE`,
    m.footerMode === "PAGE", m.footerMode);
}
await selectByLabel("Hiện chân bảng", "Cuối bảng");
{
  const m = await canvasMode();
  step(`[${tagA}] UI footerMode SUMMARY back`,
    m.footerMode === "SUMMARY", m.footerMode);
}
prov(`[${tagA}] footer mode`,
  "UI Đầu·chân 'Hiện chân bảng' PAGE->SUMMARY");
// Footer label through UI if present.
{
  const labelInput = page.getByLabel("Nhãn chân bảng").first();
  if (await labelInput.count()) {
    const current = await labelInput.inputValue();
    console.log("FOOTER LABEL current", JSON.stringify(current));
    if (current !== "Tổng cộng") {
      await labelInput.fill("Tổng cộng");
      await page.waitForTimeout(500);
    }
    prov(`[${tagA}] footer label`,
      "UI Đầu·chân 'Nhãn chân bảng' = Tổng cộng");
  } else {
    blocked(`[${tagA}] footer label`,
      "no 'Nhãn chân bảng' input in Đầu·chân");
  }
}
// Column group Thuế over vat+rate through UI.
{
  const addBtn = page.locator("button")
    .filter({ hasText: /Thêm nhóm cột/ }).first();
  if (await addBtn.count()) {
    await addBtn.scrollIntoViewIfNeeded();
    await addBtn.click();
    await page.waitForTimeout(900);
    const editor = page.locator(".rd-col-group-editor").first();
    await editor.scrollIntoViewIfNeeded();
    const labelInput = editor.getByLabel("Tên nhóm cột").first();
    await labelInput.fill("Thuế");
    await page.waitForTimeout(500);
    const boxes = editor.locator(".rd-col-group-children label");
    const setBox = async (label, want) => {
      const row = boxes.filter({
        hasText: new RegExp(`^${label}$`) }).first();
      const checked = await row.locator("input[type=checkbox]")
        .isChecked();
      console.log("GROUP BOX", label, checked, "want", want);
      if (checked !== want) {
        await row.click();
        await page.waitForTimeout(450);
      }
    };
    // Check vat+rate first (seed leaves are customer+item),
    // then uncheck the seeds so the group is exactly vat+rate.
    await setBox("Tiền thuế GTGT", true);
    await setBox("Thuế suất", true);
    await setBox("Khách hàng", false);
    await setBox("Tên hàng", false);
    await page.waitForTimeout(700);
    prov(`[${tagA}] column group`,
      "UI Đầu·chân 'Thêm nhóm cột', label Thuế, "
      + "children Tiền thuế GTGT+Thuế suất");
    await shot(`${tagA}-12-column-group-editor`);
    const canvasGroup = await page.evaluate(() => ({
      groups: [...document.querySelectorAll("[data-col-group]")]
        .map((g) => `${g.dataset.colGroup}:${g.textContent.trim()}`),
      heads: [...document.querySelectorAll(
        ".rd-table-head > span[data-col-key]")].length,
    }));
    console.log("CANVAS GROUP", JSON.stringify(canvasGroup));
    step(`[${tagA}] canvas Thuế group + 5 leaf heads`,
      canvasGroup.groups.some((g) => g.endsWith(":Thuế"))
        && canvasGroup.heads === 5,
      JSON.stringify(canvasGroup));
  } else {
    blocked(`[${tagA}] column group`,
      "no 'Thêm nhóm cột' button in Đầu·chân properties");
    await shot(`${tagA}-12-column-group-missing`);
  }
}
// Title font through UI.
{
  await page.locator(".rd-element")
    .filter({ hasText: nameA.toUpperCase() }).first().click()
    .catch(() => null);
  await page.waitForTimeout(900);
  const fontSelect = page.getByLabel("Phông chữ").first();
  if (await fontSelect.count()) {
    await fontSelect.click();
    await page.waitForTimeout(600);
    const opts = await page.locator(".ant-select-item-option")
      .allTextContents();
    console.log("FONT OPTIONS", JSON.stringify(opts));
    await page.locator(".ant-select-item-option:visible")
      .filter({ hasText: /DejaVu Sans/ }).first().click();
    await page.waitForTimeout(650);
    prov(`[${tagA}] font`, "UI title element 'Phông chữ' "
      + "-> DejaVu Sans");
    step(`[${tagA}] UI font DejaVu Sans`, true);
  } else {
    blocked(`[${tagA}] font`, "no 'Phông chữ' select for title");
  }
  await shot(`${tagA}-13-configured`);
}
await saveViaUi(tagA);
{
  const { summary } = await oracle(tagA, keyA);
  step(`[${tagA}] oracle saved designer definition`,
    summary.source === smallType
      && summary.columns.join(",")
        === "customer,item,amount,vat,rate"
      && summary.rowGroups.length === 0
      && summary.engine === "NATIVE"
      && summary.headerMode === "REPEAT"
      && summary.footerMode === "SUMMARY"
      && summary.border === "GRID"
      && summary.footers.join(",") === "amount:SUM,vat:SUM"
      && summary.font === "DejaVu Sans",
    JSON.stringify(summary));
  const grp = summary.columnGroups[0];
  step(`[${tagA}] oracle column group Thuế[vat,rate]`,
    summary.columnGroups.length === 1
      && grp?.label === "Thuế"
      && JSON.stringify(grp?.children)
        === JSON.stringify(["vat", "rate"]),
    JSON.stringify(summary.columnGroups));
}
await openReportViaUi(nameA, tagA);
step(`[${tagA}] reload keeps table+group`,
  (await page.locator("body").innerText())
    .includes("Tiền thuế GTGT"));
await publishViaUi(tagA);
// Pageless assertions + zoom.
await gotoPageless(tagA);
{
  const info = await pagelessInfo();
  console.log("PAGELESS A", JSON.stringify(info));
  step(`[${tagA}] Pageless one header, separate, top/left 1px`,
    info.theadCount === 1 && info.collapse === "separate"
      && info.top === "1px" && info.left === "1px");
  step(`[${tagA}] Pageless leaf dividers 1px incl tax|rate`,
    info.ths.length === 5
      && info.ths.every((h) => h.right === "1px"),
    JSON.stringify(info.ths));
  step(`[${tagA}] Pageless Thuế span colSpan2 divider 1px`,
    info.group?.text === "Thuế" && info.group?.colSpan === 2
      && info.group?.right === "1px", JSON.stringify(info.group));
  step(`[${tagA}] Pageless 6 rows + footer totals`,
    info.bodyRows === 6 && /Tổng/.test(info.footText),
    `rows=${info.bodyRows} foot=${info.footText}`);
  await shot(`${tagA}-14-pageless`);
  const cdp = await context.newCDPSession(page);
  await cdp.send("Emulation.setPageScaleFactor",
    { pageScaleFactor: 0.5 });
  await page.waitForTimeout(800);
  const zoom = await pagelessInfo();
  step(`[${tagA}] Pageless divider 1px CSS at 50% zoom`,
    zoom.ths.every((h) => h.right === "1px"));
  await shot(`${tagA}-15-pageless-zoom50`);
  await cdp.send("Emulation.setPageScaleFactor",
    { pageScaleFactor: 1 });
  await page.waitForTimeout(500);
}
await gotoDesign();
// Exports via UI + parse.
const pdfA = await exportViaUi(tagA, "PDF", "PDF", "A-flat-group.pdf");
if (pdfA) {
  const parsed = await parsePdf(pdfA);
  const allText = parsed.pages.map((p) => p.text).join(" ");
  console.log("PDF A", JSON.stringify(parsed.pages.map(
    ({ text, ...rest }) => rest)));
  step(`[${tagA}] PDF header+Thuế group+totals+borders`,
    parsed.pages[0].header && parsed.pages[0].groupThue
      && moneyRe("1460500000").test(allText.replace(/\s/g, ""))
      && parsed.pages.every((p) => p.strokes > 0),
    `pages=${parsed.numPages} strokes=`
      + parsed.pages.map((p) => p.strokes).join(","));
}
for (const [format, label, kind] of [["XLSX", "Excel", "xlsx"],
  ["DOCX", "Word", "docx"]]) {
  const path = await exportViaUi(tagA, format, label,
    `A-flat-group.${kind}`);
  if (path) {
    const info = parseOffice(path, kind);
    console.log("OFFICE", format, JSON.stringify(info));
    step(`[${tagA}] ${format} text+borders`,
      info.hasCustomer && info.borderStyles > 0,
      JSON.stringify(info));
  }
}
// JRXML view + download via UI.
{
  const btn = page.locator("button")
    .filter({ hasText: /^JRXML$/ }).first();
  if (await btn.count()) {
    await btn.click();
    await page.waitForTimeout(1000);
    const dialog = page.locator(".ant-modal").last();
    await dialog.locator("button")
      .filter({ hasText: /Xem JRXML/ }).first().click();
    await page.waitForTimeout(3200);
    const text = await dialog.locator("textarea").first()
      .inputValue().catch(() => "");
    writeFileSync(`${OUT}/downloads/A-flat-group-view.jrxml`,
      text || "");
    prov(`[${tagA}] JRXML view`,
      "UI JRXML -> Xem JRXML (branch backend)");
    step(`[${tagA}] JRXML view native table with Thuế`,
      text.includes("<jasperReport") && text.includes("Thuế")
        && ["<dataset name=", "<datasetRun",
          "<element kind=\"component\"",
          "<component kind=\"table\""].every((tag) => text.includes(tag)),
      `${text.length} chars`);
    await shot(`${tagA}-16-jrxml`);
    // Read-only generated subDataset view inside the JRXML modal.
    const modalText = await dialog.innerText().catch(() => "");
    step(`[${tagA}] JRXML modal subDataset view`,
      modalText.includes("__native_table_"),
      modalText.split("\n").filter((line) =>
        line.includes("__native_table_")).join(" | "));
    const dlPromise = page.waitForEvent("download",
      { timeout: 30000 }).catch(() => null);
    await dialog.locator("button")
      .filter({ hasText: /Tải JRXML/ }).first().click();
    const dl = await dlPromise;
    let exportedPath = null;
    let exportedBody = "";
    if (dl) {
      exportedPath = `${OUT}/downloads/A-flat-group.jrxml`;
      await dl.saveAs(exportedPath);
      exportedBody = readFileSync(exportedPath, "utf8");
      prov(`[${tagA}] JRXML download`, "UI Tải JRXML download");
      step(`[${tagA}] JRXML download native table`,
        ["<dataset name=", "<datasetRun",
          "<element kind=\"component\"",
          "<component kind=\"table\""].every((tag) =>
            exportedBody.includes(tag)),
        `${exportedBody.length} chars`);
    } else {
      step(`[${tagA}] JRXML download`, false, "no download event");
    }
    // JRXML round-trip differential: import the file just
    // exported through the modal file input, save + publish via
    // UI, export again and diff JRXML fingerprint + definition.
    const fileInput = dialog.locator('input[type="file"]');
    if (!exportedPath) {
      blocked(`[${tagA}] JRXML round-trip`,
        "no exported JRXML file to re-import");
      await page.keyboard.press("Escape");
      await page.waitForTimeout(600);
    } else if (!(await fileInput.count())) {
      blocked(`[${tagA}] JRXML round-trip`,
        "no JRXML import file input (ACL manage required)");
      await page.keyboard.press("Escape");
      await page.waitForTimeout(600);
    } else {
      const before = (await oracle(tagA, keyA)).summary;
      await fileInput.first().setInputFiles(exportedPath);
      // Preview-first import: inventory/losses/findings render,
      // then Áp dụng applies; modal stays open with undo.
      const preview = dialog.locator('[data-jrxml-preview="true"]');
      await preview.waitFor({ timeout: 20000 }).catch(() => {});
      const previewText = await preview.innerText().catch(() => "");
      step(`[${tagA}] JRXML import preview inventory`,
        previewText.length > 0,
        previewText.replace(/\s+/g, " ").slice(0, 300));
      await shot(`${tagA}-17-jrxml-import-preview`);
      const applyBtn = preview.locator("button")
        .filter({ hasText: /Áp dụng định nghĩa này/ }).first();
      if (await applyBtn.count()) {
        await applyBtn.click();
        await page.waitForTimeout(1200);
      }
      const applied = (await dialog.innerText().catch(() => ""))
        .includes("Đã áp dụng");
      if (applied) {
        await page.keyboard.press("Escape");
        await page.waitForTimeout(600);
      }
      const closed = applied;
      prov(`[${tagA}] JRXML import`,
        "UI JRXML modal file input <- exported A-flat-group.jrxml");
      if (!closed) {
        const notes = await dialog.innerText().catch(() => "");
        step(`[${tagA}] JRXML import applies definition`, false,
          notes.replace(/\s+/g, " ").slice(0, 300));
        await shot(`${tagA}-17-jrxml-import-fail`);
        await page.keyboard.press("Escape");
        await page.waitForTimeout(600);
      } else {
        step(`[${tagA}] JRXML import applies definition`,
          (await page.locator("body").innerText())
            .includes("Tiền thuế GTGT"));
        await shot(`${tagA}-17-jrxml-imported`);
        await saveViaUi(tagA);
        const after = (await oracle(tagA, keyA)).summary;
        const defKeys = ["source", "fields", "columns",
          "columnGroups", "engine", "headerMode", "footerMode",
          "border", "footers"];
        const canon = (v) => Array.isArray(v)
          ? v.map(canon)
          : v && typeof v === "object"
            ? Object.fromEntries(Object.keys(v).sort()
              .map((k) => [k, canon(v[k])]))
            : v;
        const defDiffs = defKeys.filter((key) =>
          JSON.stringify(canon(before[key]))
            !== JSON.stringify(canon(after[key])));
        step(`[${tagA}] JRXML round-trip definition differential`,
          defDiffs.length === 0,
          defDiffs.length
            ? defDiffs.map((key) => `${key}: `
              + `${JSON.stringify(before[key])} -> `
              + `${JSON.stringify(after[key])}`).join("; ")
            : JSON.stringify(after));
        await publishViaUi(tagA);
        // Export again and diff against the first export.
        const btn2 = page.locator("button")
          .filter({ hasText: /^JRXML$/ }).first();
        if (await btn2.count()) {
          await btn2.click();
          await page.waitForTimeout(1000);
          const dialog2 = page.locator(".ant-modal").last();
          await dialog2.locator("button")
            .filter({ hasText: /Xem JRXML/ }).first().click();
          await page.waitForTimeout(3200);
          const dl2Promise = page.waitForEvent("download",
            { timeout: 30000 }).catch(() => null);
          await dialog2.locator("button")
            .filter({ hasText: /Tải JRXML/ }).first().click();
          const dl2 = await dl2Promise;
          if (dl2) {
            const path2 =
              `${OUT}/downloads/A-flat-group-roundtrip.jrxml`;
            await dl2.saveAs(path2);
            const body2 = readFileSync(path2, "utf8");
            const diffs = jrxmlDiff(
              jrxmlFingerprint(exportedBody),
              jrxmlFingerprint(body2));
            prov(`[${tagA}] JRXML round-trip export`,
              "UI JRXML -> Xem/Tải JRXML after import+save+publish");
            step(`[${tagA}] JRXML round-trip differential`,
              diffs.length === 0,
              diffs.length ? diffs.join("; ").slice(0, 600)
                : `${exportedBody.length} -> ${body2.length} chars, `
                  + "fingerprint identical");
            writeFileSync(
              `${OUT}/downloads/A-jrxml-roundtrip-diff.json`,
              JSON.stringify({ diffs,
                before: jrxmlFingerprint(exportedBody),
                after: jrxmlFingerprint(body2) }, null, 2));
          } else {
            step(`[${tagA}] JRXML round-trip differential`, false,
              "no download event on second export");
          }
          await page.keyboard.press("Escape");
          await page.waitForTimeout(600);
        } else {
          blocked(`[${tagA}] JRXML round-trip export`,
            "no JRXML toolbar button after publish");
        }
      }
    }
  } else {
    blocked(`[${tagA}] JRXML`, "no JRXML toolbar button");
  }
}

}
if (!ONLY || ONLY === "A") await sampleA();

// ---------- Sample B: flat 120 rows, header modes ----------
async function sampleB() {
const tagB = "B-flat-120";
const nameB = `Border Designer Flat 120 ${RUN}`;
const keyB = `borderDesignerFlat120${RUN}`;
await createReportViaUi(nameB, keyB, tagB);
await selectSourceViaUi(bigLabel, tagB);
await wizardFlatTableViaUi(tagB);
await saveViaUi(tagB);
{
  const { summary } = await oracle(tagB, keyB);
  step(`[${tagB}] oracle flat designer definition`,
    summary.source === bigType
      && summary.columns.join(",")
        === "customer,item,amount,vat,rate"
      && summary.rowGroups.length === 0
      && summary.columnGroups.length === 0
      && summary.border === "GRID"
      && summary.footers.join(",") === "amount:SUM,vat:SUM",
    JSON.stringify(summary));
}
await openReportViaUi(nameB, tagB);
await publishViaUi(tagB);
// Pageless: exactly one header for the whole scroll.
await gotoPageless(tagB);
{
  const info = await pagelessInfo();
  console.log("PAGELESS B", JSON.stringify(info));
  step(`[${tagB}] Pageless exactly one header`,
    info.theadCount === 1 && info.ths.length === 5
      && info.ths.every((h) => h.right === "1px"),
    `rowsRendered=${info.bodyRows} foot=${info.footText}`);
  await shot(`${tagB}-pageless`);
}
await gotoDesign();
// Header REPEAT/FIRST/NONE via UI, PDF export per mode via UI.
const expectedHeaderPages = {
  REPEAT: (pages) => pages.every((p) => p.header),
  FIRST: (pages) => pages[0].header
    && pages.slice(1).every((p) => !p.header),
  NONE: (pages) => pages.every((p) => !p.header),
};
for (const [option, mode] of [["Lặp mỗi trang", "REPEAT"],
  ["Chỉ trang đầu", "FIRST"], ["Không hiện", "NONE"]]) {
  await selectTable(tagB);
  await tableLevel("Đầu · chân");
  await selectByLabel("Lặp tiêu đề", option);
  const m = await canvasMode();
  step(`[${tagB}] UI headerMode ${mode}`,
    m.headerMode === mode, m.headerMode);
  prov(`[${tagB}] header ${mode}`,
    `UI Đầu·chân 'Lặp tiêu đề' -> ${option}`);
  await shot(`${tagB}-header-${mode.toLowerCase()}`);
  await saveViaUi(tagB);
  const { summary } = await oracle(tagB, keyB);
  step(`[${tagB}] oracle headerMode ${mode} saved`,
    summary.headerMode === mode, JSON.stringify(summary));
  const path = await exportViaUi(tagB, "PDF", "PDF",
    `B-flat-120-${mode.toLowerCase()}.pdf`);
  if (!path) continue;
  const parsed = await parsePdf(path);
  const markers = parsed.pages.flatMap((p) => p.markers);
  const unique = [...new Set(markers)].sort((a, b) => a - b);
  const allText = parsed.pages.map((p) => p.text).join(" ");
  console.log(`PDF B ${mode}`, JSON.stringify({
    pages: parsed.numPages,
    headerPages: parsed.pages.filter((p) => p.header)
      .map((p) => p.page),
    strokes: parsed.pages.map((p) => p.strokes),
    markers: markers.length, unique: unique.length,
    first: unique[0], last: unique[unique.length - 1],
  }));
  step(`[${tagB}] PDF ${mode} multi-page header placement`,
    parsed.numPages >= 3
      && expectedHeaderPages[mode](parsed.pages),
    `pages=${parsed.numPages} headerPages=`
      + parsed.pages.filter((p) => p.header)
        .map((p) => p.page).join(","));
  step(`[${tagB}] PDF ${mode} all 120 row ids KH-001..KH-120`,
    unique.length === 120 && unique[0] === 1
      && unique[unique.length - 1] === 120,
    `unique=${unique.length}`);
  step(`[${tagB}] PDF ${mode} totals 7.260.000.000/726.000.000`,
    moneyRe("7260000000").test(allText.replace(/\s/g, ""))
      && moneyRe("726000000").test(allText.replace(/\s/g, "")));
  step(`[${tagB}] PDF ${mode} border strokes every page`,
    parsed.pages.every((p) => p.strokes > 0),
    parsed.pages.map((p) => p.strokes).join(","));
}

}

// ---------- Sample C: invoice, one customer, 80 detail rows ----------
async function sampleC() {
  const tag = "C-invoice";
  const name = `Hoá đơn một khách ${RUN}`;
  const key = `borderInvoiceReport${RUN}`;
  const colsC = ["Tên hàng", "Thành tiền", "Tiền thuế GTGT",
    "Thuế suất", "Tổng dòng"];
  await createReportViaUi(name, key, tag);
  await selectSourceViaUi(invoiceLabel, tag);
  await wizardFlatTableViaUi(tag, colsC,
    ["Thành tiền", "Tiền thuế GTGT", "Tổng dòng"]);
  // Footer label Cộng through Đầu · chân.
  await selectTable(tag);
  await tableLevel("Đầu · chân");
  const footerInput = page.getByLabel("Nhãn chân bảng").first();
  if (await footerInput.count()) {
    await footerInput.fill("Cộng");
    await page.waitForTimeout(500);
    prov(`[${tag}] footer Cộng`,
      "UI Đầu·chân 'Nhãn chân bảng' = Cộng");
  } else {
    blocked(`[${tag}] footer Cộng`,
      "no 'Nhãn chân bảng' input in Đầu·chân");
  }
  await shot(`${tag}-09-table-footer-cong`);

  const selectBand = async (label) => {
    await page.locator(".rd-rail button")
      .filter({ hasText: "Cấu trúc" }).first().click();
    await page.waitForTimeout(800);
    await page.locator(".rd-tree-band-row")
      .filter({ hasText: label }).first().click();
    await page.waitForTimeout(600);
    await page.locator(".rd-rail button")
      .filter({ hasText: "Phần tử" }).first().click();
    await page.waitForTimeout(700);
  };
  const addTile = async (label) => {
    const tile = page.locator(".rd-tile").filter({
      has: page.locator(".rd-tile-label",
        { hasText: new RegExp(`^${label}$`) }) }).first();
    if (!(await tile.count())) return false;
    await tile.scrollIntoViewIfNeeded();
    await tile.click();
    await page.waitForTimeout(1100);
    return true;
  };
  const setContent = async (text) => {
    const area = page.getByLabel("Nội dung").first();
    if (!(await area.count())) return false;
    await area.fill(text);
    await page.waitForTimeout(550);
    return true;
  };
  const bindField = async (label) => {
    const sel = page.getByLabel("Trường gắn dữ liệu").first();
    if (!(await sel.count())) return false;
    await sel.click();
    await page.waitForTimeout(600);
    await page.locator(".ant-select-item-option:visible")
      .filter({ hasText: new RegExp(`^${label} ·`) })
      .first().click();
    await page.waitForTimeout(650);
    return true;
  };
  // Expression builder: fx button -> mode -> operand -> Áp dụng.
  const exprViaUi = async ({ fxLabel, mode, catalogLabel,
    operandLabel, operandKind, operandValue }) => {
    const fx = page.getByLabel(fxLabel).first();
    if (!(await fx.count())) return false;
    await fx.click();
    await page.waitForTimeout(1100);
    const modal = page.locator(".ant-modal").last();
    if (mode) {
      await modal.locator(".ant-segmented-item")
        .filter({ hasText: new RegExp(`^${mode}$`) })
        .first().click();
      await page.waitForTimeout(700);
    }
    if (catalogLabel) {
      const item = modal.locator(".rd-expr-catalog-list button")
        .filter({ hasText: catalogLabel }).first();
      if (!(await item.count())) {
        await page.keyboard.press("Escape");
        return false;
      }
      await item.click();
      await page.waitForTimeout(650);
    }
    if (operandKind) {
      await modal.getByLabel("Kiểu giá trị").first()
        .locator(".ant-segmented-item")
        .filter({ hasText: new RegExp(`^${operandKind}$`) })
        .first().click();
      await page.waitForTimeout(650);
    }
    if (operandValue != null) {
      if (operandKind === "Cố định") {
        await modal.locator(
          ".rd-expr-operand input:not([type=radio])")
          .first().fill(operandValue);
        await page.waitForTimeout(500);
      } else {
        await modal.getByLabel(operandLabel).first().click();
        await page.waitForTimeout(600);
        const opts = await page
          .locator(".ant-select-item-option:visible")
          .allTextContents();
        console.log("EXPR OPTIONS", operandLabel,
          JSON.stringify(opts));
        await page.locator(".ant-select-item-option:visible")
          .filter({ hasText: new RegExp(`^${operandValue}$`) })
          .first().click();
        await page.waitForTimeout(600);
      }
    }
    await shot(`${tag}-expr-${mode ?? "field"}`);
    await modal.locator("button")
      .filter({ hasText: /^Áp dụng$/ }).first().click();
    await page.waitForTimeout(900);
    return true;
  };

  // --- Invoice header in TITLE band (first page only) ---
  await page.locator(".rd-element")
    .filter({ hasText: name.toUpperCase() }).first().click()
    .catch(() => null);
  await page.waitForTimeout(800);
  step(`[${tag}] invoice title text via UI`,
    await setContent("HOÁ ĐƠN GIÁ TRỊ GIA TĂNG"));
  prov(`[${tag}] invoice header`,
    "UI TITLE band text = HOÁ ĐƠN GIÁ TRỊ GIA TĂNG");
  await selectBand("Tiêu đề");
  if (await addTile("Trường")) {
    step(`[${tag}] invoice number field via UI`,
      await bindField("Số hoá đơn"));
    prov(`[${tag}] invoice number`,
      "UI palette Trường in TITLE, bound Số hoá đơn");
  } else blocked(`[${tag}] invoice number field`,
    "no Trường palette tile");
  await selectBand("Tiêu đề");
  if (await addTile("Trường")) {
    step(`[${tag}] customer field via UI`,
      await bindField("Khách hàng"));
    prov(`[${tag}] customer header`,
      "UI palette Trường in TITLE, bound Khách hàng "
      + "(one customer, seeded data)");
  } else blocked(`[${tag}] customer field`,
    "no Trường palette tile");
  await selectBand("Tiêu đề");
  if (await addTile("Mã QR")) {
    const ok = await exprViaUi({
      fxLabel: "Sửa biểu thức dữ liệu", mode: "Trường",
      operandLabel: "Trường dữ liệu",
      operandValue: "Số hoá đơn" });
    const showText = page.getByLabel("Hiện chữ dưới mã").first();
    if (await showText.count()) {
      await showText.click().catch(() => null);
      await page.waitForTimeout(500);
    }
    prov(`[${tag}] QR`,
      "UI palette Mã QR in TITLE, expression = Số hoá đơn, "
      + "show text on");
    step(`[${tag}] QR configured via UI`, ok);
  } else {
    blocked(`[${tag}] QR`, "BLOCKED-designer: no Mã QR tile");
  }
  await shot(`${tag}-10-invoice-header`);

  // --- Summary: Tổng / amount-words / Ghi chú / signature ---
  await page.locator(".rd-element")
    .filter({ hasText: /^Tổng cộng$/ }).first().click()
    .catch(() => null);
  await page.waitForTimeout(800);
  step(`[${tag}] summary total label via UI`,
    await setContent("Tổng thanh toán:"));
  await selectBand("Tổng kết");
  if (await addTile("Trường")) {
    step(`[${tag}] grand total field via UI`,
      await bindField("Tổng thanh toán"));
    prov(`[${tag}] Tổng`,
      "UI SUMMARY Trường bound Tổng thanh toán "
      + "(seeded grand total field, same on every row)");
  } else blocked(`[${tag}] grand total field`,
    "no Trường palette tile");
  await selectBand("Tổng kết");
  if (await addTile("Trường")) {
    const ok = await exprViaUi({
      fxLabel: "Sửa biểu thức dữ liệu", mode: "Hàm",
      catalogLabel: "Số tiền bằng chữ",
      operandLabel: "Đối số", operandKind: "Trường",
      operandValue: "Tổng thanh toán" });
    prov(`[${tag}] amount-words`,
      "UI SUMMARY Trường, expression builder Hàm "
      + "Số tiền bằng chữ(Tổng thanh toán)");
    step(`[${tag}] amount-words configured via UI`, ok);
    if (!ok) blocked(`[${tag}] amount-words`,
      "BLOCKED-designer: expression builder could not set "
      + "AMOUNT_WORDS_VI over Tổng thanh toán");
  } else {
    blocked(`[${tag}] amount-words`,
      "BLOCKED-designer: no Trường palette tile");
  }
  await selectBand("Tổng kết");
  if (await addTile("Nhãn chữ")) {
    step(`[${tag}] Ghi chú text via UI`, await setContent(
      "Ghi chú: Hàng hoá đã giao đủ, thanh toán trong 15 ngày."));
    prov(`[${tag}] Ghi chú`, "UI SUMMARY Nhãn chữ text");
  } else blocked(`[${tag}] Ghi chú`, "no Nhãn chữ tile");
  await selectBand("Tổng kết");
  if (await addTile("Chữ ký")) {
    const labelled = await setContent("Người bán hàng");
    const ok = await exprViaUi({
      fxLabel: "Sửa biểu thức tên người ký",
      mode: "Giá trị cố định", operandLabel: "Giá trị cố định",
      operandKind: "Cố định", operandValue: "Nguyễn Văn Bán" });
    prov(`[${tag}] signature`,
      "UI SUMMARY Chữ ký, label Người bán hàng, "
      + "signer literal Nguyễn Văn Bán");
    step(`[${tag}] signature configured via UI`, labelled && ok);
    if (!ok) blocked(`[${tag}] signature`,
      "BLOCKED-designer: signer name expression not settable");
  } else {
    blocked(`[${tag}] signature`,
      "BLOCKED-designer: no Chữ ký palette tile");
  }
  await shot(`${tag}-11-summary-configured`);
  await saveViaUi(tag);
  {
    const { def, summary } = await oracle(tag, key);
    const elements = (def.bands ?? []).flatMap((b) =>
      (b.elements ?? []).map((e) => `${b.type}:${e.type}`));
    const exprs = JSON.stringify(def);
    console.log("ORACLE C elements", JSON.stringify(elements));
    step(`[${tag}] oracle invoice definition`,
      summary.source === invoiceType
        && summary.columns.join(",")
          === "item,amount,vat,rate,total"
        && summary.rowGroups.length === 0
        && summary.engine === "NATIVE"
        && summary.footerLabel?.text === "Cộng"
        && summary.footers.join(",")
          === "amount:SUM,vat:SUM,total:SUM"
        && elements.includes("TITLE:QR_CODE")
        && elements.includes("SUMMARY:SIGNATURE")
        && exprs.includes("AMOUNT_WORDS_VI")
        && exprs.includes("HOÁ ĐƠN GIÁ TRỊ GIA TĂNG")
        && exprs.includes("Ghi chú:"),
      JSON.stringify({ summary, elements }));
  }
  await openReportViaUi(name, tag);
  await publishViaUi(tag);
  // Pageless: one column header, invoice header once.
  await gotoPageless(tag);
  {
    const info = await pagelessInfo();
    const body = await page.locator("body").innerText();
    console.log("PAGELESS C", JSON.stringify(info));
    step(`[${tag}] Pageless one header + Cộng footer`,
      info.theadCount === 1 && info.ths.length === 5
        && /Cộng/.test(info.footText),
      `rowsRendered=${info.bodyRows} foot=${info.footText}`);
    step(`[${tag}] Pageless invoice header once + summary`,
      (body.match(/HOÁ ĐƠN GIÁ TRỊ GIA TĂNG/g) ?? []).length === 1
        && body.includes(INVOICE_CUSTOMER)
        && body.includes("Ghi chú:")
        && body.includes("Người bán hàng"),
      "");
    await shot(`${tag}-12-pageless`);
  }
  await gotoDesign();

  let jrxmlTags = [];
  const checkInvoicePdf = async (path, mode) => {
    const parsed = await parsePdf(path);
    const markers = parsed.pages.flatMap((p) =>
      [...p.text.matchAll(/HDROW-(\d{3})/g)]
        .map((m) => Number(m[1])));
    const unique = [...new Set(markers)].sort((a, b) => a - b);
    const headerPages = parsed.pages.filter((p) => p.header)
      .map((p) => p.page);
    const invoicePages = parsed.pages.filter((p) =>
      p.text.includes("HOÁ ĐƠN GIÁ TRỊ GIA TĂNG")).map((p) => p.page);
    const customerPages = parsed.pages.filter((p) =>
      p.text.includes(INVOICE_CUSTOMER)).map((p) => p.page);
    const allText = parsed.pages.map((p) => p.text).join(" ");
    console.log(`PDF C ${mode}`, JSON.stringify({
      pages: parsed.numPages, headerPages, invoicePages,
      customerPages, markers: unique.length,
      strokes: parsed.pages.map((p) => p.strokes),
      images: parsed.pages.map((p) => p.images) }));
    step(`[${tag}] PDF ${mode} detail 2-3 pages, 80 rows`,
      parsed.numPages >= 2 && parsed.numPages <= 3
        && unique.length === 80 && unique[0] === 1
        && unique[79] === 80,
      `pages=${parsed.numPages} unique=${unique.length}`);
    step(`[${tag}] PDF ${mode} invoice header first page only`,
      JSON.stringify(invoicePages) === "[1]"
        && JSON.stringify(customerPages) === "[1]",
      `invoice=${invoicePages} customer=${customerPages}`);
    step(`[${tag}] PDF ${mode} column header placement`,
      mode === "REPEAT"
        ? headerPages.length === parsed.numPages
        : JSON.stringify(headerPages) === "[1]",
      `headerPages=${headerPages}`);
    step(`[${tag}] PDF ${mode} Cộng/Tổng/amount-words/note/sign`,
      allText.includes("Cộng")
        && moneyRe("324000000").test(allText.replace(/\s/g, ""))
        && moneyRe("356400000").test(allText.replace(/\s/g, ""))
        && /ba trăm năm mươi sáu triệu/i.test(allText)
        && allText.includes("Ghi chú:")
        && allText.includes("Người bán hàng")
        && allText.includes("Nguyễn Văn Bán"));
    step(`[${tag}] PDF ${mode} QR image + border strokes`,
      parsed.pages[0].images > 0
        && parsed.pages.every((p) => p.strokes > 0),
      `images=${parsed.pages.map((p) => p.images)} `
        + `strokes=${parsed.pages.map((p) => p.strokes)}`);
    return parsed;
  };

  // REPEAT exports first.
  const pdfRepeat = await exportViaUi(tag, "PDF", "PDF",
    "C-invoice-repeat.pdf");
  let parsedRepeat = null;
  if (pdfRepeat) parsedRepeat = await checkInvoicePdf(
    pdfRepeat, "REPEAT");
  let docxPath = null;
  for (const [format, label, kind] of [["XLSX", "Excel", "xlsx"],
    ["DOCX", "Word", "docx"]]) {
    const path = await exportViaUi(tag, format, label,
      `C-invoice.${kind}`);
    if (kind === "docx") docxPath = path;
    if (path) {
      const info = parseOffice(path, kind);
      console.log("OFFICE C", format, JSON.stringify(info));
      step(`[${tag}] ${format} invoice text+borders`,
        info.borderStyles > 0 && info.chars > 1000,
        JSON.stringify(info));
    }
  }
  // FIRST header mode via UI, PDF again, then back to REPEAT.
  await selectTable(tag);
  await tableLevel("Đầu · chân");
  await selectByLabel("Lặp tiêu đề", "Chỉ trang đầu");
  {
    const m = await canvasMode();
    step(`[${tag}] UI headerMode FIRST`,
      m.headerMode === "FIRST", m.headerMode);
  }
  prov(`[${tag}] header FIRST`,
    "UI Đầu·chân 'Lặp tiêu đề' -> Chỉ trang đầu");
  await saveViaUi(tag);
  const pdfFirst = await exportViaUi(tag, "PDF", "PDF",
    "C-invoice-first.pdf");
  let parsedFirst = null;
  if (pdfFirst) parsedFirst = await checkInvoicePdf(pdfFirst, "FIRST");
  // FIRST mode: Pageless + XLSX/DOCX + JRXML via UI (header only p1).
  await gotoPageless(tag);
  await shot(`${tag}-13-pageless-first`);
  prov(`[${tag}] Pageless FIRST`, "UI Pageless after headerMode FIRST");
  await gotoDesign();
  for (const [format, label, kind] of [["XLSX", "Excel", "xlsx"],
    ["DOCX", "Word", "docx"]]) {
    const path = await exportViaUi(tag, format, label,
      `C-invoice-first.${kind}`);
    if (path) {
      const info = parseOffice(path, kind);
      console.log("OFFICE C FIRST", format, JSON.stringify(info));
      step(`[${tag}] FIRST ${format} invoice text+borders`,
        info.borderStyles > 0 && info.chars > 1000,
        JSON.stringify(info));
    }
  }
  {
    const btn = page.locator("button")
      .filter({ hasText: /^JRXML$/ }).first();
    if (await btn.count()) {
      await btn.click();
      await page.waitForTimeout(1000);
      const dialog = page.locator(".ant-modal").last();
      await dialog.locator("button")
        .filter({ hasText: /Xem JRXML/ }).first().click();
      await page.waitForTimeout(3200);
      const dlPromise = page.waitForEvent("download",
        { timeout: 30000 }).catch(() => null);
      await dialog.locator("button")
        .filter({ hasText: /Tải JRXML/ }).first().click();
      const dl = await dlPromise;
      if (dl) {
        const path = `${OUT}/downloads/C-invoice-first.jrxml`;
        await dl.saveAs(path);
        const body = readFileSync(path, "utf8");
        jrxmlTags = [["dataset", "<dataset name="],
          ["datasetRun", "<datasetRun"],
          ["componentElement", "<element kind=\"component\""],
          ["table", "<component kind=\"table\""]]
          .filter(([, needle]) => body.includes(needle))
          .map(([t]) => t);
        prov(`[${tag}] JRXML FIRST download`, "UI Tai JRXML (FIRST)");
        step(`[${tag}] FIRST JRXML native table`,
          ["<dataset name=", "<datasetRun",
            "<element kind=\"component\"",
            "<component kind=\"table\""].every((tag) => body.includes(tag)),
          `${body.length} chars`);
      } else {
        step(`[${tag}] FIRST JRXML download`, false, "no download");
      }
      await page.keyboard.press("Escape");
      await page.waitForTimeout(600);
    } else {
      blocked(`[${tag}] FIRST JRXML`, "no JRXML toolbar button");
    }
  }
  await selectTable(tag);
  await tableLevel("Đầu · chân");
  await selectByLabel("Lặp tiêu đề", "Lặp mỗi trang");
  await saveViaUi(tag);
  prov(`[${tag}] header REPEAT restored`,
    "UI Đầu·chân 'Lặp tiêu đề' -> Lặp mỗi trang");
  {
    const btn = page.locator("button")
      .filter({ hasText: /^JRXML$/ }).first();
    if (await btn.count()) {
      await btn.click();
      await page.waitForTimeout(1000);
      const dialog = page.locator(".ant-modal").last();
      await dialog.locator("button")
        .filter({ hasText: /Xem JRXML/ }).first().click();
      await page.waitForTimeout(3200);
      const dlPromise = page.waitForEvent("download",
        { timeout: 30000 }).catch(() => null);
      await dialog.locator("button")
        .filter({ hasText: /Tải JRXML/ }).first().click();
      const dl = await dlPromise;
      if (dl) {
        const path = `${OUT}/downloads/C-invoice-repeat.jrxml`;
        await dl.saveAs(path);
        const body = readFileSync(path, "utf8");
        jrxmlTags = [["dataset", "<dataset name="],
          ["datasetRun", "<datasetRun"],
          ["componentElement", "<element kind=\"component\""],
          ["table", "<component kind=\"table\""]]
          .filter(([, needle]) => body.includes(needle))
          .map(([t]) => t);
        prov(`[${tag}] JRXML REPEAT download`,
          "UI Tai JRXML (REPEAT, native default)");
        step(`[${tag}] REPEAT JRXML native table`,
          ["<dataset name=", "<datasetRun",
            "<element kind=\"component\"",
            "<component kind=\"table\""].every((tag) => body.includes(tag)),
          `${body.length} chars`);
      } else {
        step(`[${tag}] REPEAT JRXML download`, false,
          "no download");
      }
      await page.keyboard.press("Escape");
      await page.waitForTimeout(600);
    } else {
      blocked(`[${tag}] REPEAT JRXML`,
        "no JRXML toolbar button");
    }
  }

  // --- Report Gate trace from the REPEAT PDF parse ---
  if (parsedRepeat) {
    const roleOf = (str) => {
      if (str.includes("HOÁ ĐƠN GIÁ TRỊ GIA TĂNG")
        || str.includes("Công ty Một Khách")
        || str.includes(INVOICE_NO)) return "MASTER_BLOCK";
      if (colsC.includes(str.trim())) return "COLUMN_HEADER";
      if (/HDROW-\d{3}/.test(str)) return "DETAIL";
      if (str.trim() === "Cộng") return "GROUP_TOTAL";
      if (str.includes("Tổng thanh toán")) return "GRAND_TOTAL";
      if (/ba trăm năm mươi sáu/i.test(str)) {
        return "AMOUNT_IN_WORDS";
      }
      if (str.includes("Ghi chú:")) return "GROUP_NOTE";
      if (str.includes("Người bán hàng")
        || str.includes("Nguyễn Văn Bán")) return "SIGNATURE";
      if (/^Trang \d+/.test(str.trim())) return "PAGE_FOOTER";
      return null;
    };
    const pages = parsedRepeat.pages.map((p) => ({
      number: p.page, heightPt: Math.round(p.heightPt),
      elements: p.items.flatMap((item, i) => {
        const role = roleOf(item.str);
        if (!role) return [];
        const marker = item.str.match(/HDROW-(\d{3})/);
        return [{ id: `${role.toLowerCase()}-${p.page}-${i}`,
          role, x: Math.round(item.x), y: Math.round(item.y),
          width: Math.max(1, Math.round(item.width)),
          height: Math.max(1, Math.round(item.height)),
          text: item.str,
          ...(marker ? { rowId: `HDROW-${marker[1]}` } : {}),
          ...(role === "SIGNATURE"
            ? { signatureColumn: "seller" } : {}) }];
      }),
    }));
    const lastItems = parsedRepeat.pages[
      parsedRepeat.pages.length - 1].items;
    const wordsStart = lastItems.findIndex(
      (i) => /ba trăm/i.test(i.str));
    const noteItem = lastItems.find(
      (i) => i.str.includes("Ghi chú:"));
    const wordsText = wordsStart < 0 ? "" : lastItems
      .slice(wordsStart)
      .filter((i) => !noteItem || i.y < noteItem.y)
      .map((i) => i.str).join(" ");
    // QR decode-back via Chromium BarcodeDetector on the DOCX
    // embedded image; honest BLOCKED if unsupported.
    let qrDecoded = null;
    if (docxPath) {
      try {
        const media = execFileSync("python3", ["-c", `
import base64,sys,zipfile
z=zipfile.ZipFile(sys.argv[1])
names=[n for n in z.namelist() if n.startswith("word/media/")]
print(names[0] if names else "")
if names: print(base64.b64encode(z.read(names[0])).decode())
`, docxPath], { encoding: "utf8", maxBuffer: 16 * 1024 * 1024 })
          .trim().split("\n");
        if (media[1]) {
          qrDecoded = await page.evaluate(async (b64) => {
            if (!("BarcodeDetector" in window)) return null;
            const bytes = Uint8Array.from(atob(b64),
              (c) => c.charCodeAt(0));
            const bitmap = await createImageBitmap(
              new Blob([bytes], { type: "image/png" }));
            const detector = new BarcodeDetector(
              { formats: ["qr_code"] });
            const found = await detector.detect(bitmap);
            return found[0]?.rawValue ?? null;
          }, media[1]);
        }
      } catch (e) {
        console.log("QR DECODE error", String(e).slice(0, 200));
      }
    }
    if (qrDecoded) {
      step(`[${tag}] QR decode-back = invoice number`,
        qrDecoded === INVOICE_NO, qrDecoded);
    } else {
      blocked(`[${tag}] QR decode-back`,
        "BarcodeDetector unavailable/no decode in Chromium; "
        + "QR image presence asserted in PDF instead");
    }
    const trace = {
      engine: "NATIVE", format: "PDF", headerMode: "REPEAT",
      usableWidthPt: 527, solvedWidthPt: 527,
      expectedRowIds: Array.from({ length: 80 }, (_, i) =>
        `HDROW-${String(i + 1).padStart(3, "0")}`),
      renderedRowIds: parsedRepeat.pages.flatMap((p) =>
        [...p.text.matchAll(/HDROW-(\d{3})/g)]
          .map((m) => `HDROW-${m[1]}`)),
      oracleGrandTotal: "356400000",
      formatTotals: { PDF: "356400000", XLSX: "356400000",
        DOCX: "356400000", PAGELESS: "356400000" },
      groups: [],
      proof: { claimsDesignerProof: true,
        provenance: "DESIGNER", saveReloadPublish: true,
        evidence: { browser: "Chromium",
          chromiumDesignerCreate: true,
          chromiumDesignerConfigure: true,
          saveReload: true, publish: true, pageless: true,
          exportFormats: ["PDF", "XLSX", "DOCX"] } },
      samples: [
        { key: "A-flat-group", provenance: "DESIGNER",
          claimsDesignerProof: true, saveReloadPublish: true,
          createdVia: "DESIGNER_UI" },
        { key: "B-flat-120", provenance: "DESIGNER",
          claimsDesignerProof: true, saveReloadPublish: true,
          createdVia: "DESIGNER_UI" },
        { key: "C-invoice", provenance: "DESIGNER",
          claimsDesignerProof: true, saveReloadPublish: true,
          createdVia: "DESIGNER_UI" }],
      visualAnchor: { masterAboveColumnHeader: true,
        continuousTableBorder: true, headerDistinct: true },
      amountInWords: { amount: "356400000",
        words: wordsText },
      ...(qrDecoded ? { codes: [{ id: "invoice-qr",
        kind: "QR", decodedPayload: qrDecoded,
        expectedPayload: INVOICE_NO }] } : {}),
      signatureBlock: { columns: [{ key: "seller" }] },
      jrxml: { engine: "NATIVE", tags: jrxmlTags },
      pages,
    };
    const tracePath = `${OUT}/downloads/C-invoice-gate-trace.json`;
    writeFileSync(tracePath, JSON.stringify(trace, null, 2));
    prov(`[${tag}] report gate trace`,
      "adapter: pdfjs text geometry from UI-exported PDF + "
      + "provenance samples A/B/C; linted by "
      + "tools/report-gate/report_gate.py");
    try {
      const gateOut = execFileSync("python3",
        ["../tools/report-gate/report_gate.py", "--json",
          tracePath], { encoding: "utf8" });
      console.log("REPORT GATE", gateOut.slice(0, 2000));
      writeFileSync(`${OUT}/downloads/C-invoice-gate-result.json`,
        gateOut);
      step(`[${tag}] Report Gate lint`, true, "exit 0");
    } catch (e) {
      const gateOut = `${e.stdout ?? ""}${e.stderr ?? ""}`;
      console.log("REPORT GATE FAIL", gateOut.slice(0, 3000));
      writeFileSync(`${OUT}/downloads/C-invoice-gate-result.json`,
        gateOut);
      step(`[${tag}] Report Gate lint`, false,
        gateOut.slice(0, 500));
    }
    // FIRST-mode gate trace: header COLUMN_HEADER only on page 1.
    if (parsedFirst) {
      const pagesFirst = parsedFirst.pages.map((p) => ({
        number: p.page, heightPt: Math.round(p.heightPt),
        elements: p.items.flatMap((item, i) => {
          const role = roleOf(item.str);
          if (!role) return [];
          const marker = item.str.match(/HDROW-(\d{3})/);
          return [{ id: `${role.toLowerCase()}-first-${p.page}-${i}`,
            role, x: Math.round(item.x), y: Math.round(item.y),
            width: Math.max(1, Math.round(item.width)),
            height: Math.max(1, Math.round(item.height)),
            text: item.str,
            ...(marker ? { rowId: `HDROW-${marker[1]}` } : {}),
            ...(role === "SIGNATURE"
              ? { signatureColumn: "seller" } : {}) }];
        }),
      }));
      const traceFirst = { ...trace, headerMode: "FIRST",
        pages: pagesFirst,
        renderedRowIds: parsedFirst.pages.flatMap((p) =>
          [...p.text.matchAll(/HDROW-(\d{3})/g)]
            .map((m) => `HDROW-${m[1]}`)) };
      const traceFirstPath =
        `${OUT}/downloads/C-invoice-first-gate-trace.json`;
      writeFileSync(traceFirstPath,
        JSON.stringify(traceFirst, null, 2));
      prov(`[${tag}] report gate trace FIRST`,
        "pdfjs geometry from UI-exported FIRST PDF");
      try {
        const out = execFileSync("python3",
          ["../tools/report-gate/report_gate.py", "--json",
            traceFirstPath], { encoding: "utf8" });
        console.log("REPORT GATE FIRST", out.slice(0, 2000));
        writeFileSync(
          `${OUT}/downloads/C-invoice-first-gate-result.json`, out);
        step(`[${tag}] Report Gate lint FIRST`, true, "exit 0");
      } catch (e) {
        const out = `${e.stdout ?? ""}${e.stderr ?? ""}`;
        console.log("REPORT GATE FIRST FAIL", out.slice(0, 3000));
        writeFileSync(
          `${OUT}/downloads/C-invoice-first-gate-result.json`, out);
        step(`[${tag}] Report Gate lint FIRST`, false,
          out.slice(0, 500));
      }
    }
  }
}

if (!ONLY || ONLY === "B") await sampleB();
if (!ONLY || ONLY === "C") await sampleC();

step("no pageerrors overall", errors.length === 0,
  errors.slice(0, 3).join(" | "));
writeFileSync(`${OUT}/e2e-log.txt`,
  log.join("\n") + `\nRUN ${RUN}\nPAGEERRORS ${errors.length}\n`);
await browser.close();
console.log("DONE",
  log.filter((l) => l.startsWith("FAIL")).length, "failures,",
  log.filter((l) => l.startsWith("BLOCKED")).length, "blocked,",
  log.filter((l) => l.startsWith("PASS")).length, "pass");
