package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;

import com.example.spike.form.application.AttachmentSubmissionValidator;
import com.example.spike.form.application.ConditionEvaluator;
import com.example.spike.form.application.FlwExpressionEvaluator;
import com.example.spike.form.application.FormDefinitionValidator;
import com.example.spike.form.application.FormSubmissionValidator;
import com.example.spike.form.application.RichTextSanitizer;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Element P1 cụm A: savedView/activityTimeline/approvalChecklist/
 *  importWizard/auditDiff/notificationCenter. */
class FormP1WorkflowElementsTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final FormDefinitionValidator definitions =
            new FormDefinitionValidator();
    private final FormSubmissionValidator submissions =
            new FormSubmissionValidator(
                    new ConditionEvaluator(new FlwExpressionEvaluator()),
                    new RichTextSanitizer());

    private static final String FORM = """
            {"key":"p1a","name":"P1 A","components":[
              {"id":"c1","type":"savedView","label":"Góc nhìn","variable":"filter",
               "savedView":{"allowSave":true,
                 "fields":[{"name":"status","label":"Trạng thái"}],
                 "views":[{"id":"open","label":"Đang mở","filters":[
                   {"field":"status","operator":"eq","value":"open"}]}]}},
              {"id":"c2","type":"activityTimeline","label":"Hoạt động",
               "activityTimeline":{"events":[
                 {"id":"e1","title":"Tạo hồ sơ","kind":"info"}]}},
              {"id":"c3","type":"approvalChecklist","label":"Phê duyệt",
               "variable":"approval","permissionGroups":["approver"],
               "approvalChecklist":{"steps":[
                 {"id":"docs","label":"Chứng từ","required":true},
                 {"id":"notify","label":"Thông báo"}]}},
              {"id":"c4","type":"importWizard","label":"Nhập",
               "variable":"importResult",
               "importWizard":{"maxRows":100,"fields":[
                 {"name":"code","label":"Mã","required":true},
                 {"name":"name","label":"Tên","required":true}]}},
              {"id":"c5","type":"auditDiff","label":"Đối chiếu",
               "auditDiff":{"mode":"audit-diff","entries":[
                 {"id":"status","label":"Trạng thái",
                  "before":"Mới","after":"Đang xử lý"}]}},
              {"id":"c6","type":"notificationCenter","label":"Thông báo",
               "notificationCenter":{"allowMarkAll":true,"items":[
                 {"id":"n1","title":"Việc mới","level":"info"}]}}
            ],"outcomes":[{"value":"submit","label":"Gửi","primary":true}]}
            """;

    private JsonNode form() throws Exception {
        return mapper.readTree(FORM);
    }

    private AttachmentSubmissionValidator.Context context(Set<String> groups) {
        return new AttachmentSubmissionValidator.Context(
                "default", "u1", false, null, null, groups);
    }

    @Test
    void definitionWithAllSixElementsIsValid() throws Exception {
        assertThat(definitions.validate(form())).isEmpty();
    }

    @Test
    void definitionRejectsUnknownKeysBadModeAndMisplacedConfig()
            throws Exception {
        JsonNode bad = mapper.readTree("""
                {"key":"bad","name":"Bad","components":[
                  {"id":"a","type":"auditDiff","label":"A",
                   "auditDiff":{"mode":"hack","entries":[],"extra":1}},
                  {"id":"b","type":"text","label":"B","variable":"b",
                   "savedView":{"fields":[]}},
                  {"id":"c","type":"approvalChecklist","label":"C",
                   "variable":"c","approvalChecklist":{"steps":[]}}
                ],"outcomes":[{"value":"submit","label":"Gửi"}]}
                """);
        assertThat(definitions.validate(bad).size())
                .isGreaterThanOrEqualTo(3);
    }

    @Test
    void submissionNormalizesTypedValuesAndDropsDisplay()
            throws Exception {
        var result = submissions.validate(form(), "submit", mapper.readTree("""
                {"filter":{"viewId":"open","filters":[
                   {"field":"status","operator":"eq","value":" open "}]},
                 "approval":[{"stepId":"docs","checked":true,"note":" đủ "}],
                 "importResult":{"fileName":"data.csv","totalRows":2,
                   "validRows":2,"errorRows":0,"status":"ready",
                   "mapping":{"code":"code","name":"name"}},
                 "activityTimeline":"hack","notificationCenter":"hack"}
                """), context(Set.of("approver")));
        assertThat(result.problems()).isEmpty();
        assertThat(result.variables().get("filter").get("filters")
                .get(0).get("value").asString()).isEqualTo("open");
        assertThat(result.variables().has("activityTimeline")).isFalse();
        assertThat(result.variables().has("notificationCenter")).isFalse();
    }

    @Test
    void submissionRejectsUnknownFieldStepAndBadImportCounts()
            throws Exception {
        var result = submissions.validate(form(), "submit", mapper.readTree("""
                {"filter":{"filters":[
                   {"field":"secret","operator":"eq","value":"x"}]},
                 "approval":[{"stepId":"ghost","checked":true}],
                 "importResult":{"totalRows":2,"validRows":2,"errorRows":1,
                   "status":"ready","mapping":{"code":"code","name":"name"}}}
                """), context(Set.of("approver")));
        assertThat(result.problems().size()).isGreaterThanOrEqualTo(3);
    }

    @Test
    void submissionRejectsUncheckedRequiredStepAndPartialImport()
            throws Exception {
        var result = submissions.validate(form(), "submit", mapper.readTree("""
                {"approval":[{"stepId":"docs","checked":false}],
                 "importResult":{"totalRows":2,"validRows":1,"errorRows":1,
                   "status":"partial",
                   "mapping":{"code":"code","name":"name"}}}
                """), context(Set.of("approver")));
        assertThat(result.problems().size()).isGreaterThanOrEqualTo(2);
    }

    @Test
    void permissionGroupsFailClosedForApproval() throws Exception {
        var denied = submissions.validate(form(), "submit", mapper.readTree(
                "{\"approval\":[{\"stepId\":\"docs\",\"checked\":true}]}"),
                context(Set.of("sales")));
        assertThat(denied.problems())
                .anyMatch(p -> "componentPermissionDenied"
                        .equals(p.problemId()));
        var allowed = submissions.validate(form(), "submit", mapper.readTree(
                "{\"approval\":[{\"stepId\":\"docs\",\"checked\":true}]}"),
                context(Set.of("approver")));
        assertThat(allowed.problems()).isEmpty();
    }
}
