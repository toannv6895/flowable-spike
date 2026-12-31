package com.example.spike.form.api;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * One validation problem, structured (Page/Form P2 + gate B):
 * {@code code} and {@code path} are for machines/navigation,
 * {@code message} and {@code suggestion} are for people, and
 * {@code elementId}/{@code elementType}/{@code field} name the exact
 * element and config field a publish blocker belongs to so the UI can
 * jump to it without showing raw codes. Legacy {@code problemId},
 * {@code variable} and {@code description} keep their exact meaning so
 * existing clients do not lose errors. Definition problems carry no
 * variable; submission problems name the offending variable.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ValidationProblem(String problemId, String variable,
                                String description, String code, String path,
                                String message, String suggestion,
                                String elementId, String elementType,
                                String field) {

    public static ValidationProblem of(String problemId, String description) {
        return new ValidationProblem(problemId, null, description, problemId,
                null, description, ValidationSuggestions.forCode(problemId),
                null, null, null);
    }

    public static ValidationProblem ofVariable(String problemId,
                                               String variable,
                                               String description) {
        return new ValidationProblem(problemId, variable, description,
                problemId, variable, description,
                ValidationSuggestions.forCode(problemId), null, null, null);
    }

    /** Gắn đường dẫn element nếu chưa có (validator biết vị trí). */
    public ValidationProblem atPath(String newPath) {
        if (newPath == null || newPath.isBlank()
                || (path != null && !path.equals(variable))) {
            return this;
        }
        return new ValidationProblem(problemId, variable, description, code,
                newPath, message, suggestion, elementId, elementType, field);
    }

    /**
     * Tiền tố hóa path tương đối của cây con (components[j]...) bằng path
     * của component cha; path rỗng nhận path cha; path khác giữ nguyên.
     */
    public ValidationProblem prefixedPath(String prefix) {
        if (prefix == null || prefix.isBlank()) {
            return this;
        }
        if (path == null) {
            return atPath(prefix);
        }
        if (path.startsWith("components[")) {
            return new ValidationProblem(problemId, variable, description,
                    code, prefix + "." + path, message, suggestion,
                    elementId, elementType, field);
        }
        return this;
    }

    /** Gate B: gắn element/field thiếu cấu hình (publish blocker). */
    public ValidationProblem withElement(String newElementId,
                                         String newElementType,
                                         String newField, String newPath) {
        return new ValidationProblem(problemId, variable, description, code,
                newPath == null ? path : newPath, message, suggestion,
                newElementId == null ? elementId : newElementId,
                newElementType == null ? elementType : newElementType,
                newField == null ? field : newField);
    }
}
