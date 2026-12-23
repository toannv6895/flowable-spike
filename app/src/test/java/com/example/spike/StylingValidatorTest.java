package com.example.spike;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.spike.form.application.FormDefinitionValidator;
import com.example.spike.form.application.FormValidationServiceImpl;
import com.example.spike.page.application.PageDefinitionValidator;
import com.example.spike.workspaceapp.domain.WorkspaceAppDefaults;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/** Safe styling: variant/size/style validated on Form and Page deploy. */
class StylingValidatorTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final FormDefinitionValidator formValidator =
            new FormDefinitionValidator();
    private final PageDefinitionValidator pageValidator =
            new PageDefinitionValidator(new FormValidationServiceImpl());

    @Test
    void validStylingPassesFormAndPage() throws Exception {
        String form = """
                {"key":"styled","name":"Styled","components":[
                  {"id":"b1","type":"createInstanceButton","label":"Create",
                   "instanceKind":"case","definitionKey":"loanCaseSample",
                   "variant":"primary","size":"large",
                   "style":{"background":"#1677ff","borderColor":"#0958d9",
                     "textColor":"#ffffff","borderWidth":2,"borderRadius":12,
                     "align":"center","styleClass":"card-shadow"}},
                  {"id":"h1","type":"heading","label":"Title",
                   "style":{"textColor":"#d46b08","align":"right"}}],
                 "outcomes":[{"value":"ok","label":"OK","primary":true,
                   "styleClass":"highlight"}]}
                """;
        assertEquals(0, formValidator.validate(mapper.readTree(form)).size(),
                () -> formValidator.validate(mapper.readTree(form)).toString());

        String page = """
                {"key":"styledPage","modelType":"page","schemaVersion":2,
                 "name":"Styled page","outcomes":[],"components":[
                  {"id":"b1","type":"button","label":"Go","variant":"danger",
                   "style":{"background":"#fff1f0","styleClass":"rounded"}},
                  {"id":"t1","type":"datatable","label":"Rows",
                   "pageDatasource":{"type":"tasks"},
                   "style":{"borderColor":"#d9d9d9","borderWidth":1},
                   "columns":[{"name":"name","label":"Name"}]}]}
                """;
        assertEquals(0, pageValidator.validate(mapper.readTree(page)).size(),
                () -> pageValidator.validate(mapper.readTree(page)).toString());
    }

    @Test
    void invalidStylingIsRejected() throws Exception {
        String form = """
                {"key":"bad","name":"Bad","components":[
                  {"id":"b1","type":"button","label":"Go","variant":"neon",
                   "size":"huge",
                   "style":{"background":"red; background:url(x)",
                     "borderWidth":99,"align":"justify",
                     "styleClass":"evil-class","css":"color:red"}},
                  {"id":"t1","type":"text","label":"Name","variable":"name",
                   "variant":"primary"}],
                 "outcomes":[{"value":"ok","label":"OK",
                   "styleClass":"btn-approve"}]}
                """;
        var problems = formValidator.validate(mapper.readTree(form));
        assertTrue(problems.size() >= 6, problems::toString);

        String page = """
                {"key":"badPage","modelType":"page","schemaVersion":2,
                 "name":"Bad page","outcomes":[],"components":[
                  {"id":"h1","type":"heading","label":"Title",
                   "style":{"textColor":"expression(alert(1))"}}]}
                """;
        assertTrue(!pageValidator.validate(mapper.readTree(page)).isEmpty());
    }

    @Test
    void workspaceThemesArePresetWithLegacyValues() {
        assertTrue(WorkspaceAppDefaults.THEMES.containsAll(
                java.util.Set.of("default", "light", "dark", "green",
                        "purple", "orange")));
    }
}
