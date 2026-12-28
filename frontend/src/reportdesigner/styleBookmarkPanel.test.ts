import { describe, expect, it } from "vitest";
import {
  bookmarkAnchors, nextStyleKey, styleUsage,
} from "./StyleBookmarkPanel";
import { mm, type ReportDefinition } from "./reportTypes";

const def = {
  styles: [{ key: "heading" }, { key: "style_1" }],
  bands: [{
    key: "title", type: "TITLE", height: mm(20),
    elements: [
      { key: "t", type: "TEXT", x: mm(0), y: mm(0), width: mm(50),
        height: mm(8), styleKey: "heading",
        bookmark: { anchor: "chuong1", label: "Chương một", level: 1 } },
      { key: "l", type: "HYPERLINK", x: mm(0), y: mm(9), width: mm(50),
        height: mm(8), styleKey: "heading",
        hyperlink: { anchor: "chuong1" } },
    ],
  }],
} as unknown as ReportDefinition;

describe("PARITY28-E style/bookmark panel logic", () => {
  it("counts style usage across elements", () => {
    expect(styleUsage(def, "heading")).toBe(2);
    expect(styleUsage(def, "style_1")).toBe(0);
  });
  it("next style key avoids collisions", () => {
    expect(nextStyleKey(def)).toBe("style_2");
  });
  it("lists bookmark anchors for internal links", () => {
    expect(bookmarkAnchors(def)).toEqual(["chuong1"]);
  });
});
