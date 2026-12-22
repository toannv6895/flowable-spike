package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.spike.form.application.AttachmentSubmissionValidator;
import com.example.spike.form.application.ConditionEvaluator;
import com.example.spike.form.application.FlwExpressionEvaluator;
import com.example.spike.form.application.FormSubmissionValidator;
import com.example.spike.form.application.PickerExistenceLookup;
import com.example.spike.form.application.RichTextSanitizer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

/**
 * W2-FORMPAGE-RUNTIME1-EXIST (major, assurance lane): the server must check
 * that picker/record values submitted to a form/page actually exist in the
 * caller's tenant (identity/org for user/group pickers, datasource items
 * for record selects), fail-closed per §7. A value from another tenant is
 * indistinguishable from a missing one; an unverifiable external
 * datasource rejects instead of accepting on trust.
 */
class FormPickerExistenceTest {

    private final ObjectMapper mapper = new ObjectMapper();

    /** Tenant-scoped fake directory/datasource. */
    private static final class FakeLookup implements PickerExistenceLookup {
        private final Map<String, Set<String>> users = Map.of(
                "default", Set.of("olivia", "bob"),
                "other", Set.of("other-tenant-user"));
        private final Map<String, Set<String>> groups = Map.of(
                "default", Set.of("approvers", "managers"),
                "other", Set.of("other-tenant-group"));
        private final Map<String, Set<String>> assignmentKeys = Map.of(
                "orgUnit", Set.of("HN", "SG"),
                "position", Set.of("lead"),
                "role", Set.of("credit"));

        private Verdict in(Map<String, Set<String>> source, Caller caller,
                           String id) {
            return source.getOrDefault(caller.tenantId(), Set.of()).contains(id)
                    ? Verdict.EXISTS : Verdict.NOT_FOUND;
        }

        @Override
        public Verdict userExists(Caller caller, String userId) {
            return in(users, caller, userId);
        }

        @Override
        public Verdict groupExists(Caller caller, String groupId) {
            return in(groups, caller, groupId);
        }

        @Override
        public Verdict assignmentKeyExists(Caller caller, String type, String key) {
            return assignmentKeys.getOrDefault(type, Set.of()).contains(key)
                    ? Verdict.EXISTS : Verdict.NOT_FOUND;
        }

        @Override
        public Verdict recordValuesExist(Caller caller, JsonNode component,
                                         List<JsonNode> values,
                                         Map<String, Object> variables) {
            JsonNode datasource = component.get("datasource");
            String type = datasource != null && datasource.hasNonNull("type")
                    ? datasource.get("type").asString() : null;
            Set<String> offered;
            if ("masterData".equals(type)) {
                offered = Set.of("HN", "SG");
            } else if ("serviceRegistry".equals(type)
                    || component.hasNonNull("serviceKey")) {
                String serviceKey = component.hasNonNull("serviceKey")
                        ? component.get("serviceKey").asString()
                        : datasource.get("serviceKey").asString();
                if ("svc-down".equals(serviceKey)) {
                    return Verdict.UNVERIFIABLE;
                }
                offered = Set.of("r1");
            } else if ("dataObject".equals(type)
                    || component.hasNonNull("definitionKey")) {
                offered = Set.of("c1");
            } else {
                return Verdict.UNVERIFIABLE;
            }
            for (JsonNode value : values) {
                if (!offered.contains(value.asString())) {
                    return Verdict.NOT_FOUND;
                }
            }
            return Verdict.EXISTS;
        }
    }

    private final FormSubmissionValidator validator = new FormSubmissionValidator(
            new ConditionEvaluator(new FlwExpressionEvaluator()),
            new RichTextSanitizer(), new FakeLookup());
    private final FormSubmissionValidator noLookupValidator =
            new FormSubmissionValidator(
                    new ConditionEvaluator(new FlwExpressionEvaluator()),
                    new RichTextSanitizer());

    private JsonNode json(String text) throws Exception {
        return mapper.readTree(text);
    }

    private FormSubmissionValidator.Result submit(String components, String variables)
            throws Exception {
        return submit(validator, "default", components, variables);
    }

    private FormSubmissionValidator.Result submit(FormSubmissionValidator v,
                                                  String tenant, String components,
                                                  String variables) throws Exception {
        JsonNode form = json("{\"key\":\"pickerForm\",\"name\":\"Picker\",\"components\":["
                + components + "],\"outcomes\":[{\"value\":\"save\",\"primary\":true},"
                + "{\"value\":\"draft\",\"ignoreValidation\":true}]}");
        return v.validate(form, "save", json(variables),
                new AttachmentSubmissionValidator.Context(tenant, "olivia",
                        false, null, null));
    }

    private List<String> problemIds(FormSubmissionValidator.Result result) {
        return result.problems().stream().map(p -> p.problemId()).toList();
    }

    private static final String PICKERS = """
            {"id":"p","type":"person","variable":"p","required":true},
            {"id":"u","type":"userPicker","variable":"u"},
            {"id":"g","type":"groupOfPeople","variable":"g"},
            {"id":"d","type":"dataObjectSelect","variable":"d",
             "definitionKey":"customer"},
            {"id":"s","type":"serviceModelSelect","variable":"s",
             "serviceKey":"svc","operationKey":"list"}""";

    @Test
    void ghostPickerValuesAreRejected() throws Exception {
        var ghost = submit(PICKERS,
                "{\"p\":\"no-such-user-xyz\",\"u\":\"no-such-user-xyz\","
                        + "\"g\":[\"no-such-group\"],\"d\":\"no-such-record\","
                        + "\"s\":\"no-such-record\"}");
        assertThat(problemIds(ghost))
                .containsOnly("pickerValueNotFound")
                .hasSize(5);
        // Problems name the field, never echo the submitted value.
        assertThat(ghost.problems().toString())
                .doesNotContain("no-such-user-xyz", "no-such-group",
                        "no-such-record");
    }

    @Test
    void existingPickerValuesPass() throws Exception {
        var ok = submit(PICKERS,
                "{\"p\":\"olivia\",\"u\":\"group:approvers\","
                        + "\"g\":[\"approvers\",\"managers\"],\"d\":\"c1\","
                        + "\"s\":\"r1\"}");
        assertThat(ok.problems()).isEmpty();
        assertThat(ok.variables().get("p").asString()).isEqualTo("olivia");
    }

    @Test
    void crossTenantValuesLookMissing() throws Exception {
        var cross = submit(PICKERS,
                "{\"p\":\"other-tenant-user\",\"g\":[\"other-tenant-group\"]}");
        assertThat(problemIds(cross))
                .containsOnly("pickerValueNotFound").hasSize(2);
        assertThat(cross.problems().toString())
                .doesNotContain("other-tenant-user", "other-tenant-group",
                        "other");
        // The same values are fine in their own tenant.
        var own = submit(validator, "other", PICKERS,
                "{\"p\":\"other-tenant-user\",\"g\":[\"other-tenant-group\"]}");
        assertThat(own.problems()).isEmpty();
    }

    @Test
    void pickerKindShapesAreEnforced() throws Exception {
        String userKind = """
                {"id":"u","type":"userPicker","variable":"u","pickerKind":"user"}""";
        assertThat(submit(userKind, "{\"u\":\"bob\"}").problems()).isEmpty();
        assertThat(problemIds(submit(userKind, "{\"u\":\"group:approvers\"}")))
                .containsExactly("pickerValueNotFound");

        String groupKind = """
                {"id":"u","type":"userPicker","variable":"u","pickerKind":"group"}""";
        assertThat(submit(groupKind, "{\"u\":\"group:approvers\"}").problems())
                .isEmpty();
        assertThat(problemIds(submit(groupKind, "{\"u\":\"approvers\"}")))
                .containsExactly("pickerValueNotFound");
        assertThat(problemIds(submit(groupKind, "{\"u\":\"group:ghost\"}")))
                .containsExactly("pickerValueNotFound");

        // person never takes a group; groupOfPeople binds bare group ids.
        String person = "{\"id\":\"p\",\"type\":\"person\",\"variable\":\"p\"}";
        assertThat(problemIds(submit(person, "{\"p\":\"group:approvers\"}")))
                .containsExactly("pickerValueNotFound");
        String groups = "{\"id\":\"g\",\"type\":\"groupOfPeople\",\"variable\":\"g\"}";
        assertThat(problemIds(submit(groups, "{\"g\":[\"group:approvers\"]}")))
                .containsExactly("pickerValueNotFound");
    }

    @Test
    void assignmentTargetKeysAreCheckedAndScoped() throws Exception {
        String scoped = """
                {"id":"p","type":"person","variable":"p",
                 "assignmentTarget":"{\\"type\\":\\"orgUnit\\",\\"key\\":\\"HN\\"}"}""";
        assertThat(submit(scoped, "{\"p\":\"group:HN\"}").problems()).isEmpty();
        // Real unit, but not the one this picker offers.
        assertThat(problemIds(submit(scoped, "{\"p\":\"group:SG\"}")))
                .containsExactly("pickerValueNotFound");
        assertThat(problemIds(submit(scoped, "{\"p\":\"group:XX\"}")))
                .containsExactly("pickerValueNotFound");
        assertThat(problemIds(submit(scoped, "{\"p\":\"HN\"}")))
                .containsExactly("pickerValueNotFound");

        String position = """
                {"id":"g","type":"groupOfPeople","variable":"g",
                 "assignmentTarget":"{\\"type\\":\\"position\\"}"}""";
        assertThat(submit(position, "{\"g\":[\"lead\"]}").problems()).isEmpty();
        assertThat(problemIds(submit(position, "{\"g\":[\"ghost\"]}")))
                .containsExactly("pickerValueNotFound");

        String caseRole = """
                {"id":"p","type":"person","variable":"p",
                 "assignmentTarget":"{\\"type\\":\\"caseRole\\",\\"key\\":\\"approver\\"}"}""";
        assertThat(submit(caseRole, "{\"p\":\"group:approver\"}").problems())
                .isEmpty();
        assertThat(problemIds(submit(caseRole, "{\"p\":\"group:other\"}")))
                .containsExactly("pickerValueNotFound");
    }

    @Test
    void dynamicDatasourceChoiceValuesAreChecked() throws Exception {
        String master = """
                {"id":"province","type":"select","variable":"province",
                 "datasource":{"type":"masterData","collectionKey":"provinces"}}""";
        assertThat(submit(master, "{\"province\":\"HN\"}").problems()).isEmpty();
        assertThat(problemIds(submit(master, "{\"province\":\"XX\"}")))
                .containsExactly("pickerValueNotFound");

        String multi = """
                {"id":"province","type":"multiSelect","variable":"province",
                 "datasource":{"type":"masterData","collectionKey":"provinces"}}""";
        assertThat(submit(multi, "{\"province\":[\"HN\",\"SG\"]}").problems())
                .isEmpty();
        assertThat(problemIds(submit(multi, "{\"province\":[\"HN\",\"XX\"]}")))
                .containsExactly("pickerValueNotFound");

        // No value source at all: unverifiable, not accepted on trust.
        String sourceless = "{\"id\":\"x\",\"type\":\"select\",\"variable\":\"x\"}";
        assertThat(problemIds(submit(sourceless, "{\"x\":\"anything\"}")))
                .containsExactly("pickerValueUnverifiable");
    }

    @Test
    void unverifiableExternalDatasourceFailsClosed() throws Exception {
        String down = """
                {"id":"s","type":"serviceModelSelect","variable":"s",
                 "serviceKey":"svc-down","operationKey":"list"}""";
        var result = submit(down, "{\"s\":\"r1\"}");
        assertThat(problemIds(result))
                .containsExactly("pickerValueUnverifiable");
        assertThat(result.problems().toString()).doesNotContain("svc-down");
    }

    @Test
    void disabledAndIgnoreValidationSkipExistence() throws Exception {
        String disabled = """
                {"id":"p","type":"person","variable":"p","disabled":true}""";
        assertThat(submit(disabled, "{\"p\":\"ghost\"}").problems()).isEmpty();

        JsonNode form = json("{\"key\":\"f\",\"name\":\"F\",\"components\":["
                + "{\"id\":\"p\",\"type\":\"person\",\"variable\":\"p\"}],"
                + "\"outcomes\":[{\"value\":\"draft\",\"ignoreValidation\":true}]}");
        var draft = validator.validate(form, "draft",
                json("{\"p\":\"ghost\"}"),
                new AttachmentSubmissionValidator.Context("default", "olivia",
                        false, null, null));
        assertThat(draft.problems()).isEmpty();
    }

    @Test
    void subformRowPickerGhostIsRejectedWithPath() throws Exception {
        String subform = """
                {"id":"rows","type":"subform","variable":"rows","repeat":true,
                 "components":[{"id":"a","type":"person","variable":"assignee"}]}""";
        var result = submit(subform,
                "{\"rows\":[{\"assignee\":\"olivia\"},{\"assignee\":\"ghost\"}]}");
        assertThat(problemIds(result))
                .containsExactly("pickerValueNotFound");
        assertThat(result.problems().get(0).variable())
                .isEqualTo("rows[1].assignee");
    }

    @Test
    void defaultValuePickerGhostIsRejected() throws Exception {
        String component = """
                {"id":"p","type":"person","variable":"p",
                 "defaultValue":"ghost"}""";
        assertThat(problemIds(submit(component, "{}")))
                .containsExactly("pickerValueNotFound");
    }

    @Test
    void noLookupWiredFailsClosed() throws Exception {
        var result = submit(noLookupValidator, "default", PICKERS,
                "{\"p\":\"olivia\",\"g\":[\"approvers\"],\"d\":\"c1\"}");
        assertThat(problemIds(result))
                .containsOnly("pickerValueUnverifiable").hasSize(3);
        // Non-picker forms are unaffected.
        String text = "{\"id\":\"t\",\"type\":\"text\",\"variable\":\"t\"}";
        assertThat(submit(noLookupValidator, "default", text, "{\"t\":\"x\"}")
                .problems()).isEmpty();
    }
}
