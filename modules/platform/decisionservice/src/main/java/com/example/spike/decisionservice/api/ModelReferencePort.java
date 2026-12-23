package com.example.spike.decisionservice.api;

import java.util.List;

/**
 * Driven port (step 6b B1): who references a decisionService model key, for the
 * delete-409 guard and usage count. Implemented by a design adapter
 * that closes this module's own model type, so the platform module
 * never references the design surface. A design-side failure surfaces
 * as {@link PortException} with the original error code, status and
 * message, which this module's exception handler maps exactly as it
 * mapped the design exception before the port existed.
 */
public interface ModelReferencePort {

    /** Referencing models as "type/key" labels, latest versions only. */
    List<String> references(String tenant, String key);

    long usageCount(String tenant, String key);

    /** Design-side failure translated at the port boundary. */
    class PortException extends RuntimeException {

        private final String errorCode;
        private final int status;

        public PortException(String errorCode, int status, String message) {
            super(message);
            this.errorCode = errorCode;
            this.status = status;
        }

        public String getErrorCode() {
            return errorCode;
        }

        public int getStatus() {
            return status;
        }
    }
}
