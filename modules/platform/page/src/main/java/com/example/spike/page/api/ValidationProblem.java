package com.example.spike.page.api;

import com.example.spike.form.api.ValidationSuggestions;
import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * One page validation problem, structured like the form one (Page/Form
 * P2): {@code code}/{@code path} for machines, {@code message}/
 * {@code suggestion} for people, legacy {@code problemId}/
 * {@code description} unchanged. Problems delegated from the shared
 * form validator keep their variable instead of dropping it.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ValidationProblem(String problemId, String variable,
                                String description, String code, String path,
                                String message, String suggestion) {

    public static ValidationProblem of(String problemId, String description) {
        return new ValidationProblem(problemId, null, description, problemId,
                null, description, ValidationSuggestions.forCode(problemId));
    }

    /** Chuyển problem của validator Form dùng chung, giữ variable/path. */
    public static ValidationProblem from(
            com.example.spike.form.api.ValidationProblem problem) {
        return new ValidationProblem(problem.problemId(), problem.variable(),
                problem.description(), problem.code(), problem.path(),
                problem.message(), problem.suggestion());
    }

    public ValidationProblem atPath(String newPath) {
        if (newPath == null || newPath.isBlank()
                || (path != null && !path.equals(variable))) {
            return this;
        }
        return new ValidationProblem(problemId, variable, description, code,
                newPath, message, suggestion);
    }

    public ValidationProblem prefixedPath(String prefix) {
        if (prefix == null || prefix.isBlank()) {
            return this;
        }
        if (path == null) {
            return atPath(prefix);
        }
        if (path.startsWith("components[")) {
            return new ValidationProblem(problemId, variable, description,
                    code, prefix + "." + path, message, suggestion);
        }
        return this;
    }
}
