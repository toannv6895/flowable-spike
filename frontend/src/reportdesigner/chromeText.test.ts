import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import { designerMessages } from "./messages/designerMessages";
import { panelsMessages } from "./messages/panelsMessages";
import { modelMessages } from "./messages/modelMessages";
import { formatPresets } from "./designerUi";

const tsx = readFileSync(
  "src/reportdesigner/ReportDesigner.tsx", "utf8");
const samplePanel = readFileSync(
  "src/reportdesigner/SampleDataPanel.tsx", "utf8");

/** Chrome/text-icon slice (2026-12-31): short empty-state titles
 *  with detail in a keyboard-focusable tooltip, business language
 *  instead of technical terms, consequence tooltips for ambiguous
 *  labels/symbols, icons on primary CTAs, deduped export warning
 *  and report name. VI/EN move together in one dictionary. */
describe("chrome text/icon", () => {
  it("empty-state and sample intro are short titles, detail in tooltip keys", () => {
    for (const lang of ["vi", "en"] as const) {
      expect(designerMessages[lang][
        "reportDesigner.noSourceYetHint"].length).toBeLessThanOrEqual(30);
      expect(designerMessages[lang][
        "reportDesigner.chooseSourceOrDraftHint"].length)
        .toBeLessThanOrEqual(40);
      expect(panelsMessages[lang][
        "reportPanels.sampleIntro"].length).toBeLessThanOrEqual(60);
      expect(designerMessages[lang][
        "reportDesigner.noSourceYetHintDetail"].length)
        .toBeGreaterThan(30);
      expect(panelsMessages[lang][
        "reportPanels.sampleIntroDetail"].length).toBeGreaterThan(30);
    }
    // Detail reaches the user through infoTip (Tooltip + aria),
    // not hover-only title text.
    expect(tsx).toContain("const infoTip");
    expect(tsx).toContain("aria-label={text} title={text}");
    expect(tsx).toContain(
      "infoTip(t('reportDesigner.noSourceYetHintDetail'))");
    expect(tsx).toContain(
      "infoTip(t('reportPanels.sampleIntroDetail'))");
    expect(samplePanel).toContain("reportPanels.sampleIntroDetail");
  });

  it("blocked actions are a short title plus one issues action", () => {
    for (const lang of ["vi", "en"] as const) {
      for (const key of [
        "reportDesigner.exportBlockedReason",
        "reportDesigner.publishBlockedReason",
        "reportDesigner.saveBlockedReason",
      ] as const) {
        expect(designerMessages[lang][key].length, key)
          .toBeLessThanOrEqual(60);
        expect(designerMessages[lang][key]).not.toContain("{0}");
      }
      expect(designerMessages[lang]["reportDesigner.viewIssues"])
        .toBeTruthy();
    }
    expect(tsx).toContain("designerNotice.issues");
    expect(tsx).toContain("t('reportDesigner.viewIssues')");
    // Export dialog owns its warning: toolbar no longer also
    // raises the same banner behind the dialog.
    expect(tsx).toContain("onClick={() => setExportOpen(true)}");
    expect(tsx).not.toContain(
      "[strictIssues[0].message, strictIssues.length]));\n            }\n            setExportOpen(true)");
  });

  it("no technical terms leak into dictionary UI strings", () => {
    const all = [
      ...Object.values(designerMessages.vi),
      ...Object.values(designerMessages.en),
      ...Object.values(panelsMessages.vi),
      ...Object.values(panelsMessages.en),
      ...Object.values(modelMessages.vi),
      ...Object.values(modelMessages.en),
    ].join("\n");
    for (const term of [
      "master-detail", "(FLATTEN)", "quản trị tenant",
      "tenant admin", "khai chỉ mục", "Bẻ token",
      "Break long token",
    ]) {
      expect(all, term).not.toContain(term);
    }
    // JRXML stays only as the advanced design-file name, explained.
    expect(designerMessages.vi["reportDesigner.jrxml"])
      .toContain("JRXML");
    expect(designerMessages.vi["reportDesigner.jrxmlHint"].length)
      .toBeLessThanOrEqual(110);
  });

  it("ambiguous labels and symbols carry consequence tooltips", () => {
    for (const key of [
      "reportDesigner.fitToPageHint",
      "reportDesigner.pagelessHint",
      "reportDesigner.snapHint",
      "reportDesigner.rulersHint",
      "reportDesigner.propModeHint",
      "reportDesigner.sourceHint",
      "reportDesigner.detailRowsHint",
      "reportDesigner.fxHint",
      "reportDesigner.propMenuHint",
    ] as const) {
      expect(designerMessages.vi[key], key).toBeTruthy();
      expect(designerMessages.en[key], key).toBeTruthy();
      expect(tsx, key).toContain(`t('${key}')`);
    }
    expect(panelsMessages.vi["reportPanels.styleLibraryHint"])
      .toBeTruthy();
    expect(panelsMessages.en["reportPanels.styleLibraryHint"])
      .toBeTruthy();
    expect(tsx).toContain("t('reportPanels.styleLibraryHint')");
    // Column chip: number + full column name for assistive tech.
    expect(tsx).toContain("aria-label={`${i + 1}. ${col.label}`}");
    // Format presets read as examples, never raw patterns.
    for (const preset of formatPresets()) {
      expect(preset.label).not.toContain("#");
    }
  });

  it("primary CTAs carry meaning icons; template reason on card", () => {
    expect(tsx).toContain("icon={<SendOutlined aria-hidden />}");
    expect(tsx).toContain("icon={<TableOutlined aria-hidden />}");
    expect(tsx).toContain(
      "icon={<DatabaseOutlined aria-hidden />}");
    expect(tsx).toContain(
      "icon={<PlayCircleOutlined aria-hidden />}");
    expect(tsx).toContain(
      "icon={<QuestionCircleOutlined aria-hidden />}");
    expect(tsx).toContain("rd-template-reason");
    expect(tsx).toContain(
      "t('reportDesigner.chooseDataSourceInDataPanel')");
  });

  it("header does not repeat the report name; first-run CTA in elements tab", () => {
    const nameUses = tsx.match(/value\.name/g) ?? [];
    // Toolbar title (text + title attr) only; right panel falls
    // back to the page label instead of repeating the name.
    expect(nameUses.length).toBeLessThanOrEqual(3);
    expect(tsx).toContain("rd-first-run-cta");
    expect(tsx).toContain('onClick={() => setLeftTab("data")}');
  });

  it("long prose strings stay under the 100-char budget (VI+EN)", () => {
    for (const lang of ["vi", "en"] as const) {
      const long = [designerMessages, panelsMessages, modelMessages]
        .flatMap((dict) => Object.entries(dict[lang])
          .filter(([, v]) => v.length > 100)
          .map(([k]) => k));
      expect(long, lang).toEqual([]);
    }
    // Min-max row label fits the 108px label column on one line;
    // flex stays discoverable via captions + searchText.
    expect(designerMessages.vi["reportDesigner.columnMinMaxFlex"]
      .length).toBeLessThanOrEqual(14);
    expect(designerMessages.en["reportDesigner.columnMinMaxFlex"]
      .length).toBeLessThanOrEqual(14);
  });
});
