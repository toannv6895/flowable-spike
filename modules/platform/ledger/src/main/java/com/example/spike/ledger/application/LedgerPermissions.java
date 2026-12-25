package com.example.spike.ledger.application;

import java.util.List;

import org.springframework.stereotype.Component;

import com.example.spike.security.api.PermissionContribution;
import com.example.spike.security.api.RbacModels.PermissionDef;

/** Đăng ký permission ledger vào registry RBAC (module:resource:action). */
@Component
public class LedgerPermissions implements PermissionContribution {

    public static final String BOOK_VIEW = "ledger:book:view";
    public static final String BOOK_UPDATE = "ledger:book:update";
    public static final String ACCOUNT_VIEW = "ledger:account:view";
    public static final String ACCOUNT_UPDATE = "ledger:account:update";
    public static final String DIMENSION_VIEW = "ledger:dimension:view";
    public static final String DIMENSION_UPDATE =
            "ledger:dimension:update";
    public static final String DIMENSION_SENSITIVE =
            "ledger:dimension:view-sensitive";
    public static final String PERIOD_VIEW = "ledger:period:view";
    public static final String PERIOD_UPDATE = "ledger:period:update";
    public static final String PERIOD_ADMIN = "ledger:period:admin";
    public static final String TEMPLATE_VIEW = "ledger:template:view";
    public static final String TEMPLATE_UPDATE = "ledger:template:update";
    public static final String JOURNAL_VIEW = "ledger:journal:view";
    public static final String JOURNAL_CREATE = "ledger:journal:create";
    public static final String JOURNAL_REVERSE = "ledger:journal:reverse";
    public static final String BALANCE_VIEW = "ledger:balance:view";
    public static final String RECONCILIATION_VIEW =
            "ledger:reconciliation:view";
    public static final String RECONCILIATION_CREATE =
            "ledger:reconciliation:create";
    public static final String CLOSE_VIEW = "ledger:close:view";
    public static final String CLOSE_CREATE = "ledger:close:create";
    public static final String CLOSE_EXECUTE = "ledger:close:execute";

    @Override
    public List<PermissionDef> permissions() {
        return List.of(
                new PermissionDef(BOOK_VIEW, "Xem sổ cái"),
                new PermissionDef(BOOK_UPDATE, "Tạo/sửa sổ cái"),
                new PermissionDef(ACCOUNT_VIEW, "Xem tài khoản sổ cái"),
                new PermissionDef(ACCOUNT_UPDATE,
                        "Khai tài khoản sổ cái"),
                new PermissionDef(DIMENSION_VIEW, "Xem dimension sổ cái"),
                new PermissionDef(DIMENSION_UPDATE,
                        "Khai dimension sổ cái"),
                new PermissionDef(DIMENSION_SENSITIVE,
                        "Xem giá trị dimension nhạy cảm", true),
                new PermissionDef(PERIOD_VIEW, "Xem kỳ sổ cái"),
                new PermissionDef(PERIOD_UPDATE, "Đóng kỳ sổ cái"),
                new PermissionDef(PERIOD_ADMIN,
                        "Khoá/mở lại kỳ sổ cái", true),
                new PermissionDef(TEMPLATE_VIEW, "Xem mẫu journal"),
                new PermissionDef(TEMPLATE_UPDATE, "Khai mẫu journal"),
                new PermissionDef(JOURNAL_VIEW, "Xem journal"),
                new PermissionDef(JOURNAL_CREATE, "Ghi journal"),
                new PermissionDef(JOURNAL_REVERSE, "Đảo journal", true),
                new PermissionDef(BALANCE_VIEW, "Xem số dư sổ cái"),
                new PermissionDef(RECONCILIATION_VIEW, "Xem đối soát"),
                new PermissionDef(RECONCILIATION_CREATE,
                        "Chạy đối soát sổ cái"),
                new PermissionDef(CLOSE_VIEW, "Xem lần đóng kỳ"),
                new PermissionDef(CLOSE_CREATE, "Lập lịch đóng kỳ"),
                new PermissionDef(CLOSE_EXECUTE,
                        "Chạy đóng kỳ/khoá kỳ", true));
    }
}
