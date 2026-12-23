package com.example.spike.eventregistry.domain;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** Pipeline payload extraction mapping: source path in the raw message to event field. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record PayloadMapping(String source, String target) {
}
