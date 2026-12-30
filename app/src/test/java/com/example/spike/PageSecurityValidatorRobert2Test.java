package com.example.spike;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import com.example.spike.form.application.FormDefinitionValidator;
import com.example.spike.form.application.FormValidationServiceImpl;
import com.example.spike.page.api.ValidationProblem;
import com.example.spike.page.application.PageDefinitionService;
import com.example.spike.page.application.PageDefinitionValidator;
import com.example.spike.page.infrastructure.persistence.PageDefinitionRepository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

/**
 * Robert 30/12/2026 seeded regression: Page must run the same
 * URL-scheme/script security checks as Form, and the converted unified
 * document must be revalidated before it is stored.
 */
class PageSecurityValidatorRobert2Test {

    private final ObjectMapper mapper = new ObjectMapper();
    private final PageDefinitionValidator pageValidator =
            new PageDefinitionValidator(new FormValidationServiceImpl());
    private final FormDefinitionValidator formValidator =
            new FormDefinitionValidator();

    private JsonNode json(String text) throws Exception {
        return mapper.readTree(text);
    }

    private List<String> pageProblems(String components) throws Exception {
        return pageValidator.validate(json(
                "{\"key\":\"qaPage\",\"name\":\"QA\",\"components\":["
                        + components + "]}"))
                .stream().map(ValidationProblem::description).toList();
    }

    @Test
    void pageRejectsJavascriptLinkLikeForm() throws Exception {
        String component = "{\"id\":\"l\",\"type\":\"link\","
                + "\"label\":\"Mo\",\"href\":\"javascript:alert(1)\"}";
        assertThat(pageProblems(component))
                .anyMatch(d -> d.contains("Link href"));
        assertThat(formValidator.validate(json(
                "{\"key\":\"qaForm\",\"name\":\"QA\",\"components\":["
                        + component + "],\"outcomes\":[]}")))
                .anyMatch(p -> p.description().contains("Link href"));
    }

    @Test
    void pageAcceptsHttpsLink() throws Exception {
        assertThat(pageProblems("{\"id\":\"l\",\"type\":\"link\","
                + "\"label\":\"Mo\",\"href\":\"https://example.com/x\"}"))
                .isEmpty();
    }

    @Test
    void pageRejectsUnsafeImageIframeAndScript() throws Exception {
        assertThat(pageProblems("{\"id\":\"i\",\"type\":\"image\","
                + "\"src\":\"javascript:alert(1)\"}"))
                .anyMatch(d -> d.contains("Image src"));
        assertThat(pageProblems("{\"id\":\"f\",\"type\":\"iframe\","
                + "\"src\":\"http://example.com/embed\"}"))
                .anyMatch(d -> d.contains("Iframe src"));
        assertThat(pageProblems("{\"id\":\"a\",\"type\":\"actionButton\","
                + "\"label\":\"Chay\",\"action\":{\"kind\":\"script\","
                + "\"script\":\"fetch('/x')\"}}"))
                .anyMatch(d -> d.contains("literal assignments"));
        assertThat(pageProblems("{\"id\":\"e\",\"type\":\"expressionButton\","
                + "\"label\":\"Chay\",\"expression\":\"alert(1)\"}"))
                .isNotEmpty();
    }

    @Test
    void pageRejectsJavascriptColumnLinkTemplate() throws Exception {
        assertThat(pageProblems("{\"id\":\"t\",\"type\":\"datatable\","
                + "\"datasource\":{\"type\":\"static\",\"options\":[]},"
                + "\"columns\":[{\"field\":\"name\",\"label\":\"Ten\","
                + "\"cellType\":\"link\","
                + "\"linkTemplate\":\"javascript:alert(1)\"}]}"))
                .anyMatch(d -> d.contains("linkTemplate"));
    }

    @Test
    void convertedLegacyFlatShapeIsRevalidated() throws Exception {
        PageDefinitionRepository repository =
                mock(PageDefinitionRepository.class);
        when(repository.findFirstByTenantIdAndPageKeyOrderByVersionDesc(
                anyString(), anyString())).thenReturn(Optional.empty());
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        PageDefinitionService service =
                new PageDefinitionService(repository, pageValidator);
        // Flat legacy shape: columns sit at top level, no component for
        // the per-component security check; conversion wraps them into a
        // datatable component, whose linkTemplate must then be checked.
        List<ValidationProblem> problems = service.validate(json(
                "{\"key\":\"legacyFlat\",\"name\":\"Legacy\","
                        + "\"datasource\":{\"type\":\"static\",\"options\":[]},"
                        + "\"columns\":[{\"field\":\"name\",\"label\":\"Ten\","
                        + "\"cellType\":\"link\","
                        + "\"linkTemplate\":\"javascript:alert(1)\"}]}"));
        assertThat(problems)
                .anyMatch(p -> p.description().contains("linkTemplate"));
    }
}
