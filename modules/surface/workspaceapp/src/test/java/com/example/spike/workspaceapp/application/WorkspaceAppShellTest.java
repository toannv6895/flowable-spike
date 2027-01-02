package com.example.spike.workspaceapp.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Set;

import com.example.spike.workspaceapp.domain.WorkspaceAppException;
import com.example.spike.workspaceapp.domain.WorkspaceAppLayout;
import com.example.spike.workspaceapp.domain.WorkspaceAppPageMount;
import com.example.spike.workspaceapp.domain.WorkspaceAppShell;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

/**
 * Application designer kéo-thả: contract layout.shell v1 — validator
 * fail-closed, codec round-trip, projection pages dual-write và lọc
 * quyền runtime (node cấm/nhóm rỗng không lộ).
 */
class WorkspaceAppShellTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final WorkspaceAppConfigCodec codec =
            new WorkspaceAppConfigCodec();

    private static final String SHELL = """
            {"version":1,"navigationMode":"treeButtons",
             "header":[
               {"id":"h-logo","type":"logo","label":{"vi":"Logo"}},
               {"id":"h-title","type":"title","label":{"vi":"ERP","en":"ERP"}},
               {"id":"h-search","type":"search","icon":"search"},
               {"id":"h-create","type":"button","label":{"vi":"Tạo đơn"},
                "icon":"plus","variant":"primary","badge":"myTasks",
                "action":{"kind":"createCase","targetKey":"purchaseCase"},
                "accessGroups":["purchasing"]},
               {"id":"h-user","type":"user"}],
             "navigation":[
               {"id":"nav-home","type":"item","label":{"vi":"Trang chủ"},
                "icon":"home","path":"trang-chu","targetKind":"page",
                "targetKey":"homePage"},
               {"id":"nav-buy","type":"menu","label":{"vi":"Mua hàng"},
                "icon":"shopping-cart","children":[
                  {"id":"nav-orders","type":"item",
                   "label":{"vi":"Đơn mua","en":"Orders"},"icon":"file",
                   "path":"don-mua","targetKind":"page",
                   "targetKey":"orderPage","badge":"caseCount",
                   "accessGroups":["purchasing"]},
                  {"id":"nav-secret","type":"item",
                   "label":{"vi":"Giá bí mật"},"path":"gia-bi-mat",
                   "targetKind":"report","targetKey":"priceReport",
                   "accessPermissions":["report:report:view"]},
                  {"id":"nav-hidden","type":"item",
                   "label":{"vi":"Ẩn"},"path":"an",
                   "targetKind":"page","targetKey":"hiddenPage",
                   "hidden":true}]},
               {"id":"nav-div","type":"divider"},
               {"id":"nav-form","type":"item","label":{"vi":"Nhập liệu"},
                "path":"nhap-lieu","targetKind":"form",
                "targetKey":"entryForm"}]}
            """;

    private JsonNode json(String text) throws Exception {
        return mapper.readTree(text);
    }

    private WorkspaceAppShell shell() throws Exception {
        return WorkspaceAppValidator.parseShell(json(SHELL));
    }

    @Test
    void shellParsesRoundTripsAndViewsContract() throws Exception {
        WorkspaceAppShell shell = shell();
        assertThat(shell.version()).isEqualTo(1);
        assertThat(shell.navigationMode()).isEqualTo("treeButtons");
        assertThat(shell.treeButtons()).isTrue();
        assertThat(shell.header()).hasSize(5);
        assertThat(shell.header().get(3).action().kind())
                .isEqualTo("createCase");
        assertThat(shell.navigation().get(1).children()).hasSize(3);
        // en thiếu lấy vi.
        assertThat(shell.navigation().get(0).label().en())
                .isEqualTo("Trang chủ");

        WorkspaceAppLayout layout = WorkspaceAppLayout.DEFAULT
                .withShell(shell);
        WorkspaceAppLayout decoded =
                codec.decodeLayout(codec.encodeLayout(layout));
        assertThat(decoded).isEqualTo(layout);
        assertThat(codec.layoutView(layout).get("shell"))
                .isInstanceOf(java.util.Map.class);
        @SuppressWarnings("unchecked")
        var view = (java.util.Map<String, Object>)
                codec.layoutView(layout).get("shell");
        assertThat(view).containsEntry("version", 1);
        assertThat(view).containsEntry("navigationMode", "treeButtons");
        assertThat((List<?>) view.get("header")).hasSize(5);
        assertThat((List<?>) view.get("navigation")).hasSize(4);
        // Layout cũ không shell: view shell null, encode không có shell.
        assertThat(codec.layoutView(WorkspaceAppLayout.DEFAULT))
                .containsEntry("shell", null);
        assertThat(codec.encodeLayout(WorkspaceAppLayout.DEFAULT))
                .doesNotContain("shell");
        assertThat(codec.decodeLayout(
                "{\"preset\":\"left\",\"sidebarWidth\":232}").shell())
                .isNull();
    }

    @Test
    void projectionDualWritesPageItemsOnly() throws Exception {
        List<WorkspaceAppPageMount> pages = codec.projectPages(shell());
        assertThat(pages).extracting(WorkspaceAppPageMount::pageKey)
                .containsExactly("homePage", "orderPage", "hiddenPage");
        assertThat(pages).extracting(WorkspaceAppPageMount::urlSegment)
                .containsExactly("trang-chu", "don-mua", "an");
        assertThat(pages).extracting(WorkspaceAppPageMount::order)
                .containsExactly(10, 20, 30);
        assertThat(pages.get(1).menuGroupVi()).isEqualTo("Mua hàng");
        assertThat(pages.get(1).accessPermissions())
                .containsExactly("purchasing");
        assertThat(pages.get(2).hidden()).isTrue();
        assertThat(codec.projectPages(null)).isEmpty();
    }

    @Test
    void runtimeFilterHidesForbiddenEmptyGroupsAndDividers()
            throws Exception {
        WorkspaceAppShell shell = shell();
        // User thường: mất nút tạo đơn (group), đơn mua (group),
        // báo cáo bí mật (permission không khớp claim), node hidden;
        // nhóm Mua hàng rỗng nên ẩn cả nhãn nhóm.
        WorkspaceAppShell filtered =
                WorkspaceAppAccessPolicy.filterShell(shell, Set.of("viewers"));
        assertThat(filtered.navigationMode()).isEqualTo("treeButtons");
        assertThat(filtered.header())
                .extracting(WorkspaceAppShell.ShellItem::id)
                .containsExactly("h-logo", "h-title", "h-search", "h-user");
        assertThat(filtered.navigation())
                .extracting(WorkspaceAppShell.NavNode::id)
                .containsExactly("nav-home", "nav-div", "nav-form");
        assertThat(filtered.toString()).doesNotContain("Mua hàng",
                "Giá bí mật", "Đơn mua");
        // Deep-link page trong nhóm cấm cũng đóng; page thường mở.
        assertThat(WorkspaceAppAccessPolicy.pagePathAllowed(
                shell, "don-mua", Set.of("viewers"))).isFalse();
        assertThat(WorkspaceAppAccessPolicy.pagePathAllowed(
                shell, "don-mua", Set.of("purchasing"))).isTrue();
        assertThat(WorkspaceAppAccessPolicy.pagePathAllowed(
                shell, "trang-chu", Set.of())).isTrue();
        assertThat(WorkspaceAppAccessPolicy.pageKeyAllowed(
                shell, "orderPage", Set.of("viewers"))).isFalse();
        // Purchasing thấy đơn mua nhưng vẫn không thấy báo cáo
        // permission (fail-closed khi chưa nối RBAC decide).
        WorkspaceAppShell purchasing = WorkspaceAppAccessPolicy
                .filterShell(shell, Set.of("purchasing"));
        assertThat(purchasing.navigation().get(1).children())
                .extracting(WorkspaceAppShell.NavNode::id)
                .containsExactly("nav-orders");
        assertThat(WorkspaceAppAccessPolicy.hasVisibleNavItem(filtered))
                .isTrue();
        assertThat(WorkspaceAppAccessPolicy.filterShell(null, Set.of()))
                .isNull();
    }

    @Test
    void validatorRejectsBadShellFailClosed() throws Exception {
        // version/enum/icon/trường lạ
        assertInvalid(shellWith("\"version\":2"));
        assertInvalid("{\"version\":1,\"bogus\":[]}");
        assertInvalid("{\"version\":1,\"navigationMode\":\"grid\"}");
        assertInvalid("{\"version\":1,\"navigationMode\":7}");
        assertInvalid("{\"header\":[{\"id\":\"a\",\"type\":\"banner\"}]}");
        assertInvalid("{\"navigation\":[{\"id\":\"a\",\"type\":\"item\","
                + "\"label\":{\"vi\":\"X\"},\"icon\":\"rocket\","
                + "\"path\":\"x\",\"targetKind\":\"page\","
                + "\"targetKey\":\"p\"}]}");
        assertInvalid("{\"navigation\":[{\"id\":\"a\",\"type\":\"item\","
                + "\"label\":{\"vi\":\"X\"},\"path\":\"x\","
                + "\"targetKind\":\"widget\",\"targetKey\":\"p\"}]}");
        assertInvalid("{\"navigation\":[{\"id\":\"a\",\"type\":\"item\","
                + "\"label\":{\"vi\":\"X\"},\"path\":\"x\","
                + "\"targetKind\":\"page\",\"targetKey\":\"p\","
                + "\"badge\":\"many\"}]}");
        // id/path trùng, path dành riêng/sai dạng
        assertInvalid("{\"navigation\":["
                + item("a", "one") + "," + item("a", "two") + "]}");
        assertInvalid("{\"navigation\":["
                + item("a", "one") + "," + item("b", "one") + "]}");
        assertInvalid("{\"navigation\":[" + item("a", "work") + "]}");
        assertInvalid("{\"navigation\":[" + item("a", "Don Hang") + "]}");
        // thiếu label vi / targetKey / path
        assertInvalid("{\"navigation\":[{\"id\":\"a\",\"type\":\"item\","
                + "\"path\":\"x\",\"targetKind\":\"page\","
                + "\"targetKey\":\"p\"}]}");
        assertInvalid("{\"navigation\":[{\"id\":\"a\",\"type\":\"item\","
                + "\"label\":{\"vi\":\"X\"},\"path\":\"x\","
                + "\"targetKind\":\"page\"}]}");
        assertInvalid("{\"navigation\":[{\"id\":\"a\",\"type\":\"menu\","
                + "\"label\":{\"en\":\"Only EN\"}}]}");
        // children trên item, target trên menu
        assertInvalid("{\"navigation\":[{\"id\":\"a\",\"type\":\"item\","
                + "\"label\":{\"vi\":\"X\"},\"path\":\"x\","
                + "\"targetKind\":\"page\",\"targetKey\":\"p\","
                + "\"children\":[" + item("b", "y") + "]}]}");
        assertInvalid("{\"navigation\":[{\"id\":\"a\",\"type\":\"menu\","
                + "\"label\":{\"vi\":\"X\"},\"targetKind\":\"page\","
                + "\"targetKey\":\"p\"}]}");
        // action: navigate thiếu path, path ngoài/ nguy hiểm,
        // createCase thiếu targetKey, button thiếu action/label
        assertInvalid(headerAction("navigate", null, null));
        assertInvalid(headerAction("navigate", "https://evil.example", null));
        assertInvalid(headerAction("navigate", "//evil.example", null));
        assertInvalid(headerAction("navigate", "../secret", null));
        assertInvalid(headerAction("navigate", "a\\\\b", null));
        assertInvalid(headerAction("createCase", null, null));
        assertInvalid("{\"header\":[{\"id\":\"a\",\"type\":\"button\","
                + "\"label\":{\"vi\":\"X\"}}]}");
        assertInvalid("{\"header\":[{\"id\":\"a\",\"type\":\"button\","
                + "\"action\":{\"kind\":\"inbox\"}}]}");
        // access sai dạng/quá nhiều, variant sai dạng
        assertInvalid("{\"navigation\":[{\"id\":\"a\",\"type\":\"item\","
                + "\"label\":{\"vi\":\"X\"},\"path\":\"x\","
                + "\"targetKind\":\"page\",\"targetKey\":\"p\","
                + "\"accessGroups\":[\"bad group\"]}]}");
        assertInvalid("{\"navigation\":[{\"id\":\"a\",\"type\":\"item\","
                + "\"label\":{\"vi\":\"X\"},\"path\":\"x\","
                + "\"targetKind\":\"page\",\"targetKey\":\"p\","
                + "\"accessPermissions\":[\"*\"]}]}");
        assertInvalid("{\"header\":[{\"id\":\"a\",\"type\":\"logo\","
                + "\"variant\":\"Bad Variant\"}]}");
        // header quá 12
        StringBuilder header = new StringBuilder("{\"header\":[");
        for (int i = 0; i < 13; i++) {
            header.append(i == 0 ? "" : ",")
                    .append("{\"id\":\"h").append(i)
                    .append("\",\"type\":\"spacer\"}");
        }
        assertInvalid(header.append("]}").toString());
        // depth 4
        assertInvalid("{\"navigation\":[{\"id\":\"a\",\"type\":\"menu\","
                + "\"label\":{\"vi\":\"A\"},\"children\":["
                + "{\"id\":\"b\",\"type\":\"submenu\","
                + "\"label\":{\"vi\":\"B\"},\"children\":["
                + "{\"id\":\"c\",\"type\":\"submenu\","
                + "\"label\":{\"vi\":\"C\"},\"children\":["
                + item("d", "deep") + "]}]}]}]}");
        // quá 200 node
        // singleton header trung, iconButton thieu label,
        // menu/submenu sai cap, badge tren divider/spacer
        assertInvalid("{\"header\":[{\"id\":\"a\",\"type\":\"logo\"},"
                + "{\"id\":\"b\",\"type\":\"logo\"}]}");
        assertInvalid("{\"header\":[{\"id\":\"a\",\"type\":\"search\"},"
                + "{\"id\":\"b\",\"type\":\"search\"}]}");
        assertInvalid("{\"header\":[{\"id\":\"a\","
                + "\"type\":\"iconButton\",\"icon\":\"bell\","
                + "\"action\":{\"kind\":\"inbox\"}}]}");
        assertInvalid("{\"header\":[{\"id\":\"a\",\"type\":\"spacer\","
                + "\"badge\":\"myTasks\"}]}");
        assertInvalid("{\"navigation\":[{\"id\":\"a\","
                + "\"type\":\"submenu\",\"label\":{\"vi\":\"A\"},"
                + "\"children\":[" + item("b", "x") + "]}]}");
        assertInvalid("{\"navigation\":[{\"id\":\"a\",\"type\":\"menu\","
                + "\"label\":{\"vi\":\"A\"},\"children\":["
                + "{\"id\":\"b\",\"type\":\"menu\","
                + "\"label\":{\"vi\":\"B\"},\"children\":["
                + item("c", "x") + "]}]}]}");
        assertInvalid("{\"navigation\":[{\"id\":\"a\","
                + "\"type\":\"divider\",\"badge\":\"caseCount\"}]}");
        StringBuilder nav = new StringBuilder("{\"navigation\":[");
        for (int i = 0; i < 201; i++) {
            nav.append(i == 0 ? "" : ",").append(item("n" + i, "p-" + i));
        }
        assertInvalid(nav.append("]}").toString());
    }

    @Test
    void landingMustPointAtShellPageWhenShellPresent() throws Exception {
        String layout = "{\"preset\":\"left\",\"sidebarWidth\":232,"
                + "\"landingPageUrl\":\"don-mua\",\"shell\":" + SHELL + "}";
        WorkspaceAppLayout parsed = WorkspaceAppValidator.parseLayout(
                json(layout), Set.of());
        assertThat(parsed.shell()).isNotNull();
        assertThat(parsed.landingPageUrl()).isEqualTo("don-mua");
        String bad = layout.replace("don-mua", "nhap-lieu");
        assertThatThrownBy(() -> WorkspaceAppValidator.parseLayout(
                json(bad), Set.of("nhap-lieu")))
                .isInstanceOf(WorkspaceAppException.class);
    }

    @Test
    void corruptStoredShellFailsClosed() {
        assertThatThrownBy(() -> codec.decodeLayout(
                "{\"preset\":\"left\",\"sidebarWidth\":232,"
                        + "\"shell\":{\"version\":9}}"))
                .isInstanceOf(WorkspaceAppException.class)
                .satisfies(e -> assertThat(
                        ((WorkspaceAppException) e).getErrorCode())
                        .isEqualTo("WORKSPACE_APP_CONFIG_CORRUPT"));
    }

    private String shellWith(String versionField) {
        return "{" + versionField + ",\"header\":[],\"navigation\":[]}";
    }

    private String item(String id, String path) {
        return "{\"id\":\"" + id + "\",\"type\":\"item\","
                + "\"label\":{\"vi\":\"X\"},\"path\":\"" + path + "\","
                + "\"targetKind\":\"page\",\"targetKey\":\"p-" + id + "\"}";
    }

    private String headerAction(String kind, String path, String targetKey) {
        StringBuilder action = new StringBuilder("{\"kind\":\"")
                .append(kind).append("\"");
        if (path != null) {
            action.append(",\"path\":\"").append(path).append("\"");
        }
        if (targetKey != null) {
            action.append(",\"targetKey\":\"").append(targetKey)
                    .append("\"");
        }
        return "{\"header\":[{\"id\":\"a\",\"type\":\"button\","
                + "\"label\":{\"vi\":\"X\"},\"action\":"
                + action.append("}").toString() + "}]}";
    }

    private void assertInvalid(String shellJson) throws Exception {
        assertThatThrownBy(() -> WorkspaceAppValidator.parseShell(
                json(shellJson)))
                .isInstanceOf(WorkspaceAppException.class)
                .satisfies(e -> assertThat(
                        ((WorkspaceAppException) e).getStatus())
                        .isEqualTo(400));
    }

    @Test
    void appearanceRoundTripsAndFailsClosed() throws Exception {
        String withAppearance = SHELL.replace(
                "\"navigationMode\":\"treeButtons\",",
                "\"navigationMode\":\"treeButtons\","
                + "\"appearance\":{\"appbarSticky\":false,"
                + "\"accentColor\":\"#0F766E\","
                + "\"sidebarShowIcons\":false},");
        WorkspaceAppShell shell =
                WorkspaceAppValidator.parseShell(json(withAppearance));
        assertThat(shell.appearance().appbarSticky()).isFalse();
        assertThat(shell.appearance().accentColor())
                .isEqualTo("#0f766e");
        assertThat(shell.appearance().sidebarShowIcons()).isFalse();
        assertThat(shell.appearance().sidebarCollapsible()).isTrue();
        WorkspaceAppLayout layout = WorkspaceAppLayout.DEFAULT
                .withShell(shell);
        assertThat(codec.decodeLayout(codec.encodeLayout(layout)))
                .isEqualTo(layout);
        // Dữ liệu cũ không appearance -> mặc định.
        assertThat(shell().appearance())
                .isEqualTo(WorkspaceAppShell.Appearance.DEFAULT);
        // Màu sai / trường lạ bị từ chối toàn bộ.
        assertThatThrownBy(() -> WorkspaceAppValidator.parseShell(json(
                withAppearance.replace("#0F766E", "red"))))
                .isInstanceOf(WorkspaceAppException.class);
        assertThatThrownBy(() -> WorkspaceAppValidator.parseShell(json(
                withAppearance.replace(
                        "\"sidebarShowIcons\":false",
                        "\"sidebarShowIcons\":false,\"x\":1"))))
                .isInstanceOf(WorkspaceAppException.class);
    }
}
