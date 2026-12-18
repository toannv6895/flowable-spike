// Browser verify DOC-08 rendition + DOC-10 search (2026-12-18):
// seed Personal (PNG/PDF qua Documents API; docx/txt/csv qua form
// upload vì Documents allowlist chỉ pdf/png/jpg) -> list thumbnail
// thật + icon fallback csv -> drawer docx/txt embed PDF rendition,
// drawer csv icon + Download -> search tên + tổng, filter content
// type/file type, xoá filter về cây -> Ctrl+K Document mở drawer
// -> mobile 390 overflow 0.
// Chạy: PUPPETEER_CORE=~/workspace/flowable-editor-spike/node_modules/puppeteer-core/lib/esm/puppeteer/puppeteer-core.js node rendition-search-check.mjs
// Cần backend 8080 + vite 5173 đang chạy.
const puppeteer = (await import(process.env.PUPPETEER_CORE ?? 'puppeteer-core')).default;
const BASE = 'http://localhost:5173';
const OUT = new URL('.', import.meta.url).pathname;
const wait = (ms) => new Promise((r) => setTimeout(r, ms));
let failures = 0;
const check = (name, ok, detail = '') => {
  console.log(ok ? 'PASS' : 'FAIL', name, detail);
  if (!ok) failures++;
};

// --- docx thật: zip stored tối thiểu POI đọc được ---
const CRC_TABLE = Array.from({ length: 256 }, (_, n) => {
  let c = n;
  for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1;
  return c >>> 0;
});
const crc32 = (buf) => {
  let c = 0xffffffff;
  for (const b of buf) c = CRC_TABLE[(c ^ b) & 0xff] ^ (c >>> 8);
  return (c ^ 0xffffffff) >>> 0;
};
const zipStored = (entries) => {
  const locals = [];
  const centrals = [];
  let offset = 0;
  for (const [name, text] of entries) {
    const nameBuf = Buffer.from(name);
    const data = Buffer.from(text);
    const crc = crc32(data);
    const local = Buffer.alloc(30);
    local.writeUInt32LE(0x04034b50, 0);
    local.writeUInt16LE(20, 4);
    local.writeUInt32LE(crc, 14);
    local.writeUInt32LE(data.length, 18);
    local.writeUInt32LE(data.length, 22);
    local.writeUInt16LE(nameBuf.length, 26);
    locals.push(local, nameBuf, data);
    const central = Buffer.alloc(46);
    central.writeUInt32LE(0x02014b50, 0);
    central.writeUInt16LE(20, 4);
    central.writeUInt16LE(20, 6);
    central.writeUInt32LE(crc, 16);
    central.writeUInt32LE(data.length, 20);
    central.writeUInt32LE(data.length, 24);
    central.writeUInt16LE(nameBuf.length, 28);
    central.writeUInt32LE(offset, 42);
    centrals.push(central, nameBuf);
    offset += 30 + nameBuf.length + data.length;
  }
  const centralSize = centrals.reduce((sum, b) => sum + b.length, 0);
  const end = Buffer.alloc(22);
  end.writeUInt32LE(0x06054b50, 0);
  end.writeUInt16LE(entries.length, 8);
  end.writeUInt16LE(entries.length, 10);
  end.writeUInt32LE(centralSize, 12);
  end.writeUInt32LE(offset, 16);
  return Buffer.concat([...locals, ...centrals, end]);
};
const docxBase64 = zipStored([
  ['[Content_Types].xml',
    '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
    + '<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">'
    + '<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>'
    + '<Default Extension="xml" ContentType="application/xml"/>'
    + '<Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>'
    + '</Types>'],
  ['_rels/.rels',
    '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
    + '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">'
    + '<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>'
    + '</Relationships>'],
  ['word/document.xml',
    '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
    + '<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">'
    + '<w:body><w:p><w:r><w:t>HOP DONG RENDITION DOCX</w:t></w:r></w:p>'
    + '<w:p><w:r><w:t>Noi dung kiem tra preview PDF rendition.</w:t></w:r></w:p>'
    + '</w:body></w:document>'],
]).toString('base64');

const pngBase64 =
  'iVBORw0KGgoAAAANSUhEUgAAAEAAAABACAIAAAAlC+aJAAAAeklEQVR4nO3PUQkAIBTAwFfGZMa3hCH8OITBAtxm7fN1wwUNaEEDWtCAFjSgBQ1oQQNa0IAWNKAFDWhBA1rQgBY0oAUNaEEDWtCAFjSgBQ1oQQNa0IAWNKAFDWhBA1rQgBY0oAUNaEEDWtCAFjSgBQ1oQQNa0IAWPHYBmGYxWlLxJbIAAAAASUVORK5CYII=';
const pdfText = [
  '%PDF-1.4',
  '1 0 obj<</Type/Catalog/Pages 2 0 R>>endobj',
  '2 0 obj<</Type/Pages/Kids[3 0 R]/Count 1>>endobj',
  '3 0 obj<</Type/Page/Parent 2 0 R/MediaBox[0 0 300 200]'
    + '/Contents 4 0 R/Resources<</Font<</F1 5 0 R>>>>>>endobj',
  '4 0 obj<</Length 44>>stream',
  'BT /F1 18 Tf 30 110 Td (Rendition) Tj ET',
  'endstream endobj',
  '5 0 obj<</Type/Font/Subtype/Type1/BaseFont/Helvetica>>endobj',
  'trailer<</Root 1 0 R>>',
  '%%EOF',
].join('\n');

const exe = process.env.CHROME_PATH
  ?? `${process.env.HOME}/.cache/puppeteer/chrome/linux-159.0.8154.59/chrome-linux64/chrome`;
const browser = await puppeteer.launch({ executablePath: exe, headless: true,
  args: ['--no-sandbox', '--disable-dev-shm-usage'] });
const page = await browser.newPage();
let pageerrors = 0;
page.on('pageerror', (e) => { pageerrors++; console.log('PAGEERROR', e.message); });
await page.setViewport({ width: 1440, height: 1100 });
await page.goto(BASE, { waitUntil: 'networkidle2', timeout: 60000 });
await wait(2500);

const stamp = Date.now().toString(36);
const prefix = `rend${stamp}`;
const names = {
  png: `${prefix}-anh.png`,
  pdf: `${prefix}-tailieu.pdf`,
  docx: `${prefix}-hopdong.docx`,
  txt: `${prefix}-ghichu.txt`,
  csv: `${prefix}-bang.csv`,
};
const modelKey = `rendType${stamp}`;
const modelName = `Rend Type ${stamp}`;

// Seed qua API trong page.
const seed = await page.evaluate(async (args) => {
  const headers = { 'X-Tenant': 'default', 'X-User': 'olivia',
    'X-Groups': 'access-forms,access-slas,access-events,access-channels,approvers' };
  const json = { ...headers, 'Content-Type': 'application/json' };
  const b64 = (s, type) => new Blob(
    [Uint8Array.from(atob(s), (c) => c.charCodeAt(0))], { type });

  const model = await fetch(`/api/platform-api/document-models/${args.modelKey}`, {
    method: 'PUT', headers: json,
    body: JSON.stringify({ name: args.modelName }),
  });
  const defs = await (await fetch('/api/platform-api/document-definitions',
    { headers })).json();
  const definition = (defs.items ?? []).find((d) => d.key === args.modelKey);

  const top = await (await fetch('/api/platform-api/folder-items',
    { headers })).json();
  const personal = (top.content ?? []).find((i) => i.name === 'Personal');

  const uploadDoc = async (name, blob) => {
    const form = new FormData();
    form.append('file', blob, name);
    form.append('name', name);
    form.append('parentFolderId', personal.id);
    const res = await fetch('/api/platform-api/folder-items',
      { method: 'POST', headers, body: form });
    return { status: res.status, body: await res.json().catch(() => ({})) };
  };
  const uploadForm = async (name, blob) => {
    const form = new FormData();
    form.append('file', blob, name);
    const res = await fetch('/api/forms/files',
      { method: 'POST', headers, body: form });
    return { status: res.status, body: await res.json().catch(() => ({})) };
  };

  const png = await uploadDoc(args.names.png, b64(args.pngBase64, 'image/png'));
  const pdf = await uploadDoc(args.names.pdf,
    new Blob([args.pdfText], { type: 'application/pdf' }));
  const docx = await uploadForm(args.names.docx, b64(args.docxBase64,
    'application/vnd.openxmlformats-officedocument.wordprocessingml.document'));
  const txt = await uploadForm(args.names.txt,
    new Blob(['GHI CHU RENDITION TEXT\nDong hai kiem tra preview.'],
      { type: 'text/plain' }));
  const csv = await uploadForm(args.names.csv,
    new Blob(['cot1,cot2\n1,2\n3,4\n'], { type: 'text/csv' }));
  const zip = await uploadForm(`${args.prefix}-nen.zip`,
    new Blob(['PK\x03\x04 fake zip'], { type: 'application/zip' }));

  // Rendition fields trong listing Personal.
  let listing = await (await fetch(
    `/api/platform-api/folder-items/${personal.id}?showFolders=false`,
    { headers })).json();
  // Gắn content type cho docx (id lấy từ listing; form upload
  // response không mang id ở top-level).
  let attach = 0;
  const docxItem = (listing.content ?? [])
    .find((i) => i.name === args.names.docx);
  if (docxItem?.id && definition?.id) {
    const res = await fetch(
      `/api/content-api/content-service/content-items/${docxItem.id}`,
      { method: 'PUT', headers: json,
        body: JSON.stringify({ definitionId: definition.id }) });
    attach = res.status;
    listing = await (await fetch(
      `/api/platform-api/folder-items/${personal.id}?showFolders=false`,
      { headers })).json();
  }
  const items = {};
  for (const item of listing.content ?? []) {
    if (Object.values(args.names).includes(item.name)) {
      items[item.name] = {
        thumbnailUrl: item.thumbnailUrl ?? null,
        previewUrl: item.previewUrl ?? null,
        thumbnailRenditionAvailable: item.thumbnailRenditionAvailable,
        pdfRenditionAvailable: item.pdfRenditionAvailable,
        definitionName: item.definitionName ?? null,
      };
    }
  }
  return {
    model: model.status, definitionId: definition?.id ?? null,
    personalId: personal?.id ?? null,
    png: png.status, pdf: pdf.status, docx: docx.status,
    txt: txt.status, csv: csv.status, zip: zip.status, attach, docxId: docxItem?.id ?? null, items,
  };
}, { names, prefix, modelKey, modelName, pngBase64, pdfText, docxBase64 });
check('seed model + Personal', seed.model === 200 && Boolean(seed.definitionId)
  && Boolean(seed.personalId), JSON.stringify({ model: seed.model }));
check('upload PNG/PDF qua Documents, docx/txt/csv qua form',
  [seed.png, seed.pdf, seed.docx, seed.txt, seed.csv]
    .every((s) => s === 200 || s === 201),
  JSON.stringify({ png: seed.png, pdf: seed.pdf, docx: seed.docx,
    txt: seed.txt, csv: seed.csv }));
check('zip bị allowlist chặn (không upload được)',
  seed.zip >= 400 && seed.zip < 500, `zip=${seed.zip}`);
check('gắn content type cho docx', seed.attach === 200
  && seed.items[names.docx]?.definitionName === modelName,
  JSON.stringify({attach: seed.attach, docxId: seed.docxId, item: seed.items[names.docx]}));
check('rendition fields: png/pdf/docx/txt có thumbnail, csv không',
  Boolean(seed.items[names.png]?.thumbnailUrl)
  && Boolean(seed.items[names.pdf]?.thumbnailUrl)
  && Boolean(seed.items[names.docx]?.thumbnailUrl)
  && Boolean(seed.items[names.txt]?.thumbnailUrl)
  && !seed.items[names.csv]?.thumbnailUrl
  && Boolean(seed.items[names.docx]?.previewUrl)
  && !seed.items[names.csv]?.previewUrl,
  JSON.stringify(seed.items));

const bodyText = () => page.evaluate(() => document.body.innerText);
const waitText = async (needle, timeout = 15000) => {
  try {
    await page.waitForFunction(
      (text) => document.body.innerText.includes(text),
      { timeout }, needle);
    return true;
  } catch { return false; }
};
const clickExact = async (label) => {
  await page.evaluate((text) => {
    const el = [...document.querySelectorAll('button,a,[role=tab]')]
      .filter((e) => e.textContent.trim() === text)
      .sort((a, b) => a.children.length - b.children.length)[0];
    el?.click();
  }, label);
  await wait(1800);
};
const rowState = (name) => page.evaluate((n) => {
  const row = [...document.querySelectorAll('.doc-row')]
    .find((r) => r.textContent.includes(n));
  if (!row) return null;
  const img = row.querySelector('img.doc-thumb');
  return {
    text: row.textContent.trim().slice(0, 120),
    imgNatural: img ? img.naturalWidth : 0,
    hasIcon: Boolean(row.querySelector('span.doc-thumb svg')),
  };
}, name);
const waitRowThumb = async (name, timeout = 20000) => {
  try {
    await page.waitForFunction((n) => {
      const row = [...document.querySelectorAll('.doc-row')]
        .find((r) => r.textContent.includes(n));
      const img = row?.querySelector('img.doc-thumb');
      return Boolean(img && img.naturalWidth > 0);
    }, { timeout }, name);
    return true;
  } catch { return false; }
};
const openRow = async (name) => {
  await page.evaluate((n) => {
    const row = [...document.querySelectorAll('.doc-row')]
      .find((r) => r.textContent.includes(n));
    row?.querySelector('.doc-name-text')?.click();
  }, name);
  await wait(2500);
};
const drawerState = () => page.evaluate(() => {
  const drawer = document.querySelector('.doc-detail-title')
    ?.closest('.ant-drawer') ?? document.querySelector('.ant-drawer-open');
  if (!drawer) return null;
  const iframe = drawer.querySelector('iframe.doc-preview-pdf');
  const img = drawer.querySelector('img.doc-preview');
  return {
    text: drawer.innerText.slice(0, 300),
    iframeSrc: iframe?.getAttribute('src') ?? null,
    imgNatural: img ? img.naturalWidth : 0,
    noPreview: Boolean(drawer.querySelector('.doc-preview-empty')),
    hasDownload: [...drawer.querySelectorAll('button')]
      .some((b) => b.textContent.trim() === 'Download'),
  };
});
const closeDrawer = async () => {
  await page.evaluate(() => {
    document.querySelector('.ant-drawer-close')?.click();
  });
  await wait(1200);
};

// (1) Work > Documents > Personal: thumbnail thật + icon fallback.
await clickExact('Work');
await clickExact('Documents');
check('Documents hiện Personal', await waitText('Personal'));
await openRow('Personal');
check('Personal list đủ 5 file seed',
  await waitText(names.csv) && (await bodyText()).includes(names.docx));
for (const key of ['png', 'pdf', 'docx', 'txt']) {
  check(`thumbnail ${key} load thật (naturalWidth>0)`,
    await waitRowThumb(names[key]),
    JSON.stringify(await rowState(names[key])));
}
const csvRow = await rowState(names.csv);
check('csv icon fallback (không img thumbnail)',
  Boolean(csvRow?.hasIcon) && csvRow.imgNatural === 0,
  JSON.stringify(csvRow));
await page.screenshot({ path: `${OUT}01-list-thumbnails.png`, fullPage: true });

// (2) Drawer docx/txt embed PDF rendition; csv icon + Download.
await openRow(names.docx);
let drawer = await drawerState();
check('drawer docx embed PDF rendition',
  Boolean(drawer?.iframeSrc?.startsWith('blob:'))
  && drawer.text.includes(names.docx), JSON.stringify(drawer));
await page.screenshot({ path: `${OUT}02-drawer-docx.png`, fullPage: true });
await closeDrawer();

await openRow(names.txt);
drawer = await drawerState();
check('drawer txt embed PDF rendition',
  Boolean(drawer?.iframeSrc?.startsWith('blob:'))
  && drawer.text.includes(names.txt), JSON.stringify(drawer));
await closeDrawer();

await openRow(names.csv);
drawer = await drawerState();
check('drawer csv không preview: icon + No preview + Download',
  Boolean(drawer?.noPreview) && drawer.hasDownload && !drawer.iframeSrc
  && drawer.text.includes('No preview'), JSON.stringify(drawer));
await closeDrawer();

// (3) Search theo tên + tổng, filter content type/file type, xoá về cây.
await page.type('input[aria-label="Search"]', prefix);
check('search theo tên ra 5 + tổng số', await waitText('5 results')
  && Boolean(await rowState(names.docx))
  && Boolean(await rowState(names.csv)));
await page.evaluate(() => {
  document.querySelector('button[aria-label="Filters"]')?.click();
});
await wait(900);
const pickSelect = async (ariaLabel, optionText) => {
  const input = await page.$(`input[aria-label="${ariaLabel}"]`);
  await input.click();
  await wait(900);
  await page.evaluate((text) => {
    const option = [...document.querySelectorAll(
      '.ant-select-dropdown:not(.ant-select-dropdown-hidden) .ant-select-item-option')]
      .find((e) => e.textContent.trim() === text);
    option?.dispatchEvent(new MouseEvent('mousedown', { bubbles: true }));
    option?.click();
  }, optionText);
  await wait(1800);
};
await pickSelect('Content type', modelName);
check('filter content type còn đúng docx (1 results)',
  await waitText('1 results') && Boolean(await rowState(names.docx))
  && !(await rowState(names.png)),
  (await bodyText()).slice(0, 200));
await page.screenshot({ path: `${OUT}03-search-filters.png`, fullPage: true });

await page.evaluate(() => {
  document.querySelector('button[aria-label="Clear filters"]')?.click();
});
await wait(1800);
check('xoá filter về cây Personal',
  (await bodyText()).includes(names.png)
  && !(await bodyText()).includes('results')
  && await page.evaluate(() =>
    document.querySelector('input[aria-label="Search"]')?.value === ''));

await page.type('input[aria-label="Search"]', prefix);
await waitText('5 results');
await page.evaluate(() => {
  document.querySelector('button[aria-label="Filters"]')?.click();
});
await wait(900);
await pickSelect('File type', 'PDF');
check('filter file type PDF còn đúng 1',
  await waitText('1 results') && Boolean(await rowState(names.pdf))
  && !(await rowState(names.docx)));
await page.evaluate(() => {
  document.querySelector('button[aria-label="Clear filters"]')?.click();
});
await wait(1500);

// (4) Ctrl+K: Document result mở drawer.
await clickExact('Design');
await page.keyboard.down('Control');
await page.keyboard.press('k');
await page.keyboard.up('Control');
await wait(1200);
await page.type('input[aria-label="Quick Search"]', names.docx);
let quick = null;
try {
  await page.waitForFunction((n) => [...document.querySelectorAll(
    '.quick-search-item')].some((e) => e.textContent.includes(n)
    && e.textContent.includes('Document')), { timeout: 15000 }, names.docx);
  quick = true;
} catch { quick = false; }
check('Ctrl+K thấy kết quả Document theo tên file', quick);
await page.screenshot({ path: `${OUT}04-ctrlk-document.png`, fullPage: true });
await page.evaluate((n) => {
  [...document.querySelectorAll('.quick-search-item')]
    .find((e) => e.textContent.includes(n))?.click();
}, names.docx);
await wait(3000);
drawer = await drawerState();
check('chọn Ctrl+K mở Work Documents drawer docx',
  Boolean(drawer) && drawer.text.includes(names.docx)
  && Boolean(drawer.iframeSrc?.startsWith('blob:')),
  JSON.stringify(drawer));
await closeDrawer();

// (5) Mobile 390: search + drawer overflow 0.
await page.setViewport({ width: 390, height: 844 });
await wait(1200);
const searchInput = await page.$('input[aria-label="Search"]');
if (searchInput) {
  await searchInput.click({ clickCount: 3 });
  await page.keyboard.type(prefix);
}
await waitText('5 results', 15000);
await openRow(names.docx);
drawer = await drawerState();
const overflow = await page.evaluate(() =>
  document.documentElement.scrollWidth - document.documentElement.clientWidth);
check('mobile 390 search + drawer mở, overflow 0',
  Boolean(drawer?.text.includes(names.docx)) && overflow <= 0,
  `overflow=${overflow}`);
await page.screenshot({ path: `${OUT}05-mobile-390.png`, fullPage: true });

check('pageerror 0', pageerrors === 0, `pageerrors=${pageerrors}`);
await browser.close();
console.log(failures === 0 ? 'ALL PASS' : `${failures} FAIL`);
process.exit(failures === 0 ? 0 : 1);
