package com.example.spike.sla.api;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** Holiday import body: format is csv or json, content is the raw payload. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ImportRequest(String format, String content) {
}
