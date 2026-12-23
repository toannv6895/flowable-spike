package com.example.spike.dmn.application;

import com.example.spike.dmn.application.DmnValidationContext.Table;

import com.example.spike.engineshared.api.ProblemIds;
import com.example.spike.engineshared.api.ValidationProblem;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Editor content vs XML agreement rules. */
final class DmnComparisonRules {

    private DmnComparisonRules() {
    }

    static void compareContentXml(DmnValidationContext context) {
        if (context.xmlModel != null
                && !context.contentTables.isEmpty()) {
            compareContentXml(context.key, context.contentTables,
                    context.xmlModel, context.problems);
        }
    }

    static void compareContentXml(String key, List<Table> contentTables,
                                   DmnXmlModel.Model xmlModel,
                                   List<ValidationProblem> problems) {
        Map<String, DmnXmlModel.Decision> xmlById = new LinkedHashMap<>();
        xmlModel.decisions().forEach(d -> {
            if (d.id() != null) {
                xmlById.put(d.id(), d);
            }
        });
        for (Table table : contentTables) {
            String id = table.id() != null ? table.id() : key;
            DmnXmlModel.Decision xmlDecision = xmlById.get(id);
            if (xmlDecision == null) {
                problems.add(ValidationProblem.error(
                        ProblemIds.DMN_CONTENT_XML_MISMATCH,
                        "Decision '" + id
                                + "' is in the editor content but not in "
                                + "the XML that deploy runs; save from the "
                                + "editor to regenerate the XML"));
                continue;
            }
            Table xmlTable = new Table(xmlDecision.id(),
                    xmlDecision.name(), xmlDecision.hitPolicy(),
                    xmlDecision.aggregation(), xmlDecision.inputs(),
                    xmlDecision.outputs(), xmlDecision.rules());
            if (!sameTable(table, xmlTable)) {
                problems.add(ValidationProblem.error(
                        ProblemIds.DMN_CONTENT_XML_MISMATCH,
                        "Decision '" + id
                                + "' differs between editor content and "
                                + "XML (hit policy, columns or rules); "
                                + "deploy runs the XML, so save from the "
                                + "editor to make both agree"));
            }
        }
        Set<String> contentIds = new LinkedHashSet<>();
        contentTables.forEach(t -> contentIds.add(
                t.id() != null ? t.id() : key));
        for (String xmlId : xmlById.keySet()) {
            if (!contentIds.contains(xmlId)) {
                problems.add(ValidationProblem.error(
                        ProblemIds.DMN_CONTENT_XML_MISMATCH,
                        "Decision '" + xmlId
                                + "' is in the XML but not in the editor "
                                + "content; it would deploy invisibly"));
            }
        }
    }

    /** Semantic table equality: policy, columns, normalized entries. */
    static boolean sameTable(Table a, Table b) {
        if (!java.util.Objects.equals(a.hitPolicy(), b.hitPolicy())
                || !java.util.Objects.equals(a.aggregation(),
                        b.aggregation())
                || a.inputs().size() != b.inputs().size()
                || a.outputs().size() != b.outputs().size()
                || a.rules().size() != b.rules().size()) {
            return false;
        }
        for (int i = 0; i < a.inputs().size(); i++) {
            if (!java.util.Objects.equals(
                    normalizeExpr(a.inputs().get(i).expression()),
                    normalizeExpr(b.inputs().get(i).expression()))) {
                return false;
            }
        }
        for (int i = 0; i < a.outputs().size(); i++) {
            if (!java.util.Objects.equals(a.outputs().get(i).name(),
                    b.outputs().get(i).name())
                    || !normalizedValues(a.outputs().get(i).values())
                            .equals(normalizedValues(
                                    b.outputs().get(i).values()))) {
                return false;
            }
        }
        for (int i = 0; i < a.rules().size(); i++) {
            if (!normalizedEntries(a.rules().get(i).inputEntries())
                    .equals(normalizedEntries(
                            b.rules().get(i).inputEntries()))
                    || !normalizedEntries(a.rules().get(i).outputEntries())
                            .equals(normalizedEntries(
                                    b.rules().get(i).outputEntries()))) {
                return false;
            }
        }
        return true;
    }

    static List<String> normalizedEntries(List<String> entries) {
        return entries.stream().map(DmnEntrySyntax::normalize).toList();
    }

    static List<String> normalizedValues(List<String> values) {
        return values.stream().map(DmnEntrySyntax::normalize).toList();
    }

    static String normalizeExpr(String expression) {
        return expression == null ? null : expression.trim();
    }
}
