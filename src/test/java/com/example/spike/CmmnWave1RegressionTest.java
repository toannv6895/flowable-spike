package com.example.spike;

import com.example.spike.engineshared.application.ModelTypeTaskCompiler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import java.util.Set;

import com.example.spike.cmmn.application.CaseDataContractEnforcer;
import com.example.spike.cmmn.application.CaseRoleEnforcer;
import com.example.spike.engineshared.application.ModelingAccessControl;
import com.example.spike.cmmn.application.CmmnReferenceChecker;
import com.example.spike.cmmn.application.CmmnValidator;
import com.example.spike.engineshared.application.ModelingDefinitionService;
import com.example.spike.engineshared.api.EngineErrorMessages;
import com.example.spike.engineshared.application.ModelingJsonCodec;
import com.example.spike.cmmn.application.SentryVariableSeeder;
import com.example.spike.engineshared.api.XmlInspector;
import com.example.spike.engineshared.api.EngineDefinition;
import com.example.spike.engineshared.api.EngineException;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/**
 * Wave-1 CMMN regression tests (unit level): data contract enforcement,
 * no-group access denial, case-role denial, clean error messages.
 */
class CmmnWave1RegressionTest {

    private final ObjectMapper mapper = new ObjectMapper();

    private EngineDefinition definition(String contentJson, String xml)
            throws Exception {
        return new EngineDefinition("cmmn", "armyCase", "Army Case", 1,
                "default",
                contentJson == null ? null : mapper.readTree(contentJson),
                xml, null);
    }

    @Test
    void dataContractBlocksMissingNullAndWrongType() throws Exception {
        var enforcer = new CaseDataContractEnforcer();
        var definition = definition("""
                {"nodes":[],"edges":[],
                 "variables":[{"name":"amount","type":"number","required":true},
                              {"name":"approved","type":"boolean"}]}
                """, null);
        assertThatThrownBy(() -> enforcer.enforce(definition,
                Map.of("approved", true)))
                .isInstanceOf(EngineException.class)
                .hasMessageContaining("amount");
        Map<String, Object> nullAmount = new java.util.HashMap<>();
        nullAmount.put("amount", null);
        assertThatThrownBy(() -> enforcer.enforce(definition, nullAmount))
                .hasMessageContaining("amount");
        assertThatThrownBy(() -> enforcer.enforce(definition,
                Map.of("amount", "not-a-number", "approved", "yes")))
                .hasMessageContaining("amount")
                .hasMessageContaining("approved");
        enforcer.enforce(definition, Map.of("amount", 500, "approved", true));
    }

    @Test
    void dataContractReadsXmlAttribute() throws Exception {
        var enforcer = new CaseDataContractEnforcer();
        var definition = definition("{\"nodes\":[],\"edges\":[]}",
                "<case dataContract=\"amount:number*; approved:boolean\"/>");
        assertThatThrownBy(() -> enforcer.enforce(definition, Map.of()))
                .hasMessageContaining("amount");
        enforcer.enforce(definition, Map.of("amount", 1));
    }

    @Test
    void noGroupsGrantsNothing() {
        var access = new ModelingAccessControl();
        var anonymous = access.identity(null, "some-tenant", null);
        assertThatThrownBy(() -> access.requireRead(anonymous))
                .isInstanceOf(EngineException.class)
                .hasMessageContaining("do not have permission");
        assertThatThrownBy(() -> access.requireWrite(anonymous))
                .isInstanceOf(EngineException.class);
        var legacy = access.identity("olivia", "default",
                "access-forms,access-slas,access-events,access-channels");
        assertThatThrownBy(() -> access.requireWrite(legacy))
                .isInstanceOf(EngineException.class);
        access.requireWrite(access.identity("olivia", "default",
                "access-modeling-write"));
        access.requireRead(access.identity("olivia", "default",
                "access-design"));
    }

    @Test
    void caseRoleDeniesCallerWithoutGroups() throws Exception {
        var enforcer = new CaseRoleEnforcer();
        var definition = definition("""
                {"caseProps":{"caseRoles":"reviewer:loan-reviewers"},
                 "nodes":[{"id":"evtApprove","type":"userEventListener",
                           "props":{"authorizedRoleRefs":"reviewer"}}],
                 "edges":[]}
                """, null);
        assertThatThrownBy(() -> enforcer.enforce(definition, "evtApprove",
                Set.of(), "trigger"))
                .isInstanceOf(EngineException.class);
        assertThat(enforcer.canAct(definition, "evtApprove", Set.of()))
                .isFalse();
        assertThat(enforcer.canAct(definition, "evtApprove",
                Set.of("loan-reviewers"))).isTrue();
        enforcer.enforce(definition, "evtApprove",
                Set.of("loan-reviewers"), "trigger");
    }

    @Test
    void contentXmlMismatchBlocksGhostAndRenamedStep() throws Exception {
        var checker = new CmmnReferenceChecker(null, null, null, null) {
            @Override public boolean processExists(String t, String k) {
                return true;
            }
            @Override public boolean caseExists(String t, String k) {
                return true;
            }
            @Override public boolean decisionExists(String t, String k) {
                return true;
            }
            @Override public boolean formExists(String t, String k) {
                return true;
            }
            @Override public boolean slaExists(String t, String k) {
                return true;
            }
            @Override public boolean pageExists(String t, String k) {
                return true;
            }
        };
        var validator = new CmmnValidator(new XmlInspector(), checker, new ModelTypeTaskCompiler());
        String xml = """
                <definitions xmlns="http://www.omg.org/spec/CMMN/20151109/MODEL">
                  <case id="armyCase"><casePlanModel id="plan">
                    <planItem id="pi_review" definitionRef="reviewLoan"/>
                    <humanTask id="reviewLoan" name="Review loan"/>
                  </casePlanModel></case>
                </definitions>
                """;
        var ghost = mapper.readTree("""
                {"nodes":[
                  {"id":"reviewLoan","type":"humanTask","label":"Review loan",
                   "props":{"assignee":"olivia"}},
                  {"id":"ghostStep","type":"humanTask","label":"Ghost",
                   "props":{"assignee":"olivia"}}],
                 "edges":[]}
                """);
        assertThat(validator.validateProblems("default", "armyCase", ghost, xml))
                .anyMatch(problem -> problem.id()
                        .equals("CMMN_CONTENT_XML_MISMATCH")
                        && problem.severity().equals("error")
                        && problem.message().contains("ghostStep"));
        var renamed = mapper.readTree("""
                {"nodes":[
                  {"id":"reviewLoan","type":"humanTask",
                   "label":"Army review loan XYZ",
                   "props":{"assignee":"olivia"}}],
                 "edges":[]}
                """);
        assertThat(validator.validateProblems("default", "armyCase", renamed, xml))
                .anyMatch(problem -> problem.id()
                        .equals("CMMN_CONTENT_XML_MISMATCH")
                        && problem.message().contains("Review loan"));
        var matching = mapper.readTree("""
                {"nodes":[
                  {"id":"reviewLoan","type":"humanTask","label":"Review loan",
                   "props":{"assignee":"olivia"}}],
                 "edges":[]}
                """);
        assertThat(validator.validateProblems("default", "armyCase", matching, xml))
                .noneMatch(problem -> problem.id()
                        .equals("CMMN_CONTENT_XML_MISMATCH"));
    }

    @Test
    void contentXmlTypeMismatchBlocksHumanVsService() throws Exception {
        var checker = new CmmnReferenceChecker(null, null, null, null) {
            @Override public boolean processExists(String t, String k) {
                return true;
            }
            @Override public boolean caseExists(String t, String k) {
                return true;
            }
            @Override public boolean decisionExists(String t, String k) {
                return true;
            }
            @Override public boolean formExists(String t, String k) {
                return true;
            }
            @Override public boolean slaExists(String t, String k) {
                return true;
            }
            @Override public boolean pageExists(String t, String k) {
                return true;
            }
        };
        var validator = new CmmnValidator(new XmlInspector(), checker, new ModelTypeTaskCompiler());
        var human = mapper.readTree("""
                {"nodes":[{"id":"reviewLoan","type":"humanTask",
                   "label":"Review loan","props":{"assignee":"olivia"}}],
                 "edges":[]}
                """);
        // cmmn:task + flowable:type="java" is a service task at runtime.
        String serviceXml = """
                <definitions xmlns="http://www.omg.org/spec/CMMN/20151109/MODEL"
                    xmlns:flowable="http://flowable.org/cmmn">
                  <case id="armyCase"><casePlanModel id="plan">
                    <task id="reviewLoan" name="Review loan"
                        flowable:type="java"
                        flowable:delegateExpression="${x}"/>
                  </casePlanModel></case>
                </definitions>
                """;
        assertThat(validator.validateProblems("default", "armyCase", human, serviceXml))
                .anyMatch(problem -> problem.id()
                        .equals("CMMN_CONTENT_XML_MISMATCH")
                        && problem.severity().equals("error")
                        && problem.message().contains("servicetask"));
        // Literal <serviceTask> element name is the same mismatch.
        String literalXml = serviceXml.replace("<task ", "<serviceTask ");
        assertThat(validator.validateProblems("default", "armyCase", human, literalXml))
                .anyMatch(problem -> problem.id()
                        .equals("CMMN_CONTENT_XML_MISMATCH")
                        && problem.message().contains("servicetask"));
        // Matching service task in both places: no mismatch.
        var service = mapper.readTree("""
                {"nodes":[{"id":"reviewLoan","type":"serviceTask",
                   "label":"Review loan",
                   "props":{"delegateExpression":"${x}"}}],
                 "edges":[]}
                """);
        assertThat(validator.validateProblems("default", "armyCase", service, serviceXml))
                .noneMatch(problem -> problem.id()
                        .equals("CMMN_CONTENT_XML_MISMATCH"));
    }

    @Test
    void errorMessagesArePlainLanguage() {
        String cleaned = EngineErrorMessages.clean(
                "javax.xml.transform.TransformerException: "
                        + "org.xml.sax.SAXParseException; lineNumber: 0; "
                        + "columnNumber: 18; nested error: unclosed tag",
                "the model XML could not be deployed");
        assertThat(cleaned).doesNotContain("Exception")
                .doesNotContain("nested error");
        String uuid = EngineErrorMessages.clean(
                "Unknown property used in expression: ${approved == true} "
                        + "with PlanItemInstance with id: "
                        + "d1ccdae4-fbb2-11f1-b96a-72dc7c342ffd, name: Task B",
                "the case could not be started");
        assertThat(uuid).doesNotContain("d1ccdae4")
                .doesNotContain("PlanItemInstance");
    }

    @Test
    void duplicateGroupsHeaderIsDedupedNot500() {
        var access = new ModelingAccessControl();
        var identity = access.identity("olivia", "default",
                "admin,admin, access-design,,admin");
        assertThat(identity.groups())
                .containsExactlyInAnyOrder("admin", "access-design");
        access.requireWrite(identity);
    }

    @Test
    void caseLevelRoleGatesReadAndTerminate() throws Exception {
        var enforcer = new CaseRoleEnforcer();
        var definition = definition("""
                {"caseProps":{"caseRoles":"reviewer:loan-reviewers"},
                 "nodes":[],"edges":[]}
                """, null);
        assertThat(enforcer.canAccessCase(definition,
                Set.of("access-design"))).isFalse();
        assertThat(enforcer.canAccessCase(definition,
                Set.of("loan-reviewers"))).isTrue();
        assertThat(enforcer.canAccessCase(definition,
                Set.of("admin"))).isTrue();
        assertThatThrownBy(() -> enforcer.enforceCaseAccess(definition,
                Set.of("access-modeling-write"), "case terminate"))
                .isInstanceOf(EngineException.class)
                .hasMessageContaining("case terminate");
    }

    @Test
    void caseLevelRoleGatesPlanItemStartForOutsider() throws Exception {
        // Manual task with no per-node role refs: case-level roles are
        // the only gate, and design/modeling groups do not pass it.
        var enforcer = new CaseRoleEnforcer();
        var definition = definition("""
                {"caseProps":{"caseRoles":"reviewer:loan-reviewers"},
                 "nodes":[{"id":"tManual","type":"humanTask",
                           "props":{"manualActivation":true}}],
                 "edges":[]}
                """, null);
        assertThatThrownBy(() -> enforcer.enforceCaseAccess(definition,
                Set.of("access-design", "access-modeling-write",
                        "access-forms"), "plan item start"))
                .isInstanceOf(EngineException.class)
                .hasMessageContaining("plan item start");
        enforcer.enforceCaseAccess(definition,
                Set.of("loan-reviewers"), "plan item start");
    }

    @Test
    void validateEdgeMissingSourceNamesFieldNotNull() throws Exception {
        var checker = new CmmnReferenceChecker(null, null, null, null) {
            @Override public boolean processExists(String t, String k) {
                return true;
            }
            @Override public boolean caseExists(String t, String k) {
                return true;
            }
            @Override public boolean decisionExists(String t, String k) {
                return true;
            }
            @Override public boolean formExists(String t, String k) {
                return true;
            }
            @Override public boolean slaExists(String t, String k) {
                return true;
            }
            @Override public boolean pageExists(String t, String k) {
                return true;
            }
        };
        var validator = new CmmnValidator(new XmlInspector(), checker, new ModelTypeTaskCompiler());
        var content = mapper.readTree("""
                {"nodes":[{"id":"t1","type":"humanTask","label":"T1",
                           "props":{"assignee":"olivia"}}],
                 "edges":[{"id":"e1","kind":"entry","target":"t1"}]}
                """);
        assertThat(validator.validateProblems("default", "armyCase", content, null))
                .anyMatch(problem -> problem.message()
                        .contains("missing its source")
                        && !problem.message().contains("'null'"));
    }

    @Test
    void sentryVariablesSeededWithInferredEmptyValues() throws Exception {
        var content = mapper.readTree("""
                {"nodes":[{"id":"a","type":"humanTask","label":"A","props":{}},
                          {"id":"b","type":"humanTask","label":"B","props":{}}],
                 "edges":[{"id":"e1","kind":"entry","source":"a","target":"b",
                           "condition":"${approved == true}"}],
                 "variables":[]}
                """);
        var seeds = SentryVariableSeeder.seeds(content,
                "<sentry><ifPart><condition><![CDATA[${amount > 100}]]>"
                        + "</condition></ifPart></sentry>"
                        + "<sentry><ifPart><condition>${status == 'open'}"
                        + "</condition></ifPart></sentry>");
        assertThat(seeds).containsEntry("approved", false)
                .containsEntry("amount", 0)
                .containsEntry("status", "");
        // Explicit start variables win over seeds.
        Map<String, Object> variables = new java.util.HashMap<>(
                Map.of("approved", true));
        SentryVariableSeeder.seedMissing(variables, content, null);
        assertThat(variables).containsEntry("approved", true);
        // Bean method calls are not shadowed by a seed.
        assertThat(SentryVariableSeeder.seeds(null,
                "<ifPart><condition>${bean.check()}</condition></ifPart>"))
                .doesNotContainKey("bean");
    }

    @Test
    void undeclaredSentryVariableWarnsAtValidate() throws Exception {
        var checker = new CmmnReferenceChecker(null, null, null, null) {
            @Override public boolean formExists(String t, String k) {
                return true;
            }
            @Override public boolean slaExists(String t, String k) {
                return true;
            }
        };
        var validator = new CmmnValidator(new XmlInspector(), checker, new ModelTypeTaskCompiler());
        var content = mapper.readTree("""
                {"nodes":[{"id":"a","type":"humanTask","label":"A",
                           "props":{"assignee":"olivia"}},
                          {"id":"b","type":"humanTask","label":"B",
                           "props":{"assignee":"olivia"}}],
                 "edges":[{"id":"e1","kind":"entry","source":"a","target":"b",
                           "condition":"${approved == true}"}],
                 "variables":[]}
                """);
        assertThat(validator.validateProblems("default", "armyCase", content, null))
                .anyMatch(problem -> problem.id()
                        .equals("CMMN_SENTRY_VARIABLE_UNDECLARED")
                        && problem.message().contains("approved")
                        && !problem.isError());
    }

    @Test
    void unknownSentryBeanMethodWarnsAtValidate() throws Exception {
        var checker = new CmmnReferenceChecker(null, null, null, null) {
            @Override public boolean formExists(String t, String k) {
                return true;
            }
            @Override public boolean slaExists(String t, String k) {
                return true;
            }
        };
        var validator = new CmmnValidator(new XmlInspector(), checker, new ModelTypeTaskCompiler());
        var content = mapper.readTree("""
                {"nodes":[{"id":"a","type":"humanTask","label":"A",
                           "props":{"assignee":"olivia"}},
                          {"id":"b","type":"humanTask","label":"B",
                           "props":{"assignee":"olivia"}}],
                 "edges":[{"id":"e1","kind":"entry","source":"a","target":"b",
                           "condition":"${noSuchBeanXyz.check()}"}],
                 "variables":[]}
                """);
        assertThat(validator.validateProblems("default", "armyCase", content, null))
                .anyMatch(problem -> problem.id()
                        .equals("CMMN_SENTRY_BEAN_UNKNOWN")
                        && problem.message().contains("noSuchBeanXyz")
                        && !problem.isError());
        // A declared variable object and engine roots are not beans.
        var declared = mapper.readTree("""
                {"nodes":[{"id":"a","type":"humanTask","label":"A",
                           "props":{"assignee":"olivia"}},
                          {"id":"b","type":"humanTask","label":"B",
                           "props":{"assignee":"olivia"}}],
                 "edges":[{"id":"e1","kind":"entry","source":"a","target":"b",
                           "condition":"${order.isReady() && caseInstance.getVariable('x') != null}"}],
                 "variables":[{"name":"order","type":"object"}]}
                """);
        assertThat(validator.validateProblems("default", "armyCase", declared, null))
                .noneMatch(problem -> problem.id()
                        .equals("CMMN_SENTRY_BEAN_UNKNOWN"));
    }

    @Test
    void unknownPropertyExpressionNeverReachesUser() {
        String cleaned = EngineErrorMessages.clean(
                "Unknown property used in expression: "
                        + "${noSuchBeanXyz.check()}",
                "the case could not be started");
        assertThat(cleaned).isEqualTo("the case could not be started");
    }

    @Test
    void internalTransactionMessageNeverReachesUser() {
        String cleaned = EngineErrorMessages.clean(
                "Transaction silently rolled back because it has been "
                        + "marked as rollback-only",
                "the case could not continue");
        assertThat(cleaned).isEqualTo("the case could not continue");
    }

    @Test
    void emptyXmlShellIsStillAnEmptyModel() throws Exception {
        var checker = new CmmnReferenceChecker(null, null, null, null);
        var validator = new CmmnValidator(new XmlInspector(), checker, new ModelTypeTaskCompiler());
        var content = mapper.readTree("{\"nodes\":[],\"edges\":[]}");
        String shell = "<definitions xmlns=\"http://www.omg.org/spec/CMMN/20151109/MODEL\">"
                + "<case id=\"armyCase\"><casePlanModel id=\"planModel\" "
                + "autoComplete=\"true\"/></case></definitions>";
        assertThat(validator.validateProblems("default", "armyCase", content, shell))
                .anyMatch(problem -> problem.id().equals("CMMN_NODES_EMPTY")
                        && problem.isError());
    }

    @Test
    void contentOnlyCmmnSaveIsRejectedAtSaveTime() throws Exception {
        var service = new ModelingDefinitionService(null, null,
                new ModelingJsonCodec());
        var content = mapper.readTree(
                "{\"nodes\":[{\"id\":\"a\",\"type\":\"humanTask\"}],\"edges\":[]}");
        assertThatThrownBy(() -> service.save("default", "olivia", "cmmn",
                "armyCase", "Army", content, null, null))
                .isInstanceOf(EngineException.class)
                .hasMessageContaining("must be saved together");
    }

    @Test
    void malformedSentryConditionIsValidateError() throws Exception {
        // cmmn-qa-ui-1 / adversarial-rerun-1: ${approved &&} and
        // ${amount >>> } passed validate+deploy and only failed at
        // case start. Both content and XML if-part forms must error.
        var content = mapper.readTree(sentryContent(
                "[{\"id\":\"edge1\",\"kind\":\"entry\",\"source\":\"event1\","
                        + "\"target\":\"mile1\",\"standardEvent\":\"occur\","
                        + "\"condition\":\"${approved &&}\"}]"));
        assertThat(validator().validateProblems("default", "armyCase", content, null))
                .anyMatch(problem -> problem.id()
                        .equals("CMMN_SENTRY_CONDITION_INVALID")
                        && problem.isError());
        String xml = SENTRY_XML.replace("</sentry>",
                "<ifPart><condition>${amount &gt;&gt;&gt; }</condition>"
                        + "</ifPart></sentry>");
        var clean = mapper.readTree(sentryContent(
                "[{\"id\":\"edge1\",\"kind\":\"entry\",\"source\":\"event1\","
                        + "\"target\":\"mile1\",\"standardEvent\":\"occur\"}]"));
        assertThat(validator().validateProblems("default", "armyCase", clean, xml))
                .anyMatch(problem -> problem.id()
                        .equals("CMMN_SENTRY_CONDITION_INVALID")
                        && problem.isError());
        // Valid expressions stay valid.
        var ok = mapper.readTree(sentryContent(
                "[{\"id\":\"edge1\",\"kind\":\"entry\",\"source\":\"event1\","
                        + "\"target\":\"mile1\",\"standardEvent\":\"occur\","
                        + "\"condition\":\"${approved && amount > 1000}\"}]"));
        assertThat(validator().validateProblems("default", "armyCase", ok, null))
                .noneMatch(problem -> problem.id()
                        .equals("CMMN_SENTRY_CONDITION_INVALID"));
    }

    @Test
    void ternaryAndBraceInStringConditionsAreValid() throws Exception {
        // cmmn-regression-adversarial-1: the namespace ':' reading ate
        // the ternary separator (a ? b : c), and a regex cut
        // ${status == '}'} at the brace inside the string.
        for (String valid : java.util.List.of(
                "${approved ? true : false}", "${a ? b : c}",
                "${a ? b:c}", "${status == '}'}",
                "${cmmn:isStageCompletable()}", "approved")) {
            assertThat(com.example.spike.engineshared.api.ExpressionSyntaxChecker.conditionProblem(valid))
                    .as(valid).isEmpty();
        }
        var content = mapper.readTree(sentryContent(
                "[{\"id\":\"edge1\",\"kind\":\"entry\",\"source\":\"event1\","
                        + "\"target\":\"mile1\",\"standardEvent\":\"occur\","
                        + "\"condition\":\"${approved ? true : false}\"}]"));
        assertThat(validator().validateProblems("default", "armyCase", content, null))
                .noneMatch(problem -> problem.id()
                        .equals("CMMN_SENTRY_CONDITION_INVALID"));
    }

    @Test
    void conditionTextOutsideWrapperIsValidateError() throws Exception {
        // cmmn-regression-adversarial-2: ${approved} xyz slipped past
        // because only the ${...} fragment was checked.
        for (String invalid : java.util.List.of(
                "${approved} xyz", "xyz ${approved}",
                "${approved} ${amount}", "${approved")) {
            assertThat(com.example.spike.engineshared.api.ExpressionSyntaxChecker.conditionProblem(invalid))
                    .as(invalid).isPresent();
        }
        var content = mapper.readTree(sentryContent(
                "[{\"id\":\"edge1\",\"kind\":\"entry\",\"source\":\"event1\","
                        + "\"target\":\"mile1\",\"standardEvent\":\"occur\","
                        + "\"condition\":\"${approved} xyz\"}]"));
        assertThat(validator().validateProblems("default", "armyCase", content, null))
                .anyMatch(problem -> problem.id()
                        .equals("CMMN_SENTRY_CONDITION_INVALID")
                        && problem.isError());
    }

    @Test
    void expressionParserMessageNeverReachesUser() {
        String cleaned = EngineErrorMessages.clean(
                "Error parsing '${approved &&}': syntax error at position 13",
                "the case could not be started; check the sentry conditions");
        assertThat(cleaned)
                .isEqualTo("the case could not be started; check the "
                        + "sentry conditions");
    }

    @Test
    void saveWithoutExpectedVersionCannotOverwrite() throws Exception {
        // cmmn-qa-runtime-1: overwrite protection is not opt-in.
        var repository = org.mockito.Mockito.mock(
                com.example.spike.engineshared.infrastructure.persistence.ModelingDefinitionRepository.class);
        var existing = new com.example.spike.engineshared.infrastructure.persistence.ModelingDefinitionEntity("default", "cmmn",
                        "armyCase", "Army", 2, "{}", "<xml/>",
                        java.time.Instant.now());
        org.mockito.Mockito.when(repository
                .findFirstByTenantIdAndModelTypeAndDefinitionKeyOrderByVersionDesc(
                        "default", "cmmn", "armyCase"))
                .thenReturn(java.util.Optional.of(existing));
        var lock = org.mockito.Mockito.mock(
                com.example.spike.engineshared.application.ModelingLockService.class);
        var service = new ModelingDefinitionService(repository, lock,
                new ModelingJsonCodec());
        var content = mapper.readTree("{\"nodes\":[],\"edges\":[]}");
        assertThatThrownBy(() -> service.save("default", "olivia", "cmmn",
                "armyCase", "Overwritten", content, "<xml/>", null))
                .isInstanceOf(EngineException.class)
                .hasMessageContaining("expectedVersion is required");
    }

    private CmmnValidator validator() {
        return new CmmnValidator(new XmlInspector(),
                new CmmnReferenceChecker(null, null, null, null), new ModelTypeTaskCompiler());
    }

    private static final String SENTRY_XML = """
            <definitions xmlns="http://www.omg.org/spec/CMMN/20151109/MODEL">
              <case id="armyCase"><casePlanModel id="plan">
                <planItem id="pi_stage1" definitionRef="stage1"/>
                <stage id="stage1" name="Stage One">
                  <planItem id="pi_task1" definitionRef="task1"/>
                  <planItem id="pi_event1" definitionRef="event1"/>
                  <planItem id="pi_mile1" definitionRef="mile1">
                    <entryCriterion id="edge1_criterion" sentryRef="edge1"/>
                  </planItem>
                  <sentry id="edge1">
                    <planItemOnPart id="edge1_onPart" sourceRef="pi_event1">
                      <standardEvent>occur</standardEvent>
                    </planItemOnPart>
                  </sentry>
                </stage>
                <humanTask id="task1" name="Review task"/>
                <userEventListener id="event1" name="Approve"/>
                <milestone id="mile1" name="Done"/>
              </casePlanModel></case>
            </definitions>
            """;

    private String sentryContent(String edges) {
        return """
                {"nodes":[
                  {"id":"stage1","type":"stage","label":"Stage One","props":{}},
                  {"id":"task1","type":"humanTask","label":"Review task",
                   "props":{"parentId":"stage1","assignee":"olivia"}},
                  {"id":"event1","type":"userEventListener","label":"Approve",
                   "props":{"parentId":"stage1"}},
                  {"id":"mile1","type":"milestone","label":"Done",
                   "props":{"parentId":"stage1"}}],
                 "edges":%s}
                """.formatted(edges);
    }

    @Test
    void ghostSentrySourceRefFailsValidateNotDeployXsd() throws Exception {
        String xml = SENTRY_XML.replace("sourceRef=\"pi_event1\"",
                "sourceRef=\"ghostPi\"");
        var content = mapper.readTree(sentryContent(
                "[{\"id\":\"edge1\",\"source\":\"event1\",\"target\":\"mile1\",\"kind\":\"entry\"}]"));
        assertThat(validator().validateProblems("default", "armyCase", content, xml))
                .anyMatch(problem -> problem.id()
                        .equals("CMMN_SENTRY_SOURCE_UNKNOWN")
                        && problem.isError()
                        && problem.message().contains("ghostPi"));
        // Deploy-time XSD wording never reaches the user either.
        assertThat(EngineErrorMessages.clean(
                "; lineNumber: 10; columnNumber: 38; cvc-id.1: There is no "
                        + "ID/IDREF binding for IDREF 'ghostPi'",
                "the model XML could not be deployed"))
                .isEqualTo("the model XML could not be deployed");
    }

    @Test
    void edgeSentryMismatchBothDirectionsAndSelfLoop() throws Exception {
        var matching = mapper.readTree(sentryContent(
                "[{\"id\":\"edge1\",\"source\":\"event1\",\"target\":\"mile1\",\"kind\":\"entry\"}]"));
        assertThat(validator().validateProblems("default", "armyCase", matching,
                SENTRY_XML))
                .noneMatch(problem -> problem.id()
                        .equals("CMMN_CONTENT_XML_MISMATCH"));
        // XML sentry the editor does not show.
        var noEdges = mapper.readTree(sentryContent("[]"));
        assertThat(validator().validateProblems("default", "armyCase", noEdges,
                SENTRY_XML))
                .anyMatch(problem -> problem.id()
                        .equals("CMMN_CONTENT_XML_MISMATCH")
                        && problem.message().contains("missing from the editor"));
        // Editor edge the XML does not carry.
        var extraEdge = mapper.readTree(sentryContent(
                "[{\"id\":\"edge1\",\"source\":\"event1\",\"target\":\"mile1\",\"kind\":\"entry\"},"
                        + "{\"id\":\"edge2\",\"source\":\"task1\",\"target\":\"mile1\",\"kind\":\"entry\"}]"));
        assertThat(validator().validateProblems("default", "armyCase", extraEdge,
                SENTRY_XML))
                .anyMatch(problem -> problem.id()
                        .equals("CMMN_CONTENT_XML_MISMATCH")
                        && problem.message().contains("missing from the XML"));
        // Self-loop entry can never fire.
        var selfLoop = mapper.readTree(sentryContent(
                "[{\"id\":\"edge9\",\"source\":\"task1\",\"target\":\"task1\",\"kind\":\"entry\"}]"));
        assertThat(validator().validateProblems("default", "armyCase", selfLoop,
                SENTRY_XML))
                .anyMatch(problem -> problem.id()
                        .equals("CMMN_SENTRY_SOURCE_EQUALS_TARGET")
                        && problem.isError());
    }

    @Test
    void danglingDefinitionAndSentryRefsFailValidateNotDeploy()
            throws Exception {
        var content = mapper.readTree("""
                {"nodes":[{"id":"main","type":"humanTask","label":"Main",
                   "props":{"assignee":"olivia"}}],
                 "edges":[]}
                """);
        String dangling = """
                <definitions xmlns="http://www.omg.org/spec/CMMN/20151109/MODEL">
                  <case id="armyCase"><casePlanModel id="plan">
                    <planItem id="pi_main" definitionRef="main"/>
                    <planItem id="pi2" definitionRef="ghostTask">
                      <entryCriterion id="crit2" sentryRef="ghostSentry"/>
                    </planItem>
                    <humanTask id="main" name="Main"/>
                  </casePlanModel></case>
                </definitions>
                """;
        var problems = validator().validateProblems("default", "armyCase",
                content, dangling);
        assertThat(problems).anyMatch(problem -> problem.id()
                .equals("CMMN_DEFINITION_REF_UNKNOWN")
                && problem.isError()
                && problem.message().contains("ghostTask"));
        assertThat(problems).anyMatch(problem -> problem.id()
                .equals("CMMN_SENTRY_REF_UNKNOWN")
                && problem.isError()
                && problem.message().contains("ghostSentry"));
        // SentryRef-only variant: definitionRef resolves, sentryRef hangs.
        String sentryOnly = dangling.replace(
                "definitionRef=\"ghostTask\"", "definitionRef=\"main\"");
        assertThat(validator().validateProblems("default", "armyCase", content,
                sentryOnly))
                .anyMatch(problem -> problem.id()
                        .equals("CMMN_SENTRY_REF_UNKNOWN")
                        && problem.isError())
                .noneMatch(problem -> problem.id()
                        .equals("CMMN_DEFINITION_REF_UNKNOWN"));
    }

    @Test
    void wrongTypeDefinitionAndSentryRefsFailValidateNotDeploy()
            throws Exception {
        // References that resolve to an element of the wrong type used
        // to validate clean and then fail deploy (422, or 500 for the
        // casePlanModel): definitionRef must name a plan item
        // definition, sentryRef must name a sentry.
        var content = mapper.readTree("""
                {"nodes":[{"id":"main","type":"humanTask","label":"Main",
                   "props":{"assignee":"olivia"}}],
                 "edges":[]}
                """);
        String template = """
                <definitions xmlns="http://www.omg.org/spec/CMMN/20151109/MODEL">
                  <case id="armyCase"><casePlanModel id="plan">
                    <planItem id="pi_main" definitionRef="main"/>
                    <planItem id="pi2" definitionRef="DEFREF">
                      <entryCriterion id="crit2" sentryRef="SENTRYREF"/>
                    </planItem>
                    <sentry id="sentry1">
                      <planItemOnPart id="on1" sourceRef="pi_main"/>
                    </sentry>
                    <humanTask id="main" name="Main"/>
                  </casePlanModel></case>
                </definitions>
                """;
        // Clean: definition + sentry of the right type, no ref errors.
        assertThat(validator().validateProblems("default", "armyCase", content,
                template.replace("DEFREF", "main")
                        .replace("SENTRYREF", "sentry1")))
                .noneMatch(problem -> problem.id()
                        .equals("CMMN_DEFINITION_REF_UNKNOWN")
                        || problem.id().equals("CMMN_SENTRY_REF_UNKNOWN")
                        || problem.id()
                                .equals("CMMN_SENTRY_SOURCE_UNKNOWN"));
        // definitionRef at a planItem, then at the casePlanModel.
        for (String wrong : new String[] {"pi_main", "plan", "sentry1"}) {
            assertThat(validator().validateProblems("default", "armyCase", content,
                    template.replace("DEFREF", wrong)
                            .replace("SENTRYREF", "sentry1")))
                    .as("definitionRef=%s", wrong)
                    .anyMatch(problem -> problem.id()
                            .equals("CMMN_DEFINITION_REF_UNKNOWN")
                            && problem.isError()
                            && problem.message().contains(wrong));
        }
        // sentryRef at a humanTask definition.
        assertThat(validator().validateProblems("default", "armyCase", content,
                template.replace("DEFREF", "main")
                        .replace("SENTRYREF", "main")))
                .anyMatch(problem -> problem.id()
                        .equals("CMMN_SENTRY_REF_UNKNOWN")
                        && problem.isError()
                        && problem.message().contains("main"));
        // Sentry sourceRef at a definition instead of a plan item.
        assertThat(validator().validateProblems("default", "armyCase", content,
                template.replace("DEFREF", "main")
                        .replace("SENTRYREF", "sentry1")
                        .replace("sourceRef=\"pi_main\"",
                                "sourceRef=\"main\"")))
                .anyMatch(problem -> problem.id()
                        .equals("CMMN_SENTRY_SOURCE_UNKNOWN")
                        && problem.isError());
    }

    @Test
    void duplicatePlanItemIdInXmlFailsValidateNotDeploy()
            throws Exception {
        var content = mapper.readTree("""
                {"nodes":[{"id":"main","type":"humanTask","label":"Main",
                   "props":{"assignee":"olivia"}}],
                 "edges":[]}
                """);
        String duplicate = """
                <definitions xmlns="http://www.omg.org/spec/CMMN/20151109/MODEL">
                  <case id="armyCase"><casePlanModel id="plan">
                    <planItem id="pi_main" definitionRef="main"/>
                    <planItem id="pi_main" definitionRef="main"/>
                    <humanTask id="main" name="Main"/>
                  </casePlanModel></case>
                </definitions>
                """;
        assertThat(validator().validateProblems("default", "armyCase", content,
                duplicate))
                .anyMatch(problem -> problem.id()
                        .equals("CMMN_XML_ID_DUPLICATE")
                        && problem.isError()
                        && problem.message().contains("pi_main"));
        // Clean XML: none of the reference-integrity errors.
        String clean = """
                <definitions xmlns="http://www.omg.org/spec/CMMN/20151109/MODEL">
                  <case id="armyCase"><casePlanModel id="plan">
                    <planItem id="pi_main" definitionRef="main"/>
                    <humanTask id="main" name="Main"/>
                  </casePlanModel></case>
                </definitions>
                """;
        assertThat(validator().validateProblems("default", "armyCase", content,
                clean))
                .noneMatch(problem -> problem.id()
                        .equals("CMMN_XML_ID_DUPLICATE")
                        || problem.id().equals("CMMN_DEFINITION_REF_UNKNOWN")
                        || problem.id().equals("CMMN_SENTRY_REF_UNKNOWN"));
    }


    @Test
    void validateRejectsContentWithoutXmlAndEmptyContentWithFullXml()
            throws Exception {
        // runtime-1: content with plan items + xml='' must not be
        // valid=true when save/deploy reject it (§7.1).
        var content = mapper.readTree("""
                {"nodes":[{"id":"main","type":"humanTask","label":"Main",
                   "props":{"assignee":"olivia"}}],
                 "edges":[]}
                """);
        assertThat(validator().validateProblems("default", "armyCase", content, ""))
                .anyMatch(problem -> problem.id()
                        .equals("MODELING_XML_MISSING") && problem.isError());
        // adversarial-2: explicit empty content + full XML is a
        // mismatch, not a deployable XML-only definition.
        var empty = mapper.readTree("{\"nodes\":[],\"sentries\":[]}");
        String xml = """
                <definitions xmlns="http://www.omg.org/spec/CMMN/20151109/MODEL">
                  <case id="armyCase"><casePlanModel id="plan">
                    <planItem id="pi_main" definitionRef="main"/>
                    <humanTask id="main" name="Main"/>
                  </casePlanModel></case>
                </definitions>
                """;
        assertThat(validator().validateProblems("default", "armyCase", empty, xml))
                .anyMatch(problem -> problem.id()
                        .equals("CMMN_CONTENT_XML_MISMATCH")
                        && problem.isError());
    }

    @Test
    void missingFormOrSlaReferenceIsValidateErrorNotDeployOnly()
            throws Exception {
        // adversarial-1: deploy blocked on these references, so
        // validate must already be valid=false.
        var checker = new CmmnReferenceChecker(null, null, null, null) {
            @Override public boolean formExists(String t, String k) {
                return false;
            }
            @Override public boolean slaExists(String t, String k) {
                return false;
            }
        };
        var validator = new CmmnValidator(new XmlInspector(), checker, new ModelTypeTaskCompiler());
        var content = mapper.readTree("""
                {"nodes":[{"id":"main","type":"humanTask","label":"Main",
                   "props":{"assignee":"olivia","formKey":"missingForm",
                            "slaKey":"missingSla"}}],
                 "edges":[]}
                """);
        String xml = """
                <definitions xmlns="http://www.omg.org/spec/CMMN/20151109/MODEL">
                  <case id="armyCase"><casePlanModel id="plan">
                    <planItem id="pi_main" definitionRef="main"/>
                    <humanTask id="main" name="Main"/>
                  </casePlanModel></case>
                </definitions>
                """;
        var problems = validator.validateProblems("default", "armyCase", content, xml);
        assertThat(problems)
                .filteredOn(problem -> problem.id().endsWith("_NOT_FOUND"))
                .hasSize(2)
                .allMatch(problem -> problem.isError());
    }

    @Test
    void malformedFormOrSlaKeyIsValidateErrorNotWarning() throws Exception {
        // regression-adversarial-1 (r21): formKey='my form!' /
        // slaKey='sla key!' validated valid=true, deployed and started
        // with the form/SLA silently dropped. A key that cannot exist
        // must error like a missing reference (§7.1).
        var checker = new CmmnReferenceChecker(null, null, null, null) {
            @Override public boolean formExists(String t, String k) {
                return true;
            }
            @Override public boolean slaExists(String t, String k) {
                return true;
            }
        };
        var validator = new CmmnValidator(new XmlInspector(), checker, new ModelTypeTaskCompiler());
        var content = mapper.readTree("""
                {"nodes":[{"id":"main","type":"humanTask","label":"Main",
                   "props":{"assignee":"olivia","formKey":"my form!",
                            "slaKey":"sla key!"}}],
                 "edges":[]}
                """);
        String xml = """
                <definitions xmlns="http://www.omg.org/spec/CMMN/20151109/MODEL">
                  <case id="armyCase"><casePlanModel id="plan">
                    <planItem id="pi_main" definitionRef="main"/>
                    <humanTask id="main" name="Main"/>
                  </casePlanModel></case>
                </definitions>
                """;
        var problems = validator.validateProblems("default", "armyCase", content, xml);
        assertThat(problems)
                .filteredOn(problem -> problem.id()
                        .equals("CMMN_REFERENCE_KEY_INVALID"))
                .hasSize(2)
                .allMatch(problem -> problem.isError());
    }

    @Test
    void parentCycleIsOneProblemNotOnePerNode() throws Exception {
        var content = mapper.readTree("""
                {"nodes":[
                  {"id":"s1","type":"stage","label":"S1",
                   "props":{"parentId":"s2"}},
                  {"id":"s2","type":"stage","label":"S2",
                   "props":{"parentId":"s1"}}],
                 "edges":[]}
                """);
        var problems = validator().validateProblems("default", "armyCase", content,
                null);
        assertThat(problems.stream()
                .filter(problem -> problem.id().equals("CMMN_PARENT_CYCLE"))
                .count()).isEqualTo(1);
        // No duplicate id+message rows at all.
        assertThat(problems.stream()
                .map(problem -> problem.id() + problem.message())
                .distinct().count()).isEqualTo(problems.size());
    }
}
