package com.example.spike.platform.audit.quickwit;

/**
 * HTTP seam to Quickwit (same pattern as SecretHttpTransport): the
 * client builds paths/bodies, the transport only moves bytes, and
 * tests substitute a fake bean. Path is relative to the configured
 * base URL so fakes never see — and responses never leak — the
 * internal address.
 */
public interface QuickwitTransport {

    record Response(int status, String body) {
        public boolean is2xx() {
            return status >= 200 && status < 300;
        }
    }

    Response send(String method, String path, String body,
                  String contentType, int timeoutMs) throws Exception;
}
