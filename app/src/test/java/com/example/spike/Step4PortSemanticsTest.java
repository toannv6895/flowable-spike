package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.example.spike.content.api.ContentCaller;
import com.example.spike.content.api.ContentCallerFactory;
import com.example.spike.content.api.ContentConstants;
import com.example.spike.content.api.ContentException;
import com.example.spike.content.api.LegacyFormFilePort;
import com.example.spike.content.api.TemplateUsagePort;
import com.example.spike.content.application.DocumentRenderService;
import com.example.spike.content.application.TemplateService;
import com.example.spike.content.domain.TemplateConstants;
import com.example.spike.content.infrastructure.persistence.ContentItemEntity;
import com.example.spike.content.infrastructure.persistence.ContentItemRepository;
import com.example.spike.content.infrastructure.persistence.TemplateDefinitionEntity;
import com.example.spike.content.infrastructure.persistence.TemplateDefinitionRepository;
import com.example.spike.content.infrastructure.storage.ContentFileStorage;
import com.example.spike.content.infrastructure.storage.ContentFileStorageConfiguration;
import com.example.spike.design.application.DesignRegistryService;
import com.example.spike.design.application.ModelRegistryAdapter;
import com.example.spike.design.application.SecurityPolicyAdapter;
import com.example.spike.design.application.SecurityPolicyService;
import com.example.spike.design.application.TemplateUsageAdapter;
import com.example.spike.design.infrastructure.persistence.DesignModelEntity;
import com.example.spike.design.infrastructure.persistence.DesignModelRepository;
import com.example.spike.form.api.FormException;
import com.example.spike.form.api.FormReference;
import com.example.spike.form.api.FormValidationService;
import com.example.spike.form.api.PageDefinitionPort;
import com.example.spike.form.api.SecurityPolicyPort;
import com.example.spike.form.application.AttachmentComponentResolver;
import com.example.spike.form.application.ComponentPermissionService;
import com.example.spike.form.application.FormAccessControl;
import com.example.spike.form.application.FormDefinitionService;
import com.example.spike.form.application.FormDefinitionValidator;
import com.example.spike.form.application.LegacyFormFileAdapter;
import com.example.spike.form.application.MetadataFormAdapter;
import com.example.spike.form.engine.ExtensionElements;
import com.example.spike.form.infrastructure.persistence.FormDefinitionEntity;
import com.example.spike.form.infrastructure.persistence.FormDefinitionRepository;
import com.example.spike.form.infrastructure.persistence.FormFileEntity;
import com.example.spike.form.infrastructure.persistence.FormFileRepository;
import com.example.spike.content.infrastructure.persistence.AtomicSeedInserter;
import com.example.spike.page.application.PageDefinitionAdapter;
import com.example.spike.page.application.PageDefinitionService;
import com.example.spike.page.infrastructure.persistence.PageDefinitionEntity;
import com.example.spike.page.infrastructure.persistence.PageDefinitionRepository;
import com.example.spike.security.api.AbacModels;
import com.example.spike.work.application.TaskHistoryAdapter;
import com.example.spike.work.infrastructure.persistence.WorkTaskHistoryEntity;
import com.example.spike.work.infrastructure.persistence.WorkTaskHistoryRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Step 4 port/semantics pins (adversarial M1-M5): the driven-port
 * refactor must not change identity parsing, fail-closed component
 * permission, template usage counting, security-policy DTO mapping,
 * history failure swallowing, exact-tenant adapter queries, or the
 * storage bean/property names. Runtime behaviour of the endpoints
 * themselves stays covered by the module integration tests.
 */
class Step4PortSemanticsTest {

    private final ObjectMapper mapper = new ObjectMapper();

    // M2: identity parse does not trim user/tenant; blank -> null;
    // groups split/trim/dedupe in order. Content parser must match
    // the form parser it was copied from (m4: unify at step 6).
    @Test
    void identityParsingMatchesFormParserExactly() {
        ContentCallerFactory content = new ContentCallerFactory();
        FormAccessControl form = new FormAccessControl();
        String[][] cases = {
                {" alice ", " tenant1 ", "a, b,,a, c "},
                {"", "", ""},
                {null, null, null},
                {"bob", "  ", " , ,"},
                {"carol", "default", "admin"},
        };
        for (String[] c : cases) {
            ContentCaller caller = content.caller(c[0], c[1], c[2]);
            FormAccessControl.Identity identity = form.identity(c[0], c[1], c[2]);
            assertThat(caller.userId()).isEqualTo(identity.userId());
            // ContentCaller stores the effective tenant in tenantId.
            assertThat(caller.tenantId()).isEqualTo(identity.effectiveTenant());
            assertThat(List.copyOf(caller.groups()))
                    .isEqualTo(List.copyOf(identity.groups()));
            assertThat(caller.effectiveTenant())
                    .isEqualTo(identity.effectiveTenant());
            assertThat(caller.system()).isFalse();
        }
        assertThat(content.caller(" alice ", null, null).userId())
                .isEqualTo(" alice ");
        assertThat(content.caller(null, null, null).effectiveTenant())
                .isEqualTo("default");
    }

    // Inlined api constants must stay identical to their internal
    // originals (FormReference vs ExtensionElements, validation
    // limits vs FormDefinitionValidator).
    @Test
    void inlinedApiConstantsMatchInternalOriginals() throws Exception {
        assertThat(constant(FormReference.class, "REFERENCE_NAMESPACE"))
                .isEqualTo(ExtensionElements.NAMESPACE);
        assertThat(constant(FormReference.class, "REFERENCE_PREFIX"))
                .isEqualTo(ExtensionElements.PREFIX);
        assertThat(constant(FormReference.class, "REFERENCE_ELEMENT"))
                .isEqualTo(ExtensionElements.REFERENCE);
        assertThat(constant(FormReference.class, "ATTR_KEY"))
                .isEqualTo(ExtensionElements.ATTR_KEY);
        assertThat(constant(FormReference.class, "ATTR_VERSION"))
                .isEqualTo(ExtensionElements.ATTR_VERSION);
        assertThat(FormValidationService.KEY_GRAMMAR)
                .isEqualTo(FormDefinitionValidator.KEY_GRAMMAR);
        assertThat(FormValidationService.MAX_KEY_LENGTH)
                .isEqualTo(FormDefinitionValidator.MAX_KEY_LENGTH);
        assertThat(FormValidationService.MAX_NAME_LENGTH)
                .isEqualTo(FormDefinitionValidator.MAX_NAME_LENGTH);
    }

    private Object constant(Class<?> type, String name) throws Exception {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(null);
    }

    // M2: template usageCount is at most 2 (design 0/1 + generated
    // document 0/1) and the delete conflict message keeps the count.
    @Test
    void templateUsageCountCapsAtTwo() {
        TemplateDefinitionRepository repository =
                mock(TemplateDefinitionRepository.class);
        ContentItemRepository items = mock(ContentItemRepository.class);
        TemplateUsagePort usage = mock(TemplateUsagePort.class);
        TemplateService service = new TemplateService(repository, items,
                usage, mock(ContentFileStorage.class),
                mock(DocumentRenderService.class),
                mock(AtomicSeedInserter.class));
        when(repository.existsByTenantIdAndTemplateKey(anyString(),
                anyString())).thenReturn(true);
        TemplateDefinitionEntity definition = new TemplateDefinitionEntity(
                "id1", "tenant1", "letter", "Letter", 1, "document",
                "word", "[]", Instant.now());
        when(repository.findByTenantIdAndTemplateKeyOrderByVersionDesc(
                "tenant1", "letter")).thenReturn(List.of(definition));
        when(usage.anyDesignModelReferences("tenant1", "letter"))
                .thenReturn(true);
        ContentItemEntity generated = new ContentItemEntity();
        generated.setMetadataJson("{\"templateKey\":\"letter\"}");
        ContentItemEntity generated2 = new ContentItemEntity();
        generated2.setMetadataJson("{\"templateKey\":\"letter\"}");
        when(items.findByTenantIdAndOriginOrderByCreatedAtDescIdDesc(
                "tenant1", TemplateConstants.ORIGIN_GENERATED))
                .thenReturn(List.of(generated, generated2));
        assertThatThrownBy(() -> service.deleteModel("tenant1", "letter"))
                .isInstanceOf(ContentException.class)
                .hasMessageContaining("referenced by 2");
    }

    // M2: SecurityPolicyPort DTO maps field-for-field, references and
    // null parent preserved, warnings returned, exception not wrapped.
    @Test
    void securityPolicyDtoMapsEveryField() {
        SecurityPolicyService policies = mock(SecurityPolicyService.class);
        SecurityPolicyAdapter adapter = new SecurityPolicyAdapter(policies);
        Map<String, Object> variables = Map.of("amount", 500);
        SecurityPolicyPort.Resource resource = new SecurityPolicyPort.Resource(
                "case", "case1", "loan", "owner1", "assignee1",
                List.of("cu1"), List.of("cg1"), List.of("p1"),
                List.of("w1"), "initiator1", variables, Set.of("pol1"),
                new SecurityPolicyPort.Parent("process", "proc1", "powner",
                        "passignee", List.of("pcu"), List.of("pcg"),
                        List.of("pp"), List.of("pw"), "pinitiator"));
        when(policies.enforce(anyString(), anyString(), any(), any(),
                anyString(), any())).thenReturn(List.of("warn1"));
        List<String> warnings = adapter.enforce("tenant1", "alice",
                Set.of("g1"), Set.of("pol1"), "submit", resource);
        assertThat(warnings).containsExactly("warn1");
        ArgumentCaptor<AbacModels.ResourceContext> captor =
                ArgumentCaptor.forClass(AbacModels.ResourceContext.class);
        verify(policies).enforce(eq("tenant1"), eq("alice"), eq(Set.of("g1")),
                eq(Set.of("pol1")), eq("submit"), captor.capture());
        AbacModels.ResourceContext mapped = captor.getValue();
        assertThat(mapped.resourceType()).isEqualTo("case");
        assertThat(mapped.resourceId()).isEqualTo("case1");
        assertThat(mapped.definitionKey()).isEqualTo("loan");
        assertThat(mapped.owner()).isEqualTo("owner1");
        assertThat(mapped.assignee()).isEqualTo("assignee1");
        assertThat(mapped.candidateUsers()).containsExactly("cu1");
        assertThat(mapped.candidateGroups()).containsExactly("cg1");
        assertThat(mapped.participants()).containsExactly("p1");
        assertThat(mapped.watchers()).containsExactly("w1");
        assertThat(mapped.initiator()).isEqualTo("initiator1");
        assertThat(mapped.variables()).isSameAs(variables);
        assertThat(mapped.policyKeys()).containsExactly("pol1");
        assertThat(mapped.parent().resourceType()).isEqualTo("process");
        assertThat(mapped.parent().resourceId()).isEqualTo("proc1");
        assertThat(mapped.parent().owner()).isEqualTo("powner");
        assertThat(mapped.parent().assignee()).isEqualTo("passignee");
        assertThat(mapped.parent().candidateUsers()).containsExactly("pcu");
        assertThat(mapped.parent().candidateGroups()).containsExactly("pcg");
        assertThat(mapped.parent().participants()).containsExactly("pp");
        assertThat(mapped.parent().watchers()).containsExactly("pw");
        assertThat(mapped.parent().initiator()).isEqualTo("pinitiator");

        RuntimeException failure = new IllegalStateException("deny");
        when(policies.enforce(anyString(), anyString(), any(), any(),
                anyString(), any())).thenThrow(failure);
        assertThatThrownBy(() -> ((com.example.spike.form.api
                .SecurityPolicyPort) adapter).enforce("tenant1", "alice",
                Set.of(), Set.of(), "submit", null))
                .isSameAs(failure);
    }

    // M2: component permission stays fail-closed through the port:
    // missing page definition and broken JSON both deny 403; broken
    // JSON in the latest-scan is skipped, not fatal.
    @Test
    void componentPermissionFailClosedThroughPort() throws Exception {
        FormDefinitionRepository forms = mock(FormDefinitionRepository.class);
        PageDefinitionPort pages = mock(PageDefinitionPort.class);
        ComponentPermissionService service =
                new ComponentPermissionService(forms, pages);
        JsonNode ref = mapper.readTree("{\"definitionKey\":\"page1\","
                + "\"modelType\":\"page\",\"componentId\":\"btn1\"}");
        when(pages.definitionJson("tenant1", "page1")).thenReturn(null);
        ComponentPermissionService.Denial missing =
                service.check("tenant1", Set.of(), false, ref);
        assertThat(missing.status()).isEqualTo(403);
        when(pages.definitionJson("tenant1", "page1"))
                .thenReturn("{broken json");
        ComponentPermissionService.Denial broken =
                service.check("tenant1", Set.of(), false, ref);
        assertThat(broken.status()).isEqualTo(403);
        assertThat(broken.problemId()).isEqualTo(missing.problemId());
        // Cross-tenant: definition exists only under another tenant.
        when(pages.definitionJson("tenant2", "page1")).thenReturn(null);
        assertThat(service.check("tenant2", Set.of(), false, ref).status())
                .isEqualTo(403);
        // Ref-less dual-use scan skips broken latest JSON.
        when(forms.findByTenantIdOrderByFormKeyAscVersionDesc("tenant1"))
                .thenReturn(List.of());
        when(pages.latestDefinitionJsons("tenant1"))
                .thenReturn(List.of("{broken", "{\"components\":[]}"));
        assertThat(service.checkAction("tenant1", Set.of(), false, null,
                ComponentPermissionService.ActionRequest.service("svc", "op"),
                false)).isNull();
    }

    // Attachment resolver: form 404 falls through to page; page
    // failure rethrows the original form error (problemId preserved).
    @Test
    void attachmentResolverRethrowsOriginalFormError() throws Exception {
        FormDefinitionService forms = mock(FormDefinitionService.class);
        PageDefinitionPort pages = mock(PageDefinitionPort.class);
        AttachmentComponentResolver resolver =
                new AttachmentComponentResolver(forms, pages);
        FormException formError = new FormException("not_found", 404,
                "definitionNotFound", "form x not found");
        when(forms.getRequired("tenant1", "key1", null)).thenThrow(formError);
        org.mockito.Mockito.doThrow(new IllegalStateException("page missing"))
                .when(pages).getRequired("tenant1", "key1");
        assertThatThrownBy(() -> resolver.resolve("tenant1", "key1", "file1"))
                .isSameAs(formError);
        JsonNode pageDefinition = mapper.readTree("{\"components\":[{"
                + "\"id\":\"file1\",\"type\":\"file\"}]}");
        org.mockito.Mockito.doReturn(pageDefinition).when(pages)
                .getRequired("tenant1", "key1");
        assertThat(resolver.resolve("tenant1", "key1", "file1")
                .path("id").asString()).isEqualTo("file1");
    }

    // M2: history adapter swallows save failures and carries no
    // transaction annotation of its own (join caller tx).
    @Test
    void historyAdapterSwallowsFailureWithoutOwnTransaction() {
        WorkTaskHistoryRepository repository =
                mock(WorkTaskHistoryRepository.class);
        TaskHistoryAdapter adapter = new TaskHistoryAdapter(repository);
        when(repository.save(any())).thenThrow(
                new IllegalStateException("db down"));
        adapter.recordSubtaskCompleted("task1", "tenant1", "alice", "Sub");
        ArgumentCaptor<WorkTaskHistoryEntity> captor =
                ArgumentCaptor.forClass(WorkTaskHistoryEntity.class);
        verify(repository).save(captor.capture());
        assertThat(captor.getValue().getEventType())
                .isEqualTo(com.example.spike.form.api.TaskHistoryPort.USER_TASK_COMPLETED);
        assertThat(TaskHistoryAdapter.class
                .getAnnotation(Transactional.class)).isNull();
        for (Method method : TaskHistoryAdapter.class.getDeclaredMethods()) {
            assertThat(method.getAnnotation(Transactional.class))
                    .as(method.getName()).isNull();
        }
    }

    // Adapters keep exact-tenant repository queries and ordering.
    @Test
    void adaptersKeepExactTenantQueries() {
        FormDefinitionRepository forms = mock(FormDefinitionRepository.class);
        MetadataFormAdapter metadata = new MetadataFormAdapter(forms);
        when(forms.findByTenantIdAndFormKeyOrderByVersionDesc(
                "tenant1", "form1"))
                .thenReturn(List.of(mock(FormDefinitionEntity.class)));
        assertThat(metadata.exists("tenant1", "form1")).isTrue();
        when(forms.findByTenantIdAndFormKeyOrderByVersionDesc(
                " tenant1 ", "form1")).thenReturn(List.of());
        assertThat(metadata.exists(" tenant1 ", "form1")).isFalse();

        FormFileRepository files = mock(FormFileRepository.class);
        LegacyFormFileAdapter legacy = new LegacyFormFileAdapter(files);
        FormFileEntity entity = new FormFileEntity("file1", "tenant1",
                "a.pdf", "application/pdf", 12L, "stored1", "alice",
                Instant.now());
        when(files.findByFileIdAndTenantId("file1", "tenant1"))
                .thenReturn(Optional.of(entity));
        LegacyFormFilePort.LegacyFile found =
                legacy.find("tenant1", "file1").orElseThrow();
        assertThat(found.name()).isEqualTo("a.pdf");
        assertThat(found.storageName()).isEqualTo("stored1");
        legacy.deleteById("tenant1", "file1");
        verify(files).delete(entity);
        // Step 6a: a legacy row of another tenant is not deleted.
        org.mockito.Mockito.clearInvocations(files);
        when(files.findByFileIdAndTenantId("file1", "tenant2"))
                .thenReturn(Optional.empty());
        legacy.deleteById("tenant2", "file1");
        verify(files, org.mockito.Mockito.never()).delete(entity);

        PageDefinitionRepository pageRepo =
                mock(PageDefinitionRepository.class);
        PageDefinitionAdapter pageAdapter = new PageDefinitionAdapter(
                mock(PageDefinitionService.class), pageRepo);
        Instant now = Instant.now();
        when(pageRepo.findByTenantIdOrderByPageKeyAscVersionDesc("tenant1"))
                .thenReturn(List.of(
                        new PageDefinitionEntity("tenant1", "a", 2,
                                "{\"v\":2}", now),
                        new PageDefinitionEntity("tenant1", "a", 1,
                                "{\"v\":1}", now),
                        new PageDefinitionEntity("tenant1", "b", 1,
                                "{\"v\":1}", now)));
        assertThat(pageAdapter.latestDefinitionJsons("tenant1"))
                .containsExactly("{\"v\":2}", "{\"v\":1}");
        when(pageRepo.findFirstByTenantIdAndPageKeyOrderByVersionDesc(
                "tenant1", "a")).thenReturn(Optional.of(
                        new PageDefinitionEntity("tenant1", "a", 2,
                                "{broken", now)));
        assertThat(pageAdapter.definitionJson("tenant1", "a"))
                .isEqualTo("{broken");

        DesignModelRepository models = mock(DesignModelRepository.class);
        TemplateUsageAdapter templateUsage =
                new TemplateUsageAdapter(models);
        when(models.findByTenantIdOrderByModelTypeAscModelKeyAscVersionDesc(
                "tenant1")).thenReturn(List.of(
                        new DesignModelEntity("tenant1", "ws", "app", "form",
                                "f1", "F1", null, null,
                                "{\"template\":\"letter\"}", 1, now)));
        assertThat(templateUsage.anyDesignModelReferences("tenant1", "letter"))
                .isTrue();
        assertThat(templateUsage.anyDesignModelReferences("tenant1", "other"))
                .isFalse();
    }

    // Registry adapter: no own transaction, failure propagates
    // unwrapped so the deploy transaction rolls back as before.
    @Test
    void modelRegistryAdapterPropagatesFailure() {
        DesignRegistryService registry = mock(DesignRegistryService.class);
        ModelRegistryAdapter adapter = new ModelRegistryAdapter(registry);
        adapter.ensureModel("tenant1", "form", "form1", "Form 1", "alice");
        verify(registry).ensureModel("tenant1", "form", "form1", "Form 1",
                "alice");
        RuntimeException failure = new IllegalStateException("registry down");
        org.mockito.Mockito.doThrow(failure).when(registry)
                .removeModel(anyString(), anyString(), anyString());
        assertThatThrownBy(() -> adapter.removeModel("tenant1", "page",
                "page1")).isSameAs(failure);
        assertThat(ModelRegistryAdapter.class
                .getAnnotation(Transactional.class)).isNull();
    }

    // Storage move keeps bean method names and property strings.
    @Test
    void storageBeanAndPropertyNamesUnchanged() throws Exception {
        assertThat(ContentFileStorageConfiguration.class
                .getMethod("filesystemFormFileStorage", String.class))
                .isNotNull();
        assertThat(ContentFileStorageConfiguration.class.getMethod(
                "s3FormFileStorage", String.class, String.class,
                String.class, String.class)).isNotNull();
        assertThat(ContentConstants.FILE_STORAGE_PROPERTY)
                .isEqualTo("spike.form.files.storage");
        assertThat(ContentConstants.FILE_DIRECTORY_PROPERTY)
                .isEqualTo("spike.form.files.directory");
        assertThat(ContentConstants.FILE_S3_BUCKET_PROPERTY)
                .isEqualTo("spike.form.files.s3.bucket");
        assertThat(ContentConstants.FILE_S3_PREFIX_PROPERTY)
                .isEqualTo("spike.form.files.s3.prefix");
    }
}
