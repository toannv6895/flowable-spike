package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.datadictionary.api.DataDictionaryService;
import com.example.spike.datadictionary.api.DataDictionaryException;
import com.example.spike.dataobject.api.DataObjectDefinitionService;
import com.example.spike.dataobject.api.DataObjectInstanceService;
import com.example.spike.dataobject.api.DataObjectAuditTrail;
import com.example.spike.dataobject.api.DataObjectDefinition;
import com.example.spike.dataobject.api.DataObjectException;
import com.example.spike.dataobject.api.DataObjectInstance;
import com.example.spike.masterdata.api.MasterDataService;
import com.example.spike.masterdata.api.MasterDataCollection;
import com.example.spike.kernel.context.CurrentUserContext;
import com.example.spike.web.api.HttpTransport;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.flowable.engine.runtime.ProcessInstance;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

// P0 egress: stub transport only, no real socket. Loopback stub hosts are
// exact-allowlisted in this test context; an unresolvable stub host would
// be blocked even when allowlisted, so stubs use 127.0.0.1/localhost.
@SpringBootTest(properties = {
        "spike.customer-service.base-url=http://127.0.0.1",
        "spike.egress.user-defined.allowed-hosts=127.0.0.1,localhost"})
class DataObjectEpicTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Autowired
    private DataDictionaryService dictionaryService;
    @Autowired
    private DataObjectDefinitionService definitionService;
    @Autowired
    private DataObjectInstanceService instanceService;
    @Autowired
    private DataObjectAuditTrail auditTrail;
    @Autowired
    private MasterDataService masterDataService;
    @Autowired
    private CurrentUserContext userContext;
    @Autowired
    private RuntimeService runtimeService;
    @Autowired
    private TaskService taskService;
    @Autowired
    private RepositoryService repositoryService;

    @TestConfiguration
    static class StubTransportConfig {
        @Bean
        @Primary
        HttpTransport stubTransport() {
            return (method, url, headers, body) -> {
                if (url.endsWith("/customers/C-100")) {
                    return new HttpTransport.Response(200,
                            "{\"name\":\"Acme Ltd\",\"risk\":{\"tier\":\"HIGH\",\"score\":87}}");
                }
                return new HttpTransport.Response(404, "{\"error\":\"not found\"}");
            };
        }
    }

    @AfterEach
    void clearContext() {
        userContext.clear();
    }

    private JsonNode json(String text) throws Exception {
        return objectMapper.readTree(text);
    }

    private DataObjectDefinition internalDefinition(String key, List<String> allowedGroups) {
        return new DataObjectDefinition(key, key, "default", 0, "customerDictionary", "Customer",
                "INTERNAL", null, Map.of(), "id", "id", allowedGroups, List.of());
    }

    @Test
    void dictionaryValidationCoversRequiredPatternNestedArrayAndEnum() throws Exception {
        assertThat(dictionaryService.validateValue("default", "customerDictionary", "Customer",
                json("{\"id\":\"C-100\",\"name\":\"Acme\",\"email\":\"a@acme.example\","
                        + "\"risk\":{\"tier\":\"HIGH\",\"score\":87},\"tags\":[\"vip\"],"
                        + "\"documents\":[{\"id\":\"doc-1\",\"name\":\"contract.pdf\"}]}"))).isEmpty();

        assertThat(dictionaryService.validateValue("default", "customerDictionary", "Customer",
                json("{\"id\":\"X-1\"}")))
                .anyMatch(e -> e.contains("pattern"))
                .anyMatch(e -> e.contains("name") && e.contains("required"));

        assertThat(dictionaryService.validateValue("default", "customerDictionary", "Customer",
                json("{\"id\":\"C-101\",\"name\":\"Beta\",\"risk\":{\"tier\":\"EXTREME\"},\"tags\":[1]}")))
                .anyMatch(e -> e.contains("tier"))
                .anyMatch(e -> e.contains("tags[0]"));
    }

    @Test
    void internalCrudSearchPaginationLookupLinksAndAudit() throws Exception {
        definitionService.deploy(internalDefinition("customerCrud", List.of()));
        DataObjectInstance created = instanceService.create("customerCrud",
                json("{\"id\":\"C-301\",\"name\":\"Gamma BV\",\"risk\":{\"tier\":\"LOW\",\"score\":10}}"));
        assertThat(created.id()).isNotNull();
        assertThat(created.externalId()).isEqualTo("C-301");

        for (int i = 302; i <= 305; i++) {
            instanceService.create("customerCrud",
                    json("{\"id\":\"C-" + i + "\",\"name\":\"Customer " + i + "\"}"));
        }
        DataObjectInstance.Page page = instanceService.search("customerCrud", "Customer", Map.of(), 1, 2);
        assertThat(page.total()).isEqualTo(4);
        assertThat(page.items()).hasSize(2);

        assertThat(instanceService.lookup("customerCrud", "C-301").data().path("name").asText())
                .isEqualTo("Gamma BV");

        DataObjectInstance updated = instanceService.update("customerCrud", created.id(),
                json("{\"id\":\"C-301\",\"name\":\"Gamma Group BV\"}"));
        assertThat(updated.version()).isEqualTo(created.version() + 1);
        assertThat(updated.data().path("name").asText()).isEqualTo("Gamma Group BV");

        instanceService.addLink(created.id(), "reference", "processInstance", "proc-123");
        assertThat(instanceService.links(created.id()))
                .anyMatch(l -> l.targetId().equals("proc-123") && l.targetType().equals("processInstance"));
        assertThat(instanceService.get("customerCrud", created.id()).identityLinks()).hasSize(1);
        assertThat(auditTrail.recentAudit()).anyMatch(a -> a.definitionKey().equals("customerCrud"));

        instanceService.delete("customerCrud", created.id());
        assertThatThrownBy(() -> instanceService.lookup("customerCrud", "C-301"))
                .isInstanceOf(DataObjectException.class);
    }

    @Test
    void dictionaryValidationRejectsInvalidInstance() throws Exception {
        definitionService.deploy(internalDefinition("customerStrict", List.of()));
        assertThatThrownBy(() -> instanceService.create("customerStrict", json("{\"id\":\"bad\"}")))
                .isInstanceOf(DataDictionaryException.class);
    }

    @Test
    void serviceBackedLookupDelegatesToServiceRegistry() {
        definitionService.deploy(new DataObjectDefinition("externalCustomer", "External Customer", "default", 0,
                null, null, "SERVICE", "customerService", Map.of("lookup", "lookupCustomer"),
                "customerId", "customerId", List.of(), List.of()));
        DataObjectInstance found = instanceService.lookup("externalCustomer", "C-100");
        assertThat(found.data().path("name").asText()).isEqualTo("Acme Ltd");
        assertThat(found.data().path("risk").path("tier").asText()).isEqualTo("HIGH");
    }

    @Test
    void masterDataImportAutocompleteFavoriteSortAndMerge() {
        masterDataService.importCollection(new MasterDataCollection("loanTerms", "Loan Terms", "default", 0, List.of(
                new MasterDataCollection.Item("T36", "36 tháng", "36", 3, false, Map.of()),
                new MasterDataCollection.Item("T12", "12 tháng", "12", 1, false, Map.of()),
                new MasterDataCollection.Item("T24", "24 tháng", "24", 2, false, Map.of()))), "replace");
        assertThat(masterDataService.items("default", "loanTerms"))
                .extracting(MasterDataCollection.Item::id).containsExactly("T12", "T24", "T36");
        assertThat(masterDataService.autocomplete("default", "loanTerms", "24", 10))
                .extracting(MasterDataCollection.Item::id).containsExactly("T24");

        masterDataService.toggleFavorite("default", "loanTerms", "T36");
        assertThat(masterDataService.autocomplete("default", "loanTerms", "tháng", 10).get(0).id())
                .isEqualTo("T36");

        masterDataService.importCollection(new MasterDataCollection("loanTerms", "Loan Terms", "default", 0, List.of(
                new MasterDataCollection.Item("T48", "48 tháng", "48", 4, false, Map.of()))), "merge");
        assertThat(masterDataService.items("default", "loanTerms")).hasSize(4);
    }

    @Test
    void tenantIsolationAndGroupAuthorization() throws Exception {
        definitionService.deploy(internalDefinition("customerRestricted", List.of("finance")));
        userContext.set(new CurrentUserContext.Principal("olivia", "default", Set.of("sales")));
        assertThatThrownBy(() -> instanceService.create("customerRestricted",
                json("{\"id\":\"C-401\",\"name\":\"Delta\"}")))
                .isInstanceOf(DataObjectException.class)
                .hasMessageContaining("not in an allowed group");

        userContext.set(new CurrentUserContext.Principal("olivia", "other-tenant", Set.of("finance")));
        assertThat(definitionService.list("other-tenant"))
                .noneMatch(d -> d.key().equals("customerRestricted"));
        assertThat(masterDataService.list("other-tenant"))
                .noneMatch(c -> c.key().equals("businessTypes"));
        assertThatThrownBy(() -> dictionaryService.getRequired("other-tenant", "customerDictionary"))
                .isInstanceOf(DataDictionaryException.class);
    }

    @Test
    void bpmnDataObjectTaskCreatesAndLooksUp() {
        definitionService.deploy(internalDefinition("customerTask", List.of()));
        String bpmn = """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             xmlns:flowable="http://flowable.org/bpmn"
                             xmlns:do="http://example.com/data-object"
                             targetNamespace="http://example.com/spike">
                  <process id="dataObjectProcess" isExecutable="true">
                    <startEvent id="start"/>
                    <sequenceFlow id="f1" sourceRef="start" targetRef="createCustomer"/>
                    <serviceTask id="createCustomer" flowable:delegateExpression="${dataObjectTask}">
                      <extensionElements>
                        <do:dataObject key="customerTask" action="create"/>
                        <do:inputMapping>[{"name":"id","variable":"customerId"},{"name":"name","variable":"customerName"}]</do:inputMapping>
                        <do:outputMapping>[{"path":"id","variable":"createdId","missing":"ignore","nullValue":"setToNull"}]</do:outputMapping>
                      </extensionElements>
                    </serviceTask>
                    <sequenceFlow id="f2" sourceRef="createCustomer" targetRef="lookupCustomer"/>
                    <serviceTask id="lookupCustomer" flowable:delegateExpression="${dataObjectTask}">
                      <extensionElements>
                        <do:dataObject key="customerTask" action="lookup"/>
                        <do:inputMapping>[{"name":"externalId","variable":"customerId"}]</do:inputMapping>
                        <do:outputMapping>[{"path":"name","variable":"foundName","missing":"ignore","nullValue":"setToNull"}]</do:outputMapping>
                      </extensionElements>
                    </serviceTask>
                    <sequenceFlow id="f3" sourceRef="lookupCustomer" targetRef="review"/>
                    <userTask id="review" name="Review"/>
                    <sequenceFlow id="f4" sourceRef="review" targetRef="end"/>
                    <endEvent id="end"/>
                  </process>
                </definitions>
                """;
        repositoryService.createDeployment().addString("data-object-process.bpmn20.xml", bpmn).deploy();
        ProcessInstance instance = runtimeService.startProcessInstanceByKey("dataObjectProcess",
                Map.of("customerId", "C-777", "customerName", "Epsilon BV"));
        assertThat(runtimeService.getVariable(instance.getId(), "createdId")).isEqualTo("C-777");
        assertThat(runtimeService.getVariable(instance.getId(), "foundName")).isEqualTo("Epsilon BV");
        assertThat(taskService.createTaskQuery().processInstanceId(instance.getId()).singleResult()
                .getTaskDefinitionKey()).isEqualTo("review");
    }
}
