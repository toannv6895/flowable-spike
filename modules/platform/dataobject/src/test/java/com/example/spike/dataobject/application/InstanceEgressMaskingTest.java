package com.example.spike.dataobject.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import com.example.spike.dataobject.api.DataObjectDefinition;
import com.example.spike.dataobject.api.DataObjectDefinitionService;
import com.example.spike.dataobject.api.DataObjectException;
import com.example.spike.dataobject.api.DataObjectInstance;
import com.example.spike.dataobject.api.DataObjectMigrationService.CutoverState;
import com.example.spike.dataobject.api.InstanceEgressScope;
import com.example.spike.dataobject.api.StorageTypes;
import com.example.spike.dataobject.infrastructure.persistence.DataObjectInstanceEntity;
import com.example.spike.dataobject.infrastructure.persistence.DataObjectInstanceRepository;
import com.example.spike.dataobject.infrastructure.persistence.MigrationMapRepository;
import com.example.spike.dataobject.infrastructure.persistence.ReferenceLinkRepository;
import com.example.spike.datadictionary.api.DataDictionaryDefinition;
import com.example.spike.datadictionary.api.DataDictionaryService;
import com.example.spike.datadictionary.api.TypeKinds;
import com.example.spike.kernel.context.CurrentUserContext;
import com.example.spike.serviceregistry.api.ServiceExecutionService;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * QA Q2 vong 3 seeded regression: raw instance API khong duoc tra
 * sensitive/taint cho non-steward tren moi be mat egress
 * (create/get/lookup/search/listAll/update), steward thay day du,
 * duong noi bo giu raw cho write-back, filter/keyword khong thanh
 * oracle, update echo *** khong pha du lieu dang luu.
 */
class InstanceEgressMaskingTest {

    private static final String DATA =
            "{\"code\":\"V-1\",\"amount\":100,\"salary\":7001,"
                    + "\"pay2\":14002,\"pay8\":56008,\"bonus\":21003,"
                    + "\"total\":200,\"detail\":{\"salary\":7001}}";

    private DataObjectInstanceServiceImpl service;
    private CurrentUserContext userContext;
    private DataObjectInstanceEntity entity;
    private DataDictionaryService dictionaries;
    private final ObjectMapper mapper = new ObjectMapper();

    private static DataDictionaryDefinition.FieldDef field(String name,
            String type, Boolean sensitive, String computed,
            String defaultExpr) {
        return new DataDictionaryDefinition.FieldDef(name, type, false, null,
                Map.of(), null, null, null, null, null, null, defaultExpr,
                computed, null, null, null, sensitive);
    }

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() throws Exception {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:egress" + System.nanoTime()
                + ";DB_CLOSE_DELAY=-1");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("CREATE TABLE do_instance (id BIGINT PRIMARY KEY,"
                + " tenant_id VARCHAR(255), definition_key VARCHAR(255),"
                + " external_id VARCHAR(255), business_key VARCHAR(255),"
                + " data_json VARCHAR(100000), version INT,"
                + " created_at TIMESTAMP, updated_at TIMESTAMP,"
                + " created_by VARCHAR(255), updated_by VARCHAR(255))");
        jdbc.update("INSERT INTO do_instance VALUES (1, 't1', 'order',"
                + " 'V-1', 'V-1', ?, 1, CURRENT_TIMESTAMP,"
                + " CURRENT_TIMESTAMP, 'u', 'u')", DATA);

        var definition = new DataObjectDefinition("order", "Order", "t1", 1,
                "dict", "Order", StorageTypes.INTERNAL, null, Map.of(),
                "code", "code", List.of("access-design"), List.of());
        var definitions = mock(DataObjectDefinitionService.class);
        when(definitions.getRequired("t1", "order")).thenReturn(definition);
        // QA Q2 vong 4: externalId suy tu pay2 (taint) + service-backed.
        when(definitions.getRequired("t1", "extorder")).thenReturn(
                new DataObjectDefinition("extorder", "ExtOrder", "t1", 1,
                        "dict", "Order", StorageTypes.INTERNAL, null,
                        Map.of(), "code", "pay2",
                        List.of("access-design"), List.of()));
        when(definitions.getRequired("t1", "svcorder")).thenReturn(
                new DataObjectDefinition("svcorder", "SvcOrder", "t1", 1,
                        "dict", "Order", StorageTypes.SERVICE, "svc",
                        Map.of("update", "op-update"), "code", "code",
                        List.of("access-design"), List.of()));
        when(definitions.getRequired(eq("other"), anyString()))
                .thenThrow(new DataObjectException("NOT_FOUND", 404,
                        "not found"));

        dictionaries = mock(DataDictionaryService.class);
        when(dictionaries.getRequired("t1", "dict")).thenReturn(
                new DataDictionaryDefinition("dict", "Dict", "t1", 1,
                        List.of(new DataDictionaryDefinition.TypeDef("Order",
                                TypeKinds.OBJECT, List.of(
                                        field("code", "string", null, null,
                                                null),
                                        field("amount", "decimal", null,
                                                null, null),
                                        field("salary", "decimal", true,
                                                null, null),
                                        field("pay2", "decimal", null,
                                                "salary * 2", null),
                                        field("pay8", "decimal", null,
                                                "pay2 * 4", null),
                                        field("bonus", "decimal", null, null,
                                                "salary * 3"),
                                        field("total", "decimal", null,
                                                "amount * 2", null)),
                                null, null, Map.of()))));

        entity = new DataObjectInstanceEntity("t1", "order", "V-1", "V-1",
                DATA, "u");
        var idField = DataObjectInstanceEntity.class.getDeclaredField("id");
        idField.setAccessible(true);
        idField.set(entity, 1L);

        var instances = mock(DataObjectInstanceRepository.class);
        when(instances.findByTenantIdAndDefinitionKeyAndId("t1", "order",
                1L)).thenReturn(Optional.of(entity));
        when(instances.findByTenantIdAndDefinitionKeyAndExternalId("t1",
                "order", "V-1")).thenReturn(Optional.of(entity));
        when(instances.findByTenantIdAndDefinitionKeyAndExternalId("t1",
                "extorder", "14002")).thenReturn(Optional.of(entity));
        when(instances.findByTenantIdAndDefinitionKeyAndId("t1",
                "extorder", 1L)).thenReturn(Optional.of(entity));
        when(instances.findByTenantIdAndDefinitionKeyOrderByIdAsc("t1",
                "order")).thenReturn(List.of(entity));
        when(instances.save(any())).thenAnswer(inv -> {
            DataObjectInstanceEntity saved = inv.getArgument(0);
            try {
                idField.set(saved, 2L);
            } catch (Exception ignored) {
            }
            return saved;
        });
        when(instances.saveAndFlush(any()))
                .thenAnswer(inv -> inv.getArgument(0));

        var links = mock(ReferenceLinkRepository.class);
        when(links.findByTenantIdAndInstanceIdOrderByIdAsc(anyString(),
                anyLong())).thenReturn(List.of());

        var constraints = mock(DictionaryConstraintEnforcer.class);
        when(constraints.prepare(anyString(), any(), any(), any()))
                .thenAnswer(inv -> {
                    JsonNode data = inv.getArgument(2);
                    ObjectNode copy = (ObjectNode) data.deepCopy();
                    if (copy.has("salary")
                            && copy.get("salary").isNumber()) {
                        long salary = copy.get("salary").asLong();
                        copy.put("pay2", salary * 2);
                        copy.put("pay8", salary * 8);
                        copy.put("bonus", salary * 3);
                    }
                    return copy;
                });
        when(constraints.jsonExpr(anyString()))
                .thenAnswer(inv -> GridDataQueryService.h2JsonExpr(
                        inv.getArgument(0)));

        var cutover = mock(CutoverStateService.class);
        when(cutover.state(anyString(), anyString()))
                .thenReturn(CutoverState.LEGACY);
        when(cutover.withWriteFence(anyString(), anyString(),
                        any(Supplier.class)))
                .thenAnswer(inv -> ((Supplier<?>) inv.getArgument(2)).get());
        when(cutover.hasFlag(anyString(), anyString())).thenReturn(true);

        userContext = new CurrentUserContext();
        service = new DataObjectInstanceServiceImpl(definitions, instances,
                links, mock(DataObjectAuditWriter.class), dictionaries,
                mock(ServiceExecutionService.class), userContext,
                mock(DataObjectRecordAdapter.class), cutover,
                mock(LegacyApiTelemetryImpl.class),
                mock(MigrationMapRepository.class), constraints,
                mock(ObjectProvider.class), jdbc,
                mock(PlatformTransactionManager.class));
    }

    private void as(String tenant, String... groups) {
        userContext.set(new CurrentUserContext.Principal("alice", tenant,
                Set.of(groups)));
    }

    private JsonNode json(String text) throws Exception {
        return mapper.readTree(text);
    }

    private void assertMasked(DataObjectInstance instance) {
        assertMasked(instance, 100);
    }

    private void assertMasked(DataObjectInstance instance, int amount) {
        String body = instance.data().toString();
        assertThat(body).doesNotContain("7001", "14002", "56008", "21003");
        assertThat(instance.data().get("salary").asString()).isEqualTo("***");
        assertThat(instance.data().get("pay2").asString()).isEqualTo("***");
        assertThat(instance.data().get("pay8").asString()).isEqualTo("***");
        assertThat(instance.data().get("bonus").asString()).isEqualTo("***");
        if (instance.data().has("detail")) {
            assertThat(instance.data().get("detail").get("salary")
                    .asString()).isEqualTo("***");
        }
        assertThat(instance.data().get("amount").asInt()).isEqualTo(amount);
        assertThat(instance.data().get("total").asInt()).isEqualTo(amount * 2);
        assertThat(instance.externalId()).isEqualTo("V-1");
    }

    @Test
    void egressGetLookupListAllMaskedStewardAndInternalRaw() {
        as("t1", "admin", "access-design");
        assertMasked(InstanceEgressScope.masked(
                () -> service.get("order", 1L)));
        assertMasked(InstanceEgressScope.masked(
                () -> service.lookup("order", "V-1")));
        assertMasked(InstanceEgressScope.masked(
                () -> service.listAll("order")).get(0));
        // Duong noi bo (batch/grid/task) giu raw cho write-back.
        assertThat(service.get("order", 1L).data().get("salary").asInt())
                .isEqualTo(7001);
        as("t1", "access-design", "data-steward");
        assertThat(InstanceEgressScope.masked(
                () -> service.get("order", 1L)).data().get("pay8").asInt())
                .isEqualTo(56008);
    }

    @Test
    void egressCreateResponseMasked() throws Exception {
        as("t1", "access-design");
        DataObjectInstance created = InstanceEgressScope.masked(
                () -> service.create("order",
                        jsonUnchecked("{\"code\":\"V-2\",\"amount\":5,"
                                + "\"salary\":7001}")));
        assertThat(created.data().toString())
                .doesNotContain("7001", "14002", "56008", "21003");
        assertThat(created.data().get("amount").asInt()).isEqualTo(5);
    }

    @Test
    void egressSearchMaskedNoFilterOrKeywordOracle() {
        as("t1", "admin", "access-design", "access-forms");
        var page = InstanceEgressScope.masked(
                () -> service.search("order", "", Map.of(), 0, 20));
        assertThat(page.total()).isEqualTo(1);
        assertMasked(page.items().get(0));
        assertThatThrownBy(() -> InstanceEgressScope.masked(
                () -> service.search("order", "",
                        Map.of("salary", "7001"), 0, 20)))
                .isInstanceOf(DataObjectException.class)
                .hasMessageContaining("masked");
        assertThatThrownBy(() -> InstanceEgressScope.masked(
                () -> service.search("order", "",
                        Map.of("pay8", "56008"), 0, 20)))
                .isInstanceOf(DataObjectException.class);
        // Keyword gia tri sensitive khong khop; keyword code van khop.
        assertThat(InstanceEgressScope.masked(
                () -> service.search("order", "7001", Map.of(), 0, 20))
                .total()).isZero();
        assertThat(InstanceEgressScope.masked(
                () -> service.search("order", "56008", Map.of(), 0, 20))
                .total()).isZero();
        var byCode = InstanceEgressScope.masked(
                () -> service.search("order", "V-1", Map.of(), 0, 20));
        assertThat(byCode.total()).isEqualTo(1);
        assertMasked(byCode.items().get(0));
        // Filter field thuong van chay, ket qua mask.
        var byAmount = InstanceEgressScope.masked(
                () -> service.search("order", "",
                        Map.of("amount", "100"), 0, 20));
        assertThat(byAmount.total()).isEqualTo(1);
        assertMasked(byAmount.items().get(0));
    }

    @Test
    void egressUpdateEchoMaskPreservesStoredSensitive() {
        as("t1", "access-design");
        DataObjectInstance updated = InstanceEgressScope.masked(
                () -> service.update("order", 1L, jsonUnchecked(
                        "{\"code\":\"V-1\",\"amount\":101,"
                                + "\"salary\":\"***\",\"pay2\":\"***\","
                                + "\"pay8\":\"***\",\"bonus\":\"***\","
                                + "\"total\":202}")));
        assertMasked(updated, 101);
        assertThat(entity.getDataJson()).contains("\"salary\":7001");
        assertThat(entity.getDataJson()).contains("\"amount\":101");
        // Bo sot truong taint cung giu gia tri dang luu.
        InstanceEgressScope.masked(() -> service.update("order", 1L,
                jsonUnchecked("{\"code\":\"V-1\",\"amount\":102}")));
        assertThat(entity.getDataJson()).contains("\"salary\":7001");
        assertThat(entity.getDataJson()).contains("\"amount\":102");
    }

    @Test
    void crossTenant404AndAllowedGroups403Unchanged() {
        as("other", "access-design");
        assertThatThrownBy(() -> InstanceEgressScope.masked(
                () -> service.get("order", 1L)))
                .isInstanceOf(DataObjectException.class)
                .satisfies(e -> assertThat(
                        ((DataObjectException) e).getStatus()).isEqualTo(404));
        as("t1", "access-forms");
        assertThatThrownBy(() -> InstanceEgressScope.masked(
                () -> service.get("order", 1L)))
                .isInstanceOf(DataObjectException.class)
                .satisfies(e -> assertThat(
                        ((DataObjectException) e).getStatus()).isEqualTo(403));
        as("t1", "access-forms", "data-steward");
        assertThatThrownBy(() -> InstanceEgressScope.masked(
                () -> service.search("order", "", Map.of(), 0, 20)))
                .isInstanceOf(DataObjectException.class)
                .satisfies(e -> assertThat(
                        ((DataObjectException) e).getStatus()).isEqualTo(403));
    }

    @Test
    void dictionaryUnresolvableFailsClosedMaskAll() {
        when(dictionaries.getRequired("t1", "dict"))
                .thenThrow(new RuntimeException("dictionary gone"));
        as("t1", "access-design");
        DataObjectInstance masked = InstanceEgressScope.masked(
                () -> service.get("order", 1L));
        assertThat(masked.data().toString())
                .doesNotContain("7001", "V-1", "100");
        assertThat(masked.externalId()).isEqualTo("***");
        as("t1", "access-design", "data-steward");
        assertThat(InstanceEgressScope.masked(
                () -> service.get("order", 1L)).data().get("salary")
                .asInt()).isEqualTo(7001);
    }

    /** QA Q2 vong 4 root 1: lookup externalId-taint khong oracle. */
    @Test
    void lookupExternalIdTaintUniform404NonSteward() {
        as("t1", "admin", "access-design");
        for (String guess : List.of("14002", "14003")) {
            assertThatThrownBy(() -> InstanceEgressScope.masked(
                    () -> service.lookup("extorder", guess)))
                    .isInstanceOf(DataObjectException.class)
                    .satisfies(e -> assertThat(
                            ((DataObjectException) e).getStatus())
                            .isEqualTo(404));
        }
        // Steward + duong noi bo lookup binh thuong, gia tri tho.
        as("t1", "access-design", "data-steward");
        assertThat(InstanceEgressScope.masked(
                () -> service.lookup("extorder", "14002"))
                .data().get("salary").asInt()).isEqualTo(7001);
        as("t1", "admin", "access-design");
        assertThat(service.lookup("extorder", "14002")
                .data().get("salary").asInt()).isEqualTo(7001);
        // ExternalId sach van lookup duoc, response mask.
        assertMasked(InstanceEgressScope.masked(
                () -> service.lookup("order", "V-1")));
    }

    /** QA Q2 vong 4 root 3: blind-write egress bi chan 400. */
    @Test
    void egressBlindWriteTaintRejected400StoredUnchanged() {
        as("t1", "access-design");
        for (String payload : List.of(
                "{\"code\":\"V-1\",\"amount\":101,\"salary\":null}",
                "{\"code\":\"V-1\",\"amount\":101,\"salary\":0}",
                "{\"code\":\"V-1\",\"amount\":101,\"salary\":7001}",
                "{\"code\":\"V-1\",\"amount\":101,\"salary\":9999}",
                "{\"code\":\"V-1\",\"amount\":101,\"pay2\":1}",
                "{\"code\":\"V-1\",\"amount\":101,\"bonus\":\"\"}")) {
            assertThatThrownBy(() -> InstanceEgressScope.masked(
                    () -> service.update("order", 1L,
                            jsonUnchecked(payload))))
                    .isInstanceOf(DataObjectException.class)
                    .satisfies(e -> assertThat(
                            ((DataObjectException) e).getStatus())
                            .isEqualTo(400));
            assertThat(entity.getDataJson())
                    .contains("\"salary\":7001")
                    .contains("\"amount\":100");
        }
        // Steward ghi binh thuong; duong noi bo (process) khong doi.
        as("t1", "access-design", "data-steward");
        InstanceEgressScope.masked(() -> service.update("order", 1L,
                jsonUnchecked("{\"code\":\"V-1\",\"amount\":101,"
                        + "\"salary\":8000}")));
        assertThat(entity.getDataJson()).contains("\"salary\":8000");
        as("t1", "access-design");
        service.update("order", 1L, jsonUnchecked(
                "{\"code\":\"V-1\",\"amount\":102,\"salary\":7002}"));
        assertThat(entity.getDataJson()).contains("\"salary\":7002");
    }

    /** Root 3 batch/master-detail: chi changedFields la cham. */
    @Test
    void guardedWriteBatchSemantics() {
        as("t1", "access-design");
        String merged = "{\"code\":\"V-1\",\"amount\":103,"
                + "\"salary\":7001,\"pay2\":14002,\"pay8\":56008,"
                + "\"bonus\":21003,\"total\":206}";
        // Merge nguyen trang truong taint, chi sua amount: qua.
        InstanceEgressScope.guardedWrite(Set.of("amount"),
                () -> service.updateExpected("order", 1L,
                        jsonUnchecked(merged), 1));
        assertThat(entity.getDataJson()).contains("\"salary\":7001")
                .contains("\"amount\":103");
        // Sua tuong minh salary (0 / bang gia tri luu): 400.
        for (String payload : List.of(
                merged.replace("\"salary\":7001", "\"salary\":0"),
                merged)) {
            assertThatThrownBy(() -> InstanceEgressScope.guardedWrite(
                    Set.of("amount", "salary"),
                    () -> service.updateExpected("order", 1L,
                            jsonUnchecked(payload), 1)))
                    .isInstanceOf(DataObjectException.class)
                    .satisfies(e -> assertThat(
                            ((DataObjectException) e).getStatus())
                            .isEqualTo(400));
        }
        // Echo "***" tuong minh: preserve gia tri dang luu.
        InstanceEgressScope.guardedWrite(Set.of("amount", "salary"),
                () -> service.updateExpected("order", 1L,
                        jsonUnchecked(merged
                                .replace("\"amount\":103",
                                        "\"amount\":104")
                                .replace("\"salary\":7001",
                                        "\"salary\":\"***\"")), 1));
        assertThat(entity.getDataJson()).contains("\"salary\":7001")
                .contains("\"amount\":104");
    }

    /** Root 3 service-backed: cham tuong minh taint ke ca echo. */
    @Test
    void serviceBackedBlindWriteRejectedOmitAllowed() {
        as("t1", "access-design");
        for (String payload : List.of(
                "{\"code\":\"V-1\",\"salary\":0}",
                "{\"code\":\"V-1\",\"salary\":\"***\"}")) {
            assertThatThrownBy(() -> InstanceEgressScope.masked(
                    () -> service.update("svcorder", 1L,
                            jsonUnchecked(payload))))
                    .isInstanceOf(DataObjectException.class)
                    .satisfies(e -> assertThat(
                            ((DataObjectException) e).getStatus())
                            .isEqualTo(400));
        }
        // Omit truong taint: di tiep duong service nhu cu.
        InstanceEgressScope.masked(() -> service.update("svcorder", 1L,
                jsonUnchecked("{\"code\":\"V-1\",\"amount\":5}")));
        as("t1", "access-design", "data-steward");
        InstanceEgressScope.masked(() -> service.update("svcorder", 1L,
                jsonUnchecked("{\"code\":\"V-1\",\"salary\":1}")));
    }

    /** QA Q2 vong 5: policy resolve/previous cho batch/md. */
    @Test
    void batchResolvePolicyTaintNonStewardStewardUnchanged() {
        as("t1", "access-design");
        var policy = service.batchResolvePolicy("extorder");
        assertThat(policy.steward()).isFalse();
        assertThat(policy.maskAll()).isFalse();
        assertThat(policy.taintedFields()).contains("salary", "pay2");
        assertThat(policy.externalIdField()).isEqualTo("pay2");
        assertThat(policy.lookupKeyField()).isEqualTo("code");
        as("t1", "access-design", "data-steward");
        assertThat(service.batchResolvePolicy("extorder").steward())
                .isTrue();
    }

    private JsonNode jsonUnchecked(String text) {
        try {
            return json(text);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
