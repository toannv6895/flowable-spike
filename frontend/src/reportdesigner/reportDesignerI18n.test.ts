import { readFileSync, readdirSync } from "node:fs";
import { describe, expect, it } from "vitest";
import { messages } from "../i18n/messages";
import { designerMessages } from "./messages/designerMessages";
import { modelMessages } from "./messages/modelMessages";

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

  it("mọi key fragment được dùng trong designer và ngược lại", () => {
    const files = readdirSync("src/reportdesigner")
      .filter((f) => /\.tsx?$/.test(f) && !f.includes(".test."));
    const all = files.map((f) => readFileSync(
      `src/reportdesigner/${f}`, "utf8")).join("\n");
    const used = new Set(
      [...all.matchAll(/'(reportDesigner\.[A-Za-z0-9.]+)'/g)]
        .map((m) => m[1]));
    // Dynamic system-field labels: systemField.${key}.
    for (const key of Object.keys(designerMessages.vi)) {
      if (key.startsWith("reportDesigner.systemField.")) {
        used.add(key);
      }
    }
    // Dynamic template keys: `reportDesigner.borderEdge_${edge}`
    // and suffix tables ("borderSideTop" -> reportDesigner.*).
    const prefixes = [...all.matchAll(
      /`(reportDesigner\.[A-Za-z0-9_.]*?)\$\{/g)].map((m) => m[1]);
    for (const key of Object.keys(designerMessages.vi)) {
      if (prefixes.some((prefix) => key.startsWith(prefix))) {
        used.add(key);
      }
      const suffix = key.slice("reportDesigner.".length);
      if (all.includes(`"${suffix}"`)
          || all.includes(`'${suffix}'`)) {
        used.add(key);
      }
    }
    expect([...used].sort())
      .toEqual(Object.keys(designerMessages.vi).sort());
  });

  it("không còn dấu tiếng Việt ngoài comment trong ReportDesigner.tsx", () => {
    const withoutBlockComments = tsx
      .replace(/\/\*[\s\S]*?\*\//g, "")
      .split("\n")
      .filter((line) => !line.trim().startsWith("//"))
      .join("\n");
    expect(withoutBlockComments).not.toMatch(/[àáảãạăắằẳẵặâấầẩẫậèéẻẽẹêếềểễệìíỉĩịòóỏõọôốồổỗộơớờởỡợùúủũụưứừửữựỳýỷỹỵđ]/i);
  });
});

/** Native-default slice 2026-12-27: engine labels name the
 *  default/fallback honestly in both locales, and every native
 *  capability reason (MERGE_ROWS_GROUP only after slice A) has a VI+EN message that the central
 *  dictionary actually resolves (no stale inline override). */
describe("native table engine i18n", () => {
  const vi = messages.vi as Record<string, string>;
  const en = messages.en as Record<string, string>;

  it("engine labels: NATIVE is the default, FLATTEN the fallback",
    () => {
      expect(vi["reportTable.engineNative"]).toContain("mặc định");
      expect(vi["reportTable.engineFlatten"]).toBe("Dự phòng");
      expect(en["reportTable.engineNative"]).toContain("default");
      expect(en["reportTable.engineFlatten"]).toBe("Fallback");
      // The old wording presented FLATTEN as the standard path.
      expect(vi["reportTable.engineFlatten"]).not.toBe("Chuẩn");
      expect(en["reportTable.engineFlatten"]).not.toBe("Standard");
    });

  it("every native-gate key exists VI+EN, placeholders match,"
    + " central dict resolves the fragment text", () => {
    const keys = [
      "reportDesigner.validateTableEngine",
      "reportDesigner.validateTableEngineMerge",
      "reportDesigner.validateTableEngineNative",
      "reportDesigner.nativeUnsupportedMergeRowsGroup",
    ] as const;
    const placeholders = (text: string) =>
      [...text.matchAll(/\{(\d+)\}/g)].map((m) => m[1]).sort();
    for (const key of keys) {
      const viText = modelMessages.vi[key];
      const enText = modelMessages.en[key];
      expect(viText?.trim(), key).toBeTruthy();
      expect(enText?.trim(), key).toBeTruthy();
      expect(placeholders(viText), key)
        .toEqual(placeholders(enText));
      expect(enText, key).not.toMatch(
        /[àáảãạăắằẳẵặâấầẩẫậèéẻẽẹêếềểễệìíỉĩịòóỏõọôốồổỗộơớờởỡợùúủũụưứừửữựỳýỷỹỵđ]/i);
      // Spread into messages.ts: t() must return this text, not a
      // leftover inline copy from before the fragment move.
      expect(vi[key], key).toBe(viText);
      expect(en[key], key).toBe(enText);
    }
    // Only the gate summary takes the joined reason list.
    expect(placeholders(
      modelMessages.vi["reportDesigner.validateTableEngineNative"]))
      .toEqual(["0"]);
    // Fallback advice names the fallback label in both locales.
    expect(modelMessages.vi[
      "reportDesigner.validateTableEngineNative"])
      .toContain(vi["reportTable.engineFlatten"]);
    expect(modelMessages.en[
      "reportDesigner.validateTableEngineNative"])
      .toContain(en["reportTable.engineFlatten"]);
  });
});
