package com.example.spike.eventregistry.domain;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * One event payload field. header/correlation/meta flags mirror the event
 * editor semantics; dataDictionary fields reference a Data Dictionary type.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record PayloadField(String name, String type, Boolean header, Boolean correlation,
                           Boolean meta, String dataDictionaryKey, Boolean useRootScope) {

    public boolean isHeader() {
        return Boolean.TRUE.equals(header);
    }

    public boolean isCorrelation() {
        return Boolean.TRUE.equals(correlation);
    }

    public boolean isMeta() {
        return Boolean.TRUE.equals(meta);
    }
}
