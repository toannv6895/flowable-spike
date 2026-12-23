package com.example.spike.serviceregistry.api;

/** Maps an HTTP status from a REST service to an engine error code. */
public record ErrorMapping(int status, String errorCode) {
}
