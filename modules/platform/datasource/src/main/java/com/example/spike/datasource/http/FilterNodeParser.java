package com.example.spike.datasource.http;

import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Component;

import com.example.spike.datasource.api.DataSourceException;
import com.example.spike.datasource.api.FilterNode;
import com.example.spike.datasource.api.FilterOp;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Wire shape:
 * {@code {"and":[...]}}, {@code {"or":[...]}}, {@code {"not":{...}}},
 * {@code {"field":"status","op":"EQ","value":"OPEN"}},
 * {@code {"field":"assignee","isNull":true}}.
 * Unknown shapes are explicit 400s, never ignored.
 */
@Component
public class FilterNodeParser {

    private final ObjectMapper objectMapper = new ObjectMapper();

    public FilterNode parse(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.isObject()) {
            throw DataSourceException.invalid("Filter must be an object");
        }
        if (node.has("and")) {
            return new FilterNode.And(children(node.get("and")));
        }
        if (node.has("or")) {
            return new FilterNode.Or(children(node.get("or")));
        }
        if (node.has("not")) {
            return new FilterNode.Not(parse(node.get("not")));
        }
        String field = text(node, "field");
        if (field == null) {
            throw DataSourceException.invalid(
                    "Filter node needs and/or/not or field");
        }
        if (node.has("isNull")) {
            return new FilterNode.IsNull(field,
                    !node.get("isNull").asBoolean(true));
        }
        String opText = text(node, "op");
        FilterOp op;
        try {
            op = FilterOp.valueOf(opText == null ? "" : opText);
        } catch (IllegalArgumentException ex) {
            throw DataSourceException.invalid("Unknown filter operator");
        }
        Object value = objectMapper.convertValue(node.get("value"),
                new TypeReference<Object>() {
                });
        return new FilterNode.Comparison(field, op, value);
    }

    private List<FilterNode> children(JsonNode node) {
        if (node == null || !node.isArray()) {
            throw DataSourceException.invalid(
                    "Filter and/or needs an array");
        }
        List<FilterNode> out = new ArrayList<>();
        node.forEach(child -> out.add(parse(child)));
        return out;
    }

    private String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value == null || value.isNull() ? null : value.asText();
    }
}
