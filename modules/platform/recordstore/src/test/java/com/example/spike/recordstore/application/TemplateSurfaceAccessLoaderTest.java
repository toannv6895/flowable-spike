package com.example.spike.recordstore.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import com.example.spike.recordstore.api.Operation;
import com.example.spike.recordstore.api.RecordStoreException;

/**
 * Gói leave-request tự cấp bề mặt + grant duyệt đủ (HR fix A):
 * surface-access đủ hr/manager/staff/payroll, manager có UPDATE
 * đơn phép, payroll có grant, staff chỉ tạo đơn của mình đúng
 * đơn vị; khai báo wildcard bị loader chặn.
 */
class TemplateSurfaceAccessLoaderTest {

    private Map<String, String> packageFiles(String key)
            throws Exception {
        Map<String, String> files = new HashMap<>();
        for (String name : new String[] {
                TemplatePackageLoader.MANIFEST,
                TemplatePackageLoader.TYPES,
                TemplatePackageLoader.ACTIONS,
                TemplatePackageLoader.GRANTS,
                TemplatePackageLoader.REPORTS,
                TemplatePackageLoader.PRINT_TEMPLATES,
                TemplatePackageLoader.SAMPLE,
                TemplatePackageLoader.DEFINITIONS,
                TemplatePackageLoader.SURFACE_ACCESS }) {
            try (InputStream in = getClass().getResourceAsStream(
                    "/record-templates/" + key + "/" + name)) {
                if (in != null) {
                    files.put(name, new String(in.readAllBytes(),
                            StandardCharsets.UTF_8));
                }
            }
        }
        return files;
    }

    @Test
    void leaveRequestDeclaresSurfaceAccessAndApprovalGrants()
            throws Exception {
        TemplatePackage pkg = new TemplatePackageLoader()
                .load(packageFiles("leave-request"));
        assertThat(pkg.surfaceAccess().stream()
                .map(TemplatePackage.SurfaceAccess::group)
                .collect(Collectors.toSet()))
                .isEqualTo(Set.of("staff", "manager", "hr",
                        "payroll"));
        assertThat(pkg.surfaceAccess()).allSatisfy(access ->
                assertThat(access.permissions())
                        .contains("data:record:view")
                        .noneMatch(p -> p.contains("*")));
        // Manager duyệt: UPDATE + TRANSITION + action approve_leave.
        assertThat(pkg.grants()).anySatisfy(grant -> {
            assertThat(grant.subjectKey()).isEqualTo("manager");
            assertThat(grant.typeKey()).isEqualTo("leave_request");
            assertThat(grant.operations()).contains(
                    Operation.READ, Operation.UPDATE,
                    Operation.TRANSITION);
            assertThat(grant.actions()).contains("approve_leave");
        });
        // Payroll có grant nhân viên/đơn, không thấy lý do.
        assertThat(pkg.grants()).anySatisfy(grant -> {
            assertThat(grant.subjectKey()).isEqualTo("payroll");
            assertThat(grant.typeKey()).isEqualTo("employee");
            assertThat(grant.operations()).contains(
                    Operation.READ, Operation.UPDATE);
        });
        // Staff tạo đơn: đúng mã nhân viên + đúng đơn vị của mình.
        assertThat(pkg.grants()).anySatisfy(grant -> {
            assertThat(grant.subjectKey()).isEqualTo("staff");
            assertThat(grant.typeKey()).isEqualTo("leave_request");
            assertThat(grant.rowPredicate())
                    .contains("employeeId").contains("orgUnit");
        });
    }

    @Test
    void wildcardSurfacePermissionIsRejected() throws Exception {
        Map<String, String> files = packageFiles("leave-request");
        files.put(TemplatePackageLoader.SURFACE_ACCESS,
                "[{\"group\":\"staff\",\"labels\":{},"
                        + "\"permissions\":[\"data:record:*\"]}]");
        assertThatThrownBy(() -> new TemplatePackageLoader()
                .load(files))
                .isInstanceOf(RecordStoreException.class);
    }
}
