package com.example.spike.sla.api;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** Suspend request body: optional reason recorded in the audit log. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record SuspendRequest(String reason) {
}
