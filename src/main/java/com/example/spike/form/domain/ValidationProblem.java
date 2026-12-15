package com.example.spike.form.domain;

/** One form definition validation problem. */
public record ValidationProblem(String problemId, String description) {

    public static ValidationProblem of(String problemId, String description) {
        return new ValidationProblem(problemId, description);
    }
}
