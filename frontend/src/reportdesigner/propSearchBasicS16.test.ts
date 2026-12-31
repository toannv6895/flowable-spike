import { readFileSync } from "node:fs";
import { createElement } from "react";
import { renderToString } from "react-dom/server";
import { describe, expect, it } from "vitest";
import { PropRowGate, PropSection } from "./PropSection";
import {
  propRowMatchesSearch, propRowVisibleInMode,
  sectionVisibleInMode,
} from "./propertiesRegistry";

const designer = readFileSync(
  new URL("./ReportDesigner.tsx", import.meta.url), "utf8");
const section = readFileSync(
  new URL("./PropSection.tsx", import.meta.url), "utf8");
const semantics = readFileSync(
  new URL("./TableSemanticsPanel.tsx", import.meta.url), "utf8");
const css = readFileSync(
  new URL("./reportDesigner.css", import.meta.url), "utf8");

/** Chrome audit S1+S6 (2026-12-31): search by section/group
 *  name must list the group's rows, the empty state must show
 *  when nothing matches, and a changed row must always surface
 *  in Basic. Root cause was propRow dropping rows before
 *  PropSection could apply its title match, and mode visibility
 *  ignoring changed values. */
describe("S1 search by section title", () => {
  it("group name lists rows whose labels lack the word", () => {
    // Permissions rows are Xem/Thiết kế/Xuất bản/Xuất tệp/In
    // inside "Phân quyền báo cáo": none contains "quyền".
    for (const q of ["Quyền", "Phân quyền", "phan quyen"]) {
      expect(propRowMatchesSearch(
        "Xem", undefined, "Phân quyền báo cáo", q), q).toBe(true);
    }
    expect(propRowMatchesSearch(
      "Xem", undefined, "Phân quyền báo cáo", "xyz-khong-co"))
      .toBe(false);
  });

  it("label and composite searchText still match on their own", () => {
    expect(propRowMatchesSearch(
      "Kiểu chữ", "Gạch chân Gạch ngang Giãn dòng",
      "Hiển thị", "gach chan")).toBe(true);
    expect(propRowMatchesSearch(
      "Kiểu chữ", undefined, "Hiển thị", "kieu chu")).toBe(true);
    expect(propRowMatchesSearch(
      "Kiểu chữ", undefined, "Hiển thị", "")).toBe(true);
  });

  it("propRow defers the decision to the section context", () => {
    // The row is built before PropSection renders, so dropping
    // it in propRow (the old code) loses the section title.
    expect(designer).toContain("<PropRowGate key={label}");
    expect(designer).toContain(
      "surfaceChanged={gate?.surfaceInBasic ?? !!gate?.changed}");
    expect(section).toContain("PropSectionContext.Provider");
    expect(section).toContain("ctx?.titleText");
    // Ancestor titles accumulate for nested sections.
    expect(section).toContain("parentCtx?.titleText");
    // switchRow and the table-semantics rows share the matcher.
    expect(designer).toContain(
      "<PropRowGate label={label}");
    expect(semantics).toContain("propRowMatchesSearch(");
    expect(semantics).toContain("sectionCtx?.titleText");
  });

  it("empty state keys off visible row content", () => {
    // A visible section (note/title) with zero rows, or rows
    // inside hidden sections, must not suppress the empty
    // state when nothing matches.
    expect(css).toContain(
      ".rd-prop-section:not([hidden]) > .rd-prop-fold-body");
    expect(css).toContain(":not(.rd-prop-note):not([hidden])");
    expect(designer).toContain("noMatchingProperties");
  });
});

describe("S6 changed rows surface in Basic", () => {
  it("advanced section surfaces only with a changed row", () => {
    expect(sectionVisibleInMode("advanced", "basic", false))
      .toBe(false);
    expect(sectionVisibleInMode("advanced", "basic", false, true))
      .toBe(true);
    expect(sectionVisibleInMode("basic", "basic", false))
      .toBe(true);
    expect(sectionVisibleInMode("advanced", "advanced", false))
      .toBe(true);
    expect(sectionVisibleInMode("advanced", "basic", true))
      .toBe(true);
  });

  it("Basic shows core + changed, hides unchanged advanced", () => {
    // Underline composite (advanced Display) once changed.
    expect(propRowVisibleInMode(
      "advanced", "basic", false, true)).toBe(true);
    expect(propRowVisibleInMode(
      "advanced", "basic", false, false)).toBe(false);
    // Core rows and Advanced/search are unaffected.
    expect(propRowVisibleInMode(
      "basic", "basic", false, false)).toBe(true);
    expect(propRowVisibleInMode(
      undefined, "basic", false, false)).toBe(true);
    expect(propRowVisibleInMode(
      "advanced", "advanced", false, false)).toBe(true);
    expect(propRowVisibleInMode(
      "advanced", "basic", true, false)).toBe(true);
  });

  it("section scan + forced open + custom chrome hidden", () => {
    expect(section).toContain("hasSurfaceChanged(children)");
    expect(section).toContain("basicChangedSurface");
    expect(section).toContain("rd-basic-hidden");
    expect(css).toContain(
      ".rd-basic-hidden { display: none !important; }");
    // The semantic note (permissions warning) stays visible.
    expect(section).toContain("rd-prop-note");
  });

  it("underline and permission rows carry the changed flag", () => {
    const underline = designer.indexOf('id: "text.underline"');
    expect(underline).toBeGreaterThan(-1);
    expect(designer.slice(underline, underline + 400))
      .toContain("changed: !!primaryStyle?.underline");
    // Phương án B (Toàn chốt 2026-12-31): một hàng tóm tắt
    // Quyền mang changed/marker, dialog sửa đủ 5 quyền.
    const perm = designer.indexOf('id: "permissions.summary"');
    expect(perm).toBeGreaterThan(-1);
    expect(designer.slice(perm, perm + 400))
      .toContain("changed: permissionState.changed");
    expect(designer).toContain(
      "REPORT_PERMISSION_ACTIONS.map((action)");
  });

  it("seeded defaults do not drag a fresh column into Basic", () => {
    // Blank-table seed: flexWeight=1, shrinkPriority=2,
    // cell.fontSizePt = table font. Marker may stay (S2), but
    // surfaceInBasic must compare against the seed/inherited
    // value, not mere presence.
    expect(designer).toContain("selected.flexWeight !== 1");
    expect(designer).toContain(
      "selected.shrinkPriority !== 2");
    expect(designer).toContain(
      "selected.cell.fontSizePt");
    expect(designer).toContain("!== tStyle.fontSizePt");
    expect(designer).toContain(
      'id: "column.header-font-size-override"');
  });

  it("style-library report section no longer leaks tier", () => {
    const hits = designer.match(
      /<PropSection id="style-library"[^>]*mode=\{propMode\}/g)
      ?? [];
    expect(hits.length).toBe(2);
  });
});

describe("S1/S6 rendered section behaviour", () => {
  const row = (label: string, surfaceChanged = false) =>
    createElement(PropRowGate,
      { key: label, label, surfaceChanged, children: null },
      createElement("div", { className: "rd-row" }, label));
  const permissions = (props: Record<string, unknown>) =>
    renderToString(createElement(PropSection, {
      id: "permissions", title: "Phân quyền báo cáo",
      children: null, ...props,
    }, row("Xem"), row("Thiết kế")));

  it("searching the group name renders every group row", () => {
    for (const query of ["Quyền", "phan quyen"]) {
      const html = permissions(
        { searching: true, query, mode: "basic" });
      expect(html, query).toContain("Xem");
      expect(html, query).toContain("Thiết kế");
    }
    const none = permissions(
      { searching: true, query: "xyz-khong-co", mode: "basic" });
    expect(none).not.toContain("Xem");
    expect(none).not.toContain("Thiết kế");
  });

  it("changed advanced row renders in Basic, unchanged hides",
    () => {
      const html = renderToString(createElement(PropSection, {
        id: "display", title: "Hiển thị", mode: "basic",
        children: null,
      }, row("Kiểu chữ", true), row("Màu nền")));
      expect(html).toContain("Kiểu chữ");
      expect(html).not.toContain("Màu nền");
      expect(html).toContain("data-ui-gate-prop-section-changed");
      expect(html).toContain("open");
    });

  it("unchanged advanced section stays out of Basic", () => {
    const html = renderToString(createElement(PropSection, {
      id: "display", title: "Hiển thị", mode: "basic",
        children: null,
    }, row("Kiểu chữ"), row("Màu nền")));
    expect(html).toBe("");
  });

  it("core basic section renders all rows in Basic", () => {
    const html = renderToString(createElement(PropSection, {
      id: "page", title: "Trang", mode: "basic",
      children: null,
    }, row("Khổ giấy"), row("Hướng giấy")));
    expect(html).toContain("Khổ giấy");
    expect(html).toContain("Hướng giấy");
  });
});
