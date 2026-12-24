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

/** Element P1 cụm B: cardList/smartInput/barcode/mapPicker/
 *  unitDuration/codeEditor — definition + submission fail-closed. */
class FormP1bElementsTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final FormDefinitionValidator definitions =
            new FormDefinitionValidator();
    private final FormSubmissionValidator submissions =
            new FormSubmissionValidator(
                    new ConditionEvaluator(new FlwExpressionEvaluator()),
                    new RichTextSanitizer());

    private static final String FORM = """
            {"key":"p1b","name":"P1 B","components":[
              {"id":"c1","type":"cardList","label":"Thẻ","variable":"card",
               "cardList":{"layout":"card","columns":3,"selectable":true,
                 "items":[
                   {"id":"a","title":"Thẻ A","badge":"Mới",
                    "status":"info","progress":40},
                   {"id":"b","title":"Thẻ B","disabled":true}]}},
              {"id":"c2","type":"smartInput","label":"Điện thoại",
               "variable":"phone","smartInput":{"kind":"phone"},
               "permissionGroups":["sales"]},
              {"id":"c3","type":"barcode","label":"Mã","variable":"code",
               "barcode":{"format":"qr","showScanInput":true,
                 "pattern":"[A-Z0-9-]{6,}"}},
              {"id":"c4","type":"mapPicker","label":"Vị trí",
               "variable":"location",
               "mapPicker":{"centerLat":10.7769,"centerLng":106.7009,
                 "spanDegrees":0.05,"requireAddress":true}},
              {"id":"c5","type":"unitDuration","label":"Số lượng",
               "variable":"quantity",
               "unitDuration":{"mode":"unit","min":0,"max":100,
                 "units":[{"label":"Kg","value":"kg"},
                          {"label":"Cái","value":"piece"}]}},
              {"id":"c6","type":"codeEditor","label":"Công thức",
               "variable":"formula",
               "codeEditor":{"kind":"formula","refs":["amount","qty"]}}
            ],"outcomes":[{"value":"submit","label":"Gửi","primary":true}]}
            """;

    private JsonNode form() throws Exception {
        return mapper.readTree(FORM);
    }

    private AttachmentSubmissionValidator.Context context(
            Set<String> groups) {
        return new AttachmentSubmissionValidator.Context(
                "default", "u1", false, null, null, groups);
    }

    @Test
    void definitionWithAllSixElementsIsValid() throws Exception {
        assertThat(definitions.validate(form())).isEmpty();
    }

    @Test
    void definitionRejectsUnknownKeysAndBadKinds() throws Exception {
        JsonNode bad = mapper.readTree("""
                {"key":"bad","name":"Bad","components":[
                  {"id":"a","type":"smartInput","label":"S","variable":"s",
                   "smartInput":{"kind":"fax","bogus":1}},
                  {"id":"b","type":"cardList","label":"C","variable":"c",
                   "cardList":{"items":[
                     {"id":"x","title":"X"},{"id":"x","title":"Y"}]}},
                  {"id":"d","type":"codeEditor","label":"E","variable":"e",
                   "codeEditor":{"kind":"formula","refs":["bad-ref"]}},
                  {"id":"f","type":"mapPicker","label":"M","variable":"m",
                   "mapPicker":{"centerLat":91}}
                ],"outcomes":[{"value":"submit","label":"Gửi"}]}
                """);
        assertThat(definitions.validate(bad).size())
                .isGreaterThanOrEqualTo(4);
    }

    @Test
    void submissionNormalizesPhoneAndMap() throws Exception {
        var result = submissions.validate(form(), "submit",
                mapper.readTree("""
                        {"card":"a","phone":"+84 912 345 678",
                         "code":"ABC-123",
                         "location":{"lat":10.7769001,"lng":106.7009,
                           "address":"Quận 1, TP HCM"},
                         "quantity":{"quantity":2,"unit":"kg"},
                         "formula":"amount * qty"}
                        """), context(Set.of("sales")));
        assertThat(result.problems()).isEmpty();
        assertThat(result.variables().get("phone").asString())
                .isEqualTo("0912345678");
        assertThat(result.variables().get("location").get("lat")
                .asDouble()).isEqualTo(10.7769);
        assertThat(result.variables().get("card").asString())
                .isEqualTo("a");
    }

    @Test
    void submissionRejectsBadValuesFailClosed() throws Exception {
        var result = submissions.validate(form(), "submit",
                mapper.readTree("""
                        {"card":"b","phone":"0212345678","code":"abc",
                         "location":{"lat":91,"lng":0,"address":""},
                         "quantity":{"quantity":2,"unit":"litre"},
                         "formula":"amount * secret"}
                        """), context(Set.of("sales")));
        assertThat(result.problems().size()).isGreaterThanOrEqualTo(6);
    }

    @Test
    void submissionRejectsUnknownValueKeys() throws Exception {
        var result = submissions.validate(form(), "submit",
                mapper.readTree("""
                        {"location":{"lat":10,"lng":106,
                           "address":"Quận 1","extra":1},
                         "quantity":{"quantity":1,"unit":"kg","x":2}}
                        """), context(Set.of("sales")));
        assertThat(result.problems().size()).isGreaterThanOrEqualTo(2);
    }

    @Test
    void permissionGroupsFailClosedForSmartInput() throws Exception {
        var denied = submissions.validate(form(), "submit",
                mapper.readTree("{\"phone\":\"0912345678\"}"),
                context(Set.of("support")));
        assertThat(denied.problems())
                .anyMatch(p -> "componentPermissionDenied"
                        .equals(p.problemId()));
        var allowed = submissions.validate(form(), "submit",
                mapper.readTree("{\"phone\":\"0912345678\"}"),
                context(Set.of("sales")));
        assertThat(allowed.problems()).isEmpty();
    }

    @Test
    void recurringAndJsonAndMarkdownShapes() throws Exception {
        JsonNode form = mapper.readTree("""
                {"key":"p1b2","name":"P1 B2","components":[
                  {"id":"a","type":"unitDuration","label":"Lịch",
                   "variable":"schedule",
                   "unitDuration":{"mode":"recurring"}},
                  {"id":"b","type":"codeEditor","label":"JSON",
                   "variable":"payload","codeEditor":{"kind":"json"}},
                  {"id":"c","type":"codeEditor","label":"Ghi chú",
                   "variable":"note","codeEditor":{"kind":"markdown"}},
                  {"id":"d","type":"smartInput","label":"OTP",
                   "variable":"otp",
                   "smartInput":{"kind":"otp","otpLength":4}}
                ],"outcomes":[{"value":"submit","label":"Gửi"}]}
                """);
        assertThat(definitions.validate(form)).isEmpty();
        var ok = submissions.validate(form, "submit", mapper.readTree("""
                {"schedule":{"frequency":"weekly","interval":2,
                   "weekdays":[1,3],"time":"09:00"},
                 "payload":"{\\"a\\":1}","note":"# Tiêu đề","otp":"1234"}
                """), context(Set.of()));
        assertThat(ok.problems()).isEmpty();
        var bad = submissions.validate(form, "submit", mapper.readTree("""
                {"schedule":{"frequency":"weekly","interval":1,
                   "weekdays":[]},
                 "payload":"{a:1}","note":"<script>x</script>",
                 "otp":"12345"}
                """), context(Set.of()));
        assertThat(bad.problems().size()).isGreaterThanOrEqualTo(4);
    }

    @Test
    void markdownSanitizedOnSaveAndBarcodePatternGuarded()
            throws Exception {
        JsonNode form = mapper.readTree("""
                {"key":"p1b3","name":"P1 B3","components":[
                  {"id":"a","type":"codeEditor","label":"Ghi chú",
                   "variable":"note","codeEditor":{"kind":"markdown"}},
                  {"id":"b","type":"barcode","label":"Mã",
                   "variable":"code",
                   "barcode":{"format":"qr","showScanInput":true,
                     "pattern":"(a+)+$"}}
                ],"outcomes":[{"value":"submit","label":"Gửi"}]}
                """);
        // Pattern lượng hoá lồng nhau bị từ chối lúc deploy.
        assertThat(definitions.validate(form)).isNotEmpty();
        JsonNode okForm = mapper.readTree("""
                {"key":"p1b4","name":"P1 B4","components":[
                  {"id":"a","type":"codeEditor","label":"Ghi chú",
                   "variable":"note","codeEditor":{"kind":"markdown"}},
                  {"id":"b","type":"barcode","label":"Mã",
                   "variable":"code",
                   "barcode":{"format":"qr","showScanInput":true,
                     "pattern":"[A-Z0-9-]{6,}"}}
                ],"outcomes":[{"value":"submit","label":"Gửi"}]}
                """);
        assertThat(definitions.validate(okForm)).isEmpty();
        var result = submissions.validate(okForm, "submit",
                mapper.readTree("""
                        {"note":"# Hi <script>alert(1)</script> **đậm** [x](javascript:alert(1)) <b>t</b>",
                         "code":"ABC-123"}
                        """), context(Set.of()));
        assertThat(result.problems()).isEmpty();
        String note = result.variables().get("note").asString();
        assertThat(note).doesNotContain("<script", "javascript:",
                "<b");
        assertThat(note).contains("# Hi", "**đậm**", "[x](#)");
    }
}
