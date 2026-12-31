import { setPermissionGroups } from "./designerModel";
import {
  PERMISSION_GROUPS_KEY, REPORT_PERMISSION_ACTIONS,
  type ReportDefinition, type ReportPermissionAction,
  type ReportPermissions,
} from "./reportTypes";

/**
 * Phương án B (Toàn chốt 2026-12-31): panel chỉ còn một hàng
 * tóm tắt Quyền + dialog sửa đủ 5 quyền. Module này là logic
 * thuần của tóm tắt/draft; giá trị lưu vẫn đi qua
 * setPermissionGroups như cũ (chuẩn hoá, bỏ trùng, trống =
 * không còn khối permissions) — không đổi bảo mật/backend.
 *
 * Ngữ nghĩa giữ nguyên: cả 5 quyền trống = phân quyền chung
 * (mặc định). Đặt nhóm cho ít nhất một quyền thì quyền nào
 * trống bị chặn với người ngoài các nhóm đã chọn, trừ quản
 * trị. Tóm tắt phải nêu hệ quả chặn đó bằng ngôn ngữ nghiệp
 * vụ, không lộ chi tiết quyền máy chủ.
 */

/** Nhãn 5 quyền: một nguồn cho hàng tóm tắt, dialog, search. */
export const PERMISSION_LABEL_KEYS: Record<
  ReportPermissionAction, string> = {
  view: "reportDesigner.permissionView",
  design: "reportDesigner.permissionDesign",
  publish: "reportDesigner.permissionPublish",
  export: "reportDesigner.permissionExport",
  print: "reportDesigner.permissionPrint",
};

export type PermissionDraft = Record<
  ReportPermissionAction, string[]>;

export function emptyPermissionDraft(): PermissionDraft {
  return {
    view: [], design: [], publish: [], export: [], print: [],
  };
}

export function permissionDraftFrom(
  permissions: ReportPermissions | undefined,
): PermissionDraft {
  const draft = emptyPermissionDraft();
  for (const action of REPORT_PERMISSION_ACTIONS) {
    draft[action] = [
      ...(permissions?.[PERMISSION_GROUPS_KEY[action]] ?? [])];
  }
  return draft;
}

export type PermissionSummary = {
  /** Khác mặc định: có ít nhất một quyền đặt nhóm. */
  changed: boolean;
  /** Quyền đã đặt nhóm (chỉ nhóm đó dùng được). */
  restricted: ReportPermissionAction[];
  /** Quyền trống khi đã giới hạn: bị chặn ngoài nhóm. */
  denied: ReportPermissionAction[];
};

export function permissionSummary(
  permissions: ReportPermissions | undefined,
): PermissionSummary {
  const restricted = REPORT_PERMISSION_ACTIONS.filter(
    (action) => (permissions?.[PERMISSION_GROUPS_KEY[action]]
      ?? []).length > 0);
  return {
    changed: restricted.length > 0,
    restricted,
    denied: restricted.length === 0 ? []
      : REPORT_PERMISSION_ACTIONS.filter(
        (action) => !restricted.includes(action)),
  };
}

/** Draft trong dialog -> definition mới, qua đúng cơ chế lưu
 *  cũ từng quyền; huỷ dialog là bỏ draft, không gọi hàm này. */
export function applyPermissionDraft(
  def: ReportDefinition, draft: PermissionDraft,
): ReportDefinition {
  let next = def;
  for (const action of REPORT_PERMISSION_ACTIONS) {
    next = setPermissionGroups(next, action, draft[action]);
  }
  return next;
}
