package com.example.spike.serviceregistry.api;

import java.util.Map;

/** Request body for test/previewing an operation with supplied inputs. */
public record TestOperationRequest(Map<String, Object> inputs) {
}
