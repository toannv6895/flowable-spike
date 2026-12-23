package com.example.spike.eventregistry.api;

/** One validation problem with a stable problemId, as in SLA/Form modules. */
public record ValidationProblem(String problemId, String field, String description) {
}
