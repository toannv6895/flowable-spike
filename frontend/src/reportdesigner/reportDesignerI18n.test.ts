import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import { designerMessages } from "./messages/designerMessages";

const tsx = readFileSync(
  "src/reportdesigner/ReportDesigner.tsx", "utf8");

/** Đội A 2026-12-25: ReportDesigner không còn chuỗi VI hardcode;
 *  mọi nhãn qua t('reportDesigner.*'), fragment vi/en khớp key +
 *  placeholder. Integrator spread fragment vào i18n/messages.ts. */
describe("report designer i18n", () => {
  it("vi/en cùng tập key, không rỗng, placeholder khớp", () => {
    const viKeys = Object.keys(designerMessages.vi).sort();
    const enKeys = Object.keys(designerMessages.en).sort();
    expect(viKeys).toEqual(enKeys);
    expect(viKeys.length).toBeGreaterThan(300);
    const placeholders = (text: string) =>
      [...text.matchAll(/\{(\d+)\}/g)].map((m) => m[1]).sort();
    for (const key of viKeys) {
      const vi = designerMessages.vi[
        key as keyof typeof designerMessages.vi];
      const en = designerMessages.en[
        key as keyof typeof designerMessages.en];
      expect(vi.trim(), key).not.toBe("");
      expect(en.trim(), key).not.toBe("");
      expect(placeholders(vi), key).toEqual(placeholders(en));
      // EN không còn dấu tiếng Việt sót.
      expect(en, key).not.toMatch(/[àáảãạăắằẳẵặâấầẩẫậèéẻẽẹêếềểễệìíỉĩịòóỏõọôốồổỗộơớờởỡợùúủũụưứừửữựỳýỷỹỵđ]/i);
    }
  });

  it("mọi key dùng trong ReportDesigner.tsx có trong fragment và ngược lại", () => {
    const used = new Set(
      [...tsx.matchAll(/t\('(reportDesigner\.[A-Za-z0-9]+)'/g)]
        .map((m) => m[1]));
    expect([...used].sort())
      .toEqual(Object.keys(designerMessages.vi).sort());
  });

  it("không còn dấu tiếng Việt ngoài comment trong ReportDesigner.tsx", () => {
    const withoutBlockComments = tsx.replace(/\/\*[\s\S]*?\*\//g, "");
    expect(withoutBlockComments).not.toMatch(/[àáảãạăắằẳẵặâấầẩẫậèéẻẽẹêếềểễệìíỉĩịòóỏõọôốồổỗộơớờởỡợùúủũụưứừửữựỳýỷỹỵđ]/i);
  });
});
