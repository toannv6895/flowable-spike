package com.example.spike.dmn.application;

import com.example.spike.engineshared.api.ValidationProblem;
import com.example.spike.engineshared.api.XmlInspector;
import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;

/**
 * Mutable state shared by the DMN validation rules, explicit in one
 * place (step 7 design s5.1): inputs, the parsed XML model, the
 * editor-content tables and the problem list in emission order.
 * Rules mutate only these fields; there is no hidden rule state.
 */
final class DmnValidationContext {

    final String key;
    final JsonNode content;
    final String xml;
    final XmlInspector xmlInspector;
    final List<ValidationProblem> problems = new ArrayList<>();
    DmnXmlModel.Model xmlModel;
    List<Table> contentTables = List.of();
    boolean hasContent;

    DmnValidationContext(String key, JsonNode content, String xml,
                         XmlInspector xmlInspector) {
        this.key = key;
        this.content = content;
        this.xml = xml;
        this.xmlInspector = xmlInspector;
    }

    /** One decision table, from content or XML, in a common shape. */
    record Table(String id, String label, String hitPolicy,
                 String aggregation,
                 List<DmnXmlModel.Column> inputs,
                 List<DmnXmlModel.Column> outputs,
                 List<DmnXmlModel.Rule> rules) {
    }
}
