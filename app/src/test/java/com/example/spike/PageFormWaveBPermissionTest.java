package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.example.spike.form.api.FormException;
import com.example.spike.form.application.AttachmentSubmissionValidator;
import com.example.spike.form.application.ComponentPermissionService;
import com.example.spike.form.application.ConditionEvaluator;
import com.example.spike.form.application.FlwExpressionEvaluator;
import com.example.spike.form.application.FormAccessControl;
import com.example.spike.form.application.FormDefinitionService;
import com.example.spike.form.application.FormDefinitionValidator;
import com.example.spike.form.application.FormSubmissionService;
import com.example.spike.form.application.FormSubmissionValidator;
import com.example.spike.form.application.RichTextSanitizer;
import com.example.spike.form.http.FormController;
import com.example.spike.form.infrastructure.persistence.FormDefinitionEntity;
import com.example.spike.form.infrastructure.persistence.FormDefinitionRepository;
import com.example.spike.form.infrastructure.persistence.FormSubmissionEntity;
import com.example.spike.form.infrastructure.persistence.FormSubmissionRepository;
import com.example.spike.page.application.PageDefinitionService;
import com.example.spike.page.http.PageController;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Wave B P0 quyen: allowedGroups cap dinh nghia + outcome
 * confirm/permissionGroups. Seeded do-truoc tren fg2 ede1d76f:
 * ngoai nhom van list/doc/gui duoc, outcome bao ve chua ton tai.
 */
class PageFormWaveBPermissionTest {

    private final ObjectMapper mapper = new ObjectMapper();

    private JsonNode json(String text) throws Exception {
        return mapper.readTree(text);
    }

    private JsonNode restrictedForm() throws Exception {
        return json("{\"key\":\"wbForm\",\"version\":1,"
                + "\"allowedGroups\":[\"ke-toan\"],"
                + "\"components\":[{\"id\":\"a\",\"type\":\"text\","
                + "\"variable\":\"note\"}],"
                + "\"outcomes\":[{\"value\":\"submit\",\"label\":\"Gui\"},"
                + "{\"value\":\"approve\",\"label\":\"Duyet\","
                + "\"permissionGroups\":[\"ke-toan\"],"
                + "\"confirm\":{\"title\":\"Duyet?\","
                + "\"message\":\"Khong hoan tac\"}}]}");
    }

    private FormController formController(FormDefinitionService service) {
        return new FormController(service, new FormAccessControl());
    }

    @Test
    void listHidesRestrictedDefinitionFromOutsider() throws Exception {
        FormDefinitionService service = mock(FormDefinitionService.class);
        when(service.listSummaries("tenant-a")).thenReturn(List.of(
                json("{\"key\":\"open\",\"version\":1}"),
                json("{\"key\":\"wbForm\",\"version\":1,"
                        + "\"allowedGroups\":[\"ke-toan\"]}"),
                json("{\"key\":\"emptyGroups\",\"version\":1,"
                        + "\"allowedGroups\":[]}")));
        var controller = formController(service);
        String outsider = String.valueOf(controller.listForms(
                null, null, null, null, null,
                "u1", "tenant-a", "access-forms,sales").getBody());
        assertThat(outsider).contains("open", "emptyGroups")
                .doesNotContain("wbForm");
        String insider = String.valueOf(controller.listForms(
                null, null, null, null, null,
                "u2", "tenant-a", "access-forms,ke-toan").getBody());
        assertThat(insider).contains("wbForm");
        String admin = String.valueOf(controller.listForms(
                null, null, null, null, null,
                "root", "tenant-a", "admin").getBody());
        assertThat(admin).contains("wbForm");
    }

    @Test
    void getOutsideGroup403CrossTenant404NoAuth403() throws Exception {
        FormDefinitionService service = mock(FormDefinitionService.class);
        when(service.getForDesigner("tenant-a", "wbForm", null, false))
                .thenReturn(restrictedForm());
        when(service.getForDesigner("tenant-b", "wbForm", null, false))
                .thenThrow(new FormException("definitionNotFound", 404,
                        "not found"));
        var controller = formController(service);
        assertThatThrownBy(() -> controller.getForm("wbForm", null,
                "u1", "tenant-a", "access-forms,sales"))
                .isInstanceOfSatisfying(FormException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(403));
        assertThat(controller.getForm("wbForm", null,
                "u2", "tenant-a", "access-forms,ke-toan")
                .path("key").asString()).isEqualTo("wbForm");
        assertThat(controller.getForm("wbForm", null,
                "root", "tenant-a", "admin")
                .path("key").asString()).isEqualTo("wbForm");
        assertThatThrownBy(() -> controller.getForm("wbForm", null,
                "u2", "tenant-b", "access-forms,ke-toan"))
                .isInstanceOfSatisfying(FormException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(404));
        assertThatThrownBy(() -> controller.getForm("wbForm", null,
                null, null, null))
                .isInstanceOfSatisfying(FormException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(403));
    }

    @Test
    void pageListAndGetRespectAllowedGroups() throws Exception {
        PageDefinitionService service = mock(PageDefinitionService.class);
        when(service.listSummaries("tenant-a")).thenReturn(List.of(
                json("{\"key\":\"openPage\",\"version\":1}"),
                json("{\"key\":\"wbPage\",\"version\":1,"
                        + "\"allowedGroups\":[\"ke-toan\"]}")));
        when(service.getForDesigner("tenant-a", "wbPage", null, false))
                .thenReturn(json("{\"key\":\"wbPage\","
                        + "\"allowedGroups\":[\"ke-toan\"],"
                        + "\"components\":[]}"));
        var controller = new PageController(service, null,
                new FormAccessControl(), null, null);
        String outsider = String.valueOf(controller.listPages(
                null, null, null, null, null,
                "u1", "tenant-a", "access-forms,sales").getBody());
        assertThat(outsider).contains("openPage")
                .doesNotContain("wbPage");
        assertThatThrownBy(() -> controller.getPage("wbPage", null,
                "u1", "tenant-a", "access-forms,sales"))
                .isInstanceOfSatisfying(
                        com.example.spike.kernel.error.ApiException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(403));
        assertThat(controller.getPage("wbPage", null,
                "root", "tenant-a", "admin").path("key").asString())
                .isEqualTo("wbPage");
    }

    private FormSubmissionService submissionService(JsonNode definition) {
        FormDefinitionService definitions =
                mock(FormDefinitionService.class);
        when(definitions.getRequired(eq("tenant-a"), eq("wbForm"), any()))
                .thenReturn(definition);
        FormSubmissionRepository repo =
                mock(FormSubmissionRepository.class);
        when(repo.save(any())).thenAnswer(invocation -> {
            FormSubmissionEntity entity = invocation.getArgument(0);
            var idField = FormSubmissionEntity.class
                    .getDeclaredField("id");
            idField.setAccessible(true);
            idField.set(entity, 42L);
            return entity;
        });
        var validator = new FormSubmissionValidator(
                new ConditionEvaluator(new FlwExpressionEvaluator()),
                new RichTextSanitizer());
        return new FormSubmissionService(definitions, validator, repo,
                mock(com.example.spike.form.application
                        .AttachmentFileLookup.class));
    }

    @Test
    void submitOutsideAllowedGroups403InsiderAndAdminPass()
            throws Exception {
        var service = submissionService(restrictedForm());
        assertThatThrownBy(() -> service.submit("tenant-a", "wbForm",
                "submit", json("{\"note\":\"x\"}"), "u1",
                Set.of("access-forms", "sales")))
                .isInstanceOfSatisfying(FormException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(403));
        assertThat(service.submit("tenant-a", "wbForm", "submit",
                json("{\"note\":\"x\"}"), "u2",
                Set.of("access-forms", "ke-toan")).outcome())
                .isEqualTo("submit");
        assertThat(service.submit("tenant-a", "wbForm", "submit",
                json("{\"note\":\"x\"}"), "root", Set.of("admin"))
                .outcome()).isEqualTo("submit");
    }

    @Test
    void protectedOutcome403ForOutsiderNormalOutcomeOpen()
            throws Exception {
        JsonNode definition = json("{\"key\":\"wbForm\",\"version\":1,"
                + "\"components\":[{\"id\":\"a\",\"type\":\"text\","
                + "\"variable\":\"note\"}],"
                + "\"outcomes\":[{\"value\":\"submit\",\"label\":\"Gui\"},"
                + "{\"value\":\"approve\",\"label\":\"Duyet\","
                + "\"permissionGroups\":[\"ke-toan\"],"
                + "\"confirm\":true}]}");
        var service = submissionService(definition);
        // Outcome thuong: ngoai nhom van gui duoc (khong ma sat).
        assertThat(service.submit("tenant-a", "wbForm", "submit",
                json("{\"note\":\"x\"}"), "u1",
                Set.of("access-forms", "sales")).outcome())
                .isEqualTo("submit");
        assertThatThrownBy(() -> service.submit("tenant-a", "wbForm",
                "approve", json("{\"note\":\"x\"}"), "u1",
                Set.of("access-forms", "sales")))
                .isInstanceOfSatisfying(FormException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(403));
        assertThat(service.submit("tenant-a", "wbForm", "approve",
                json("{\"note\":\"x\"}"), "u2",
                Set.of("access-forms", "ke-toan")).outcome())
                .isEqualTo("approve");
        assertThat(service.submit("tenant-a", "wbForm", "approve",
                json("{\"note\":\"x\"}"), "root", Set.of("admin"))
                .outcome()).isEqualTo("approve");
    }

    @Test
    void validatorAcceptsOutcomeConfirmAndPermissionGroups()
            throws Exception {
        var validator = new FormDefinitionValidator();
        JsonNode ok = json("{\"key\":\"wbForm\",\"name\":\"WB\","
                + "\"allowedGroups\":[\"ke-toan\"],"
                + "\"components\":[{\"id\":\"a\",\"type\":\"text\","
                + "\"variable\":\"note\"}],"
                + "\"outcomes\":[{\"value\":\"approve\",\"label\":\"Duyet\","
                + "\"permissionGroups\":[\"ke-toan\"],"
                + "\"confirm\":{\"title\":{\"vi\":\"Duyet?\","
                + "\"en\":\"Approve?\"},\"message\":\"Chac chua?\"}},"
                + "{\"value\":\"submit\",\"label\":\"Gui\","
                + "\"confirm\":true}]}");
        assertThat(validator.validate(ok)).isEmpty();
    }

    @Test
    void validatorRejectsMalformedGroupsAndConfirm() throws Exception {
        var validator = new FormDefinitionValidator();
        String base = "\"name\":\"WB\",\"components\":[{\"id\":\"a\","
                + "\"type\":\"text\",\"variable\":\"note\"}]";
        JsonNode badAllowed = json("{\"key\":\"wbForm\","
                + "\"allowedGroups\":\"ke-toan\"," + base
                + ",\"outcomes\":[{\"value\":\"submit\"}]}");
        assertThat(validator.validate(badAllowed)).isNotEmpty();
        JsonNode badOutcomeGroups = json("{\"key\":\"wbForm\"," + base
                + ",\"outcomes\":[{\"value\":\"approve\","
                + "\"permissionGroups\":[\"\"]}]}");
        assertThat(validator.validate(badOutcomeGroups)).isNotEmpty();
        JsonNode badConfirm = json("{\"key\":\"wbForm\"," + base
                + ",\"outcomes\":[{\"value\":\"approve\","
                + "\"confirm\":\"yes\"}]}");
        assertThat(validator.validate(badConfirm)).isNotEmpty();
        JsonNode badConfirmShape = json("{\"key\":\"wbForm\"," + base
                + ",\"outcomes\":[{\"value\":\"approve\","
                + "\"confirm\":{\"title\":123}}]}");
        assertThat(validator.validate(badConfirmShape)).isNotEmpty();
    }

    @Test
    void tabPermissionGroupsAndIgnoreValidationStillFailClosed()
            throws Exception {
        var validator = new FormSubmissionValidator(
                new ConditionEvaluator(new FlwExpressionEvaluator()),
                new RichTextSanitizer());
        JsonNode tabbed = json("{\"key\":\"wbForm\",\"components\":["
                + "{\"id\":\"tabs1\",\"type\":\"tabs\",\"tabs\":["
                + "{\"key\":\"secret\",\"label\":\"Bi mat\","
                + "\"permissionGroups\":[\"ke-toan\"],\"components\":["
                + "{\"id\":\"s\",\"type\":\"number\","
                + "\"variable\":\"salary\"}]}]}],"
                + "\"outcomes\":[{\"value\":\"submit\"}]}");
        var outsider = validator.validate(tabbed, "submit",
                json("{\"salary\":900}"),
                new AttachmentSubmissionValidator.Context(
                        "tenant-a", "u1", false, null, null,
                        Set.of("access-forms", "sales")));
        assertThat(outsider.problems())
                .extracting(p -> p.problemId())
                .contains("componentPermissionDenied");
        assertThat(outsider.variables().has("salary")).isFalse();
        var insider = validator.validate(tabbed, "submit",
                json("{\"salary\":900}"),
                new AttachmentSubmissionValidator.Context(
                        "tenant-a", "u2", false, null, null,
                        Set.of("access-forms", "ke-toan")));
        assertThat(insider.problems()).isEmpty();

        JsonNode reject = json("{\"key\":\"wbForm\",\"components\":["
                + "{\"id\":\"s\",\"type\":\"number\",\"variable\":\"salary\","
                + "\"permissionGroups\":[\"ke-toan\"]}],"
                + "\"outcomes\":[{\"value\":\"reject\","
                + "\"ignoreValidation\":true}]}");
        var viaReject = validator.validate(reject, "reject",
                json("{\"salary\":900}"),
                new AttachmentSubmissionValidator.Context(
                        "tenant-a", "u1", false, null, null,
                        Set.of("access-forms", "sales")));
        assertThat(viaReject.problems())
                .extracting(p -> p.problemId())
                .contains("componentPermissionDenied");
        assertThat(viaReject.variables().has("salary")).isFalse();
    }

    @Test
    void componentPermissionAdminPassesLikeFieldGate() throws Exception {
        FormDefinitionRepository repo =
                mock(FormDefinitionRepository.class);
        String definition = "{\"key\":\"wbForm\",\"components\":["
                + "{\"id\":\"b\",\"type\":\"button\",\"label\":\"Go\","
                + "\"permissionGroups\":[\"ke-toan\"]}]}";
        when(repo.findFirstByTenantIdAndFormKeyOrderByVersionDesc(
                "tenant-a", "wbForm"))
                .thenReturn(Optional.of(new FormDefinitionEntity(
                        "tenant-a", "wbForm", 1, definition,
                        Instant.now())));
        var service = new ComponentPermissionService(repo, null);
        assertThat(service.check("tenant-a", Set.of("admin"), false,
                "wbForm", "form", "b")).isNull();
        assertThat(service.check("tenant-a", Set.of("sales"), false,
                "wbForm", "form", "b")).isNotNull();
        assertThat(service.check("tenant-a", Set.of("ke-toan"), false,
                "wbForm", "form", "b")).isNull();
    }
}
