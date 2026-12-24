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

/** P1 cụm C: miniChart/orgChart/chatThread/a11yToolbar + gallery. */
class FormP1VizElementsTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final FormDefinitionValidator definitions =
            new FormDefinitionValidator();
    private final FormSubmissionValidator submissions =
            new FormSubmissionValidator(
                    new ConditionEvaluator(new FlwExpressionEvaluator()),
                    new RichTextSanitizer());

    private static final String FORM = """
            {"key":"p1c","name":"P1 C","components":[
              {"id":"c1","type":"miniChart","label":"SLA",
               "miniChart":{"kind":"gauge","min":0,"max":100,"unit":"%",
                 "points":[{"label":{"vi":"Đạt","en":"Met"},"value":72}]}},
              {"id":"c2","type":"orgChart","label":"Tổ chức",
               "orgChart":{"orientation":"vertical","showPresence":true,
                 "nodes":[
                   {"id":"lead","name":"Trưởng nhóm","presence":"online"},
                   {"id":"m1","name":"Thành viên 1","parentId":"lead",
                    "presence":"away"}]}},
              {"id":"c3","type":"chatThread","label":"Trao đổi",
               "variable":"messages",
               "chatThread":{"allowMention":true,"maxMessages":50,
                 "maxLength":500,
                 "participants":[
                   {"id":"u1","name":"An","presence":"online"},
                   {"id":"u2","name":"Bình","presence":"away"}]},
               "permissionGroups":["support"]},
              {"id":"c4","type":"a11yToolbar","label":"Trợ năng",
               "a11yToolbar":{"fontScale":true,"contrast":true,
                 "reducedMotion":true,"focusHighlight":true,
                 "shortcutHelp":true,"persist":true}},
              {"id":"c5","type":"documentGallery","label":"Tài liệu",
               "fileIds":[],"previewType":"gallery",
               "documentGallery":{"layout":"grid","filterByType":true,
                 "search":true,"lightbox":true,"pageSize":12}}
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
    void definitionWithClusterCIsValid() throws Exception {
        assertThat(definitions.validate(form())).isEmpty();
    }

    @Test
    void definitionRejectsUnknownKeysBadKindCycleAndStrayConfig()
            throws Exception {
        JsonNode bad = mapper.readTree("""
                {"key":"bad","name":"Bad","components":[
                  {"id":"a","type":"miniChart","label":"M",
                   "miniChart":{"kind":"pie3d","bogus":1}},
                  {"id":"b","type":"orgChart","label":"O",
                   "orgChart":{"nodes":[
                     {"id":"x","name":"X","parentId":"y"},
                     {"id":"y","name":"Y","parentId":"x"}]}},
                  {"id":"c","type":"text","label":"T","variable":"t",
                   "chatThread":{"maxMessages":5}},
                  {"id":"d","type":"documentGallery","label":"G",
                   "documentGallery":{"layout":"mosaic","pageSize":0}}
                ],"outcomes":[{"value":"submit","label":"Gửi"}]}
                """);
        assertThat(definitions.validate(bad).size())
                .isGreaterThanOrEqualTo(4);
    }

    @Test
    void submissionKeepsChatAndDropsDisplayPayload() throws Exception {
        var result = submissions.validate(form(), "submit",
                mapper.readTree("""
                        {"messages":[
                           {"id":"m1","authorId":"u1","authorName":"An",
                            "text":"  Chào @Bình  ",
                            "at":"2026-12-24T10:00:00Z",
                            "mentions":["u2","u2"]}],
                         "miniChart":99,"orgChart":"x","a11yToolbar":true}
                        """), context(Set.of("support")));
        assertThat(result.problems()).isEmpty();
        assertThat(result.variables().has("miniChart")).isFalse();
        assertThat(result.variables().has("orgChart")).isFalse();
        JsonNode message = result.variables().get("messages").get(0);
        assertThat(message.get("text").asString()).isEqualTo("Chào @Bình");
        assertThat(message.get("mentions").size()).isEqualTo(1);
    }

    @Test
    void submissionRejectsBadChatShapesAndGhostMention() throws Exception {
        var ghost = submissions.validate(form(), "submit",
                mapper.readTree("""
                        {"messages":[{"id":"m1","authorId":"u1",
                          "text":"hi","at":"2026-12-24T10:00:00Z",
                          "mentions":["ghost"]}]}
                        """), context(Set.of("support")));
        assertThat(ghost.problems()).isNotEmpty();
        var shape = submissions.validate(form(), "submit",
                mapper.readTree("""
                        {"messages":[{"id":"m1","authorId":"u1",
                          "text":"hi","at":"not-a-date","extra":1}]}
                        """), context(Set.of("support")));
        assertThat(shape.problems()).isNotEmpty();
        var notArray = submissions.validate(form(), "submit",
                mapper.readTree("{\"messages\":\"hello\"}"),
                context(Set.of("support")));
        assertThat(notArray.problems()).isNotEmpty();
    }

    @Test
    void permissionGroupsFailClosedForChat() throws Exception {
        String payload = """
                {"messages":[{"id":"m1","authorId":"u1","text":"hi",
                  "at":"2026-12-24T10:00:00Z"}]}
                """;
        var denied = submissions.validate(form(), "submit",
                mapper.readTree(payload), context(Set.of("sales")));
        assertThat(denied.problems())
                .anyMatch(p -> "componentPermissionDenied"
                        .equals(p.problemId()));
        var allowed = submissions.validate(form(), "submit",
                mapper.readTree(payload), context(Set.of("support")));
        assertThat(allowed.problems()).isEmpty();
    }
}
