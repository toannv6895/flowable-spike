package com.example.spike.modeling.domain;

/** One validation problem: stable id, severity ({@code error}|{@code warning}), message. */
public record ValidationProblem(String id, String severity, String message) {

    public static final String ERROR = "error";
    public static final String WARNING = "warning";

    public static ValidationProblem error(String id, String message) {
        return new ValidationProblem(id, ERROR, message);
    }

    public static ValidationProblem warning(String id, String message) {
        return new ValidationProblem(id, WARNING, message);
    }

    public boolean isError() {
        return ERROR.equals(severity);
    }
}
