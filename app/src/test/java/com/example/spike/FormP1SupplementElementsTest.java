package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.example.spike.form.api.ValidationProblem;
import com.example.spike.form.application.AttachmentSubmissionValidator;
import com.example.spike.form.application.ConditionEvaluator;
import com.example.spike.form.application.FlwExpressionEvaluator;
import com.example.spike.form.application.FormDefinitionValidator;
import com.example.spike.form.application.FormSubmissionValidator;
import com.example.spike.form.application.RichTextSanitizer;
import tools.jackson.databind.ObjectMapper;

/** P1 bổ sung hợp nhất: navigationBar/recordSummary/mediaViewer/
 *  operationsPanel — definition + submission fail-closed. */
class FormP1SupplementElementsTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final FormDefinitionValidator validator =
            new FormDefinitionValidator();
    private final FormSubmissionValidator submissions =
            new FormSubmissionValidator(
                    new ConditionEvaluator(new FlwExpressionEvaluator()),
                    new RichTextSanitizer());

    private List<ValidationProblem> problems(String components)
            throws Exception {
        return validator.validate(mapper.readTree("""
                {"key":"p1s","name":"P1S","components":[%s],
                 "outcomes":[{"value":"submit","label":"Gửi"}]}
                """.formatted(components)));
    }

    @Test
    void validSupplementDefinitionPasses() throws Exception {
        assertThat(problems("""
                {"id":"n","type":"navigationBar","label":"Nav",
                 "variable":"filters",
                 "navigationBar":{"mode":"filters","multiSelect":true,
                   "items":[{"id":"open","label":"Open","badge":"12","badgeTone":"neutral"}]}},
                {"id":"s","type":"recordSummary","label":"Summary",
                 "recordSummary":{"rating":4.5,
                   "people":[{"id":"o","name":"Owner",
                     "presence":"online"}]}},
                {"id":"m","type":"mediaViewer","label":"Media",
                 "variable":"notes",
                 "mediaViewer":{"layout":"gallery","allowAnnotate":true,
                   "items":[{"id":"sheet","kind":"spreadsheet",
                     "title":"Sheet","rows":[["A"],["1"]]}]}},
                {"id":"o","type":"operationsPanel","label":"Ops",
                 "variable":"selected",
                 "operationsPanel":{"mode":"jobs","selectable":true,
                   "items":[{"id":"j1","label":"Import",
                     "status":"running","progress":65}]}},
                {"id":"c","type":"commandBar","label":"Commands",
                 "commandBar":{"variant":"menu","position":"sticky-top",
                   "searchVariable":"keyword","items":[
                     {"id":"create","label":"Create","icon":"plus",
                      "primary":true,"permissionGroups":["sales"],
                      "action":{"kind":"customEvent","eventName":"create"}},
                     {"id":"search","label":"Search","kind":"search"}]}},
                {"id":"side","type":"sidePanel","label":"Panel",
                 "sidePanel":{"side":"left","width":280,"collapsible":true},
                 "components":[{"id":"nav2","type":"navigationBar",
                   "label":"Nav","variable":"nav",
                   "navigationBar":{"mode":"rail","orientation":"vertical",
                     "items":[{"id":"home","label":"Home","icon":"home",
                       "href":"#/work"}]}}]}
                """)).isEmpty();
    }

    @Test
    void unsafeHrefSrcAndMisplacedConfigRejected() throws Exception {
        assertThat(problems("""
                {"id":"n","type":"navigationBar","label":"Nav",
                 "variable":"filters",
                 "navigationBar":{"items":[{"id":"x","label":"X",
                   "href":"https://evil.example"}]}}
                """)).isNotEmpty();
        assertThat(problems("""
                {"id":"m","type":"mediaViewer","label":"Media",
                 "variable":"notes",
                 "mediaViewer":{"items":[{"id":"x","kind":"image",
                   "title":"X","src":"https://evil.example/x.png"}]}}
                """)).isNotEmpty();
        assertThat(problems("""
                {"id":"t","type":"text","label":"T","variable":"v",
                 "navigationBar":{"mode":"filters","items":[]}}
                """)).isNotEmpty();
        assertThat(problems("""
                {"id":"c","type":"commandBar","label":"Commands",
                 "commandBar":{"items":[
                   {"id":"a","label":"A","primary":true,
                    "action":{"kind":"navigate",
                      "href":"https://evil.example"}},
                   {"id":"b","label":"B","primary":true}]}}
                """)).isNotEmpty();
        assertThat(problems("""
                {"id":"side","type":"sidePanel","label":"Panel",
                 "sidePanel":{"side":"left","width":900},
                 "components":[{"id":"inner","type":"sidePanel",
                   "label":"Inner","sidePanel":{"side":"left"},
                   "components":[]}]}
                """)).isNotEmpty();
        assertThat(problems("""
                {"id":"o","type":"operationsPanel","label":"Ops",
                 "variable":"selected",
                 "operationsPanel":{"mode":"jobs","bogus":1,"items":[]}}
                """)).isNotEmpty();
        assertThat(problems("""
                {"id":"n","type":"navigationBar","label":"Nav",
                 "variable":"filters",
                 "navigationBar":{"items":[{"id":"x","label":"X",
                   "badge":"12","badgeTone":"red"}]}}
                """)).isNotEmpty();
    }

    @Test
    void submissionRejectsUnknownSelectionAndAnnotation()
            throws Exception {
        var form = mapper.readTree("""
                {"key":"p1s","name":"P1S","components":[
                  {"id":"n","type":"navigationBar","label":"Nav",
                   "variable":"filters",
                   "navigationBar":{"mode":"filters","multiSelect":true,
                     "items":[{"id":"open","label":"Open"}]}},
                  {"id":"m","type":"mediaViewer","label":"Media",
                   "variable":"notes",
                   "mediaViewer":{"allowAnnotate":true,
                     "items":[{"id":"sheet","kind":"spreadsheet",
                       "title":"Sheet","rows":[["A"]]}]}}
                ],"outcomes":[{"value":"submit","label":"Gửi"}]}
                """);
        var context = new AttachmentSubmissionValidator.Context(
                "default", "u1", false, null, null, java.util.Set.of());
        var good = submissions.validate(form, "submit", mapper.readTree(
                "{\"filters\":[\"open\"],\"notes\":[{\"id\":\"a1\","
                        + "\"mediaId\":\"sheet\",\"x\":10,\"y\":20,"
                        + "\"text\":\"ok\"}]}"),
                context);
        assertThat(good.problems()).isEmpty();
        var bad = submissions.validate(form, "submit", mapper.readTree(
                "{\"filters\":[\"ghost\"],\"notes\":[{\"id\":\"a1\","
                        + "\"mediaId\":\"ghost\",\"x\":10,\"y\":20,"
                        + "\"text\":\"ok\"}]}"),
                context);
        assertThat(bad.problems()).isNotEmpty();
    }

    @Test
    void displayModesAndScalarConfigFailClosed() throws Exception {
        // scalar sai kiểu trong config bị từ chối
        assertThat(problems("""
                {"id":"s","type":"recordSummary","label":"S",
                 "recordSummary":{"fields":[{"key":"code","label":"Code",
                   "value":{"nested":1}}]}}
                """)).isNotEmpty();
        assertThat(problems("""
                {"id":"o","type":"operationsPanel","label":"O",
                 "variable":"sel",
                 "operationsPanel":{"mode":"duplicates","items":[
                   {"id":"a","label":"A","fingerprint":123}]}}
                """)).isNotEmpty();
        // src /api ngoài prefix file/media bị từ chối
        assertThat(problems("""
                {"id":"m","type":"mediaViewer","label":"M","variable":"n",
                 "mediaViewer":{"items":[{"id":"x","kind":"image",
                   "title":"X","src":"/api/users/me"}]}}
                """)).isNotEmpty();
        var form = mapper.readTree("""
                {"key":"p1s","name":"P1S","components":[
                  {"id":"n","type":"navigationBar","label":"Nav",
                   "variable":"crumbs",
                   "navigationBar":{"mode":"breadcrumb",
                     "items":[{"id":"home","label":"Home"}]}},
                  {"id":"m","type":"mediaViewer","label":"Media",
                   "variable":"notes",
                   "mediaViewer":{"allowAnnotate":false,
                     "items":[{"id":"sheet","kind":"spreadsheet",
                       "title":"Sheet","rows":[["A"]]}]}},
                  {"id":"o","type":"operationsPanel","label":"Ops",
                   "variable":"sel",
                   "operationsPanel":{"mode":"approval","selectable":false,
                     "items":[{"id":"a1","label":"Approve"}]}}
                ],"outcomes":[{"value":"submit","label":"Gửi"}]}
                """);
        var context = new AttachmentSubmissionValidator.Context(
                "default", "u1", false, null, null, java.util.Set.of());
        // breadcrumb/approval không chọn được, annotation tắt,
        // author giả mạo đều bị chặn phía server
        for (String payload : List.of(
                "{\"crumbs\":[\"home\"]}",
                "{\"sel\":[\"a1\"]}",
                "{\"notes\":[{\"id\":\"a1\",\"mediaId\":\"sheet\","
                        + "\"x\":1,\"y\":2,\"text\":\"hi\"}]}")) {
            assertThat(submissions.validate(form, "submit",
                    mapper.readTree(payload), context).problems())
                    .isNotEmpty();
        }
    }
}
