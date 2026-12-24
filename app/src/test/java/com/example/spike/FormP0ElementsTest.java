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

/** Element P0 lát A: lookup/tagbox/treeSelect/masked/currency/dateRange. */
class FormP0ElementsTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final FormDefinitionValidator definitions =
            new FormDefinitionValidator();
    private final FormSubmissionValidator submissions =
            new FormSubmissionValidator(
                    new ConditionEvaluator(new FlwExpressionEvaluator()),
                    new RichTextSanitizer());

    private static final String FORM = """
            {"key":"p0a","name":"P0 A","components":[
              {"id":"c1","type":"lookup","label":"Khách hàng","variable":"customer",
               "datasource":{"type":"static","options":[
                 {"label":"Khách A","value":"KH-A"},
                 {"label":"Khách B","value":"KH-B"}]},
               "lookup":{"minChars":1}},
              {"id":"c2","type":"tagbox","label":"Thẻ","variable":"tags",
               "datasource":{"type":"static","options":[
                 {"label":"VIP","value":"vip"},
                 {"label":"Mới","value":"new"}]},
               "tagbox":{"maxTags":3}},
              {"id":"c3","type":"treeSelect","label":"Khu vực","variable":"area",
               "treeSelect":{"onlyLeaf":true,"treeOptions":[
                 {"label":"Miền Bắc","value":"north","children":[
                   {"label":"Hà Nội","value":"hn"}]},
                 {"label":"Miền Nam","value":"south","children":[
                   {"label":"TP HCM","value":"hcm"}]}]}},
              {"id":"c4","type":"masked","label":"Mã số thuế","variable":"taxCode",
               "masked":{"mask":"0000 0000 00","sensitive":true}},
              {"id":"c5","type":"currency","label":"Số tiền","variable":"amount",
               "currency":{"code":"VND","decimals":0,"min":"0"},
               "permissionGroups":["accounting"]},
              {"id":"c6","type":"dateRange","label":"Kỳ","variable":"period",
               "dateRange":{"maxDays":31}}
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
    void definitionRejectsBadMaskCurrencyAndTree() throws Exception {
        JsonNode bad = mapper.readTree("""
                {"key":"bad","name":"Bad","components":[
                  {"id":"a","type":"masked","label":"M","variable":"m",
                   "masked":{"mask":"----"}},
                  {"id":"b","type":"currency","label":"C","variable":"c",
                   "currency":{"code":"vnd1","decimals":9}},
                  {"id":"d","type":"treeSelect","label":"T","variable":"t",
                   "treeSelect":{"treeOptions":[
                     {"label":"X","value":"x"},
                     {"label":"Y","value":"x"}]}}
                ],"outcomes":[{"value":"submit","label":"Gửi"}]}
                """);
        assertThat(definitions.validate(bad)).isNotEmpty();
    }

    @Test
    void submissionNormalizesMaskedCurrencyAndDateRange() throws Exception {
        var result = submissions.validate(form(), "submit", mapper.readTree("""
                {"customer":"KH-A","tags":["vip","new"],"area":"hn",
                 "taxCode":"0123 4567 89","amount":"1500000",
                 "period":{"from":"2026-12-01","to":"2026-12-31"}}
                """), context(Set.of("accounting")));
        assertThat(result.problems()).isEmpty();
        assertThat(result.variables().get("taxCode").asString())
                .isEqualTo("0123456789");
        assertThat(result.variables().get("amount").asString())
                .isEqualTo("1500000");
        assertThat(result.variables().get("period").get("from").asString())
                .isEqualTo("2026-12-01");
    }

    @Test
    void submissionRejectsUnknownLookupTagAndNonLeaf() throws Exception {
        var result = submissions.validate(form(), "submit", mapper.readTree("""
                {"customer":"KH-Z","tags":["vip","unknown"],"area":"north"}
                """), context(Set.of("accounting")));
        assertThat(result.problems()).isNotEmpty();
    }

    @Test
    void submissionRejectsBadCurrencyMaskAndReversedRange() throws Exception {
        var result = submissions.validate(form(), "submit", mapper.readTree("""
                {"taxCode":"0123","amount":"-5",
                 "period":{"from":"2026-12-31","to":"2026-12-01"}}
                """), context(Set.of("accounting")));
        assertThat(result.problems().size()).isGreaterThanOrEqualTo(3);
    }

    @Test
    void permissionGroupsFailClosedForCurrency() throws Exception {
        var denied = submissions.validate(form(), "submit", mapper.readTree(
                "{\"amount\":\"1000\"}"), context(Set.of("sales")));
        assertThat(denied.problems())
                .anyMatch(p -> "componentPermissionDenied"
                        .equals(p.problemId()));
        var allowed = submissions.validate(form(), "submit", mapper.readTree(
                "{\"amount\":\"1000\"}"), context(Set.of("accounting")));
        assertThat(allowed.problems()).isEmpty();
    }
}
