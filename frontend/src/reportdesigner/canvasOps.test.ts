import { describe, expect, it } from "vitest";
import {
  createEmptyReport, validateLocal,
} from "./designerModel";
import {
  elementIssueSeverity, groupElements, hyperlinkUrlIssue,
  mmToPt, ptToMm, reorderElement, snapMoveBox, snapResizeDelta,
  ungroupElement,
} from "./canvasOps";
import { mm, type ReportDefinition } from "./reportTypes";

/** Parity A canvas ops: group/ungroup round-trip, outline reorder,
 * hyperlink fence, pt conversion, magnetic resize/multi snap and
 * realtime issue severity (seeded, RG-style). */
function base(): ReportDefinition {
  const def = createEmptyReport("canvas_a", "Canvas A");
  def.dataset = {
    sourceType: "RECORD_TYPE", sourceKey: "src_a", maxRows: 10000,
    fields: [
      { key: "product", label: "Sản phẩm", type: "STRING" },
      { key: "amount", label: "Thành tiền", type: "MONEY" },
    ],
  };
  const title = def.bands.find((b) => b.type === "TITLE")!;
  title.height = mm(40);
  title.elements = [
    { key: "label1", type: "TEXT", text: "Hoá đơn",
      x: mm(0), y: mm(0), width: mm(60), height: mm(8) },
    { key: "label2", type: "TEXT", text: "Số: 001",
      x: mm(100), y: mm(0), width: mm(40), height: mm(8) },
    { key: "link1", type: "HYPERLINK", text: "Chi tiết",
      x: mm(0), y: mm(12), width: mm(40), height: mm(7),
      hyperlink: { url: "https://example.com/hoa-don" } },
  ];
  return def;
}
const title = (def: ReportDefinition) =>
  def.bands.find((b) => b.type === "TITLE")!;

describe("canvas group/ungroup", () => {
  it("wraps selection into container and unwraps losslessly", () => {
    const def = base();
    const grouped = groupElements(def, [
      { bandKey: title(def).key, elementKey: "label1" },
      { bandKey: title(def).key, elementKey: "label2" },
    ]);
    expect(grouped.ok).toBe(true);
    if (!grouped.ok) return;
    const container = title(grouped.def).elements
      .find((e) => e.type === "CONTAINER")!;
    expect(container.x.value).toBe(0);
    expect(container.width.value).toBe(140);
    expect(container.container?.children?.map((c) => c.key))
      .toEqual(["label1", "label2"]);
    expect(container.container?.children?.[1].x.value).toBe(100);
    const restored = ungroupElement(grouped.def, grouped.refs[0]);
    expect(restored.ok).toBe(true);
    if (!restored.ok) return;
    const elements = title(restored.def).elements;
    expect(elements.map((e) => e.key))
      .toEqual(["label1", "label2", "link1"]);
    expect(elements[1].x.value).toBe(100);
    expect(validateLocal(restored.def)
      .filter((i) => i.severity === "error")).toEqual([]);
  });

  it("refuses banned types, cross-band and single selection", () => {
    const def = base();
    title(def).elements.push({
      key: "tbl1", type: "TABLE",
      x: mm(0), y: mm(24), width: mm(100), height: mm(12),
      table: { columns: [], repeatHeader: true },
    });
    expect(groupElements(def, [
      { bandKey: title(def).key, elementKey: "label1" },
      { bandKey: title(def).key, elementKey: "tbl1" },
    ])).toEqual({ ok: false, reason: "type" });
    expect(groupElements(def, [
      { bandKey: title(def).key, elementKey: "label1" },
    ])).toEqual({ ok: false, reason: "selection" });
    const detail = def.bands.find((b) => b.type === "DETAIL")!;
    expect(groupElements(def, [
      { bandKey: title(def).key, elementKey: "label1" },
      { bandKey: detail.key, elementKey: "label2" },
    ])).toEqual({ ok: false, reason: "band" });
  });
});

describe("outline reorder", () => {
  it("moves within band, clamps, no-op outside", () => {
    const def = base();
    const moved = reorderElement(
      def, title(def).key, "link1", 0);
    expect(title(moved).elements.map((e) => e.key))
      .toEqual(["link1", "label1", "label2"]);
    expect(reorderElement(def, title(def).key, "link1", 99)
      .bands.find((b) => b.type === "TITLE")!.elements
      .map((e) => e.key)).toEqual(["label1", "label2", "link1"]);
    expect(reorderElement(def, "nope", "link1", 0)).toBe(def);
  });
});

describe("hyperlink fence", () => {
  it("allows http/https/mailto, blocks script/data/file/creds", () => {
    expect(hyperlinkUrlIssue("https://example.com/a")).toBeNull();
    expect(hyperlinkUrlIssue("http://example.com:8080/a")).toBeNull();
    expect(hyperlinkUrlIssue("mailto:ke.toan@example.com")).toBeNull();
    expect(hyperlinkUrlIssue("javascript:alert(1)")).toBe("scheme");
    expect(hyperlinkUrlIssue("data:text/html,x")).toBe("scheme");
    expect(hyperlinkUrlIssue("file:///etc/passwd")).toBe("scheme");
    expect(hyperlinkUrlIssue("https://user@example.com/"))
      .toBe("format");
    expect(hyperlinkUrlIssue("https://example.com:99999/"))
      .toBe("format");
    expect(hyperlinkUrlIssue("https://example.com/%0a"))
      .toBe("format");
    expect(hyperlinkUrlIssue("")).toBe("empty");
    expect(hyperlinkUrlIssue(undefined)).toBe("empty");
  });

  it("validateLocal flags a javascript: hyperlink before save", () => {
    const def = base();
    title(def).elements.find((e) => e.key === "link1")!
      .hyperlink = { url: "javascript:alert(1)" };
    const codes = validateLocal(def).map((i) => i.code);
    expect(codes).toContain("HYPERLINK_URL");
  });

  it("validateLocal accepts mailto and http hyperlinks", () => {
    const def = base();
    title(def).elements.find((e) => e.key === "link1")!
      .hyperlink = { url: "mailto:ke.toan@example.com" };
    expect(validateLocal(def).map((i) => i.code))
      .not.toContain("HYPERLINK_URL");
  });
});

describe("pt conversion", () => {
  it("round-trips mm through pt at 0.1mm precision", () => {
    expect(mmToPt(25.4)).toBe(72);
    expect(ptToMm(72)).toBe(25.4);
    expect(ptToMm(mmToPt(10))).toBe(10);
  });
});

describe("magnetic snap", () => {
  it("resize edge snaps to sibling edge with a guide", () => {
    const snapped = snapResizeDelta(
      { x: 0, y: 0, width: 59, height: 8 }, "e", 0.4, 0,
      [{ x: 60, y: 0, width: 40, height: 8 }], 190, 40);
    expect(snapped.dx).toBe(1);
    expect(snapped.guides).toEqual([{ axis: "x", at: 60 }]);
  });

  it("multi-drag box snaps to printable centre", () => {
    const snapped = snapMoveBox(
      { x: 0, y: 0, width: 100, height: 8 }, 44.6, 0, [], 190);
    expect(snapped.dx).toBe(45);
    expect(snapped.guides.length).toBeGreaterThan(0);
  });
});

describe("realtime issue severity", () => {
  it("overlap is an error on the element, clean element is null", () => {
    const def = base();
    title(def).elements[1].x = mm(10);
    const issues = validateLocal(def);
    expect(elementIssueSeverity(
      issues, title(def).key, "label1")).toBe("error");
    expect(elementIssueSeverity(
      issues, title(def).key, "link1")).toBeNull();
  });
});
