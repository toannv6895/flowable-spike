package com.example.spike.page.api;

import com.fasterxml.jackson.annotation.JsonInclude;

/** One page validation problem ({problemId, description}). */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ValidationProblem(String problemId, String description) {

    public static ValidationProblem of(String problemId, String description) {
        return new ValidationProblem(problemId, description);
    }
}
