package com.example.spike.dmn.application;

import com.example.spike.dmn.api.DmnValidation;
import com.example.spike.engineshared.api.ValidationProblem;
import com.example.spike.engineshared.api.XmlInspector;
import java.util.List;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Validates a DMN model so that {@code valid=true} means deployable
 * and evaluable (validate ⇔ deployable): every decision table in the
 * editor content (top-level mirror + {@code decisions[]}) and in the
 * XML, hit policy / aggregation / typeRef vocabularies, entry syntax,
 * PRIORITY / OUTPUT ORDER output values, duplicate ids and output
 * names, DRD / requirement references, the main decision id equalling
 * the model key, and editor content agreeing with the XML deploy
 * actually runs. XML alone (no editor content) is valid when the XML
 * itself is; content alone is compiled to XML by the server on
 * save/validate ({@link DmnContentXmlCompiler}), so a blank XML here
 * means there was no table to compile.
 */
@Component
public class DmnValidator implements DmnValidation {

    private final XmlInspector xmlInspector;

    public DmnValidator(XmlInspector xmlInspector) {
        this.xmlInspector = xmlInspector;
    }

    public List<ValidationProblem> validateProblems(String key,
            JsonNode content, String xml) {
        DmnValidationContext context = new DmnValidationContext(
                key, content, xml, xmlInspector);
        DmnValidationRegistry.run(context);
        // Content and XML carry the same table; report each distinct
        // problem once instead of once per copy.
        return context.problems.stream().distinct().toList();
    }

    @Override
    public ValidationProblem.ValidationResult validate(
            String key, JsonNode content, String xml) {
        // Blank XML is compiled from the editor content first, so
        // content alone validates against the XML deploy would run
        // (former validation-adapter logic, verbatim).
        if ((xml == null || xml.isBlank()) && content != null) {
            xml = DmnContentXmlCompiler.compile(key, key, content)
                    .orElse(xml);
        }
        var problems = validateProblems(key, content, xml);
        return new ValidationProblem.ValidationResult(
                problems.stream().noneMatch(ValidationProblem::isError),
                problems);
    }
}
