package com.example.spike.form.domain;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * One validation problem. Definition problems carry no variable; submission
 * problems name the offending variable ({problemId, variable, description}).
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ValidationProblem(String problemId, String variable, String description) {

    public static ValidationProblem of(String problemId, String description) {
        return new ValidationProblem(problemId, null, description);
    }

    public static ValidationProblem ofVariable(String problemId, String variable, String description) {
        return new ValidationProblem(problemId, variable, description);
    }
}
