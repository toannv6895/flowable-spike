package com.example.spike.security.api;

import com.example.spike.kernel.error.ApiException;

/**
 * Lỗi RBAC với mã ổn định + HTTP status. Thông điệp sanitized:
 * nêu trường/giá trị sai ở mức cần sửa, không echo payload, không
 * lộ role của tenant khác (chéo tenant trả cùng 404 như không tồn
 * tại).
 */
public class RbacException extends ApiException {

    public static final String ERR_FORBIDDEN = "RBAC_FORBIDDEN";
    public static final String ERR_NOT_FOUND = "RBAC_NOT_FOUND";
    public static final String ERR_INVALID = "RBAC_INVALID";
    public static final String ERR_CONFLICT = "RBAC_CONFLICT";
    public static final String ERR_LAST_ADMIN = "RBAC_LAST_ADMIN";
    public static final String ERR_SOD_CONFLICT = "RBAC_SOD_CONFLICT";
    public static final String ERR_SOD_DYNAMIC = "RBAC_SOD_DYNAMIC";
    public static final String ERR_APPROVAL_REQUIRED =
            "RBAC_APPROVAL_REQUIRED";

    public RbacException(String errorCode, int status, String message) {
        super(errorCode, status, message);
    }

    public static RbacException forbidden() {
        return new RbacException(ERR_FORBIDDEN, 403,
                "Không có quyền quản trị vai trò");
    }

    public static RbacException notFound() {
        return new RbacException(ERR_NOT_FOUND, 404,
                "Không tìm thấy vai trò");
    }

    public static RbacException invalid(String message) {
        return new RbacException(ERR_INVALID, 400, message);
    }

    public static RbacException conflict(String message) {
        return new RbacException(ERR_CONFLICT, 409, message);
    }

    /** SoD tĩnh: chủ thể đã giữ role xung đột với role sắp gán. */
    public static RbacException sodConflict(String message) {
        return new RbacException(ERR_SOD_CONFLICT, 409, message);
    }

    /** SoD động: tự gán/tự duyệt hành động nhạy cảm cho chính mình. */
    public static RbacException sodDynamic(String message) {
        return new RbacException(ERR_SOD_DYNAMIC, 403, message);
    }

    public static RbacException lastAdmin() {
        return new RbacException(ERR_LAST_ADMIN, 409,
                "Không thể làm tenant mất quản trị viên cuối cùng");
    }
}
