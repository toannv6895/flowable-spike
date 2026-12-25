package com.example.spike.workspaceapp.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Set;

import com.example.spike.workspaceapp.domain.WorkspaceAppException;
import com.example.spike.workspaceapp.domain.WorkspaceAppLayout;
import com.example.spike.workspaceapp.domain.WorkspaceAppPageMount;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

/**
 * Application designer lát 1: validator fail-closed + codec additive,
 * dữ liệu cũ đọc về mặc định hybrid/header/navigation/landing null.
 */
class WorkspaceAppValidatorCodecTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final WorkspaceAppConfigCodec codec = new WorkspaceAppConfigCodec();

    private JsonNode json(String text) throws Exception {
        return mapper.readTree(text);
    }

    @Test
    void legacyLayoutDecodesToHybridDefaults() {
        WorkspaceAppLayout layout = codec.decodeLayout(
                "{\"preset\":\"left\",\"sidebarWidth\":232,"
                        + "\"defaultCollapsed\":false,\"showTitle\":false,"
                        + "\"showSearch\":true}");
        assertThat(layout.appKind()).isEqualTo("hybrid");
        assertThat(layout.header().enabled()).isTrue();
        // showAppName kế thừa showTitle cũ.
        assertThat(layout.header().showAppName()).isFalse();
        assertThat(layout.header().showPageTitle()).isTrue();
        assertThat(layout.header().showUser()).isTrue();
        assertThat(layout.navigation().showInbox()).isTrue();
        assertThat(layout.navigation().showFavorites()).isTrue();
        assertThat(layout.landingPageUrl()).isNull();
        assertThat(codec.decodeLayout(null)).isEqualTo(WorkspaceAppLayout.DEFAULT);
    }

    @Test
    void layoutRoundTripsAdditiveFields() throws Exception {
        WorkspaceAppLayout layout = WorkspaceAppValidator.parseLayout(json(
                "{\"preset\":\"left-top\",\"sidebarWidth\":260,"
                        + "\"appKind\":\"erp\","
                        + "\"header\":{\"enabled\":true,\"showAppName\":true,"
                        + "\"showPageTitle\":false,\"showUser\":true},"
                        + "\"navigation\":{\"showInbox\":false,"
                        + "\"showFavorites\":true},"
                        + "\"landingPageUrl\":\"don-hang\"}"),
                Set.of("don-hang", "kho"));
        assertThat(layout.appKind()).isEqualTo("erp");
        assertThat(layout.navigation().showInbox()).isFalse();
        assertThat(layout.landingPageUrl()).isEqualTo("don-hang");
        WorkspaceAppLayout decoded = codec.decodeLayout(codec.encodeLayout(layout));
        assertThat(decoded).isEqualTo(layout);
        assertThat(codec.layoutView(layout))
                .containsEntry("appKind", "erp")
                .containsEntry("landingPageUrl", "don-hang");
    }

    @Test
    void validatorRejectsUnknownFieldsEnumsAndBooleans() throws Exception {
        assertInvalid(() -> WorkspaceAppValidator.parseLayout(
                json("{\"bogus\":1}"), Set.of()));
        assertInvalid(() -> WorkspaceAppValidator.parseLayout(
                json("{\"header\":{\"bogus\":true}}"), Set.of()));
        assertInvalid(() -> WorkspaceAppValidator.parseLayout(
                json("{\"navigation\":{\"showInbox\":\"yes\"}}"), Set.of()));
        assertInvalid(() -> WorkspaceAppValidator.parseLayout(
                json("{\"appKind\":\"shop\"}"), Set.of()));
        assertInvalid(() -> WorkspaceAppValidator.parseLayout(
                json("{\"preset\":\"diagonal\"}"), Set.of()));
        assertInvalid(() -> WorkspaceAppValidator.parseLayout(
                json("{\"header\":{\"enabled\":1}}"), Set.of()));
        assertInvalid(() -> WorkspaceAppValidator.parseLayout(
                json("{\"landingPageUrl\":\"missing\"}"), Set.of("home")));
        assertInvalid(() -> WorkspaceAppValidator.parseLayout(
                json("{\"landingPageUrl\":42}"), Set.of("home")));
    }

    @Test
    void validatorRejectsReservedSegmentsAndUnknownIcons() {
        for (String reserved : List.of("tasks", "work", "design", "hub",
                "inspect", "api", "login")) {
            assertInvalid(() -> WorkspaceAppValidator
                    .requireUrlSegment(reserved, "urlSegment"));
        }
        WorkspaceAppValidator.requireUrlSegment("don-hang", "urlSegment");
        assertInvalid(() -> WorkspaceAppValidator
                .requireUrlSegment("Don Hang", "urlSegment"));
        WorkspaceAppValidator.requireIcon("bank", "icon");
        assertInvalid(() -> WorkspaceAppValidator.requireIcon("rocket", "icon"));
    }

    @Test
    void pageShapeRejectsUnknownIconHiddenAndLongLabels() throws Exception {
        WorkspaceAppValidator.requirePageShape(json(
                "{\"pageKey\":\"p\",\"icon\":\"folder\",\"hidden\":true,"
                        + "\"menuGroup\":{\"vi\":\"Mua hàng\",\"en\":\"Purchasing\"},"
                        + "\"label\":{\"vi\":\"Đơn mua\",\"en\":\"Orders\"}}"), 0);
        assertInvalid(() -> WorkspaceAppValidator.requirePageShape(
                json("{\"pageKey\":\"p\",\"bogus\":1}"), 0));
        assertInvalid(() -> WorkspaceAppValidator.requirePageShape(
                json("{\"pageKey\":\"p\",\"icon\":\"rocket\"}"), 0));
        assertInvalid(() -> WorkspaceAppValidator.requirePageShape(
                json("{\"pageKey\":\"p\",\"hidden\":\"yes\"}"), 0));
        assertInvalid(() -> WorkspaceAppValidator.requirePageShape(
                json("{\"pageKey\":\"p\",\"menuGroup\":{\"vi\":\""
                        + "x".repeat(81) + "\"}}"), 0));
        assertInvalid(() -> WorkspaceAppValidator.requirePageShape(
                json("{\"pageKey\":\"p\",\"label\":{\"vi\":\""
                        + "x".repeat(121) + "\"}}"), 0));
        assertInvalid(() -> WorkspaceAppValidator.requirePageShape(
                json("{\"pageKey\":\"p\",\"menuGroup\":\"Mua\"}"), 0));
    }

    @Test
    void expectedVersionMismatchIs409() throws Exception {
        WorkspaceAppValidator.requireExpectedVersion(json("{}"), 3);
        WorkspaceAppValidator.requireExpectedVersion(
                json("{\"expectedVersion\":3}"), 3);
        WorkspaceAppValidator.requireExpectedVersion(
                json("{\"expectedVersion\":null}"), 3);
        assertThatThrownBy(() -> WorkspaceAppValidator.requireExpectedVersion(
                json("{\"expectedVersion\":2}"), 3))
                .isInstanceOf(WorkspaceAppException.class)
                .satisfies(e -> assertThat(
                        ((WorkspaceAppException) e).getStatus()).isEqualTo(409));
        assertInvalid(() -> WorkspaceAppValidator.requireExpectedVersion(
                json("{\"expectedVersion\":\"3\"}"), 3));
    }

    @Test
    void legacyPagesDecodeWithDefaultsAndNewPagesRoundTrip() {
        List<WorkspaceAppPageMount> legacy = codec.decodePages(
                "[{\"pageKey\":\"p1\",\"urlSegment\":\"one\","
                        + "\"label\":{\"vi\":\"Một\",\"en\":\"One\"},"
                        + "\"order\":10,\"accessPermissions\":[]}]");
        assertThat(legacy).hasSize(1);
        assertThat(legacy.get(0).icon()).isEqualTo("layout");
        assertThat(legacy.get(0).menuGroupVi()).isNull();
        assertThat(legacy.get(0).hidden()).isFalse();

        WorkspaceAppPageMount mount = new WorkspaceAppPageMount(
                "p2", "two", "Hai", "Two", 20, List.of("managers"),
                "bank", "Tài chính", "Finance", true);
        List<WorkspaceAppPageMount> decoded =
                codec.decodePages(codec.encodePages(List.of(mount)));
        assertThat(decoded).containsExactly(mount);
        assertThat(codec.pageView(mount))
                .containsEntry("icon", "bank")
                .containsEntry("hidden", true);
        assertThat(codec.pageView(legacy.get(0)))
                .containsEntry("menuGroup", null);
    }

    @Test
    void corruptStoredJsonFailsClosedNeverEmptyAccess() {
        // Access hỏng không bao giờ thành rỗng (= mọi người).
        for (String bad : List.of("not-json", "{\"managers\":true}",
                "[123]", "[\"\"]", "\"managers\"")) {
            assertCorrupt(() -> codec.decodeStrings(bad));
        }
        assertThat(codec.decodeStrings(null)).isEmpty();
        assertThat(codec.decodeStrings("[]")).isEmpty();
        assertThat(codec.decodeStrings("[\" managers \",\"managers\"]"))
                .containsExactly("managers");
        // Pages hỏng / accessPermissions sai kiểu: corrupt, không rỗng.
        for (String bad : List.of("not-json", "{}",
                "[{\"urlSegment\":\"one\"}]",
                "[{\"pageKey\":\"p\",\"urlSegment\":\"one\","
                        + "\"accessPermissions\":123}]",
                "[{\"pageKey\":\"p\",\"urlSegment\":\"one\","
                        + "\"accessPermissions\":[123]}]",
                "[{\"pageKey\":\"p\",\"urlSegment\":\"one\","
                        + "\"hidden\":\"yes\"}]")) {
            assertCorrupt(() -> codec.decodePages(bad));
        }
        // Layout hỏng: corrupt, không về mặc định mở sẵn.
        for (String bad : List.of("not-json", "[]",
                "{\"preset\":\"diagonal\"}",
                "{\"landingPageUrl\":42}",
                "{\"navigation\":{\"showInbox\":\"yes\"}}")) {
            assertCorrupt(() -> codec.decodeLayout(bad));
        }
    }

    @Test
    void requestAccessWrongTypeIsRejectedNotOpened() throws Exception {
        assertThat(codec.strings(json("[\"a\",\" b \"]"), "usersAccess"))
                .containsExactly("a", "b");
        assertThat(codec.strings(json("\"a, b\""), "usersAccess"))
                .containsExactly("a", "b");
        assertThat(codec.strings(null, "usersAccess")).isEmpty();
        assertInvalid(() -> codec.strings(json("123"), "usersAccess"));
        assertInvalid(() -> codec.strings(json("{\"a\":1}"), "groupsAccess"));
        assertInvalid(() -> codec.strings(json("[123]"), "usersAccess"));
        assertInvalid(() -> codec.strings(json("[\"\"]"), "usersAccess"));
    }

    private void assertCorrupt(ThrowingRunnable runnable) {
        assertThatThrownBy(runnable::run)
                .isInstanceOf(WorkspaceAppException.class)
                .satisfies(e -> {
                    WorkspaceAppException ex = (WorkspaceAppException) e;
                    assertThat(ex.getStatus()).isEqualTo(500);
                    assertThat(ex.getErrorCode())
                            .isEqualTo("WORKSPACE_APP_CONFIG_CORRUPT");
                });
    }

    private void assertInvalid(ThrowingRunnable runnable) {
        assertThatThrownBy(runnable::run)
                .isInstanceOf(WorkspaceAppException.class)
                .satisfies(e -> assertThat(
                        ((WorkspaceAppException) e).getStatus()).isEqualTo(400));
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }
}
