package com.example.spike.workspaceapp.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Set;

import com.example.spike.workspaceapp.domain.WorkspaceAppException;
import com.example.spike.workspaceapp.domain.WorkspaceAppShell;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

/**
 * Placeholder binding: ID/version/fallback/dynamic theo persona,
 * xung đột bị từ chối khi lưu, resolver server chọn đích theo
 * user &gt; group &gt; role và không lộ luật persona xuống client.
 */
class PlaceholderBindingTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final WorkspaceAppConfigCodec codec =
            new WorkspaceAppConfigCodec();

    private static final String SHELL = """
            {"version":1,"header":[],"navigation":[
              {"id":"nav-report","type":"item",
               "label":{"vi":"Báo cáo"},"path":"bao-cao",
               "targetKind":"report","targetKey":"salesReport",
               "targetId":"rpt-sales","targetVersion":3,
               "binding":{"mode":"dynamic","rules":[
                 {"subjectType":"group","subjectId":"managers",
                  "targetKind":"report","targetId":"rpt-mgr",
                  "targetKey":"managerReport","targetVersion":2},
                 {"subjectType":"user","subjectId":"alice",
                  "targetKind":"report","targetId":"rpt-alice",
                  "targetKey":"aliceReport","targetVersion":null},
                 {"subjectType":"role","subjectId":"auditor",
                  "targetKind":"report","targetKey":"auditReport"}],
                "fallback":{"targetKind":"report",
                 "targetId":"rpt-fallback","targetKey":"fallbackReport",
                 "targetVersion":1}}},
              {"id":"nav-tasks","type":"item",
               "label":{"vi":"Việc của tôi"},"path":"viec",
               "targetKind":"taskList","targetKey":"mine"},
              {"id":"nav-cases","type":"item",
               "label":{"vi":"Hồ sơ"},"path":"ho-so",
               "targetKind":"caseList","targetKey":"all"}]}
            """;

    private WorkspaceAppShell shell() throws Exception {
        return WorkspaceAppValidator.parseShell(mapper.readTree(SHELL));
    }

    @Test
    void bindingRoundTripsThroughCodecAndView() throws Exception {
        WorkspaceAppShell shell = shell();
        var node = shell.navigation().get(0);
        assertThat(node.targetId()).isEqualTo("rpt-sales");
        assertThat(node.targetVersion()).isEqualTo(3);
        assertThat(node.binding().dynamic()).isTrue();
        assertThat(node.binding().rules()).hasSize(3);
        assertThat(node.binding().fallback().targetKey())
                .isEqualTo("fallbackReport");
        assertThat(shell.navigation().get(1).targetKind())
                .isEqualTo("taskList");

        String encoded = codec.encodeShell(shell).toString();
        WorkspaceAppShell decoded = WorkspaceAppValidator.parseShell(
                mapper.readTree(encoded));
        assertThat(decoded.navigation().get(0).binding().rules()
                .get(1).target().targetKey()).isEqualTo("aliceReport");
        assertThat(codec.shellView(shell).toString())
                .contains("rpt-sales", "fallbackReport");
    }

    @Test
    void resolverPrefersUserThenGroupThenRoleThenFallback()
            throws Exception {
        WorkspaceAppShell shell = shell();
        var alice = WorkspaceAppAccessPolicy.filterShell(
                shell, "alice", Set.of("managers", "auditor"));
        assertThat(alice.navigation().get(0).targetKey())
                .isEqualTo("aliceReport");
        assertThat(alice.navigation().get(0).targetVersion()).isNull();

        var manager = WorkspaceAppAccessPolicy.filterShell(
                shell, "bob", Set.of("managers", "auditor"));
        assertThat(manager.navigation().get(0).targetKey())
                .isEqualTo("managerReport");
        assertThat(manager.navigation().get(0).targetVersion())
                .isEqualTo(2);

        var auditor = WorkspaceAppAccessPolicy.filterShell(
                shell, "bob", Set.of("auditor"));
        assertThat(auditor.navigation().get(0).targetKey())
                .isEqualTo("auditReport");

        var nobody = WorkspaceAppAccessPolicy.filterShell(
                shell, "bob", Set.of("viewers"));
        assertThat(nobody.navigation().get(0).targetKey())
                .isEqualTo("fallbackReport");
        assertThat(nobody.navigation().get(0).targetVersion())
                .isEqualTo(1);

        // Luật persona không lộ xuống client; chỉ fallback static còn.
        var kept = alice.navigation().get(0).binding();
        assertThat(kept.mode()).isEqualTo("static");
        assertThat(kept.rules()).isEmpty();
        assertThat(kept.fallback().targetKey())
                .isEqualTo("fallbackReport");
    }

    @Test
    void validatorRejectsConflictsAndBadBinding() throws Exception {
        // Hai luật cùng chủ thể = xung đột.
        assertInvalid(SHELL.replace(
                "\"subjectType\":\"role\",\"subjectId\":\"auditor\"",
                "\"subjectType\":\"group\",\"subjectId\":\"managers\""));
        // Rule trỏ khác loại placeholder.
        assertInvalid(SHELL.replace(
                "\"targetKind\":\"report\",\"targetId\":\"rpt-mgr\"",
                "\"targetKind\":\"dashboard\",\"targetId\":\"rpt-mgr\""));
        // Dynamic không luật.
        assertInvalid("""
                {"version":1,"header":[],"navigation":[
                 {"id":"n1","type":"item","label":{"vi":"X"},
                  "path":"x","targetKind":"page","targetKey":"p",
                  "binding":{"mode":"dynamic","rules":[]}}]}
                """);
        // Version ghim không hợp lệ.
        assertInvalid(SHELL.replace("\"targetVersion\":3",
                "\"targetVersion\":0"));
        // Binding trên menu (không phải item).
        assertInvalid("""
                {"version":1,"header":[],"navigation":[
                 {"id":"m1","type":"menu","label":{"vi":"M"},
                  "binding":{"mode":"static"},"children":[]}]}
                """);
    }

    private void assertInvalid(String shellJson) throws Exception {
        assertThatThrownBy(() -> WorkspaceAppValidator.parseShell(
                mapper.readTree(shellJson)))
                .isInstanceOf(WorkspaceAppException.class);
    }
}
