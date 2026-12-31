import { readFileSync } from "node:fs";
if (!Promise.withResolvers) Promise.withResolvers = () => { let resolve, reject; const promise = new Promise((res, rej) => { resolve = res; reject = rej; }); return { promise, resolve, reject }; };
const pdfjs = await import("pdfjs-dist/legacy/build/pdf.mjs");
for (const f of process.argv.slice(2)) {
  const data = new Uint8Array(readFileSync(f));
  const doc = await pdfjs.getDocument({ data }).promise;
  console.log(`FILE ${f} pages=${doc.numPages}`);
  for (let p = 1; p <= doc.numPages; p++) {
    const page = await doc.getPage(p);
    const tc = await page.getTextContent();
    console.log(`PAGE ${p}:`, tc.items.map(i => i.str).join(" | "));
  }
}
