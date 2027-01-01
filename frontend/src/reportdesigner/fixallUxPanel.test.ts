import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";

const css = readFileSync(
  "src/reportdesigner/reportDesigner.css", "utf8");
const tsx = readFileSync(
  "src/reportdesigner/ReportDesigner.tsx", "utf8");

/** fixall-ux 2027-01-01 seeded regression: live-measured panel
 *  defects on fg2 6564a159 (Chromium 1600x1000)  page switches
 *  stretched to 159px, table action buttons truncated
 *  ("Ct & n"), Basic/Advanced info tip alone on a wasted row. */
describe("fixall-ux panel defects", () => {
  it("switches and fit button do not stretch in prop rows", () => {
    expect(css).toContain(
      ".rd-properties .rd-row > .rd-inline > .ant-switch");
    expect(css).toMatch(
      /\.ant-switch \{\s*flex: none; justify-self: start;/);
    expect(tsx).toContain('className="rd-fit-btn"');
    expect(css).toContain(".rd-inline > .rd-fit-btn { flex: none; }");
  });
  it("prop action buttons wrap instead of truncating", () => {
    expect(css).toMatch(
      /\.rd-prop-actions \.ant-btn \{\s*flex: 1 1 42%;/);
    expect(css).toContain("white-space: normal; line-height: 1.25;");
  });
  it("info tip shares the Basic/Advanced row", () => {
    expect(css).toMatch(
      /\.rd-prop-level \{\s*flex-direction: row; flex-wrap: wrap;/);
    expect(css).toContain(
      ".rd-prop-level .rd-info-tip { flex: none; }");
  });
});
