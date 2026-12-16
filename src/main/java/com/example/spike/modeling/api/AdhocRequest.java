package com.example.spike.modeling.api;

/** Ad-hoc runtime action body; executionId optional with one running ad-hoc. */
public record AdhocRequest(String executionId, String activityId) {
}
