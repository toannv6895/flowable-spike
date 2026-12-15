package com.example.spike.serviceregistry.execution;

import tools.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

/** Resolves dotted paths (including numeric array segments) in a JSON payload. */
@Component
public class JsonPathResolver {

    public JsonNode resolve(JsonNode root, String path) {
        if (root == null) {
            return null;
        }
        if (path == null || path.isBlank() || "$".equals(path)) {
            return root;
        }
        JsonNode current = root;
        for (String part : path.split("\\.")) {
            if (current == null) {
                return null;
            }
            if (current.isArray() && part.matches("\\d+")) {
                int index = Integer.parseInt(part);
                current = index < current.size() ? current.get(index) : null;
            } else if (current.has(part)) {
                current = current.get(part);
            } else {
                return null;
            }
        }
        return current;
    }
}
