// @vitest-environment jsdom
import { act } from "react";
import { createRoot, type Root } from "react-dom/client";
import {
  afterEach, beforeEach, describe, expect, it, vi,
} from "vitest";
import {
  applyTableWizard, changeDataSource, createEmptyReport,
} from "./designerModel";
import type { ReportDefinition } from "./reportTypes";

/** QA28 DES-1: the dropped-bindings toast must fire on the real
 *  applySource path in ReportModelEditor, not only in the pure
 *  changeDataSource() helper. Host deps are mocked; designerModel
 *  (prune/remap/sort rebuild) is the real implementation. */

const holder = vi.hoisted(() => ({
  def: null as ReportDefinition | null,
  catalog: [] as { key: string; label: string; type: string }[],
  props: null as Record<string, unknown> | null,
  toastWarning: vi.fn(),
}));

vi.mock("../api/design", () => ({
  designApi: {
    getModel: vi.fn(async () => ({ content: "{}", version: 1 })),
    listModels: vi.fn(async () => []),
    saveModelContent: vi.fn(),
  },
}));
vi.mock("../api/recordBuilder", () => ({
  recordBuilderApi: {
    listTypes: vi.fn(async () => []),
    getType: vi.fn(async () => ({ fields: [] })),
  },
}));
vi.mock("../api/rbacPermissions", () => ({
  canWriteDesignGroups: () => true,
  hasAnyPermission: () => true,
  usePermissions: () => ({ status: "ready", permissions: [] }),
}));
vi.mock("../components/ui", () => ({
  EditorLoading: () => null,
  toastApiError: vi.fn(),
  toastError: vi.fn(),
  toastSuccess: vi.fn(),
  toastWarning: holder.toastWarning,
}));
vi.mock("../components/editorVersion", () => ({
  usePublishEditorVersion: () => undefined,
}));
vi.mock("../components/saveAll", () => ({
  useSaveAllRegistration: () => undefined,
}));
vi.mock("./ReportDesigner", () => ({
  default: (props: Record<string, unknown>) => {
    holder.props = props;
    return null;
  },
}));
vi.mock("./reportApi", () => ({
  downloadBlob: vi.fn(),
  exportReportJrxml: vi.fn(),
  fetchPagelessRows: vi.fn(),
  fetchReportAcl: vi.fn(async () => []),
  fetchReportDataset: vi.fn(async () => holder.catalog),
  fetchReportVersions: vi.fn(async () => []),
  parseReportDefinition: () => holder.def,
  importReportJrxml: vi.fn(),
  printBlob: vi.fn(),
  publishReport: vi.fn(),
  renderReport: vi.fn(),
  renderReportWithMeta: vi.fn(),
  replaceReportAcl: vi.fn(),
  saveReportDraft: vi.fn(),
  validateReport: vi.fn(),
}));
vi.mock("../i18n", async (importOriginal) => ({
  ...(await importOriginal<Record<string, unknown>>()),
  getLocale: () => "vi",
  t: (key: string, args?: unknown[]) =>
    (args ? `${key}:${args.join(",")}` : key),
  useLocale: () => "vi",
}));

import { ReportModelEditor } from "./ReportModelEditor";

(globalThis as Record<string, unknown>).IS_REACT_ACT_ENVIRONMENT = true;

function groupedDef(): ReportDefinition {
  const def = createEmptyReport("qa28des1", "QA28 DES-1");
  def.dataset = {
    sourceType: "RECORD_TYPE", sourceKey: "src_a", maxRows: 10000,
    fields: [
      { key: "region", label: "Khu vực", type: "STRING" },
      { key: "product", label: "Sản phẩm", type: "STRING" },
      { key: "amount", label: "Thành tiền", type: "MONEY" },
    ],
  };
  return applyTableWizard(def, {
    fieldKeys: ["region", "product", "amount"],
    groupFieldKeys: ["region"],
    totals: [{ fieldKey: "amount", aggregate: "SUM", scope: "GRAND" }],
  }).def;
}

let root: Root | null = null;
let container: HTMLDivElement | null = null;

async function renderEditor() {
  container = document.createElement("div");
  document.body.appendChild(container);
  root = createRoot(container);
  await act(async () => {
    root!.render(
      <ReportModelEditor
        identity={{ groups: "admin" } as never}
        model={{
          key: "m1", type: "report", refKey: "qa28des1",
          name: "QA28 DES-1", version: 1,
        } as never}
      />,
    );
  });
  // Flush getModel/listTypes/listModels effects.
  await act(async () => { await Promise.resolve(); });
  expect(holder.props).not.toBeNull();
}

async function switchSource(key: string) {
  const onChange = holder.props!.onDataSourceChange as
    (k: string) => void;
  await act(async () => {
    onChange(key);
    await Promise.resolve();
    await Promise.resolve();
  });
}

beforeEach(() => {
  holder.props = null;
  holder.toastWarning.mockClear();
});

afterEach(async () => {
  if (root) await act(async () => { root!.unmount(); });
  root = null;
  container?.remove();
  container = null;
});

describe("QA28 DES-1 applySource dropped toast", () => {
  it("toasts exactly once with the dropped count when bindings are pruned", async () => {
    holder.def = groupedDef();
    holder.catalog = [
      { key: "amount", label: "Thành tiền", type: "money" },
    ];
    const expected = changeDataSource(
      groupedDef(), "src_c",
      [{ key: "amount", label: "Thành tiền", type: "MONEY" }],
    ).dropped;
    expect(expected).toBeGreaterThan(0);

    await renderEditor();
    await switchSource("src_c");

    expect(holder.toastWarning).toHaveBeenCalledTimes(1);
    expect(holder.toastWarning).toHaveBeenCalledWith(
      `reportPanels.sourceSwitchDropped:${expected}`);
    const next = holder.props!.value as ReportDefinition;
    expect(next.dataset.sourceKey).toBe("src_c");
    expect(next.groups ?? []).toEqual([]);
    expect(next.bands.find((b) => b.type === "DETAIL")
      ?.elements.find((e) => e.type === "TABLE")
      ?.table?.columns.map((c) => c.key)).toEqual(["amount"]);
  });

  it("does not toast when every binding remaps by name", async () => {
    holder.def = groupedDef();
    holder.catalog = [
      { key: "region", label: "Khu vực", type: "string" },
      { key: "product", label: "Sản phẩm", type: "string" },
      { key: "amount", label: "Thành tiền", type: "money" },
    ];
    await renderEditor();
    await switchSource("src_b");

    expect(holder.toastWarning).not.toHaveBeenCalled();
    const next = holder.props!.value as ReportDefinition;
    expect(next.dataset.sourceKey).toBe("src_b");
    expect(next.groups?.map((g) => g.field)).toEqual(["region"]);
    expect(next.dataset.sort?.[0]?.field).toBe("region");
  });
});

describe("QA28 DES-2 sort rebuild on source switch", () => {
  it("keeps every group field at the head of sort (>3 groups)", () => {
    const def = createEmptyReport("qa28des2", "QA28 DES-2");
    const keys = ["g1", "g2", "g3", "g4", "amount"];
    def.dataset = {
      sourceType: "RECORD_TYPE", sourceKey: "src_a", maxRows: 10000,
      fields: keys.map((key) => ({
        key, label: key,
        type: key === "amount" ? "MONEY" as const : "STRING" as const,
      })),
      sort: [
        { field: "g1", direction: "DESC" },
        { field: "g2", direction: "ASC" },
        { field: "g3", direction: "ASC" },
        { field: "g4", direction: "DESC" },
        { field: "amount", direction: "ASC" },
      ],
    };
    def.groups = ["g1", "g2", "g3", "g4"].map((field, i) => ({
      key: `grp${i}`, field, label: field, repeatHeader: true,
    }));
    const { def: next } = changeDataSource(def, "src_b",
      def.dataset.fields);
    expect(next.dataset.sort?.slice(0, 4)).toEqual([
      { field: "g1", direction: "DESC" },
      { field: "g2", direction: "ASC" },
      { field: "g3", direction: "ASC" },
      { field: "g4", direction: "DESC" },
    ]);
  });
});
