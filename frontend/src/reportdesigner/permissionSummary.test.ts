import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import { mergeAclEntries } from "./designerModel";
import { designerMessages } from "./messages/designerMessages";
import {
  applyPermissionDraft, emptyPermissionDraft,
  permissionDraftFrom, permissionSummary,
  PERMISSION_LABEL_KEYS,
} from "./permissionSummary";
import { propRowMatchesSearch } from "./propertiesRegistry";
import {
  REPORT_PERMISSION_ACTIONS, type ReportDefinition,
} from "./reportTypes";

const designer = readFileSync(
  new URL("./ReportDesigner.tsx", import.meta.url), "utf8");
const host = readFileSync(
  new URL("./ReportModelEditor.tsx", import.meta.url), "utf8");
const css = readFileSync(
  new URL("./reportDesigner.css", import.meta.url), "utf8");

const def = {
  schemaVersion: 1, key: "rbperm", name: "RBPerm",
} as ReportDefinition;

/** Phương án B (Toàn chốt 2026-12-31): một hàng tóm tắt Quyền
 *  + dialog đủ 5 quyền. Không mất property, không đổi cơ chế
 *  lưu/bảo mật; khác mặc định thì hiện ở Cơ bản + marker. */
describe("permission summary logic", () => {
  it("default = general permissions, nothing denied", () => {
    for (const permissions of [undefined, {}]) {
      expect(permissionSummary(permissions)).toEqual({
        changed: false, restricted: [], denied: [],
      });
    }
  });

  it("one restricted action denies the other four", () => {
    const summary = permissionSummary({ viewGroups: ["ke-toan"] });
    expect(summary.changed).toBe(true);
    expect(summary.restricted).toEqual(["view"]);
    expect(summary.denied).toEqual(
      ["design", "publish", "export", "print"]);
  });

  it("all five restricted denies none by omission", () => {
    const summary = permissionSummary({
      viewGroups: ["a"], designGroups: ["a"],
      publishGroups: ["a"], exportGroups: ["a"],
      printGroups: ["a"],
    });
    expect(summary.changed).toBe(true);
    expect(summary.restricted).toEqual(
      [...REPORT_PERMISSION_ACTIONS]);
    expect(summary.denied).toEqual([]);
  });

  it("draft round-trips all five actions", () => {
    const draft = permissionDraftFrom({
      viewGroups: ["ke-toan"], printGroups: ["kho", "ke-toan"],
    });
    expect(draft).toEqual({
      view: ["ke-toan"], design: [], publish: [],
      export: [], print: ["kho", "ke-toan"],
    });
    expect(permissionDraftFrom(undefined))
      .toEqual(emptyPermissionDraft());
  });

  it("apply keeps the old storage mechanism and normalization",
    () => {
      const next = applyPermissionDraft(def, {
        view: [" ke-toan ", "ke-toan", ""], design: [],
        publish: [], export: ["ke-toan"], print: [],
      });
      expect(next.permissions).toEqual({
        viewGroups: ["ke-toan"], exportGroups: ["ke-toan"],
      });
      // Reset về mặc định: khối permissions biến mất hẳn,
      // đúng như xoá tay cả 5 hàng trước đây.
      const reset = applyPermissionDraft(next,
        emptyPermissionDraft());
      expect(reset.permissions).toBeUndefined();
    });

  it("reset sync drops group allows, keeps deny/user entries",
    () => {
      const existing = [
        { subjectType: "group", subjectId: "ke-toan",
          action: "view", effect: "allow" },
        { subjectType: "group", subjectId: "kho",
          action: "print", effect: "allow" },
        { subjectType: "user", subjectId: "u1",
          action: "view", effect: "deny" },
      ];
      expect(mergeAclEntries(existing, undefined)).toEqual([
        { subjectType: "user", subjectId: "u1",
          action: "view", effect: "deny" },
      ]);
    });
});

describe("permission summary row + dialog wiring", () => {
  it("panel has one summary row, dialog maps all five", () => {
    expect(designer).toContain('id: "permissions.summary"');
    // Năm hàng cũ trong panel đã gộp; map 5 quyền chỉ còn
    // trong dialog (một chỗ), không mất quyền nào.
    expect(designer).not.toContain("id: `permissions.${action}`");
    expect(designer.match(
      /REPORT_PERMISSION_ACTIONS\.map\(\(action\)/g)).toHaveLength(1);
    expect(Object.keys(PERMISSION_LABEL_KEYS)).toEqual(
      [...REPORT_PERMISSION_ACTIONS]);
    const vi = designerMessages.vi as Record<string, string>;
    const en = designerMessages.en as Record<string, string>;
    for (const action of REPORT_PERMISSION_ACTIONS) {
      expect(vi[PERMISSION_LABEL_KEYS[action]]).toBeTruthy();
      expect(en[PERMISSION_LABEL_KEYS[action]]).toBeTruthy();
    }
  });

  it("changed summary surfaces in Basic with marker + reset",
    () => {
      const at = designer.indexOf('id: "permissions.summary"');
      const slice = designer.slice(at, at + 900);
      expect(slice).toContain(
        "changed: permissionState.changed");
      expect(slice).toContain("onReset:");
      expect(slice).toContain("emptyPermissionDraft()");
    });

  it("search Quyền / phan quyen / each action finds the row",
    () => {
      const vi = designerMessages.vi as Record<string, string>;
      const searchText = REPORT_PERMISSION_ACTIONS
        .map((a) => vi[PERMISSION_LABEL_KEYS[a]])
        .join(" ");
      for (const q of ["Quyền", "phan quyen", "Phân quyền",
        "Xem", "Thiết kế", "Xuất bản", "Xuất tệp", "In"]) {
        expect(propRowMatchesSearch(
          designerMessages.vi["reportDesigner.permissionRow"],
          searchText, "Phân quyền báo cáo", q), q).toBe(true);
      }
      // searchText trong code gồm đủ nhãn 5 quyền.
      expect(designer).toContain("PERMISSION_LABEL_KEYS[action]");
    });

  it("dialog: cancel discards, save applies, reset clears draft",
    () => {
      expect(designer).toContain("permissionDraft != null");
      expect(designer).toContain(
        "applyPermissionDraft(value, permissionDraft)");
      expect(designer).toMatch(
        /setPermissionDraft\(\s*emptyPermissionDraft\(\)\)/);
      expect(designer).toContain("useModalFocusTrap(exportOpen");
      expect(designer).toContain("permissionDraft != null ||");
      expect(designer).toContain("permissionButtonRef");
      expect(css).toContain(".rd-permission-summary");
      // Section cuối panel không co dưới nội dung: ghi chú
      // hệ quả không bị footer sticky che dòng cuối.
      expect(css).toContain(
        ".rd-prop-body > .rd-prop-section { flex: none; }");
    });

  it("reset reaches the ACL sync instead of resurrecting", () => {
    // Trước đây syncAcl bỏ qua khi permissions undefined nên
    // reset + lưu + nạp lại thì quyền cũ hiện lại từ ACL.
    expect(host).not.toContain(
      "def.permissions === undefined) return");
    expect(host).toContain("aclLoadedRef");
    expect(host).toContain(
      "mergeAclEntries(existing, def.permissions)");
  });

  it("summary strings: business language, VI/EN together", () => {
    const keys = [
      "reportDesigner.permissionRow",
      "reportDesigner.permissionSummaryDefault",
      "reportDesigner.permissionSummaryRestricted",
      "reportDesigner.permissionSummaryAllRestricted",
      "reportDesigner.permissionNoteDefault",
      "reportDesigner.permissionNoteRestricted",
      "reportDesigner.permissionNoteAllRestricted",
      "reportDesigner.permissionDialogHint",
      "reportDesigner.permissionResetDefault",
      "reportDesigner.permissionEdit",
      "reportDesigner.permissionRowDenied",
      "reportDesigner.permissionRowGeneral",
    ] as const;
    for (const key of keys) {
      expect(designerMessages.vi[key], key).toBeTruthy();
      expect(designerMessages.en[key], key).toBeTruthy();
      expect(designerMessages.vi[key].length, key)
        .toBeLessThanOrEqual(100);
      expect(designerMessages.en[key].length, key)
        .toBeLessThanOrEqual(100);
      const text = (designerMessages.vi[key]
        + designerMessages.en[key]).toLowerCase();
      for (const leak of ["tenant", "token", "grant", "acl"]) {
        expect(text, `${key} leaks ${leak}`).not.toContain(leak);
      }
    }
    // Hệ quả chặn phải nói rõ trong tóm tắt/ghi chú.
    expect(designerMessages.vi[
      "reportDesigner.permissionSummaryRestricted"])
      .toContain("bị chặn");
    expect(designerMessages.vi[
      "reportDesigner.permissionNoteRestricted"])
      .toContain("bị chặn");
  });
});
