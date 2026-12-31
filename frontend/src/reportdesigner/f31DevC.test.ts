import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";

/** Dev-C f31 (QA f31-c57 C5/C6): summaryNewPage panel toggle,
 *  image alt in the basic image panel beside sizing/align, and
 *  the Pageless summary page boundary. */
describe("f31 devC summaryNewPage + image alt panel", () => {
  const designer = readFileSync(
    new URL("./ReportDesigner.tsx", import.meta.url), "utf8");
  const pageless = readFileSync(
    new URL("./PagelessViewer.tsx", import.meta.url), "utf8");
  const types = readFileSync(
    new URL("./reportTypes.ts", import.meta.url), "utf8");
  const registry = readFileSync(
    new URL("./propertiesRegistry.ts", import.meta.url), "utf8");

  it("page type + panel toggle write page.summaryNewPage", () => {
    expect(types).toContain("summaryNewPage?: boolean;");
    expect(designer).toContain(
      't("reportPanels.pageSummaryNewPage")');
    expect(designer).toContain(
      "checked={!!value.page.summaryNewPage}");
    expect(designer).toContain(
      "summaryNewPage: summaryNewPage || undefined");
    expect(designer).toContain('"layout.summary-new-page"');
  });

  it("alt sits in the basic image panel, one control only", () => {
    const alignV = designer.indexOf(
      "t('reportDesigner.imageAlignV')");
    const alt = designer.indexOf(
      "t('reportDesigner.imageAltText')");
    const advanced = designer.indexOf('id="advanced"');
    expect(alignV).toBeGreaterThan(-1);
    expect(alt).toBeGreaterThan(alignV);
    expect(alt).toBeLessThan(advanced);
    expect(designer.match(/primary\.image\?\.altText/g))
      .toHaveLength(1);
    expect(registry).toContain(
      '{ key: "image.altText", owner: "content" }');
  });

  it("global search reaches align-in-frame and summary page", () => {
    expect(designer).toContain(
      "[t('reportDesigner.imageAlignV'), [\"IMAGE\"]]");
    expect(designer).toContain(
      '[t("reportPanels.pageSummaryNewPage"), []]');
  });

  it("Pageless marks the summary new-page boundary", () => {
    expect(pageless).toContain("value.page.summaryNewPage");
    expect(pageless).toContain("data-summary-new-page");
    expect(pageless).toContain("summaryBoundary");
  });
});
