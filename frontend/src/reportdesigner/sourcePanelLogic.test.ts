import { describe, expect, it } from "vitest";
import {
  definitionSourceText, errorsByLine, lineOfKey,
  needsOverwriteConfirm, paletteDescriptors,
} from "./sourcePanelLogic";

describe("sourcePanelLogic (parity28-d)", () => {
  it("lineOfKey finds the authored line", () => {
    const text = definitionSourceText({ key: "x", bands: [] });
    expect(lineOfKey(text, "bands")).toBe(3);
    expect(lineOfKey(text, "missing")).toBe(1);
  });

  it("errorsByLine groups by line", () => {
    const byLine = errorsByLine([
      { code: "A", path: "$", message: "a", line: 2, column: 1 },
      { code: "B", path: "$", message: "b", line: 2, column: 5 },
      { code: "C", path: "$", message: "c", line: 7, column: 1 },
    ]);
    expect(byLine.get(2)).toHaveLength(2);
    expect(byLine.get(7)).toHaveLength(1);
  });

  it("overwrite confirm only when hash differs (H-9)", () => {
    expect(needsOverwriteConfirm("a", "b")).toBe(true);
    expect(needsOverwriteConfirm("a", "a")).toBe(false);
    expect(needsOverwriteConfirm(null, "b")).toBe(false);
  });

  it("palette shows approved+valid descriptors only", () => {
    const base = {
      kind: "ELEMENT" as const, version: 1, tenantScope: "GLOBAL",
      binding: "AMOUNT_WORDS_VI", label: "x",
      propertiesSchema: {}, approvedBy: "admin",
    };
    const visible = paletteDescriptors([
      { ...base, key: "a", status: "APPROVED", signatureValid: true },
      { ...base, key: "b", status: "DRAFT", signatureValid: true },
      { ...base, key: "c", status: "REVOKED", signatureValid: true },
      { ...base, key: "d", status: "APPROVED", signatureValid: false },
    ]);
    expect(visible.map((d) => d.key)).toEqual(["a"]);
  });
});
