package com.example.spike.engineshared.api;

import java.util.function.Function;

/**
 * Guarded HTTP task execution (step 7c2, contract freeze: the
 * conditional in design section 3.3 resolved yes — design
 * simulation calls {@code executeHttp} directly). Home is
 * {@code engineshared.api} since the step 7d physical split. Consumer is design
 * (simulation) only; the delegate entry points and the
 * the HTTP-task delegate bean name stay internal.
 *
 * <p>Semantics delegate verbatim to the wrapped HTTP task:
 * placeholder substitution against the variable reader, SSRF/host
 * allowlist refusal, timeout/response caps, and
 * {@link HttpTaskException} error codes for a missing URL/variable,
 * a transport failure or a 4xx/5xx status.
 */
public interface HttpTaskExecution {

    /** One HTTP call configuration, from model fields or simulation. */
    record HttpConfig(String method, String url, String headers,
                      String body, String responseVariable,
                      String statusVariable) {
    }

    record HttpResult(int status, Object body, String rawBody) {
    }

    /** HTTP task failure carrying the frozen error-code string. */
    class HttpTaskException extends RuntimeException {
        private final String errorCode;

        public HttpTaskException(String errorCode, String message) {
            super(message);
            this.errorCode = errorCode;
        }

        public String errorCode() {
            return errorCode;
        }
    }

    HttpResult executeHttp(HttpConfig config,
                           Function<String, Object> variableReader);
}
