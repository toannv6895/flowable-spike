package com.example.spike.cmmn.application;

import com.example.spike.engineshared.application.ModelTypeTaskCompiler;

import com.example.spike.engineshared.api.XmlInspector;

import com.example.spike.engineshared.api.ExpressionSyntaxChecker;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.spike.engineshared.api.ProblemIds;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/**
 * Wave-1 CMMN dev regression tests for the r21 voted findings:
 * runtime-1 (repeated-negation sentry condition), runtime-2
 * (standardEvent=complete on a user event listener), adversarial-1
 * (applicability rule outside the runtime grammar) and
 * adversarial-2 (undefined securityPolicyKey).
 */
class CmmnDevR21VoteTest {

    private final ObjectMapper mapper = new ObjectMapper();

    private CmmnValidator validator() {
        var checker = new CmmnReferenceChecker(null, null, null, null) {
            @Override
            public boolean securityPolicyExists(String tenantId, String key) {
                return "knownPolicy".equals(key);
            }
        };
        return new CmmnValidator(new XmlInspector(), checker, new ModelTypeTaskCompiler());
    }

    private String content(String extraNodes, String edges,
            String caseProps) {
        return """
                {"nodes":[
                  {"id":"stage1","type":"stage","label":"Stage","props":{}},
                  {"id":"evt1","type":"userEventListener","label":"Event",
                   "props":{"parentId":"stage1"}},
                  {"id":"taskB","type":"humanTask","label":"Task B",
                   "props":{"parentId":"stage1","assignee":"olivia"}}
                  %s],
                 "edges":[%s]%s}
                """.formatted(extraNodes, edges, caseProps);
    }

    @Test
    void repeatedNegationConditionIsValidationError() throws Exception {
        var problems = validator().validateProblems("default", "armyCmmnBadIf",
                mapper.readTree(content("",
                        "{\"id\":\"e1\",\"kind\":\"entry\",\"source\":\"evt1\","
                                + "\"target\":\"taskB\","
                                + "\"standardEvent\":\"occur\","
                                + "\"condition\":\"${!!!invalid}\"}",
                        "")), null);
        assertThat(problems).anyMatch(problem -> ProblemIds
                .CMMN_SENTRY_CONDITION_INVALID.equals(problem.id())
                && problem.isError());
        assertThat(ExpressionSyntaxChecker.conditionProblem("${!approved}"))
                .isEmpty();
        assertThat(ExpressionSyntaxChecker.conditionProblem("${not approved}"))
                .isEmpty();
    }

    @Test
    void completeOnUserEventListenerIsValidationError() throws Exception {
        var bad = validator().validateProblems("default", "armyCmmnQaRuntime",
                mapper.readTree(content("",
                        "{\"id\":\"e1\",\"kind\":\"entry\",\"source\":\"evt1\","
                                + "\"target\":\"taskB\","
                                + "\"standardEvent\":\"complete\"}", "")),
                null);
        assertThat(bad).anyMatch(problem -> ProblemIds
                .CMMN_SENTRY_EVENT_INVALID.equals(problem.id())
                && problem.isError());

        var ok = validator().validateProblems("default", "armyCmmnQaRuntime",
                mapper.readTree(content("",
                        "{\"id\":\"e1\",\"kind\":\"entry\",\"source\":\"evt1\","
                                + "\"target\":\"taskB\","
                                + "\"standardEvent\":\"occur\"}", "")),
                null);
        assertThat(ok).noneMatch(problem -> ProblemIds
                .CMMN_SENTRY_EVENT_INVALID.equals(problem.id()));
    }

    @Test
    void unsupportedApplicabilityRuleIsValidationError() throws Exception {
        String extra = """
                ,{"id":"extraTask","type":"humanTask","label":"Extra",
                  "props":{"parentId":"stage1","discretionary":true,
                           "assignee":"olivia",
                           "applicabilityRule":"${checkAmount(amount)}"}}
                """;
        var problems = validator().validateProblems("default", "armyAdvApplic",
                mapper.readTree(content(extra, "", "")), null);
        assertThat(problems).anyMatch(problem -> ProblemIds
                .CMMN_APPLICABILITY_RULE_UNSUPPORTED.equals(problem.id())
                && problem.isError());

        var evaluator = new CmmnConditionEvaluator();
        assertThat(evaluator.isSupported("${amount > 1000}")).isTrue();
        assertThat(evaluator.isSupported("${vip && amount >= 10}")).isTrue();
        assertThat(evaluator.isSupported("${checkAmount(amount)}")).isFalse();
        assertThat(evaluator.isSupported("${amount + 1 > 10}")).isFalse();
    }

    @Test
    void undefinedSecurityPolicyWarnsAtValidate() throws Exception {
        var problems = validator().validateProblems("default", "armyAdvSecPol",
                mapper.readTree(content("", "",
                        ",\"caseProps\":{\"securityPolicyKey\":"
                                + "\"army-no-such-policy\"}")), null);
        assertThat(problems).anyMatch(problem -> ProblemIds
                .CMMN_SECURITY_POLICY_NOT_FOUND.equals(problem.id())
                && !problem.isError());

        var known = validator().validateProblems("default", "armyAdvSecPol",
                mapper.readTree(content("", "",
                        ",\"caseProps\":{\"securityPolicyKey\":"
                                + "\"knownPolicy\"}")), null);
        assertThat(known).noneMatch(problem -> ProblemIds
                .CMMN_SECURITY_POLICY_NOT_FOUND.equals(problem.id()));
    }
}
