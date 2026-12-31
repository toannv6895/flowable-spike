import { describe, expect, it } from "vitest";
import type { FormSchema } from "../formspike/schema";
import {
  draftStatus, formatDraftTime, reviewDeployChanges,
  sanitizeProblemText, shouldWarnBeforeUnload,
} from "./builderLifecycle";

const base: FormSchema = {
  key: "leave", name: { vi: "Nghỉ phép", en: "Leave" }, version: 3,
  allowedGroups: ["hr"],
  components: [
    { id: "title", type: "heading", label: "Nghỉ phép" },
    { id: "reason", type: "text", variable: "reason", label: "Lý do" },
    { id: "box", type: "panel", label: "Khung", components: [
      { id: "days", type: "number", variable: "days", label: "Số ngày" },
    ] },
  ],
  outcomes: [{ value: "submit", label: "Gửi", primary: true }],
};

describe("C1 draft status label", () => {
  it("dirty + autosave khớp schema -> draft-saved kèm HH:mm", () => {
    expect(draftStatus({ dirty: true, draftSavedAt: 1000,
      savedMatchesCurrent: true, deployedVersion: 3, jsonInvalid: false }))
      .toEqual({ kind: "draft-saved", savedAt: 1000 });
    expect(formatDraftTime(new Date(2026, 0, 1, 9, 5).getTime())).toBe("09:05");
  });
  it("dirty nhưng sửa sau lần lưu nháp -> pending, không hứa đã lưu", () => {
    expect(draftStatus({ dirty: true, draftSavedAt: 1000,
      savedMatchesCurrent: false, deployedVersion: 3, jsonInvalid: false }).kind)
      .toBe("draft-pending");
    expect(draftStatus({ dirty: true, draftSavedAt: null,
      savedMatchesCurrent: false, deployedVersion: null, jsonInvalid: false }).kind)
      .toBe("draft-pending");
  });
  it("sạch: đã deploy khác chưa deploy lần nào (không nói Đã lưu chung chung)", () => {
    expect(draftStatus({ dirty: false, draftSavedAt: null,
      savedMatchesCurrent: false, deployedVersion: 3, jsonInvalid: false }).kind)
      .toBe("deployed");
    expect(draftStatus({ dirty: false, draftSavedAt: null,
      savedMatchesCurrent: false, deployedVersion: null, jsonInvalid: false }).kind)
      .toBe("not-deployed");
  });
  it("JSON hỏng thắng trạng thái + beforeunload cả khi schema sạch", () => {
    expect(draftStatus({ dirty: false, draftSavedAt: null,
      savedMatchesCurrent: false, deployedVersion: 3, jsonInvalid: true }).kind)
      .toBe("json-invalid");
    expect(shouldWarnBeforeUnload(false, true)).toBe(true);
    expect(shouldWarnBeforeUnload(true, false)).toBe(true);
    expect(shouldWarnBeforeUnload(false, false)).toBe(false);
  });
});

describe("C2/C5 review-changes + confirm đích", () => {
  it("đếm thêm/xoá/sửa component lồng + settings + outcome, không đếm cha trùng", () => {
    const next: FormSchema = {
      ...base, allowedGroups: ["hr", "manager"],
      components: [
        { id: "title", type: "heading", label: "Nghỉ phép" },
        { id: "box", type: "panel", label: "Khung", components: [
          { id: "days", type: "number", variable: "days", label: "Ngày nghỉ" },
          { id: "note", type: "text", variable: "note", label: "Ghi chú" },
        ] },
      ],
      outcomes: [{ value: "submit", label: "Gửi đơn", primary: true }],
    };
    const review = reviewDeployChanges(base, next,
      [{ key: "leave", version: 3 }], 3);
    expect(review).toMatchObject({
      key: "leave", keyChanged: false, targetExists: false,
      runningVersion: 3, added: 1, removed: 1, changed: 1,
      settingsChanged: 1, outcomesChanged: 1, totalChanges: 5,
      needsDestinationConfirm: false,
    });
  });
  it("đổi key sang định nghĩa đã có -> confirm đích + version đích", () => {
    const review = reviewDeployChanges(base, { ...base, key: "payroll" },
      [{ key: "leave", version: 3 }, { key: "payroll", version: 7 }], 3);
    expect(review).toMatchObject({
      keyChanged: true, targetExists: true, targetVersion: 7,
      runningVersion: 7, needsDestinationConfirm: true,
    });
  });
  it("đổi key sang key mới -> running null, không confirm đích", () => {
    const review = reviewDeployChanges(base, { ...base, key: "leave2" },
      [{ key: "leave", version: 3 }], 3);
    expect(review).toMatchObject({
      keyChanged: true, targetExists: false, runningVersion: null,
      needsDestinationConfirm: false,
    });
  });
  it("tạo mới trùng key đã có -> confirm đích; key mới -> không", () => {
    expect(reviewDeployChanges(null, base,
      [{ key: "leave", version: 3 }], null).needsDestinationConfirm).toBe(true);
    expect(reviewDeployChanges(null, { ...base, key: "fresh" },
      [{ key: "leave", version: 3 }], null))
      .toMatchObject({ targetExists: false, runningVersion: null,
        needsDestinationConfirm: false, added: 4 });
  });
  it("không sửa gì -> totalChanges 0", () => {
    expect(reviewDeployChanges(base, structuredClone(base),
      [{ key: "leave", version: 3 }], 3).totalChanges).toBe(0);
  });
});

describe("C8 bỏ mã thô khỏi dock", () => {
  it("strip problemId/HTTP, giữ mô tả người đọc được", () => {
    expect(sanitizeProblemText({ problemId: "invalidVariable",
      variable: "reason",
      description: "[invalidVariable] Lý do là bắt buộc (HTTP 400)" }))
      .toBe("Lý do là bắt buộc");
    expect(sanitizeProblemText({ description: "VALIDATION_FAILED: Thiếu tên" }))
      .toBe("Thiếu tên");
  });
  it("chỉ có mã/variable thô -> null để UI hiện câu chung", () => {
    expect(sanitizeProblemText({ problemId: "invalidVariable",
      variable: "reason" })).toBeNull();
    expect(sanitizeProblemText({ problemId: "invalidVariable",
      description: "invalidVariable" })).toBeNull();
    expect(sanitizeProblemText({})).toBeNull();
  });
});
