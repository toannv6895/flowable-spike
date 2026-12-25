package com.example.spike.workspaceapp.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.example.spike.workspaceapp.domain.WorkspaceAppLayout;

/**
 * Placeholder Trang mẫu chi tiết + persona của gói template:
 * resolve theo persona/group, fallback, fail-closed khi không
 * binding nào khớp và không fallback; codec round-trip.
 */
class WorkspaceAppPlaceholderTest {

    private WorkspaceAppLayout layout() {
        var placeholder = new WorkspaceAppLayout.Placeholder(
                "arDetail", "Chi tiết phải thu", "Receivables detail",
                "arAllocationPage",
                List.of(
                        new WorkspaceAppLayout.Placeholder.Binding(
                                List.of("salesRep"), List.of(),
                                "arSalesDetailPage"),
                        new WorkspaceAppLayout.Placeholder.Binding(
                                List.of(), List.of("accountant"),
                                "arAccountantDetailPage")));
        var personas = List.of(
                new WorkspaceAppLayout.Persona("salesRep",
                        "Bán hàng", "Sales", List.of("sales"),
                        List.of()),
                new WorkspaceAppLayout.Persona("accountant",
                        "Kế toán", "Accountant",
                        List.of("accountant"), List.of()));
        return WorkspaceAppLayout.DEFAULT.withTemplate(null,
                List.of(placeholder), personas, "hash-1", null);
    }

    @Test
    void resolvesByPersonaThenGroupThenFallback() {
        WorkspaceAppLayout layout = layout();
        var placeholder = layout.placeholders().get(0);
        assertThat(WorkspaceAppRuntimeService.resolvePlaceholderPage(
                layout, placeholder, Set.of("sales")))
                .isEqualTo("arSalesDetailPage");
        assertThat(WorkspaceAppRuntimeService.resolvePlaceholderPage(
                layout, placeholder, Set.of("accountant")))
                .isEqualTo("arAccountantDetailPage");
        assertThat(WorkspaceAppRuntimeService.resolvePlaceholderPage(
                layout, placeholder, Set.of("viewer")))
                .isEqualTo("arAllocationPage");
    }

    @Test
    void noBindingNoFallbackIsFailClosed() {
        var placeholder = new WorkspaceAppLayout.Placeholder(
                "detail", "Chi tiết", "Detail", null,
                List.of(new WorkspaceAppLayout.Placeholder.Binding(
                        List.of("salesRep"), List.of(), "salesPage")));
        WorkspaceAppLayout layout = WorkspaceAppLayout.DEFAULT
                .withTemplate(null, List.of(placeholder),
                        layout().personas(), null, null);
        assertThat(WorkspaceAppRuntimeService.resolvePlaceholderPage(
                layout, placeholder, Set.of("viewer"))).isNull();
    }

    @Test
    void codecRoundTripsPlaceholdersAndPersonas() {
        WorkspaceAppConfigCodec codec = new WorkspaceAppConfigCodec();
        WorkspaceAppLayout layout = layout();
        WorkspaceAppLayout decoded =
                codec.decodeLayout(codec.encodeLayout(layout));
        assertThat(decoded.placeholders())
                .isEqualTo(layout.placeholders());
        assertThat(decoded.personas()).isEqualTo(layout.personas());
        assertThat(decoded.templateHash()).isEqualTo("hash-1");
        // View không lộ hash nội bộ của gói.
        assertThat(codec.layoutView(layout).toString())
                .doesNotContain("hash-1");
    }
}
