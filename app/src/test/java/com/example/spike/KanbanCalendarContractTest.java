package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.spike.form.application.FormDefinitionValidator;
import com.example.spike.form.application.FormValidationServiceImpl;
import com.example.spike.page.application.PageDefinitionValidator;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/**
 * P0 workflow desktop: element kanban + calendar/scheduler trên bản
 * ghi validate lúc deploy trên cả Form và Page; config thiếu/sai/
 * gắn nhầm type bị chặn fail-closed, definition cũ không có hai
 * element này vẫn hợp lệ.
 */
class KanbanCalendarContractTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final FormDefinitionValidator formValidator =
            new FormDefinitionValidator();
    private final PageDefinitionValidator pageValidator =
            new PageDefinitionValidator(new FormValidationServiceImpl());

    private static final String FORM = """
            {"key":"boardForm","name":"Board","components":[
              {"id":"board","type":"kanban","label":"Giai đoạn",
               "permissionGroups":["sales"],
               "kanban":{"typeKey":"deal",
                 "statusOrder":["NEW","DOING","WON"],
                 "statusLabels":{"NEW":{"vi":"Mới","en":"New"}},
                 "titleField":"name","cardFields":["amount","owner"],
                 "sumField":"amount","swimlaneField":"owner",
                 "wipLimits":{"DOING":5},"allowMove":true,
                 "search":true}},
              {"id":"cal","type":"calendar","label":"Lịch","height":560,
               "calendar":{"typeKey":"booking","titleField":"name",
                 "startField":"startsAt","endField":"endsAt",
                 "resourceField":"room","view":"resource",
                 "views":["month","week","resource"],
                 "allowMove":true,"allowResize":true,"firstDay":1,
                 "slotMinutes":30}}],
             "outcomes":[{"value":"save","label":"Save","primary":true}]}
            """;

    @Test
    void kanbanCalendarValidateOnFormAndPage() throws Exception {
        assertThat(formValidator.validate(mapper.readTree(FORM))).isEmpty();
        assertThat(pageValidator.validate(mapper.readTree(
                FORM.replace("\"boardForm\"", "\"boardPage\"")))).isEmpty();
    }

    @Test
    void missingOrMisplacedConfigRejected() throws Exception {
        String missing = FORM.replace(
                "\"kanban\":{\"typeKey\":\"deal\",", "\"kanbanX\":{");
        assertThat(formValidator.validate(mapper.readTree(missing)))
                .isNotEmpty();
        String misplaced = """
                {"key":"x","name":"X","components":[
                  {"id":"t","type":"text","variable":"t","label":"T",
                   "kanban":{"typeKey":"deal"}}],
                 "outcomes":[{"value":"save","label":"Save"}]}
                """;
        assertThat(formValidator.validate(mapper.readTree(misplaced)))
                .isNotEmpty();
    }

    @Test
    void invalidConfigValuesRejected() throws Exception {
        String badWip = FORM.replace("\"DOING\":5", "\"DOING\":0");
        assertThat(formValidator.validate(mapper.readTree(badWip)))
                .isNotEmpty();
        String badView = FORM.replace("\"view\":\"resource\"",
                "\"view\":\"timeline\"");
        assertThat(formValidator.validate(mapper.readTree(badView)))
                .isNotEmpty();
        String badSlot = FORM.replace("\"slotMinutes\":30",
                "\"slotMinutes\":45");
        assertThat(formValidator.validate(mapper.readTree(badSlot)))
                .isNotEmpty();
        String unknownKey = FORM.replace("\"search\":true",
                "\"search\":true,\"dragEngine\":\"x\"");
        assertThat(formValidator.validate(mapper.readTree(unknownKey)))
                .isNotEmpty();
        String noStart = FORM.replace("\"startField\":\"startsAt\",", "");
        assertThat(formValidator.validate(mapper.readTree(noStart)))
                .isNotEmpty();
        String badField = FORM.replace("\"swimlaneField\":\"owner\"",
                "\"swimlaneField\":\"owner name\"");
        assertThat(formValidator.validate(mapper.readTree(badField)))
                .isNotEmpty();
    }
}
